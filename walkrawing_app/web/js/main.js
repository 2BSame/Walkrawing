/* 시작: 버튼 연결 · 처음 화면 · 진행 상황 확인(poll) · 배지 · 설치형 웹앱(서비스 워커) 등록. 다른 js보다 나중에 읽힌다. */
(function (WA) {
  'use strict';
  const { $, state, api } = WA;
  const TOP = ['home', 'make', 'library', 'work', 'settings'];

  // ---------------------------------------------------------------- 진행 상황 확인
  let pollTimer = 0;
  WA.poll = async () => {
    clearTimeout(pollTimer);
    try {
      const before = new Map(state.albums.map((a) => [a.id, a.status]));
      const list = await api('/api/albums');
      for (const a of list) {
        const was = before.get(a.id);
        WA.replaceAlbum(a);
        if (was && !['done', 'partial'].includes(was) && ['done', 'partial'].includes(a.status)) {
          WA.toast(`앨범이 완성됐습니다: ${a.title}`, { label: '들어보기', run: () => WA.openAlbum(a.id).then(() => $('btnPlayAll').click()) });
        }
      }
      state.albums = state.albums.filter((a) => list.some((x) => x.id === a.id));
      state.albums.sort((x, y) => (y.created || '').localeCompare(x.created || ''));
      WA.emit('albums');
      WA.updateBadges();
    } catch (e) { /* 서버가 잠깐 바쁨 */ }
    const busy = state.albums.some(WA.isMaking);
    pollTimer = setTimeout(WA.poll, busy ? 2000 : 10000);
  };
  WA.updateBadges = () => {
    const n = state.albums.filter(WA.isMaking).length + (state.coverAlbum && !WA.isMaking(state.coverAlbum) ? 1 : 0);
    $('workBadge').hidden = !n;
    $('workBadge').textContent = n;
  };

  // ---------------------------------------------------------------- 연결
  function bind() {
    document.querySelectorAll('.nav-btn').forEach((b) => b.addEventListener('click', () => WA.show(b.dataset.view)));
    // data-go="화면" data-tab="탭": 홈의 바로 가기 버튼 등
    document.addEventListener('click', (e) => {
      const b = e.target.closest('[data-go], [data-back]');
      if (b) WA.show(b.dataset.go || b.dataset.back, { tab: b.dataset.tab });
    });
    WA.bindPlayer();
    WA.bindMake();
    WA.bindWork();
    WA.bindLibrary();
    WA.bindMine();
    WA.bindSettings();
  }

  async function start() {
    bind();
    await WA.loadSettings();
    try { state.albums = await api('/api/albums'); } catch (e) { state.albums = []; }
    await WA.loadMine();
    WA.updateBadges();
    // 폰 앱이 표지 편집만 띄울 때: /?code=…&embed=1#cover/<앨범 id> (메뉴·플레이어를 숨긴다)
    if (new URLSearchParams(location.search).has('embed')) document.body.classList.add('embed');
    const fromHash = () => {
      const [view, tab] = (location.hash.slice(1) || 'home').split('/');
      if (view === 'cover' && tab) {
        const a = state.albums.find((x) => x.id === tab);
        if (a) { WA.openCoverEditor(a); return; }
      }
      WA.show(TOP.includes(view) ? view : 'home', { tab });
    };
    fromHash();
    window.addEventListener('hashchange', fromHash);   // 주소의 #화면(앱 바로 가기 메뉴 /#make 등)
    WA.poll();
    if ('serviceWorker' in navigator) navigator.serviceWorker.register('/sw.js').catch(() => {});
  }
  start();
  window.walkrawingApp = state;   // 콘솔에서 살펴보기용
})(window.WA = window.WA || {});
