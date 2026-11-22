/* 화면: 걸음 기록을 열고 → 디자인·색·제목·표지에 넣을 기록을 고르면 → 앨범표지를 저장한다.
 * 고른 것(sel)만 상태로 갖고, 그림은 고를 때마다 designs.buildDoc → 렌더러로 새로 그린다.
 */
(function (WC) {
  'use strict';
  const $ = (id) => document.getElementById(id);
  const SAVE_KEY = 'walkrawing-cover/simple/v1';
  const DEFAULT_KEYS = ['date', 'duration', 'distance', 'steps'];

  const app = {
    data: null,
    dataVersion: 0,
    fontVersion: 0,
    sel: { design: 'poster', palette: 'auto', title: null, keys: DEFAULT_KEYS.slice(), genre: null },
    renderer: new WC.Renderer(),
    view: $('view'),
    _sample: null,
  };
  window.walkCoverApp = app; // 콘솔에서 살펴보기용

  const el = (tag, attrs, kids) => {
    const e = document.createElement(tag);
    for (const [k, v] of Object.entries(attrs || {})) {
      if (k === 'class') e.className = v;
      else if (k === 'text') e.textContent = v;
      else if (v != null && v !== false) e.setAttribute(k, v === true ? '' : v);
    }
    for (const c of [].concat(kids || [])) if (c) e.append(c);
    return e;
  };

  app.buildDoc = (sel, data) => WC.designs.buildDoc(sel || app.sel, data || app.data);
  app.envFor = (doc, data) => {
    const pal = WC.palettes.getPalette(doc, data);
    return {
      data, doc, pal, bg: pal.bg[0], palKey: JSON.stringify(pal),
      dataVersion: data === app.data ? app.dataVersion : 'x' + (data ? data.label : ''),
      fontVersion: app.fontVersion,
    };
  };
  app.setStatus = (msg) => { $('status').textContent = msg; };

  // ---------------------------------------------------------------- 그리기
  let raf = 0;
  app.requestRender = () => {
    if (raf) return;
    raf = requestAnimationFrame(() => { raf = 0; renderNow(); });
  };

  const fontPending = new Set();
  function ensureFonts(doc) {
    if (!document.fonts || !document.fonts.load) return;
    const want = [];
    for (const L of doc.layers) {
      if (L.type === 'text') want.push([WC.fontCss(Object.assign({}, L, { size: 40 })), WC.format.fill(L.text, app.data, doc.meta)]);
      if (L.type === 'stats') {
        const s = WC.format.statItems(app.data, doc.meta, L.keys).flat().join('');
        want.push([`500 20px ${WC.FONTS.sans}`, s], [`700 20px ${WC.FONTS.sans}`, s]);
      }
    }
    for (const [css, sample] of want) {
      const key = css + '|' + sample;
      if (!sample || fontPending.has(key)) continue;
      let ok = true;
      try { ok = document.fonts.check(css, sample); } catch (e) { ok = true; }
      if (ok) continue;
      fontPending.add(key);
      document.fonts.load(css, sample).then(() => { app.fontVersion++; app.requestRender(); renderDesigns(); }).catch(() => {});
    }
  }

  function renderNow() {
    $('canvasWrap').classList.toggle('is-empty', !app.data);
    if (!app.data) return;
    const doc = app.buildDoc();
    ensureFonts(doc);
    app.renderer.prune(doc);
    app.renderer.composite(app.view, doc, app.envFor(doc, app.data));
  }

  function fitCanvas() {
    const wrap = $('canvasWrap');
    const pad = window.innerWidth <= 1080 ? 24 : 40;
    const side = Math.max(120, Math.floor(Math.min(wrap.clientWidth, wrap.clientHeight) - pad));
    const px = Math.min(1600, Math.round(side * (window.devicePixelRatio || 1)));
    app.view.style.width = side + 'px';
    app.view.style.height = side + 'px';
    if (app.view.width !== px) { app.view.width = px; app.view.height = px; }
    app.requestRender();
  }

  // ---------------------------------------------------------------- 저장해 두기(다시 열면 이어서)
  let saveTimer = 0;
  function remember() {
    clearTimeout(saveTimer);
    saveTimer = setTimeout(() => {
      try { localStorage.setItem(SAVE_KEY, JSON.stringify({ sel: app.sel, data: app.data })); } catch (e) { /* 저장 공간 없음 */ }
    }, 600);
  }

  // 고른 것이 바뀜: 표지를 다시 그리고, 필요하면 디자인 미리보기도
  let thumbTimer = 0;
  function changed(o) {
    o = o || {};
    app.requestRender();
    remember();
    if (o.thumbs) { clearTimeout(thumbTimer); thumbTimer = setTimeout(renderDesigns, o.thumbsNow ? 0 : 250); }
  }

  // ---------------------------------------------------------------- 걸음 기록 칸
  function renderRecord() {
    const box = $('recordInfo');
    box.textContent = '';
    const d = app.data;
    if (!d) { box.append(el('p', { class: 'muted', text: '걸음 기록을 열면 여기에 기록 내용이 나옵니다.' })); $('chartBox').textContent = ''; return; }
    const F = WC.format;
    const p = F.dateParts(d);
    const song = F.currentSong(d, { genre: app.sel.genre });
    const tiles = [
      ['날짜', p ? `${p.y}.${p.m}.${p.d} (${p.weekday.slice(0, 1)})` : '모름'],
      ['시작', p ? `${p.hh}:${p.mm}` : '모름'],
      ['걸은 시간', F.duration(d.duration)],
      ['거리', F.distance(d.stats.distance)],
      ['걸음', F.num(d.stats.steps), d.stats.pedometerSteps ? `폰 만보기 ${F.num(d.stats.pedometerSteps)}` : null],
      ['분당 걸음', F.num(d.stats.meanCadence), '중앙값'],
      ['구간', `${d.segments.length}개`, d.segmentSource === 'song' ? '곡과 같은 구간' : '자동으로 나눔'],
    ];
    if (song) tiles.push(['곡', `${song.key} · ${song.bpm} BPM`, song.genre]);
    box.append(el('div', { class: 'rec-label', text: d.label }));
    const grid = el('div', { class: 'tiles' });
    for (const [k, v, sub] of tiles) grid.append(el('div', { class: 'tile' }, [el('span', { class: 'k', text: k }), el('span', { class: 'v', text: v }), sub ? el('span', { class: 's', text: sub }) : null]));
    box.append(grid);
    if (d.path.source === 'gps+steps') box.append(el('p', { class: 'warn', text: `GPS가 기록의 ${Math.round(d.stats.gpsCoverage * 100)}%에만 있어서 나머지 길은 마지막 방향으로 이어 그렸습니다.` }));
    else if (d.path.source === 'steps') box.append(el('p', { class: 'warn', text: 'GPS가 없어서 걸음 빠르기 변화로 길 모양을 만들었습니다(실제 길과 다릅니다).' }));
    if (!d.song) box.append(el('p', { class: 'muted small', text: 'music/output/<기록>/summary.json 을 함께 넣으면 곡의 조·BPM과 곡 구간이 들어갑니다.' }));
    WC.chart.cadenceChart($('chartBox'), d);
  }

  // ---------------------------------------------------------------- ① 디자인
  let thumbJob = 0;
  function renderDesigns() {
    const grid = $('designGrid');
    const job = ++thumbJob;
    const data = app.data || sampleData();
    if (!grid.children.length) {
      for (const d of WC.designs.DESIGNS) {
        const b = el('button', { type: 'button', class: 'design', 'data-id': d.id, 'aria-label': `${d.name} — ${d.desc}` }, [
          el('canvas', { width: 200, height: 200 }), el('span', { class: 'name', text: d.name }), el('span', { class: 'desc', text: d.desc }),
        ]);
        b.addEventListener('click', () => { app.sel.design = d.id; markSelected(); changed(); });
        grid.append(b);
      }
    }
    markSelected();
    const r = new WC.Renderer();
    const btns = Array.from(grid.children);
    let i = 0;
    const next = () => {
      if (job !== thumbJob || i >= btns.length) return;
      const b = btns[i++];
      const doc = WC.designs.buildDoc(Object.assign({}, app.sel, { design: b.dataset.id }), data);
      try { r.composite(b.querySelector('canvas'), doc, app.envFor(doc, data), { cache: false }); } catch (e) { console.warn(e); }
      setTimeout(next, 0);
    };
    setTimeout(next, 10);
  }
  function markSelected() {
    for (const b of $('designGrid').children) {
      const on = b.dataset.id === app.sel.design;
      b.classList.toggle('on', on);
      b.setAttribute('aria-pressed', on);
    }
    for (const b of $('paletteList').children) {
      const on = b.dataset.id === (app.sel.palette || 'auto');
      b.classList.toggle('on', on);
      b.setAttribute('aria-pressed', on);
    }
  }

  // ---------------------------------------------------------------- ② 색
  function renderPalettes() {
    const list = $('paletteList');
    list.textContent = '';
    const autoId = WC.palettes.autoPaletteId(app.data);
    const autoPal = WC.palettes.PALETTES.find((p) => p.id === autoId);
    const entries = [['auto', `자동 · ${autoPal.name}`, autoPal]].concat(WC.palettes.PALETTES.map((p) => [p.id, p.name, p]));
    for (const [id, name, pal] of entries) {
      const sw = el('span', { class: 'sw' });
      for (const c of [pal.bg[0], pal.bg[1], ...pal.ink]) { const i = el('i'); i.style.background = c; sw.append(i); }
      const b = el('button', { type: 'button', class: 'pal', 'data-id': id, title: id === 'auto' ? '기록을 시작한 시각으로 고릅니다' : name }, [sw, el('span', { text: name })]);
      b.addEventListener('click', () => { app.sel.palette = id; markSelected(); changed({ thumbs: true, thumbsNow: true }); });
      list.append(b);
    }
    markSelected();
  }

  // ---------------------------------------------------------------- ③ 제목, ④ 표지에 넣을 기록
  function renderTitle() {
    const inp = $('titleInput');
    inp.value = app.sel.title == null ? (app.data ? WC.designs.defaultTitle(app.data) : '') : app.sel.title;
    inp.placeholder = '비우면 제목 없이';
  }

  function renderKeys() {
    const box = $('statKeys');
    box.textContent = '';
    const song = app.data && app.data.song;
    for (const [k, [label, fn]] of Object.entries(WC.format.STATS)) {
      const value = app.data ? fn(app.data, { genre: app.sel.genre }) : '';
      const cb = el('input', { type: 'checkbox', id: 'k-' + k });
      cb.checked = app.sel.keys.includes(k);
      cb.disabled = k === 'song' && !song;
      cb.addEventListener('change', () => {
        app.sel.keys = Object.keys(WC.format.STATS).filter((x) => $('k-' + x) && $('k-' + x).checked);
        changed({ thumbs: true });
      });
      box.append(el('label', { class: 'key' + (cb.disabled ? ' off' : ''), for: 'k-' + k }, [cb, el('span', { text: label }), el('span', { class: 'kv', text: value || (k === 'song' ? 'summary.json 필요' : '') })]));
    }
    const gbox = $('genreBox');
    gbox.textContent = '';
    if (song && Object.keys(song.genres).length > 1) {
      const sel = el('select', { 'aria-label': '곡 장르' });
      for (const g of Object.keys(song.genres)) {
        const s = song.genres[g];
        const o = el('option', { value: g, text: `${g} (${s.key}, ${s.bpm} BPM)` });
        if (g === (app.sel.genre || song.defaultGenre)) o.selected = true;
        sel.append(o);
      }
      sel.addEventListener('change', () => { app.sel.genre = sel.value; renderKeys(); renderRecord(); changed({ thumbs: true }); });
      gbox.append(el('label', { class: 'field' }, [el('span', { text: '어느 장르 곡의 정보를 넣을까요?' }), sel]));
    }
  }

  function refreshAll() {
    renderRecord();
    renderPalettes();
    renderTitle();
    renderKeys();
    renderDesigns();
    app.requestRender();
  }

  // ---------------------------------------------------------------- 불러오기
  function sampleData() {
    if (!app._sample) app._sample = WC.analysis.analyze(WC.analysis.makeSynthetic());
    return app._sample;
  }

  let pendingSummary = null;
  function setData(data, note) {
    // 제목을 손대지 않았으면(이전 기록의 기본 제목 그대로면) 새 기록의 기본 제목으로
    if (app.data && app.sel.title === WC.designs.defaultTitle(app.data)) app.sel.title = null;
    if (app.data !== data) app.sel.genre = null;
    app.data = data;
    app.dataVersion++;
    if (pendingSummary) { const s = pendingSummary; pendingSummary = null; attachSummary(s.obj, s.name, true); }
    refreshAll();
    remember();
    app.setStatus(`${data.label}: ${WC.format.num(data.stats.steps)}걸음, ${WC.format.distance(data.stats.distance)}${note ? ' · ' + note : ''}`);
  }

  function attachSummary(obj, name, quiet) {
    if (!app.data) { pendingSummary = { obj, name }; app.setStatus(`${name}: 곡 정보를 받아 두었습니다. 걸음 기록을 열면 붙입니다.`); return; }
    WC.analysis.attachSummary(app.data, obj);
    app.dataVersion++;
    app.sel.genre = app.data.song.defaultGenre;
    if (!app.sel.keys.includes('song')) app.sel.keys = Object.keys(WC.format.STATS).filter((k) => k === 'song' || app.sel.keys.includes(k));
    if (!quiet) refreshAll();
    remember();
    const same = !obj.label || obj.label === app.data.label;
    app.setStatus(same
      ? `곡 정보를 붙였습니다(${Object.keys(app.data.song.genres).join(', ')}). 구간 색이 곡의 구간을 따릅니다.`
      : `주의: 곡 정보(${obj.label})와 걸음 기록(${app.data.label})의 이름이 다릅니다. 다른 기록의 곡일 수 있습니다.`);
  }

  async function loadFiles(files) {
    files = Array.from(files || []);
    if (!files.length) return;
    app.setStatus('읽는 중…');
    try {
      const col = await WC.walkdata.collect(files);
      if (col.csv.size) {
        app.setStatus('걸음 분석 중…');
        await new Promise((r) => setTimeout(r, 20));
        const rec = await WC.walkdata.readRecording(col);
        if (!rec) throw new Error(`가속도 CSV(TotalAcceleration/Accelerometer)를 찾지 못했습니다. 들어 있는 CSV: ${Array.from(col.csv.keys()).join(', ')}`);
        const t0 = performance.now();
        const data = WC.analysis.analyze(rec);
        setData(data, `${Math.round(performance.now() - t0)}ms에 분석`);
      }
      for (const s of col.summaries) attachSummary(s.obj, s.name);
      const skipped = col.skipped.concat(col.images.map((f) => f.name), col.projects.length ? ['프로젝트 파일'] : []);
      if (!col.csv.size && !col.summaries.length) {
        app.setStatus('읽을 수 있는 파일이 없습니다. Sensor Logger zip, 기록 폴더, summary.json 을 넣어 주세요.' + (skipped.length ? ` (건너뜀: ${skipped.join(', ')})` : ''));
      } else if (skipped.length) {
        app.setStatus($('status').textContent + ` (건너뜀: ${skipped.join(', ')})`);
      }
    } catch (e) {
      console.error(e);
      app.setStatus('열기 실패: ' + e.message);
    }
  }
  app.loadFiles = loadFiles;

  // ---------------------------------------------------------------- 앨범표지 저장
  const safeName = (s) => String(s || 'cover').replace(/[\\/:*?"<>|\s,]+/g, '_').replace(/_+/g, '_').slice(0, 60);
  async function exportImage(size, format) {
    if (!app.data) return;
    app.setStatus(`${size}×${size} 그리는 중…`);
    await new Promise((r) => setTimeout(r, 30));
    const cv = document.createElement('canvas');
    cv.width = size; cv.height = size;
    const doc = app.buildDoc();
    new WC.Renderer().composite(cv, doc, app.envFor(doc, app.data), { cache: false });
    const type = format === 'jpeg' ? 'image/jpeg' : 'image/png';
    const blob = await new Promise((res) => cv.toBlob(res, type, 0.95));
    if (!blob) { app.setStatus('저장 실패: 이미지가 너무 큽니다. 더 작은 크기로 해 보세요.'); return; }
    const a = document.createElement('a');
    a.href = URL.createObjectURL(blob);
    const design = WC.designs.DESIGNS.find((x) => x.id === app.sel.design).name;
    a.download = `${safeName(doc.meta.title || app.data.label)}_${design}_${size}.${format === 'jpeg' ? 'jpg' : 'png'}`;
    document.body.append(a); a.click(); a.remove();
    setTimeout(() => URL.revokeObjectURL(a.href), 4000);
    app.setStatus(`앨범표지를 저장했습니다: ${a.download} (${(blob.size / 1048576).toFixed(1)}MB)`);
  }
  app.exportImage = exportImage;

  // ---------------------------------------------------------------- 연결
  function bind() {
    for (const id of ['fileWalk', 'fileWalk2', 'fileDir']) {
      $(id).addEventListener('change', (e) => { loadFiles(e.target.files); e.target.value = ''; });
    }
    const sample = () => setData(WC.analysis.analyze(WC.analysis.makeSynthetic()), '예시 데이터(가짜 5분 30초 걷기·달리기)');
    $('btnSample').addEventListener('click', sample);
    $('btnSample2').addEventListener('click', sample);
    const openExport = () => {
      if (!app.data) { app.setStatus('먼저 걸음 기록을 여세요.'); return; }
      $('exportDialog').returnValue = '';
      $('exportDialog').showModal();
    };
    $('btnExport').addEventListener('click', openExport);
    $('btnExport2').addEventListener('click', openExport);
    $('exportDialog').addEventListener('close', () => {
      if ($('exportDialog').returnValue === 'ok') exportImage(+$('exportSize').value, $('exportFormat').value);
    });
    $('titleInput').addEventListener('input', (e) => { app.sel.title = e.target.value; changed({ thumbs: true }); });
    $('titleReset').addEventListener('click', () => { app.sel.title = null; renderTitle(); changed({ thumbs: true }); });

    const wrap = $('canvasWrap');
    let depth = 0;
    window.addEventListener('dragenter', (e) => { e.preventDefault(); depth++; wrap.classList.add('dragging'); });
    window.addEventListener('dragleave', () => { depth = Math.max(0, depth - 1); if (!depth) wrap.classList.remove('dragging'); });
    window.addEventListener('dragover', (e) => e.preventDefault());
    window.addEventListener('drop', async (e) => {
      e.preventDefault();
      depth = 0;
      wrap.classList.remove('dragging');
      loadFiles(await WC.walkdata.filesFromDataTransfer(e.dataTransfer));
    });
    new ResizeObserver(fitCanvas).observe(wrap);
  }

  function start() {
    bind();
    try {
      const saved = JSON.parse(localStorage.getItem(SAVE_KEY) || 'null');
      if (saved && saved.data) {
        app.sel = Object.assign(app.sel, saved.sel || {});
        app.data = saved.data;
        app.dataVersion++;
        app.setStatus(`지난번 기록을 이어서 엽니다: ${app.data.label}`);
      } else {
        app.setStatus('걸음 기록을 열거나 끌어다 놓으세요.');
      }
    } catch (e) { console.warn('저장해 둔 것을 읽지 못했습니다', e); }
    refreshAll();
    fitCanvas();
  }
  start();
})(window.WC = window.WC || {});
