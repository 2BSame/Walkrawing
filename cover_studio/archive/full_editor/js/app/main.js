/* 편집기 본체: 상태(문서·걸음 데이터·사진), 불러오기, 그리기 예약, 되돌리기, 자동 저장, 내보내기 */
(function (WC) {
  'use strict';
  const $ = (id) => document.getElementById(id);
  const AUTOSAVE_KEY = 'walkrawing-cover/autosave/v1';

  const app = {
    doc: WC.doc.newDoc(),
    data: null,
    images: new Map(),     // 사진 id → <img>
    imageSrc: new Map(),   // 사진 id → dataURL (프로젝트 저장용)
    history: new WC.doc.History(),
    renderer: new WC.Renderer(),
    selectedId: null,
    tool: 'move',
    brush: { size: 8, alpha: 1, color: 'p:ink0' },
    live: null,
    drag: null,
    dataVersion: 0,
    fontVersion: 0,
    view: $('view'),
    overlay: $('overlay'),
    _sample: null,
  };
  window.walkCoverApp = app; // 콘솔에서 살펴보기용

  // ---------------------------------------------------------------- 상태 도우미
  app.palette = () => WC.palettes.getPalette(app.doc, app.data);
  app.envFor = (doc, data) => {
    const pal = WC.palettes.getPalette(doc, data);
    return {
      data, doc, pal, images: app.images, bg: pal.bg[0],
      palKey: JSON.stringify(pal), dataVersion: data === app.data ? app.dataVersion : 'x' + (data ? data.label : ''),
      fontVersion: app.fontVersion,
    };
  };
  app.sampleData = () => {
    if (!app._sample) app._sample = WC.analysis.analyze(WC.analysis.makeSynthetic());
    return app._sample;
  };
  app.selectedLayer = () => app.doc.layers.find((l) => l.id === app.selectedId) || null;
  app.setStatus = (msg) => { $('status').textContent = msg; };

  app.selectLayer = (id) => {
    app.selectedId = id;
    WC.panels.renderLayers(app);
    WC.panels.renderProps(app);
    app.drawOverlay(null);
  };

  app.addLayer = (L, aboveSelected) => {
    const sel = app.selectedLayer();
    let idx = app.doc.layers.length;
    if (aboveSelected && sel) idx = app.doc.layers.indexOf(sel) + 1;
    app.doc.layers.splice(idx, 0, L);
    app.selectedId = L.id;
    app.commit();
    WC.panels.renderLayers(app);
    WC.panels.renderProps(app);
    return L;
  };

  app.setTool = (t) => {
    app.tool = t;
    document.querySelectorAll('#toolbar [data-tool]').forEach((b) => {
      b.classList.toggle('on', b.dataset.tool === t);
      b.setAttribute('aria-pressed', b.dataset.tool === t);
    });
    const wrap = $('canvasWrap');
    wrap.classList.toggle('tool-move', t === 'move');
    wrap.classList.toggle('tool-paint', t !== 'move');
    $('brushOpts').style.display = t === 'move' ? 'none' : '';
    $('hint').textContent = t === 'move'
      ? '끌기: 옮기기 · 휠: 크기 · Shift+휠: 회전 · 방향키: 1칸(Shift 10칸)'
      : '[ ]: 붓 크기 · 펜 태블릿은 누르는 힘으로 굵기가 바뀜';
    app.drawOverlay(null);
  };

  // ---------------------------------------------------------------- 그리기
  let raf = 0;
  app.requestRender = () => {
    if (raf) return;
    raf = requestAnimationFrame(() => { raf = 0; renderNow(); });
  };

  const fontPending = new Set();
  function ensureFonts() {
    if (!document.fonts || !document.fonts.load) return;
    for (const L of app.doc.layers) {
      if (L.type !== 'text' || !L.visible) continue;
      const css = WC.fontCss(Object.assign({}, L, { size: 40 }));
      const sample = WC.format.fill(L.text, app.data, app.doc.meta) || '가A';
      const key = css + '|' + sample;
      if (fontPending.has(key)) continue;
      let ok = true;
      try { ok = document.fonts.check(css, sample); } catch (e) { ok = true; }
      if (ok) continue;
      fontPending.add(key);
      document.fonts.load(css, sample).then(() => { app.fontVersion++; app.requestRender(); }).catch(() => {});
    }
  }

  function renderNow() {
    const empty = !app.data && app.doc.layers.length <= 1;
    $('canvasWrap').classList.toggle('is-empty', empty);
    if (empty) return;
    ensureFonts();
    app.renderer.prune(app.doc);
    app.renderer.composite(app.view, app.doc, app.envFor(app.doc, app.data), { live: app.live, drag: app.drag });
  }

  // 붓 크기 원, 이동 도구일 때 레이어 기준점
  app.drawOverlay = (hover) => {
    const o = app.overlay, ctx = o.getContext('2d');
    ctx.setTransform(1, 0, 0, 1, 0, 0);
    ctx.clearRect(0, 0, o.width, o.height);
    const k = o.width / 1000;
    if (app.tool !== 'move' && hover) {
      ctx.strokeStyle = 'rgba(255,255,255,0.9)';
      ctx.lineWidth = 1.5;
      ctx.beginPath(); ctx.arc(hover[0] * k, hover[1] * k, Math.max(2, app.brush.size * k / 2), 0, Math.PI * 2); ctx.stroke();
      ctx.strokeStyle = 'rgba(0,0,0,0.6)';
      ctx.lineWidth = 1;
      ctx.beginPath(); ctx.arc(hover[0] * k, hover[1] * k, Math.max(2, app.brush.size * k / 2) + 1.5, 0, Math.PI * 2); ctx.stroke();
    }
    const L = app.selectedLayer();
    if (app.tool === 'move' && L && L.transform) {
      const x = (500 + L.transform.x) * k, y = (500 + L.transform.y) * k;
      ctx.strokeStyle = 'rgba(255,138,76,0.95)';
      ctx.lineWidth = 2;
      ctx.beginPath(); ctx.moveTo(x - 9, y); ctx.lineTo(x + 9, y); ctx.moveTo(x, y - 9); ctx.lineTo(x, y + 9); ctx.stroke();
    }
  };

  // 캔버스 크기: 화면에 맞는 정사각형, 픽셀은 화면 배율만큼(최대 1600)
  function fitCanvas() {
    const wrap = $('canvasWrap');
    const pad = window.innerWidth <= 1080 ? 24 : 40;
    const side = Math.max(120, Math.floor(Math.min(wrap.clientWidth, wrap.clientHeight) - pad));
    const px = Math.min(1600, Math.round(side * (window.devicePixelRatio || 1)));
    for (const c of [app.view, app.overlay]) {
      c.style.width = side + 'px';
      c.style.height = side + 'px';
      if (c.width !== px) { c.width = px; c.height = px; }
    }
    app.requestRender();
    app.drawOverlay(null);
  }

  // ---------------------------------------------------------------- 되돌리기·자동 저장
  let saveTimer = 0;
  app.commit = () => {
    const changed = app.history.push(JSON.stringify(app.doc));
    updateUndo();
    app.requestRender();
    if (changed) { clearTimeout(saveTimer); saveTimer = setTimeout(autosave, 800); }
  };
  function updateUndo() {
    $('btnUndo').disabled = !app.history.canUndo;
    $('btnRedo').disabled = !app.history.canRedo;
  }
  function restore(state) {
    if (!state) return;
    app.doc = JSON.parse(state);
    if (!app.selectedLayer()) app.selectedId = (app.doc.layers[app.doc.layers.length - 1] || {}).id;
    updateUndo();
    app.refreshPanels({ presets: true });
    app.requestRender();
    clearTimeout(saveTimer); saveTimer = setTimeout(autosave, 800);
  }
  app.undo = () => { const s = app.history.undo(); if (s) { restore(s); app.setStatus('되돌렸습니다.'); } };
  app.redo = () => { const s = app.history.redo(); if (s) { restore(s); app.setStatus('다시 했습니다.'); } };

  function projectObject(withImages) {
    const images = {};
    if (withImages) {
      for (const L of app.doc.layers) if (L.type === 'image' && app.imageSrc.has(L.imageId)) images[L.imageId] = app.imageSrc.get(L.imageId);
    }
    return { format: 'walkrawing-cover', version: 1, savedAt: new Date().toISOString(), doc: app.doc, data: app.data, images };
  }
  function autosave() {
    try {
      localStorage.setItem(AUTOSAVE_KEY, JSON.stringify(projectObject(true)));
    } catch (e) {
      try { localStorage.setItem(AUTOSAVE_KEY, JSON.stringify(projectObject(false))); } catch (e2) { /* 저장 공간 없음: 무시 */ }
    }
  }

  // ---------------------------------------------------------------- 패널 새로 그리기
  app.refreshPanels = (o) => {
    o = o || {};
    WC.panels.renderRecordInfo(app);
    WC.panels.renderPalettes(app);
    WC.panels.renderLayers(app);
    WC.panels.renderProps(app);
    WC.panels.renderAlbum(app);
    WC.panels.renderEffects(app);
    if (o.presets) WC.panels.renderPresets(app);
  };

  // ---------------------------------------------------------------- 템플릿
  app.applyPreset = (id) => {
    const had = app.doc.layers.length > 1;
    app.doc = WC.presets.buildDoc(id, app.doc, app.data);
    if (!app.doc.meta.title && app.data) app.doc.meta.title = WC.doc.defaultTitle(app.data);
    const viz = app.doc.layers.find((l) => l.type === 'viz');
    app.selectedId = (viz || app.doc.layers[0]).id;
    app.commit();
    app.refreshPanels();
    const p = WC.presets.PRESETS.find((x) => x.id === id);
    app.setStatus(`'${p.name}' 템플릿으로 바꿨습니다.` + (had ? ' 이전 그림은 되돌리기(Ctrl+Z)로 돌아갈 수 있습니다.' : ''));
  };

  // ---------------------------------------------------------------- 불러오기
  let pendingSummary = null;

  function setData(data, sourceNote) {
    // 제목을 손대지 않았으면(이전 기록의 기본 제목 그대로면) 새 기록의 기본 제목으로
    const oldDefault = app.data ? WC.doc.defaultTitle(app.data) : null;
    if (app.doc.meta.title === oldDefault) app.doc.meta.title = '';
    if (app.data !== data && app.data && app.data.song) app.doc.meta.genre = null;
    app.data = data;
    app.dataVersion++;
    if (pendingSummary) { const s = pendingSummary; pendingSummary = null; attachSummary(s.obj, s.name); }
    if (!app.doc.meta.title) app.doc.meta.title = WC.doc.defaultTitle(data);
    if (app.doc.layers.length <= 1) {
      app.applyPreset(data.stats.gpsCoverage >= 0.5 ? 'route' : 'record');
    } else {
      app.commit();
      app.refreshPanels();
    }
    WC.panels.renderPresets(app);
    app.setStatus(`${data.label}: ${WC.format.num(data.stats.steps)}걸음, ${WC.format.distance(data.stats.distance)}${sourceNote ? ' · ' + sourceNote : ''}`);
  }

  function attachSummary(obj, name) {
    if (!app.data) { pendingSummary = { obj, name }; app.setStatus(`${name}: 곡 정보를 받아 두었습니다. 걸음 기록을 열면 붙입니다.`); return; }
    WC.analysis.attachSummary(app.data, obj);
    app.dataVersion++;
    app.doc.meta.genre = app.data.song.defaultGenre;
    const same = !obj.label || obj.label === app.data.label;
    app.commit();
    app.refreshPanels({ presets: true });
    app.setStatus(same
      ? `곡 정보를 붙였습니다: ${Object.keys(app.data.song.genres).join(', ')}. 구간 색이 곡의 구간을 따릅니다.`
      : `주의: 곡 정보(${obj.label})와 걸음 기록(${app.data.label})의 이름이 다릅니다. 다른 기록의 곡일 수 있습니다.`);
  }

  async function loadImageFile(file) {
    const url = await new Promise((res, rej) => {
      const fr = new FileReader();
      fr.onload = () => res(fr.result);
      fr.onerror = () => rej(fr.error);
      fr.readAsDataURL(file);
    });
    const img = new Image();
    img.src = url;
    await img.decode();
    const id = WC.doc.newId();
    app.images.set(id, img);
    app.imageSrc.set(id, url);
    return id;
  }

  app.replaceImage = async (L, file) => {
    try {
      L.imageId = await loadImageFile(file);
      app.commit();
      app.setStatus(`사진을 바꿨습니다: ${file.name}`);
    } catch (e) { app.setStatus(`사진을 열 수 없습니다: ${e.message}`); }
  };

  async function loadProject(obj) {
    if (!obj || obj.format !== 'walkrawing-cover' || !obj.doc) throw new Error('Walkrawing 커버 프로젝트 파일이 아닙니다.');
    app.images.clear(); app.imageSrc.clear();
    for (const [id, url] of Object.entries(obj.images || {})) {
      const img = new Image();
      img.src = url;
      try { await img.decode(); app.images.set(id, img); app.imageSrc.set(id, url); } catch (e) { /* 깨진 사진은 건너뜀 */ }
    }
    app.doc = obj.doc;
    app.data = obj.data || null;
    app.dataVersion++;
    app.selectedId = (app.doc.layers.find((l) => l.type === 'viz') || app.doc.layers[0]).id;
    app.history.reset(JSON.stringify(app.doc));
    updateUndo();
    app.refreshPanels({ presets: true });
    app.requestRender();
  }

  async function loadFiles(files) {
    files = Array.from(files || []);
    if (!files.length) return;
    app.setStatus('읽는 중…');
    try {
      const col = await WC.walkdata.collect(files);
      if (col.projects.length) {
        await loadProject(col.projects[0]);
        app.setStatus('프로젝트를 열었습니다.');
        return;
      }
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
      for (const f of col.images) {
        const id = await loadImageFile(f);
        const bgIdx = 1;
        const L = WC.doc.make.image(id, { name: f.name.replace(/\.[^.]+$/, '') });
        app.doc.layers.splice(bgIdx, 0, L);
        app.selectedId = L.id;
        app.commit();
        app.refreshPanels();
        app.setStatus(`사진 레이어를 배경 바로 위에 넣었습니다: ${f.name}`);
      }
      if (!col.csv.size && !col.summaries.length && !col.images.length) {
        app.setStatus('읽을 수 있는 파일이 없습니다. Sensor Logger zip, CSV, summary.json, 사진을 넣어 주세요.' + (col.skipped.length ? ` (건너뜀: ${col.skipped.join(', ')})` : ''));
      } else if (col.skipped.length) {
        app.setStatus($('status').textContent + ` (읽지 못한 파일: ${col.skipped.join(', ')})`);
      }
    } catch (e) {
      console.error(e);
      app.setStatus('열기 실패: ' + e.message);
    }
  }
  app.loadFiles = loadFiles;

  // ---------------------------------------------------------------- 저장
  function download(blob, name) {
    const a = document.createElement('a');
    a.href = URL.createObjectURL(blob);
    a.download = name;
    document.body.append(a);
    a.click();
    a.remove();
    setTimeout(() => URL.revokeObjectURL(a.href), 4000);
  }
  const safeName = (s) => String(s || 'walk').replace(/[\\/:*?"<>|\s]+/g, '_').slice(0, 60);

  app.saveProject = () => {
    const blob = new Blob([JSON.stringify(projectObject(true))], { type: 'application/json' });
    download(blob, `cover_${safeName(app.data ? app.data.label : 'project')}.json`);
    app.setStatus('프로젝트 파일을 저장했습니다. 다시 열면 레이어·획·분석 결과가 그대로 돌아옵니다.');
  };

  async function exportImage(size, format) {
    app.setStatus(`${size}×${size} 그리는 중…`);
    await new Promise((r) => setTimeout(r, 30));
    const cv = document.createElement('canvas');
    cv.width = size; cv.height = size;
    const t0 = performance.now();
    new WC.Renderer().composite(cv, app.doc, app.envFor(app.doc, app.data), { cache: false });
    const type = format === 'jpeg' ? 'image/jpeg' : 'image/png';
    const blob = await new Promise((res) => cv.toBlob(res, type, 0.95));
    if (!blob) { app.setStatus('저장 실패: 이미지가 너무 큽니다. 더 작은 크기로 해 보세요.'); return; }
    const title = app.doc.meta.title || (app.data && app.data.label) || 'cover';
    download(blob, `${safeName(title)}_${size}.${format === 'jpeg' ? 'jpg' : 'png'}`);
    app.setStatus(`앨범표지를 저장했습니다: ${size}×${size} ${format.toUpperCase()}, ${(blob.size / 1048576).toFixed(1)}MB (${Math.round(performance.now() - t0)}ms)`);
  }
  app.exportImage = exportImage;

  // ---------------------------------------------------------------- 버튼 연결
  function bind() {
    const pick = (id) => $(id).addEventListener('change', (e) => { loadFiles(e.target.files); e.target.value = ''; });
    ['fileWalk', 'fileWalk2', 'fileDir', 'fileProject'].forEach(pick);
    const sample = () => {
      setData(WC.analysis.analyze(WC.analysis.makeSynthetic()), '예시 데이터(가짜 5분 30초 걷기·달리기)');
    };
    $('btnSample').addEventListener('click', sample);
    $('btnSample2').addEventListener('click', sample);
    $('btnUndo').addEventListener('click', app.undo);
    $('btnRedo').addEventListener('click', app.redo);
    $('btnSaveProject').addEventListener('click', app.saveProject);
    $('btnExport').addEventListener('click', () => {
      if (!app.data && app.doc.layers.length <= 1) { app.setStatus('먼저 걸음 기록을 열어 그림을 만드세요.'); return; }
      $('exportDialog').returnValue = '';
      $('exportDialog').showModal();
    });
    $('exportDialog').addEventListener('close', () => {
      if ($('exportDialog').returnValue === 'ok') exportImage(+$('exportSize').value, $('exportFormat').value);
    });

    $('addViz').addEventListener('click', () => {
      app.addLayer(WC.doc.make.viz(app.data && app.data.stats.gpsCoverage >= 0.5 ? 'route' : 'radial'), true);
      app.setStatus('시각화 레이어를 넣었습니다. 오른쪽에서 스타일을 고르세요.');
    });
    $('addPaint').addEventListener('click', () => { app.addLayer(WC.doc.make.paint(), true); app.setTool('pen'); });
    $('addText').addEventListener('click', () => {
      app.addLayer(WC.doc.make.text('{title}', { size: 56 }), true);
      app.setTool('move');
    });
    $('fileImage').addEventListener('change', async (e) => {
      const f = e.target.files[0];
      e.target.value = '';
      if (!f) return;
      try {
        const id = await loadImageFile(f);
        app.addLayer(WC.doc.make.image(id, { name: f.name.replace(/\.[^.]+$/, '') }), true);
      } catch (err) { app.setStatus('사진을 열 수 없습니다: ' + err.message); }
    });

    const move = (dir) => {
      const L = app.selectedLayer();
      if (!L || L.type === 'background') return;
      const i = app.doc.layers.indexOf(L), j = i + dir;
      if (j < 1 || j >= app.doc.layers.length) return;
      app.doc.layers.splice(i, 1);
      app.doc.layers.splice(j, 0, L);
      app.commit();
      WC.panels.renderLayers(app);
    };
    $('layerUp').addEventListener('click', () => move(1));
    $('layerDown').addEventListener('click', () => move(-1));
    $('layerDup').addEventListener('click', () => {
      const L = app.selectedLayer();
      if (!L || L.type === 'background') return;
      const c = JSON.parse(JSON.stringify(L));
      c.id = WC.doc.newId();
      c.name = L.name + ' 복사';
      app.addLayer(c, true);
    });
    $('layerDel').addEventListener('click', () => {
      const L = app.selectedLayer();
      if (!L || L.type === 'background') return;
      const i = app.doc.layers.indexOf(L);
      app.doc.layers.splice(i, 1);
      app.selectedId = (app.doc.layers[Math.min(i, app.doc.layers.length - 1)] || {}).id;
      app.commit();
      WC.panels.renderLayers(app);
      WC.panels.renderProps(app);
      app.setStatus(`'${L.name}' 레이어를 지웠습니다. 되돌리기(Ctrl+Z)로 살릴 수 있습니다.`);
    });

    // 붓 색: 팔레트 자리 + 직접 고르기
    const renderBrushColor = () => {
      const box = $('brushColor');
      box.textContent = '';
      box.append(WC.controls.colorPicker(app.brush.color, app.palette(), (v) => { app.brush.color = v; }, () => {}));
    };
    app.renderBrushColor = renderBrushColor;

    // 끌어다 놓기
    const wrap = $('canvasWrap');
    let depth = 0;
    window.addEventListener('dragenter', (e) => { e.preventDefault(); depth++; wrap.classList.add('dragging'); });
    window.addEventListener('dragleave', () => { depth = Math.max(0, depth - 1); if (!depth) wrap.classList.remove('dragging'); });
    window.addEventListener('dragover', (e) => e.preventDefault());
    window.addEventListener('drop', async (e) => {
      e.preventDefault();
      depth = 0;
      wrap.classList.remove('dragging');
      const files = await WC.walkdata.filesFromDataTransfer(e.dataTransfer);
      loadFiles(files);
    });

    new ResizeObserver(fitCanvas).observe(wrap);
    window.addEventListener('resize', fitCanvas);
  }

  // 팔레트가 바뀌면 붓 색 칸도 새로
  const origRefresh = app.refreshPanels;
  app.refreshPanels = (o) => { origRefresh(o); if (app.renderBrushColor) app.renderBrushColor(); };

  // ---------------------------------------------------------------- 시작
  async function start() {
    bind();
    WC.tools.init(app);
    app.setTool('move');
    let restored = false;
    try {
      const saved = localStorage.getItem(AUTOSAVE_KEY);
      if (saved) {
        await loadProject(JSON.parse(saved));
        restored = !!app.data;
        if (restored) app.setStatus(`지난 작업을 이어서 엽니다: ${app.data.label}`);
      }
    } catch (e) { console.warn('자동 저장 불러오기 실패', e); }
    if (!restored) {
      app.doc = WC.doc.newDoc();
      app.selectedId = app.doc.layers[0].id;
      app.history.reset(JSON.stringify(app.doc));
      updateUndo();
      app.refreshPanels({ presets: true });
      app.setStatus('걸음 기록을 열거나 끌어다 놓으세요.');
    }
    fitCanvas();
  }
  start();
})(window.WC = window.WC || {});
