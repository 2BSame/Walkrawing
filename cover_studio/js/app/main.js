/* 화면: 걸음 기록을 모아 두고 → 기간(하루·주간·월간)과 디자인·색·제목·표지에 넣을 기록을 고르면 → 앨범표지를 저장한다.
 *
 * 상태
 *  - records: 불러온 기록 전부(id → 분석 결과). 이 브라우저의 기록 보관함(IndexedDB)에 저장된다.
 *  - sel: 고른 것. 이 브라우저의 localStorage에 저장된다.
 * 그림은 고를 때마다 designs.buildDoc → 렌더러로 새로 그린다.
 */
(function (WC) {
  'use strict';
  const $ = (id) => document.getElementById(id);
  const SEL_KEY = 'walkrawing-cover/sel/v2';
  const OLD_KEY = 'walkrawing-cover/simple/v1';
  const MODES = [['day', '하루'], ['week', '주간'], ['month', '월간']];

  const app = {
    records: new Map(),
    recordsVersion: 0,
    sel: {
      mode: 'day', recordId: null, anchors: { week: null, month: null },
      design: 'poster', palette: 'auto', titles: { day: null, week: null, month: null },
      keys: ['date', 'duration', 'distance', 'steps'],
      keysPeriod: ['range', 'days', 'steps', 'distance'],
      genre: null,
    },
    renderer: new WC.Renderer(),
    view: $('view'),
    fontVersion: 0,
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
  const tick = () => new Promise((r) => setTimeout(r, 0));
  app.setStatus = (msg) => { $('status').textContent = msg; };

  // ---------------------------------------------------------------- 지금 보고 있는 것
  const sortedRecords = () => Array.from(app.records.values()).sort((a, b) => (b.startEpoch || 0) - (a.startEpoch || 0));

  function currentRecord() {
    return app.records.get(app.sel.recordId) || sortedRecords()[0] || null;
  }

  // 주간·월간: 기간 묶음(바뀌지 않으면 같은 것을 다시 쓴다 — 그림 캐시가 날짜 칸을 기억함)
  let periodCache = { key: '', P: null };
  function currentPeriod() {
    const mode = app.sel.mode;
    if (mode === 'day') return null;
    const opts = WC.period.options(sortedRecords(), mode);
    if (!opts.length) return null;
    if (!opts.some((o) => o.anchor === app.sel.anchors[mode])) app.sel.anchors[mode] = opts[0].anchor;
    const key = `${app.recordsVersion}|${mode}|${app.sel.anchors[mode]}`;
    if (periodCache.key !== key) periodCache = { key, P: WC.period.build(Array.from(app.records.values()), mode, app.sel.anchors[mode]) };
    return periodCache.P;
  }

  // 하루 모드: 고른 기록(sel.recordId)이 있는 날의 기록을 모두 묶는다(기록 하나면 그대로)
  let dayCache = { key: '', data: null, parts: [] };
  function currentDay() {
    const rec = currentRecord();
    if (!rec) return { data: null, parts: [] };
    const k = WC.period.dayKey(rec);
    const key = `${app.recordsVersion}|${k || rec.id}`;
    if (dayCache.key !== key) {
      const parts = k ? sortedRecords().filter((d) => WC.period.dayKey(d) === k).reverse() : [rec];
      dayCache = { key, data: WC.period.mergeDay(parts), parts };
    }
    return dayCache;
  }

  function current() {
    const P = currentPeriod();
    if (P) return { P, data: null, parts: P.slots.flatMap((s) => s.records) };
    const d = currentDay();
    return { P: null, data: d.data, parts: d.parts };
  }
  const hasArt = () => { const c = current(); return !!(c.P || c.data); };

  function selFor(design) {
    const s = app.sel;
    return { design: design || s.design, palette: s.palette, title: s.titles[s.mode], keys: s.keys, keysPeriod: s.keysPeriod, genre: s.genre };
  }
  app.buildDoc = (design) => { const c = current(); return WC.designs.buildDoc(selFor(design), c.data, c.P, c.parts); };

  app.envFor = (doc, data, P) => {
    const pal = WC.palettes.getPalette(doc, data || (P && P.slots.find((s) => s.records.length) || { records: [] }).records[0]);
    const scope = P ? `${P.kind}:${P.anchor}` : data ? data.id : 'none';
    return {
      data, period: P, records: app.records, doc, pal, bg: pal.bg[0], palKey: JSON.stringify(pal),
      dataVersion: `${app.recordsVersion}|${scope}`, fontVersion: app.fontVersion,
    };
  };

  // ---------------------------------------------------------------- 그리기
  let raf = 0;
  app.requestRender = () => {
    if (raf) return;
    raf = requestAnimationFrame(() => { raf = 0; renderNow(); });
  };

  const fontPending = new Set();
  function ensureFonts(doc, data, P) {
    if (!document.fonts || !document.fonts.load) return;
    const want = [[`500 20px ${WC.FONTS.sans}`, '0123456789월화수목금토일']];
    for (const L of doc.layers) {
      if (L.type === 'text') want.push([WC.fontCss(Object.assign({}, L, { size: 40 })), WC.format.fill(L.text, data, doc.meta)]);
      if (L.type === 'stats') {
        const items = P ? WC.format.periodItems(P, L.keys) : WC.format.statItems(data, doc.meta, L.keys);
        const s = items.flat().join('');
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
    const c = current();
    const empty = !app.records.size;
    $('canvasWrap').classList.toggle('is-empty', empty);
    $('canvasWrap').classList.toggle('no-art', !empty && !c.P && !c.data);
    if (!c.P && !c.data) return;
    const doc = WC.designs.buildDoc(selFor(), c.data, c.P, c.parts);
    ensureFonts(doc, c.data, c.P);
    app.renderer.prune(doc);
    app.renderer.composite(app.view, doc, app.envFor(doc, c.data, c.P));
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

  // ---------------------------------------------------------------- 기억해 두기
  let saveTimer = 0;
  function remember() {
    clearTimeout(saveTimer);
    saveTimer = setTimeout(() => { try { localStorage.setItem(SEL_KEY, JSON.stringify(app.sel)); } catch (e) { /* 저장 공간 없음 */ } }, 400);
  }
  let thumbTimer = 0;
  function changed(o) {
    o = o || {};
    app.requestRender();
    remember();
    if (o.thumbs) { clearTimeout(thumbTimer); thumbTimer = setTimeout(renderDesigns, o.now ? 0 : 250); }
  }

  // ---------------------------------------------------------------- 왼쪽: 걸음 기록 요약 + 그래프
  function tiles(list) {
    const grid = el('div', { class: 'tiles' });
    for (const [k, v, sub] of list) grid.append(el('div', { class: 'tile' }, [el('span', { class: 'k', text: k }), el('span', { class: 'v', text: v }), sub ? el('span', { class: 's', text: sub }) : null]));
    return grid;
  }

  function renderSummary() {
    const box = $('recordInfo');
    box.textContent = '';
    const F = WC.format;
    const { P, data } = current();
    if (P) {
      const T = P.totals;
      $('summaryTitle').textContent = P.kind === 'week' ? '한 주 기록' : '한 달 기록';
      box.append(el('div', { class: 'rec-label', text: P.kind === 'week' ? `${P.year}. ${P.rangeText}` : `${P.year}년 ${+P.anchor.slice(5)}월` }));
      box.append(tiles([
        ['걸은 날', `${T.walkedDays}일`, `${T.totalDays}일 중`],
        ['기록', `${T.records}개`],
        ['총 걸음', F.num(T.steps)],
        ['총 거리', F.distance(T.distance)],
        ['총 시간', F.longDuration(T.duration)],
        ['하루 평균', T.walkedDays ? `${F.num(T.avgSteps)}걸음` : '–', '걸은 날 기준'],
        ['가장 많이 걸은 날', T.best ? `${WC.period.md(T.best.key)} (${T.best.wd})` : '–', T.best ? `${F.num(T.best.stats.steps)}걸음` : null],
        ['분당 걸음', T.cadence ? F.num(T.cadence) : '–', '걸음 수로 가중 평균'],
      ]));
      $('chartTitle').textContent = '날마다 걸음 수';
      $('chartHint').textContent = '· 막대를 누르면 그날로';
      WC.chart.daysChart($('chartBox'), P, (slot) => {
        app.sel.mode = 'day';
        app.sel.recordId = slot.records[0].id;
        app.sel.titles.day = null;
        refreshAll();
        remember();
      });
      return;
    }
    $('summaryTitle').textContent = '하루 기록';
    $('chartTitle').textContent = '분당 걸음';
    $('chartHint').textContent = '· 회색 띠는 멈춘 때';
    if (!data) {
      box.append(el('p', { class: 'muted', text: app.records.size ? '고를 기록이 없습니다.' : '걸음 기록을 열면 여기에 기록 내용이 나옵니다.' }));
      $('chartBox').textContent = '';
      return;
    }
    const p = F.dateParts(data);
    const song = F.currentSong(data, { genre: app.sel.genre });
    const list = [
      ['날짜', p ? `${p.y}.${p.m}.${p.d} (${p.weekday.slice(0, 1)})` : '모름'],
      ['시작', p ? `${p.hh}:${p.mm}` : '모름'],
      ['걸은 시간', F.duration(data.duration)],
      ['거리', F.distance(data.stats.distance)],
      ['걸음', F.num(data.stats.steps), data.stats.pedometerSteps ? `폰 만보기 ${F.num(data.stats.pedometerSteps)}` : null],
      ['분당 걸음', F.num(data.stats.meanCadence), '중앙값'],
      ['구간', `${data.segments.length}개`, data.segmentSource === 'song' ? '곡과 같은 구간' : '자동으로 나눔'],
    ];
    if (song) list.push(['곡', `${song.key} · ${song.bpm} BPM`, song.genre]);
    if (data.merged) {
      list[1] = ['시작', p ? `${p.hh}:${p.mm}` : '모름', `기록 ${data.parts.length}개를 이어 붙임`];
      list[6] = ['기록', `${data.parts.length}개`, '그날 걸은 것 모두'];
    }
    box.append(el('div', { class: 'rec-label', text: data.merged ? `${p ? `${p.y}.${p.m}.${p.d}` : ''} 하루 · 기록 ${data.parts.length}개` : data.label }));
    box.append(tiles(list));
    if (data.path.source === 'gps+steps') box.append(el('p', { class: 'warn', text: `GPS가 기록의 ${Math.round(data.stats.gpsCoverage * 100)}%에만 있어서 나머지 길은 마지막 방향으로 이어 그렸습니다.` }));
    else if (data.path.source === 'steps') box.append(el('p', { class: 'warn', text: 'GPS가 없어서 걸음 빠르기 변화로 길 모양을 만들었습니다(실제 길과 다릅니다).' }));
    if (data.merged) box.append(el('p', { class: 'muted small', text: '그날 기록을 모두 이어 붙인 하루입니다. 곡 정보(조·BPM)는 기록이 하나뿐인 날에만 표지에 넣을 수 있습니다.' }));
    else if (!data.song && !data.example) box.append(el('p', { class: 'muted small', text: 'music/output/<기록>/summary.json 을 함께 넣으면 곡의 조·BPM과 곡 구간이 들어갑니다.' }));
    WC.chart.cadenceChart($('chartBox'), data);
  }

  // 불러온 기록 목록
  function renderList() {
    const box = $('recordList');
    box.textContent = '';
    const list = sortedRecords();
    $('listCount').textContent = list.length ? `${list.length}개` : '';
    $('btnClearExamples').hidden = !list.some((d) => d.example);
    $('btnClearAll').hidden = !list.length;
    if (!list.length) { box.append(el('li', { class: 'muted small', text: '아직 없습니다. 위쪽 버튼으로 기록을 여세요. 여러 개를 한 번에 골라도 됩니다.' })); return; }
    const inScope = new Set(current().parts.map((d) => d.id));
    for (const d of list) {
      const p = WC.format.dateParts(d);
      const when = p ? `${+p.m}.${+p.d} (${p.weekday.slice(0, 1)}) ${p.hh}:${p.mm}` : '날짜 모름';
      const del = el('button', { type: 'button', class: 'rm', title: '이 기록 지우기', 'aria-label': `${when} 기록 지우기`, text: '×' });
      del.addEventListener('click', async (e) => {
        e.stopPropagation();
        await removeRecords([d.id]);
        app.setStatus(`기록을 지웠습니다: ${d.label} (원래 파일은 그대로입니다)`);
      });
      const li = el('li', { class: 'rec' + (inScope.has(d.id) ? ' on' : ''), tabindex: 0, title: d.label }, [
        el('span', { class: 'when', text: when }),
        el('span', { class: 'what', text: `${WC.format.num(d.stats.steps)}걸음${d.example ? ' · 예시' : ''}${d.song ? ' · 곡' : ''}` }),
        del,
      ]);
      const pick = () => { app.sel.mode = 'day'; app.sel.recordId = d.id; app.sel.titles.day = null; refreshAll(); remember(); };
      li.addEventListener('click', pick);
      li.addEventListener('keydown', (e) => { if (e.key === 'Enter') pick(); });
      box.append(li);
    }
  }

  // ---------------------------------------------------------------- 오른쪽: ⓪ 기간
  function renderPick() {
    const seg = $('modeSeg');
    seg.textContent = '';
    for (const [m, label] of MODES) {
      const b = el('button', { type: 'button', class: m === app.sel.mode ? 'on' : '', 'aria-pressed': m === app.sel.mode, text: label });
      b.addEventListener('click', () => {
        if (app.sel.mode === m) return;
        app.sel.mode = m;
        refreshAll();
        remember();
      });
      seg.append(b);
    }
    const sel = $('pickSelect');
    sel.textContent = '';
    const list = sortedRecords();
    if (app.sel.mode === 'day') {
      // 하루 = 그날 기록을 모두 묶은 것. 고르면 그날 첫 기록을 가리킨다(sel.recordId).
      const cur = currentRecord();
      const curKey = cur ? WC.period.dayKey(cur) || `rec:${cur.id}` : null;
      for (const day of WC.period.days(list)) {
        const d = day.records[0], p = WC.format.dateParts(d);
        const when = p ? `${p.y}.${p.m}.${p.d} (${p.weekday.slice(0, 1)})` : `날짜 모름 (${d.label})`;
        const o = el('option', { value: d.id, text: `${when} · ${day.records.length > 1 ? `기록 ${day.records.length}개 · ` : ''}${WC.format.num(day.steps)}걸음` });
        if (day.key === curKey) o.selected = true;
        sel.append(o);
      }
    } else {
      currentPeriod();
      for (const o of WC.period.options(list, app.sel.mode)) {
        const opt = el('option', { value: o.anchor, text: o.label });
        if (o.anchor === app.sel.anchors[app.sel.mode]) opt.selected = true;
        sel.append(opt);
      }
    }
    sel.disabled = !sel.options.length;
    const undated = list.filter((d) => !WC.period.dayKey(d)).length;
    $('pickHint').textContent = app.sel.mode !== 'day' && undated ? `날짜를 알 수 없는 기록 ${undated}개는 주간·월간에서 빠집니다.` : '';
  }

  // ---------------------------------------------------------------- ① 디자인
  let thumbJob = 0;
  function renderDesigns() {
    const grid = $('designGrid');
    const job = ++thumbJob;
    if (!grid.children.length) {
      for (const d of WC.designs.DESIGNS) {
        const b = el('button', { type: 'button', class: 'design', 'data-id': d.id, 'aria-label': d.name }, [
          el('canvas', { width: 200, height: 200 }), el('span', { class: 'name', text: d.name }), el('span', { class: 'desc' }),
        ]);
        b.addEventListener('click', () => { app.sel.design = d.id; markSelected(); changed(); });
        grid.append(b);
      }
    }
    for (const b of grid.children) {
      const d = WC.designs.DESIGNS.find((x) => x.id === b.dataset.id);
      b.querySelector('.desc').textContent = app.sel.mode === 'day' ? d.desc : d.descDays;
      b.hidden = !WC.designs.available(d, app.sel.mode);   // 달력은 주간·월간에만
    }
    markSelected();
    let { P, data, parts } = current();
    if (!P && !data) { data = sampleData(); parts = [data]; }
    const r = new WC.Renderer();
    const btns = Array.from(grid.children).filter((b) => !b.hidden);
    let i = 0;
    const next = () => {
      if (job !== thumbJob || i >= btns.length) return;
      const b = btns[i++];
      const doc = WC.designs.buildDoc(selFor(b.dataset.id), data, P, parts);
      try { r.composite(b.querySelector('canvas'), doc, app.envFor(doc, data, P), { cache: false }); } catch (e) { console.warn(e); }
      setTimeout(next, 0);
    };
    setTimeout(next, 10);
  }
  function markSelected() {
    const avail = WC.designs.DESIGNS.filter((d) => WC.designs.available(d, app.sel.mode));
    const shown = avail.some((d) => d.id === app.sel.design) ? app.sel.design : avail[0].id;   // 하루에는 달력이 없어 포스터로
    for (const b of $('designGrid').children) {
      const on = b.dataset.id === shown;
      b.classList.toggle('on', on); b.setAttribute('aria-pressed', on);
    }
    for (const b of $('paletteList').children) {
      const on = b.dataset.id === (app.sel.palette || 'auto');
      b.classList.toggle('on', on); b.setAttribute('aria-pressed', on);
    }
  }

  // ---------------------------------------------------------------- ② 색
  function renderPalettes() {
    const list = $('paletteList');
    list.textContent = '';
    const c = current();
    const autoId = WC.palettes.autoPaletteId(c.data || sortedRecords()[0]);
    const autoPal = WC.palettes.PALETTES.find((p) => p.id === autoId);
    const entries = [['auto', `자동 · ${autoPal.name}`, autoPal]].concat(WC.palettes.PALETTES.map((p) => [p.id, p.name, p]));
    for (const [id, name, pal] of entries) {
      const sw = el('span', { class: 'sw' });
      for (const col of [pal.bg[0], pal.bg[1], ...pal.ink]) { const i = el('i'); i.style.background = col; sw.append(i); }
      const b = el('button', { type: 'button', class: 'pal', 'data-id': id, title: id === 'auto' ? '기록을 시작한 시각으로 고릅니다' : name }, [sw, el('span', { text: name })]);
      b.addEventListener('click', () => { app.sel.palette = id; markSelected(); changed({ thumbs: true, now: true }); });
      list.append(b);
    }
    markSelected();
  }

  // ---------------------------------------------------------------- ③ 제목, ④ 표지에 넣을 기록
  function defaultTitleNow() {
    const { P, data } = current();
    return P ? P.title : data ? WC.designs.defaultTitle(data) : '';
  }
  function renderTitle() {
    const t = app.sel.titles[app.sel.mode];
    $('titleInput').value = t == null ? defaultTitleNow() : t;
    $('titleInput').placeholder = '비우면 제목 없이';
  }

  function renderKeys() {
    const box = $('statKeys');
    box.textContent = '';
    const { P, data } = current();
    const period = app.sel.mode !== 'day';
    const table = period ? WC.format.PERIOD_STATS : WC.format.STATS;
    const keyName = period ? 'keysPeriod' : 'keys';
    for (const [k, [label, fn]] of Object.entries(table)) {
      const value = period ? (P ? fn(P) : '') : data ? fn(data, { genre: app.sel.genre }) : '';
      const cb = el('input', { type: 'checkbox', id: 'k-' + k });
      cb.checked = app.sel[keyName].includes(k);
      cb.disabled = !period && k === 'song' && !(data && data.song);
      cb.addEventListener('change', () => {
        app.sel[keyName] = Object.keys(table).filter((x) => $('k-' + x) && $('k-' + x).checked);
        changed({ thumbs: true });
      });
      box.append(el('label', { class: 'key' + (cb.disabled ? ' off' : ''), for: 'k-' + k }, [cb, el('span', { text: label }), el('span', { class: 'kv', text: value || (k === 'song' ? 'summary.json 필요' : '') })]));
    }
    const gbox = $('genreBox');
    gbox.textContent = '';
    const song = !period && data && data.song;
    if (song && Object.keys(song.genres).length > 1) {
      const sel = el('select', { 'aria-label': '곡 장르' });
      for (const g of Object.keys(song.genres)) {
        const s = song.genres[g];
        const o = el('option', { value: g, text: `${g} (${s.key}, ${s.bpm} BPM)` });
        if (g === (app.sel.genre || song.defaultGenre)) o.selected = true;
        sel.append(o);
      }
      sel.addEventListener('change', () => { app.sel.genre = sel.value; renderKeys(); renderSummary(); changed({ thumbs: true }); });
      gbox.append(el('label', { class: 'field' }, [el('span', { text: '어느 장르 곡의 정보를 넣을까요?' }), sel]));
    }
  }

  function refreshAll() {
    renderPick();
    renderSummary();
    renderList();
    renderPalettes();
    renderTitle();
    renderKeys();
    renderDesigns();
    app.requestRender();
  }

  // ---------------------------------------------------------------- 기록 넣고 빼기
  function sampleData() {
    if (!app._sample) app._sample = WC.analysis.analyze(WC.analysis.makeSynthetic());
    return app._sample;
  }

  async function addRecords(list) {
    for (const d of list) app.records.set(d.id, d);
    app.recordsVersion++;
    await WC.storage.putMany(list);
  }

  async function removeRecords(ids) {
    for (const id of ids) { app.records.delete(id); await WC.storage.remove(id); }
    app.recordsVersion++;
    if (!app.records.has(app.sel.recordId)) app.sel.recordId = null;
    refreshAll();
    remember();
  }

  // 새로 넣은 기록에 맞춰 보는 곳을 옮긴다
  function focusOn(added) {
    if (!added.length) return;
    const latest = added.slice().sort((a, b) => (b.startEpoch || 0) - (a.startEpoch || 0))[0];
    const key = WC.period.dayKey(latest);
    app.sel.recordId = latest.id;
    if (key) { app.sel.anchors.week = WC.period.anchorOf('week', key); app.sel.anchors.month = WC.period.anchorOf('month', key); }
    if (added.length > 1 && app.sel.mode === 'day') {
      const days = added.map((d) => d.startEpoch || 0);
      app.sel.mode = Math.max(...days) - Math.min(...days) > 7 * 86400 ? 'month' : 'week';
    }
    app.sel.titles = { day: null, week: null, month: null };
  }

  let pendingSummaries = [];
  function attachSummary(obj, name, batch) {
    const label = obj.label;
    let target = label ? Array.from(app.records.values()).find((d) => d.label === label) : null;
    let warn = '';
    if (!target && batch.length === 1) { target = batch[0]; warn = label ? ` 주의: 곡 정보(${label})와 기록(${target.label})의 이름이 다릅니다.` : ''; }
    if (!target && app.sel.mode === 'day' && currentRecord()) { target = currentRecord(); warn = ` 주의: 곡 정보(${label || name})와 같은 이름의 기록이 없어 지금 보는 기록(${target.label})에 붙였습니다.`; }
    if (!target) { pendingSummaries.push({ obj, name }); return `${name}: 맞는 기록이 없어 받아 두었습니다. 그 기록을 열면 붙입니다.`; }
    WC.analysis.attachSummary(target, obj);
    WC.storage.put(target);
    app.recordsVersion++;
    if (target.id === (currentRecord() || {}).id) {
      app.sel.genre = target.song.defaultGenre;
      if (!app.sel.keys.includes('song')) app.sel.keys = Object.keys(WC.format.STATS).filter((k) => k === 'song' || app.sel.keys.includes(k));
    }
    return `곡 정보를 붙였습니다: ${target.label} (${Object.keys(target.song.genres).join(', ')}).${warn}`;
  }

  async function loadFiles(files) {
    files = Array.from(files || []);
    if (!files.length) return;
    app.setStatus('읽는 중…');
    try {
      const col = await WC.walkdata.collect(files);
      const added = [], failed = [];
      for (let i = 0; i < col.groups.length; i++) {
        const g = col.groups[i];
        app.setStatus(`걸음 분석 중… ${i + 1}/${col.groups.length} ${g.label}`);
        await tick();
        try {
          const rec = await WC.walkdata.readRecording(g);
          if (rec) added.push(WC.analysis.analyze(rec));
        } catch (e) { failed.push(`${g.label}: ${e.message}`); }
      }
      if (added.length) {
        await addRecords(added);
        focusOn(added);
        // 받아 두었던 곡 정보 중 이번 기록에 맞는 것 붙이기
        const waiting = pendingSummaries; pendingSummaries = [];
        for (const s of waiting) attachSummary(s.obj, s.name, []);
      }
      const notes = [];
      if (added.length) notes.push(`기록 ${added.length}개를 넣었습니다(모두 ${app.records.size}개).`);
      for (const s of col.summaries) notes.push(attachSummary(s.obj, s.name, added));
      const skipped = col.skipped.concat(col.images.map((f) => f.name), col.projects.length ? ['프로젝트 파일'] : []);
      if (failed.length) notes.push(`분석 못 한 기록: ${failed.join(' / ')}`);
      if (skipped.length) notes.push(`건너뜀: ${skipped.join(', ')}`);
      if (!added.length && !col.summaries.length) notes.unshift('읽을 수 있는 걸음 기록이 없습니다. Sensor Logger zip, 기록 폴더, summary.json 을 넣어 주세요.');
      refreshAll();
      remember();
      app.setStatus(notes.join(' '));
    } catch (e) {
      console.error(e);
      app.setStatus('열기 실패: ' + e.message);
    }
  }
  app.loadFiles = loadFiles;

  async function addExampleMonth() {
    app.setStatus('예시 한 달 만드는 중…');
    await tick();
    const recs = WC.analysis.makeExampleMonth();
    const out = [];
    for (let i = 0; i < recs.length; i++) {
      if (i % 4 === 0) { app.setStatus(`예시 한 달 만드는 중… ${i + 1}/${recs.length}`); await tick(); }
      const d = WC.analysis.analyze(recs[i]);
      d.example = true;
      out.push(d);
    }
    await addRecords(out);
    focusOn(out);
    app.sel.mode = 'month';
    refreshAll();
    remember();
    app.setStatus(`예시 기록 ${out.length}개(2026년 10월, 가짜 데이터)를 넣었습니다. 왼쪽 '예시 기록 지우기'로 한 번에 뺄 수 있습니다.`);
  }

  // ---------------------------------------------------------------- 앨범표지 저장
  const safeName = (s) => String(s || 'cover').replace(/[\\/:*?"<>|\s,–]+/g, '_').replace(/_+/g, '_').slice(0, 60);
  async function exportImage(size, format) {
    const c = current();
    if (!c.P && !c.data) return;
    app.setStatus(`${size}×${size} 그리는 중…`);
    await tick();
    const cv = document.createElement('canvas');
    cv.width = size; cv.height = size;
    const doc = WC.designs.buildDoc(selFor(), c.data, c.P, c.parts);
    new WC.Renderer().composite(cv, doc, app.envFor(doc, c.data, c.P), { cache: false });
    const type = format === 'jpeg' ? 'image/jpeg' : 'image/png';
    const blob = await new Promise((res) => cv.toBlob(res, type, 0.95));
    if (!blob) { app.setStatus('저장 실패: 이미지가 너무 큽니다. 더 작은 크기로 해 보세요.'); return; }
    const a = document.createElement('a');
    a.href = URL.createObjectURL(blob);
    const design = WC.designs.DESIGNS.find((x) => x.id === app.sel.design).name;
    const scope = c.P ? (c.P.kind === 'week' ? `주간_${c.P.anchor}` : `월간_${c.P.anchor}`) : c.data.label;
    a.download = `${safeName(doc.meta.title || scope)}_${design}_${size}.${format === 'jpeg' ? 'jpg' : 'png'}`;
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
    $('btnSample').addEventListener('click', addExampleMonth);
    $('btnSample2').addEventListener('click', addExampleMonth);
    $('btnClearExamples').addEventListener('click', async () => {
      const ids = Array.from(app.records.values()).filter((d) => d.example).map((d) => d.id);
      await removeRecords(ids);
      app.setStatus(`예시 기록 ${ids.length}개를 지웠습니다.`);
    });
    $('btnClearAll').addEventListener('click', async () => {
      if (!window.confirm(`불러온 기록 ${app.records.size}개를 이 브라우저에서 모두 지울까요? 원래 파일(zip·폴더)은 그대로입니다.`)) return;
      await WC.storage.clear();
      app.records.clear();
      app.recordsVersion++;
      app.sel.recordId = null;
      refreshAll();
      remember();
      app.setStatus('불러온 기록을 모두 지웠습니다.');
    });
    $('pickSelect').addEventListener('change', (e) => {
      if (app.sel.mode === 'day') app.sel.recordId = e.target.value;
      else app.sel.anchors[app.sel.mode] = e.target.value;
      app.sel.titles[app.sel.mode] = null;
      app.sel.genre = null;
      refreshAll();
      remember();
    });
    const openExport = () => {
      if (!hasArt()) { app.setStatus('먼저 걸음 기록을 여세요.'); return; }
      $('exportDialog').returnValue = '';
      $('exportDialog').showModal();
    };
    $('btnExport').addEventListener('click', openExport);
    $('btnExport2').addEventListener('click', openExport);
    $('exportDialog').addEventListener('close', () => {
      if ($('exportDialog').returnValue === 'ok') exportImage(+$('exportSize').value, $('exportFormat').value);
    });
    $('titleInput').addEventListener('input', (e) => { app.sel.titles[app.sel.mode] = e.target.value; changed({ thumbs: true }); });
    $('titleReset').addEventListener('click', () => { app.sel.titles[app.sel.mode] = null; renderTitle(); changed({ thumbs: true }); });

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

  async function start() {
    bind();
    try {
      const saved = JSON.parse(localStorage.getItem(SEL_KEY) || 'null');
      if (saved) app.sel = Object.assign(app.sel, saved, { anchors: Object.assign(app.sel.anchors, saved.anchors || {}), titles: Object.assign(app.sel.titles, saved.titles || {}) });
    } catch (e) { console.warn('고른 것을 읽지 못했습니다', e); }
    for (const d of await WC.storage.all()) app.records.set(d.id, d);
    // 예전 판(기록 하나만 기억)에서 옮겨 오기
    try {
      const old = JSON.parse(localStorage.getItem(OLD_KEY) || 'null');
      if (old && old.data) {
        const d = old.data;
        d.id = d.id || `${d.label}@${d.startEpoch != null ? Math.round(d.startEpoch) : 'x'}`;
        if (!app.records.has(d.id)) { app.records.set(d.id, d); await WC.storage.put(d); }
        if (old.sel) Object.assign(app.sel, { design: old.sel.design, palette: old.sel.palette, keys: old.sel.keys || app.sel.keys, genre: old.sel.genre, recordId: d.id });
        localStorage.removeItem(OLD_KEY);
      }
    } catch (e) { console.warn('예전 저장을 옮기지 못했습니다', e); }
    app.recordsVersion++;
    app.setStatus(app.records.size ? `불러온 기록 ${app.records.size}개를 이어서 엽니다.` : '걸음 기록을 열거나 끌어다 놓으세요. 여러 날의 기록을 한 번에 넣어도 됩니다.');
    refreshAll();
    fitCanvas();
  }
  start();
})(window.WC = window.WC || {});
