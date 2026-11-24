/* 홈: 한눈에 보기 — 곡 만들기·기록 올리기 바로 가기, 만드는 중, 최근 앨범, 나만의 보관함, 최근 걸음 기록. */
(function (WA) {
  'use strict';
  const { $, el, fmt, state } = WA;
  let recs = null;

  function greet() {
    const h = new Date().getHours();
    return h < 6 ? '늦은 밤이에요' : h < 12 ? '좋은 아침이에요' : h < 18 ? '오늘은 얼마나 걸었나요?' : '오늘 걸음으로 곡을 만들어 볼까요?';
  }
  function render() {
    $('homeHello').textContent = greet();
    const songs = state.albums.reduce((n, a) => n + (a.tracks || []).filter((t) => t.status === 'done').length, 0);
    const mineSongs = state.mine.reduce((n, c) => n + (c.songs || []).length, 0);
    $('homeStats').textContent = `앨범 ${state.albums.length}개 · 곡 ${songs}개 · 나만의 보관함 ${mineSongs}곡${recs ? ` · 걸음 기록 ${recs.length}개` : ''}`;
    const jobs = WA.jobNodes(false);
    $('homeWork').hidden = !jobs.length;
    $('homeJobs').innerHTML = '';
    jobs.forEach((n) => $('homeJobs').append(n));
    const ra = $('homeAlbums');
    ra.innerHTML = '';
    state.albums.slice(0, 8).forEach((a) => ra.append(WA.albumCard(a)));
    if (!state.albums.length) ra.append(el('div', { class: 'hint', text: '아직 만든 앨범이 없습니다. 위의 "곡 만들기"로 시작하세요.' }));
    const rm = $('homeMine');
    rm.innerHTML = '';
    state.mine.slice(0, 8).forEach((c) => rm.append(WA.mineCard(c)));
    const rr = $('homeRecs');
    rr.innerHTML = '';
    for (const r of (recs || []).slice(0, 4)) {
      rr.append(el('div', { class: 'rec' }, [el('div', { class: 'row' }, [
        el('span', { class: 'when', text: WA.recWhen(r) }),
        el('span', { class: 'meta', text: `${r.app} · 걸음 ${fmt.n(r.steps)} · ${r.minutes}분 · ${r.km}km` }),
        el('button', { class: 'primary', text: '이 날로 곡 만들기', onclick: () => WA.makeFromDate(r.date) }),
      ])]));
    }
    if (recs && !recs.length) rr.append(el('div', { class: 'hint', text: '아직 올린 걸음 기록이 없습니다.' }));
  }
  WA.views.home = {
    show() {
      render();
      WA.loadRecordings().then((list) => { recs = list; if (state.view === 'home') render(); });
    },
  };
  WA.on('albums', () => { if (state.view === 'home') render(); });
  WA.on('mine', () => { if (state.view === 'home') render(); });
})(window.WA = window.WA || {});
