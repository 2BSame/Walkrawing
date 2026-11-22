/* 화면 양옆 패널: 기록 요약, 템플릿, 팔레트, 레이어 목록, 레이어 설정, 앨범 정보, 마감 효과 */
(function (WC) {
  'use strict';
  const { el } = WC.controls;
  const $ = (id) => document.getElementById(id);

  const KIND = { background: '배경', viz: '시각화', paint: '그리기', text: '글자', image: '사진' };

  // ---------------------------------------------------------------- 기록 요약
  function renderRecordInfo(app) {
    const box = $('recordInfo');
    box.textContent = '';
    const d = app.data;
    if (!d) {
      box.append(el('p', { class: 'muted', text: '기록을 열면 여기에 요약이 나옵니다.' }));
      return;
    }
    const F = WC.format;
    const p = F.dateParts(d);
    const rows = [
      ['날짜', p ? `${p.y}.${p.m}.${p.d} (${p.weekday.slice(0, 1)}) ${p.hh}:${p.mm}` : '모름'],
      ['걸은 시간', F.duration(d.duration)],
      ['걸음', `${F.num(d.stats.steps)}걸음` + (d.stats.pedometerSteps ? ` (폰 만보기 ${F.num(d.stats.pedometerSteps)})` : '')],
      ['거리', F.distance(d.stats.distance)],
      ['분당 걸음', F.num(d.stats.meanCadence)],
      ['구간', `${d.segments.length}개 (${d.segmentSource === 'song' ? '곡과 같은 구간' : '자동으로 나눔'})`],
    ];
    const song = F.currentSong(d, app.doc.meta);
    if (song) rows.push(['곡', `${song.genre} · ${song.key} · ${song.bpm} BPM`]);
    box.append(el('div', { class: 'label', text: d.label }));
    const dl = el('dl');
    for (const [k, v] of rows) dl.append(el('dt', { text: k }), el('dd', { text: v }));
    box.append(dl);
    if (d.path.source === 'gps+steps') {
      box.append(el('div', { class: 'warn', text: `GPS가 기록의 ${Math.round(d.stats.gpsCoverage * 100)}%에만 있어서, 나머지 길은 마지막 방향으로 이어 그렸습니다.` }));
    } else if (d.path.source === 'steps') {
      box.append(el('div', { class: 'warn', text: 'GPS가 없어서 걸음 빠르기 변화로 길 모양을 만들었습니다(실제 길과 다릅니다).' }));
    }
    if (!d.song) box.append(el('p', { class: 'muted small', text: '곡 정보: music/output/<기록>/summary.json 을 넣으면 조·BPM 토큰과 곡 구간 색을 씁니다.' }));
  }

  // ---------------------------------------------------------------- 템플릿
  let thumbJob = 0;
  function renderPresets(app) {
    const grid = $('presetGrid');
    grid.textContent = '';
    const job = ++thumbJob;
    const data = app.data || app.sampleData();
    const items = WC.presets.PRESETS.map((p) => {
      const cv = el('canvas', { width: 180, height: 180 });
      const b = el('button', { type: 'button', class: 'preset', title: `${p.name} 템플릿으로 시작` }, [cv, el('span', { text: p.name })]);
      b.addEventListener('click', () => app.applyPreset(p.id));
      grid.append(b);
      return [p, cv];
    });
    const r = new WC.Renderer();
    let i = 0;
    const next = () => {
      if (job !== thumbJob || i >= items.length) return;
      const [p, cv] = items[i++];
      const doc = WC.presets.buildDoc(p.id, app.doc, data);
      if (!doc.meta.title) doc.meta.title = WC.doc.defaultTitle(data);
      try { r.composite(cv, doc, app.envFor(doc, data), { cache: false }); } catch (e) { console.warn(e); }
      setTimeout(next, 0);
    };
    setTimeout(next, 30);
  }

  // ---------------------------------------------------------------- 팔레트
  function swatchStrip(pal) {
    const sw = el('span', { class: 'sw' });
    for (const c of [pal.bg[0], pal.bg[1], ...pal.ink]) { const i = el('i'); i.style.background = c; sw.append(i); }
    return sw;
  }
  function renderPalettes(app) {
    const list = $('paletteList');
    list.textContent = '';
    const autoId = WC.palettes.autoPaletteId(app.data);
    const autoPal = WC.palettes.PALETTES.find((p) => p.id === autoId);
    const entries = [['auto', `자동 (시작 시각 → ${autoPal.name})`, autoPal]];
    for (const p of WC.palettes.PALETTES) entries.push([p.id, p.name, p]);
    if (app.doc.customPalette) entries.push(['custom', '직접 만든 색', app.doc.customPalette]);
    for (const [id, name, pal] of entries) {
      const b = el('button', { type: 'button', class: 'pal' + ((app.doc.palette || 'auto') === id ? ' on' : '') }, [swatchStrip(pal), el('span', { text: name })]);
      b.addEventListener('click', () => {
        app.doc.palette = id;
        app.commit();
        app.refreshPanels({ presets: true });
      });
      list.append(b);
    }
    renderPaletteEditor(app);
  }

  function renderPaletteEditor(app) {
    const box = $('paletteEditor');
    box.textContent = '';
    const pal = app.palette();
    const slots = [['bg', 0, '배경 1'], ['bg', 1, '배경 2'], ['ink', 0, '그림 1'], ['ink', 1, '그림 2'], ['ink', 2, '그림 3'], ['ink', 3, '그림 4'], ['ink', 4, '그림 5'], ['text', null, '글자']];
    for (const [k, i, label] of slots) {
      const v = i == null ? pal[k] : pal[k][i];
      const inp = el('input', { type: 'color', value: v, 'aria-label': label });
      inp.addEventListener('input', () => {
        if (app.doc.palette !== 'custom' || !app.doc.customPalette) {
          const cur = app.palette();
          app.doc.customPalette = { id: 'custom', name: '직접 만든 색', bg: cur.bg.slice(), ink: cur.ink.slice(), text: cur.text };
          app.doc.palette = 'custom';
        }
        if (i == null) app.doc.customPalette[k] = inp.value; else app.doc.customPalette[k][i] = inp.value;
        app.requestRender();
      });
      inp.addEventListener('change', () => { app.commit(); app.refreshPanels({ presets: true, editor: false }); });
      box.append(el('label', null, [el('span', { text: label }), inp]));
    }
  }

  // ---------------------------------------------------------------- 레이어 목록
  function layerKind(L) {
    if (L.type === 'viz') return `${KIND.viz} · ${(WC.styles[L.style] || {}).label || L.style}`;
    if (L.type === 'paint') return `${KIND.paint} · 획 ${L.strokes.length}`;
    return KIND[L.type];
  }
  function renderLayers(app) {
    const ul = $('layerList');
    ul.textContent = '';
    const layers = app.doc.layers.slice().reverse();
    for (const L of layers) {
      const eye = el('button', { type: 'button', class: 'eye' + (L.visible ? '' : ' off'), title: L.visible ? '숨기기' : '보이기', 'aria-label': L.visible ? '숨기기' : '보이기', text: L.visible ? '●' : '○' });
      eye.addEventListener('click', (e) => { e.stopPropagation(); L.visible = !L.visible; app.commit(); renderLayers(app); });
      const li = el('li', { class: 'layer' + (L.id === app.selectedId ? ' on' : '') + (L.visible ? '' : ' hidden'), tabindex: 0 }, [
        eye, el('span', { class: 'name', text: L.name }), el('span', { class: 'kind', text: layerKind(L) }),
      ]);
      li.addEventListener('click', () => app.selectLayer(L.id));
      li.addEventListener('keydown', (e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); app.selectLayer(L.id); } });
      ul.append(li);
    }
    const sel = app.selectedLayer();
    const idx = sel ? app.doc.layers.indexOf(sel) : -1;
    $('layerUp').disabled = !sel || idx >= app.doc.layers.length - 1 || sel.type === 'background';
    $('layerDown').disabled = !sel || idx <= 1 || sel.type === 'background';
    $('layerDel').disabled = !sel || sel.type === 'background';
    $('layerDup').disabled = !sel || sel.type === 'background';
  }

  // ---------------------------------------------------------------- 레이어 설정
  const BLEND_DEFS = [
    { key: 'opacity', label: '불투명도', type: 'range', min: 0, max: 1, step: 0.01, default: 1 },
    { key: 'blend', label: '섞는 방식', type: 'select', options: WC.BLENDS, default: 'source-over' },
  ];
  const TF_DEFS = [
    { key: 'x', label: '가로 위치', type: 'range', min: -1000, max: 1000, step: 1, default: 0 },
    { key: 'y', label: '세로 위치', type: 'range', min: -1000, max: 1000, step: 1, default: 0 },
    { key: 's', label: '크기', type: 'range', min: 0.05, max: 5, step: 0.01, default: 1 },
    { key: 'r', label: '회전(도)', type: 'range', min: -180, max: 180, step: 1, default: 0 },
  ];

  function renderProps(app) {
    const box = $('layerProps');
    box.textContent = '';
    const L = app.selectedLayer();
    $('propsTitle').textContent = L ? `레이어 설정 — ${KIND[L.type]}` : '레이어 설정';
    if (!L) { box.append(el('p', { class: 'muted', text: '레이어를 고르세요.' })); return; }
    const ctx = { pal: app.palette() };
    const on = {
      input: (key) => { app.requestRender(); if (key === 'name') renderLayers(app); },
      commit: () => { app.commit(); renderLayers(app); },
      rebuild: () => renderProps(app),
    };
    WC.controls.build(box, [{ key: 'name', label: '레이어 이름', type: 'text' }], L, on, ctx);

    if (L.type === 'viz') {
      const sel = el('select', { 'aria-label': '시각화 스타일' });
      for (const id of WC.styleOrder) {
        const o = el('option', { value: id, text: WC.styles[id].label });
        if (id === L.style) o.selected = true;
        sel.append(o);
      }
      sel.addEventListener('change', () => {
        const keep = {};
        for (const k of ['colorMode', 'color', 'from', 'to', 'margin']) if (L.params[k] != null) keep[k] = L.params[k];
        const oldLabel = (WC.styles[L.style] || {}).label;
        L.style = sel.value;
        L.params = Object.assign(WC.defaultParams(sel.value), keep, WC.styles[sel.value].defaults || {});
        if (L.name === oldLabel) L.name = WC.styles[sel.value].label;
        app.commit();
        renderLayers(app);
        renderProps(app);
      });
      box.append(el('label', { class: 'field' }, [el('span', { text: '시각화 스타일' }), sel]));
      const st = WC.styles[L.style];
      if (st && st.hint) box.append(el('p', { class: 'hint', text: st.hint }));
      if (!app.data) box.append(el('p', { class: 'hint', text: '걸음 기록을 열면 그려집니다.' }));
      WC.controls.build(box, WC.VIZ_COMMON, L.params, on, ctx);
      box.append(el('div', { class: 'sub', text: '스타일 설정' }));
      if (st) WC.controls.build(box, st.params, L.params, on, ctx);
    } else if (L.type === 'paint') {
      box.append(el('p', { class: 'hint', text: '위쪽 도구 막대의 펜·마커·스프레이·지우개로 이 레이어에 그립니다. 지우개는 이 레이어의 획만 지웁니다.' }));
      const clear = el('button', { type: 'button', class: 'btn small danger', text: `획 모두 지우기 (${L.strokes.length})` });
      clear.disabled = !L.strokes.length;
      clear.addEventListener('click', () => { L.strokes = []; app.commit(); renderLayers(app); renderProps(app); });
      box.append(clear);
    } else if (L.type === 'image') {
      const inp = el('input', { type: 'file', accept: 'image/*', hidden: true });
      inp.addEventListener('change', () => { if (inp.files[0]) app.replaceImage(L, inp.files[0]); });
      box.append(el('label', { class: 'btn small' }, ['사진 바꾸기', inp]));
    }
    const defs = WC.doc.LAYER_PARAMS[L.type] || [];
    if (defs.length) WC.controls.build(box, defs, L, on, ctx);

    if (L.type !== 'background') {
      box.append(el('div', { class: 'sub', text: '위치·크기 (이동 도구로 끌기, 휠로 크기, Shift+휠로 회전)' }));
      const tfBox = el('div', { class: 'tf-grid' });
      WC.controls.build(tfBox, TF_DEFS, L.transform, on, ctx);
      box.append(tfBox);
      const reset = el('button', { type: 'button', class: 'btn small', text: '처음 위치로' });
      reset.addEventListener('click', () => { L.transform = { x: 0, y: 0, s: 1, r: 0 }; app.commit(); renderProps(app); });
      box.append(reset);
    }
    box.append(el('div', { class: 'sub', text: '섞기' }));
    WC.controls.build(box, BLEND_DEFS, L, on, ctx);
  }

  // ---------------------------------------------------------------- 앨범 정보 / 효과
  function renderAlbum(app) {
    const box = $('albumProps');
    box.textContent = '';
    const meta = app.doc.meta;
    const on = {
      input: () => app.requestRender(),
      commit: () => { app.commit(); renderRecordInfo(app); },
      rebuild: () => renderAlbum(app),
    };
    const defs = [
      { key: 'title', label: '앨범 제목 → {title}', type: 'text', placeholder: '예: 11월 17일, 아침 걸음' },
      { key: 'artist', label: '아티스트 → {artist}', type: 'text' },
    ];
    if (app.data && app.data.song) {
      const g = Object.keys(app.data.song.genres);
      if (!meta.genre) meta.genre = app.data.song.defaultGenre;
      defs.push({ key: 'genre', label: '곡 장르 → {key} {bpm} {genre}', type: 'select', options: g.map((x) => [x, `${x} (${app.data.song.genres[x].key}, ${app.data.song.genres[x].bpm} BPM)`]) });
    }
    WC.controls.build(box, defs, meta, on, { pal: app.palette() });
  }

  function renderEffects(app) {
    const box = $('effectProps');
    box.textContent = '';
    const on = { input: () => app.requestRender(), commit: () => app.commit() };
    WC.controls.build(box, WC.EFFECTS, app.doc.effects, on, { pal: app.palette() });
  }

  WC.panels = { renderRecordInfo, renderPresets, renderPalettes, renderPaletteEditor, renderLayers, renderProps, renderAlbum, renderEffects, layerKind };
})(window.WC = window.WC || {});
