/* 폰 안에서 표지 편집기(cover_studio)를 이 앨범 기간에 맞추는 스크립트(PC 서버의 work.js 와 같은 순서).
 * CoverActivity 가 페이지가 뜰 때마다 __CFG__ 를 채워 실행한다. 처음엔 기록을 넣고 기간을 맞춘 뒤 다시 읽고, 다시 읽힌 뒤에는 확정 준비만 한다. */
(async function (cfg) {
  const COVER_SEL_KEY = 'walkrawing-cover/sel/v2';
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  const waitFor = async (fn, ms) => {
    const t0 = Date.now();
    for (;;) {
      try { const v = fn(); if (v) return v; } catch (e) { /* 아직 로딩 중 */ }
      if (Date.now() - t0 > (ms || 30000)) throw new Error('표지 편집기가 열리지 않습니다');
      await sleep(120);
    }
  };
  try {
    await waitFor(() => window.walkCoverApp && document.getElementById('status') && document.getElementById('status').textContent !== '준비');
    const app = window.walkCoverApp, WC = window.WC;
    const dates = new Set(cfg.dates);
    const inPeriod = (d) => dates.has(d);
    if (sessionStorage.getItem('wl_ready') !== cfg.id) {
      const have = new Set(Array.from(app.records.values()).map((d) => d.label));
      const missing = cfg.recs.filter((r) => !have.has(r.session));
      const files = [];
      for (const r of missing) {
        const blob = await (await fetch('/rec/' + encodeURIComponent(r.session) + '.zip')).blob();
        files.push(new File([blob], r.session + '.zip', { type: 'application/zip' }));
      }
      if (files.length) await app.loadFiles(files);
      const want = new Set(cfg.recs.map((r) => r.session));
      const extra = Array.from(app.records.values()).filter((d) => inPeriod(WC.period.dayKey(d)) && !want.has(d.label));
      for (const d of extra) { app.records.delete(d.id); await WC.storage.remove(d.id); }
      const sel = JSON.parse(localStorage.getItem(COVER_SEL_KEY) || '{}');
      sel.mode = cfg.scope;
      sel.anchors = Object.assign({}, sel.anchors || {});
      sel.titles = Object.assign({}, sel.titles || {});
      sel.titles[cfg.scope] = null;
      if (cfg.scope === 'day') {
        const mine = Array.from(app.records.values()).filter((d) => want.has(d.label));
        mine.sort((x, y) => (y.stats.steps || 0) - (x.stats.steps || 0));
        if (mine[0]) sel.recordId = mine[0].id;
      } else sel.anchors[cfg.scope] = cfg.anchor;
      localStorage.setItem(COVER_SEL_KEY, JSON.stringify(sel));
      sessionStorage.setItem('wl_ready', cfg.id);
      location.reload();
      return;
    }
    window.__wlConfirm = () => {
      const cw = window.walkCoverApp, sel = cw.sel;
      const custom = sel.titles && sel.titles[sel.mode];
      WalkrawingAndroid.saveCover(cfg.id, cw.view.toDataURL('image/jpeg', 0.92), custom || '');
    };
    WalkrawingAndroid.coverReady();
  } catch (e) { WalkrawingAndroid.coverFailed(String(e && e.message || e)); }
})(__CFG__);
