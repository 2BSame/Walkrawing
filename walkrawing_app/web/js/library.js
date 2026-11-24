/* 보관함 > 앨범: 앨범 목록 · 앨범 화면(곡 목록) · 곡 삭제 · 앨범 삭제 · 곡을 나만의 보관함으로(mine.js).
 * 곡을 만드는 중인 앨범은 곡·앨범을 지울 수 없다(서버가 막는다: make_album.py가 album.json을 다시 쓰기 때문).
 */
(function (WA) {
  'use strict';
  const { $, el, fmt, state, api } = WA;

  WA.replaceAlbum = (a) => {
    const i = state.albums.findIndex((x) => x.id === a.id);
    if (i >= 0) state.albums[i] = Object.assign(state.albums[i], a); else state.albums.unshift(a);
    if (state.album && state.album.id === a.id) state.album = state.albums.find((x) => x.id === a.id);
  };
  const albumMeta = (a) => `${WA.albumKind(a)}${a.tracks && a.tracks.length ? ` · ${a.tracks.length}곡` : ''}`;

  // ---------------------------------------------------------------- 앨범 카드(보관함·홈에서 같이 씀)
  WA.albumCard = (a) => {
    const making = WA.isMaking(a);
    const more = el('button', { class: 'more', title: '더 보기', text: '⋯', onclick: (e) => { e.stopPropagation(); albumMenu(e.currentTarget, a); } });
    return el('div', { class: 'album-card', onclick: () => WA.openAlbum(a.id) }, [
      el('div', { class: 'art' }, [WA.artNode(WA.albumArt(a)),
        making ? el('div', { class: 'making', text: a.total ? `곡 만드는 중 ${a.done}/${a.total}` : '준비 중…' }) : null,
        a.status === 'failed' ? el('div', { class: 'making', text: '만들지 못함' }) : null]),
      el('div', { class: 'name-row' }, [el('div', { class: 'name', text: a.title }), more]),
      el('div', { class: 'meta', text: albumMeta(a) }),
    ]);
  };
  function albumMenu(anchor, a) {
    const done = (a.tracks || []).filter((t) => t.status === 'done');
    WA.menu(anchor, [
      { label: '▶ 전체 재생', disabled: !done.length, run: () => WA.play(done.map((t) => WA.songOfTrack(a, t)), 0) },
      { label: '앨범 열기', run: () => WA.openAlbum(a.id) },
      { label: '앨범 삭제', danger: true, disabled: WA.isMaking(a), run: () => deleteAlbum(a) },
    ]);
  }
  function renderGrid() {
    const g = $('albumGrid');
    g.innerHTML = '';
    $('libEmpty').hidden = state.albums.length > 0;
    for (const a of state.albums) g.append(WA.albumCard(a));
  }

  // ---------------------------------------------------------------- 앨범 화면
  WA.openAlbum = async (id) => {
    let a = state.albums.find((x) => x.id === id);
    try { a = await api(`/api/albums/${id}`); WA.replaceAlbum(a); a = state.albums.find((x) => x.id === id); } catch (e) { /* 목록 값으로 */ }
    if (!a) { WA.toast('앨범이 없습니다.'); WA.show('library'); return; }
    state.album = a;
    WA.show('album');
  };
  function renderAlbum() {
    const a = state.album;
    if (!a) return;
    $('albumFlip').classList.remove('flipped');
    $('albumCover').innerHTML = '';
    $('albumCover').append(WA.artNode(WA.albumArt(a)));
    const done = (a.tracks || []).filter((t) => t.status === 'done');
    WA.renderDetail($('albumDetail'), { title: a.title, kind: WA.albumKind(a), scope: a.scope, detail: a.detail, coverUrl: WA.albumArt(a).url },
      done[0] ? WA.songOfTrack(a, done[0]) : null);
    $('albumKind').textContent = WA.albumKind(a);
    $('albumTitle').textContent = a.title;
    const secs = (a.tracks || []).reduce((s, t) => s + (t.seconds || 0), 0);
    const d = a.detail || {};
    $('albumSub').textContent = `${(a.tracks || []).length}곡 · ${fmt.t(secs)} · 걸음 ${fmt.n(d.steps)} · 만든 날 ${a.created || ''}`;
    WA.setProgress($('albumProgress'), WA.isMaking(a) || a.status === 'failed' ? a : null);
    $('btnPlayAll').disabled = !done.length;
    $('btnDelete').disabled = WA.isMaking(a);
    $('btnDelete').title = WA.isMaking(a) ? '곡을 다 만든 뒤에 지울 수 있습니다' : '';
    const ol = $('trackList');
    ol.innerHTML = '';
    if (!(a.tracks || []).length && !WA.isMaking(a)) ol.append(el('li', { class: 'wait' }, [el('span'), el('div', { class: 'ts', text: '곡이 없습니다(모두 지웠거나 옮겼습니다).' })]));
    (a.tracks || []).forEach((t, n) => {
      const ok = t.status === 'done';
      const song = ok ? WA.songOfTrack(a, t) : null;
      const playing = song && WA.isPlaying(song.key);
      ol.append(el('li', { class: (ok ? '' : 'wait') + (playing ? ' on' : ''), onclick: () => ok && WA.play(done.map((x) => WA.songOfTrack(a, x)), done.indexOf(t)) }, [
        el('span', { class: 'no', text: playing ? '♪' : String(n + 1) }),
        el('div', {}, [el('div', { class: 'tt', text: t.title }), el('div', { class: 'ts', text: ok ? WA.songLine(t) : t.status === 'failed' ? `만들지 못함: ${t.error || ''}` : `${t.genre ? `${WA.gname(t.genre)} · ` : ''}만드는 중…` })]),
        el('span', { class: 'ts what', text: t.what || '' }),
        el('span', { class: 'tm', text: ok ? fmt.t(t.seconds) : '' }),
        el('button', { class: 'more', title: '더 보기', text: '⋯', onclick: (e) => { e.stopPropagation(); trackMenu(e.currentTarget, a, t); } }),
      ]));
    });
  }
  function trackMenu(anchor, a, t) {
    const ok = t.status === 'done';
    WA.menu(anchor, [
      { label: '▶ 재생', disabled: !ok, run: () => WA.play([WA.songOfTrack(a, t)], 0) },
      { label: '나만의 보관함으로…', disabled: !ok, run: () => WA.toMine(a, t) },
      { label: '곡 삭제', danger: true, disabled: WA.isMaking(a), run: () => deleteTrack(a, t) },
    ]);
  }

  // ---------------------------------------------------------------- 지우기
  async function deleteTrack(a, t) {
    if (!await WA.confirm('곡을 지울까요?', `'${t.title}' 곡 파일을 지웁니다. 되돌릴 수 없습니다. 나만의 보관함에 담아 둔 같은 곡은 남습니다.`, '곡 삭제', true)) return;
    try {
      const saved = await WA.del(`/api/albums/${a.id}/tracks/${t.order}`);
      WA.dropFromQueue((s) => s.owner.type === 'album' && s.owner.id === a.id && s.owner.order === t.order);
      WA.replaceAlbum(saved);
      WA.toast('곡을 지웠습니다.');
      WA.emit('albums');
    } catch (e) { WA.toast('지우지 못했습니다: ' + e.message); }
  }
  async function deleteAlbum(a) {
    if (!await WA.confirm('앨범을 지울까요?', `'${a.title}' 앨범의 곡 ${(a.tracks || []).length}개와 표지를 모두 지웁니다. 되돌릴 수 없습니다. 나만의 보관함에 담아 둔 곡은 남습니다.`, '앨범 삭제', true)) return;
    try {
      await WA.del(`/api/albums/${a.id}`);
      WA.dropFromQueue((s) => s.owner.type === 'album' && s.owner.id === a.id);
      state.albums = state.albums.filter((x) => x.id !== a.id);
      if (state.coverAlbum && state.coverAlbum.id === a.id) state.coverAlbum = null;
      WA.toast('앨범을 지웠습니다.');
      WA.emit('albums');
      if (state.view === 'album') WA.show('library', { tab: 'albums' });
    } catch (e) { WA.toast('지우지 못했습니다: ' + e.message); }
  }

  // ---------------------------------------------------------------- 화면
  WA.views.library = {
    show(opts) {
      const tab = WA.setTab('libTabs', opts.tab || WA.views.library.tab || 'albums');
      WA.views.library.tab = tab;
      if (tab === 'mine') WA.renderMineGrid(); else renderGrid();
    },
  };
  WA.views.album = { show: renderAlbum };
  WA.on('albums', () => {
    if (state.view === 'library' && WA.views.library.tab !== 'mine') renderGrid();
    if (state.view === 'album' && state.album) renderAlbum();
  });
  WA.on('playing', () => { if (state.view === 'album') renderAlbum(); });
  WA.bindLibrary = () => {
    $('libTabs').querySelectorAll('button').forEach((b) => b.addEventListener('click', () => WA.show('library', { tab: b.dataset.tab })));
    WA.bindFlip('albumFlip', 'albumDetail');
    $('btnPlayAll').addEventListener('click', () => {
      const a = state.album;
      const done = (a.tracks || []).filter((t) => t.status === 'done');
      WA.play(done.map((t) => WA.songOfTrack(a, t)), 0);
    });
    $('btnRecover').addEventListener('click', () => WA.openCoverEditor(state.album));
    $('btnDelete').addEventListener('click', () => deleteAlbum(state.album));
  };
})(window.WA = window.WA || {});
