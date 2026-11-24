/* 작업창: 만드는 중인 앨범(진행 막대) + 표지 편집(cover_studio를 화면 안에 품음).
 * 곡 만들기를 누르면 여기로 와서, 곡이 만들어지는 동안 표지를 고르고 '이 표지로 확정'을 누른다.
 */
(function (WA) {
  'use strict';
  const { $, el, state, api } = WA;
  const COVER_SEL_KEY = 'walkrawing-cover/sel/v2';

  // ---------------------------------------------------------------- 만드는 중인 앨범 목록
  WA.jobNodes = (onlyMaking) => {
    const list = state.albums.filter((a) => WA.isMaking(a) || (!onlyMaking && state.coverAlbum && a.id === state.coverAlbum.id));
    return list.map((a) => el('div', { class: 'job-card', onclick: () => WA.openAlbum(a.id) }, [
      el('div', { class: 'job-art' }, [WA.artNode(WA.albumArt(a))]),
      el('div', { class: 'job-main' }, [
        el('b', { text: a.title }),
        el('div', { class: 'hint', text: `${WA.SCOPES[a.scope] || ''} 앨범${state.coverAlbum && state.coverAlbum.id === a.id ? ' · 표지 고르는 중' : a.cover ? ' · 표지 확정됨' : ''}` }),
        WA.progressNode(a),
      ]),
    ]));
  };
  function renderWork() {
    const jobs = WA.jobNodes(false);
    $('workJobs').innerHTML = '';
    jobs.forEach((n) => $('workJobs').append(n));
    $('workCover').hidden = !state.coverAlbum;
    $('workEmpty').hidden = !!(jobs.length || state.coverAlbum);
    updateCoverProgress();
  }
  WA.views.work = { show: renderWork };
  WA.on('albums', () => { if (state.view === 'work') renderWork(); else updateCoverProgress(); });

  // ---------------------------------------------------------------- 표지 편집(cover_studio)
  function periodDates(a) {
    if (a.scope === 'day') return (d) => d === a.target;
    if (a.scope === 'month') return (d) => d.startsWith(a.target);
    const [y, w] = a.target.split('-W').map(Number);          // ISO 주의 월요일
    const jan4 = new Date(Date.UTC(y, 0, 4));
    const mon = new Date(jan4.getTime() - ((jan4.getUTCDay() + 6) % 7) * 864e5 + (w - 1) * 7 * 864e5);
    const keys = new Set(Array.from({ length: 7 }, (_, i) => new Date(mon.getTime() + i * 864e5).toISOString().slice(0, 10)));
    a.anchor = a.anchor || [...keys][0];
    return (d) => keys.has(d);
  }
  const waitFor = async (fn, ms = 20000) => {
    const t0 = Date.now();
    for (;;) {
      try { const v = fn(); if (v) return v; } catch (e) { /* 아직 로딩 중 */ }
      if (Date.now() - t0 > ms) throw new Error('표지 편집기가 열리지 않습니다');
      await new Promise((r) => setTimeout(r, 120));
    }
  };
  async function frameReady(frame) {
    return waitFor(() => {
      const w = frame.contentWindow;
      const st = w && w.document.getElementById('status');
      return w && w.walkCoverApp && st && st.textContent !== '준비' ? w : null;
    });
  }
  // 표지 편집기를 (다시) 읽고, 새 페이지가 다 뜬 뒤에 돌려준다.
  // load를 기다리지 않으면 이미 열려 있던 편집기(곧 사라질 옛 페이지)를 붙잡았다가, 다시 읽히는 도중의 빈 페이지를 건드린다.
  async function loadFrame(frame, go) {
    await new Promise((res) => { frame.addEventListener('load', res, { once: true }); go(); });
    return frameReady(frame);
  }
  WA.openCoverEditor = async (a) => {
    state.coverAlbum = a;
    WA.show('work');
    $('coverTitle').textContent = `앨범표지 · ${a.title || a.target}`;
    $('coverSub').textContent = '곡을 만드는 동안 디자인·색·제목·표지에 넣을 기록을 고르고 "이 표지로 확정"을 누르세요.';
    $('btnCoverOk').disabled = true;
    $('frameCover').hidden = false;
    $('frameCover').textContent = '표지 편집기를 여는 중…';
    WA.updateBadges();
    const frame = $('coverFrame');
    try {
      let w = await loadFrame(frame, () => { frame.src = `/cover_studio/index.html?t=${Date.now()}`; });
      // 이 앨범 기간의 기록을 표지 앱에 넣는다(이미 있으면 건너뜀)
      const src = await api(`/api/sources?demo=${a.demo ? 1 : 0}`);
      const inPeriod = periodDates(a);
      const recs = src.recordings.filter((r) => inPeriod(r.date) && r.file_url);
      const have = new Set(Array.from(w.walkCoverApp.records.values()).map((d) => d.label));
      const missing = recs.filter((r) => !have.has(r.label));
      if (missing.length) {
        $('frameCover').textContent = `걸음 기록 ${missing.length}개를 표지 편집기에 넣는 중…`;
        const files = await Promise.all(missing.map(async (r) => new File([await (await fetch(r.file_url)).blob()], r.file_url.split('/').pop(), { type: 'application/zip' })));
        await w.walkCoverApp.loadFiles(files);
      }
      // 이 기간인데 앨범 기록이 아닌 것(예: 진짜 기록 앨범인데 남아 있던 가짜 기록)은 표지 편집기에서 뺀다.
      // 표지 편집기는 그날 기록을 모두 묶어 그리므로, 빼지 않으면 곡에 없는 길이 표지에 섞인다. 원본 zip은 그대로다.
      const want = new Set(recs.map((r) => r.label));
      const extra = Array.from(w.walkCoverApp.records.values()).filter((d) => inPeriod(w.WC.period.dayKey(d)) && !want.has(d.label));
      for (const d of extra) { w.walkCoverApp.records.delete(d.id); await w.WC.storage.remove(d.id); }
      // 기간을 이 앨범에 맞춰 놓고 다시 연다
      const sel = JSON.parse(w.localStorage.getItem(COVER_SEL_KEY) || '{}');
      sel.mode = a.scope;
      sel.anchors = Object.assign({}, sel.anchors || {});
      sel.titles = Object.assign({}, sel.titles || {});
      sel.titles[a.scope] = null;
      if (a.scope === 'day') {
        const labels = new Set(recs.map((r) => r.label));
        const mine = Array.from(w.walkCoverApp.records.values()).filter((d) => labels.has(d.label));   // 그날 아무 기록이나 고르면 그날 전체가 묶인다
        mine.sort((x, y) => (y.stats.steps || 0) - (x.stats.steps || 0));
        if (mine[0]) sel.recordId = mine[0].id;
      } else sel.anchors[a.scope] = a.scope === 'week' ? a.anchor : a.target;
      w.localStorage.setItem(COVER_SEL_KEY, JSON.stringify(sel));
      w = await loadFrame(frame, () => w.location.reload());
      $('frameCover').hidden = true;
      $('btnCoverOk').disabled = false;
    } catch (e) {
      $('frameCover').textContent = '표지 편집기를 열지 못했습니다: ' + e.message;
    }
  };
  async function confirmCover() {
    const a = state.coverAlbum;
    const w = $('coverFrame').contentWindow;
    if (!a || !w || !w.walkCoverApp) return;
    const cw = w.walkCoverApp;
    const image = cw.view.toDataURL('image/jpeg', 0.92);
    const sel = cw.sel;
    const custom = sel.titles && sel.titles[sel.mode];
    $('btnCoverOk').disabled = true;
    try {
      const saved = await WA.post(`/api/albums/${a.id}/cover`, { image, title: custom || null, sel: { design: sel.design, palette: sel.palette } });
      WA.replaceAlbum(saved);
      state.coverAlbum = null;
      WA.updateBadges();
      if (window.WalkrawingAndroid) { window.WalkrawingAndroid.coverDone(saved.id); return; }   // 폰 앱이 띄운 표지 편집: 앱으로 돌아감
      if (!WA.isMaking(saved)) WA.toast('표지를 저장했습니다. 앨범이 완성됐습니다.');
      else WA.toast('표지를 저장했습니다. 곡이 다 만들어지면 알려 드릴게요.');
      WA.openAlbum(saved.id);
    } catch (e) { WA.toast('표지를 저장하지 못했습니다: ' + e.message); $('btnCoverOk').disabled = false; }
  }
  function updateCoverProgress() {
    const a = state.coverAlbum && state.albums.find((x) => x.id === state.coverAlbum.id);
    WA.setProgress($('coverProgress'), a);
  }
  WA.bindWork = () => { $('btnCoverOk').addEventListener('click', confirmCover); };
})(window.WA = window.WA || {});
