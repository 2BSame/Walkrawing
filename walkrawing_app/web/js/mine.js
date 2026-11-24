/* 보관함 > 나만의 보관함: 내가 만든 모음집들. 앨범의 곡 하나를 골라 옮기거나(앨범에서는 빠짐) 담는다(앨범에도 남음).
 * 곡 파일을 모음집 폴더로 복사해 두므로 원래 앨범을 지워도 남는다(library_store.py).
 */
(function (WA) {
  'use strict';
  const { $, el, fmt, state, api } = WA;

  WA.loadMine = async () => {
    try { state.mine = await api('/api/mine'); } catch (e) { state.mine = state.mine || []; }
    WA.emit('mine');
    return state.mine;
  };
  const mineArt = (c) => {
    const s = (c.songs || []).find((x) => x.cover);
    return { url: s ? `/library/_mine/${c.id}/${s.cover}` : null, key: c.id, title: c.name };
  };
  const mineSecs = (c) => (c.songs || []).reduce((n, s) => n + (s.seconds || 0), 0);

  // ---------------------------------------------------------------- 모음집 카드(보관함·홈)
  WA.mineCard = (c) => el('div', { class: 'album-card', onclick: () => WA.openMine(c.id) }, [
    el('div', { class: 'art mine-art' }, [WA.artNode(mineArt(c))]),
    el('div', { class: 'name-row' }, [el('div', { class: 'name', text: c.name }),
      el('button', { class: 'more', title: '더 보기', text: '⋯', onclick: (e) => { e.stopPropagation(); mineMenu(e.currentTarget, c); } })]),
    el('div', { class: 'meta', text: `나만의 보관함 · ${(c.songs || []).length}곡` }),
  ]);
  function mineMenu(anchor, c) {
    WA.menu(anchor, [
      { label: '▶ 전체 재생', disabled: !(c.songs || []).length, run: () => WA.play(c.songs.map((s) => WA.songOfMine(c, s)), 0) },
      { label: '이름 바꾸기', run: () => renameMine(c) },
      { label: '모음집 삭제', danger: true, run: () => deleteMine(c) },
    ]);
  }
  WA.renderMineGrid = () => {
    const g = $('mineGrid');
    g.innerHTML = '';
    for (const c of state.mine) g.append(WA.mineCard(c));
    g.append(el('div', { class: 'album-card new-card', onclick: newMine }, [
      el('div', { class: 'art new-art', text: '＋' }), el('div', { class: 'name', text: '새 모음집' })]));
  };

  // ---------------------------------------------------------------- 모음집 화면
  WA.openMine = async (id) => {
    try { const c = await api(`/api/mine/${id}`); const i = state.mine.findIndex((x) => x.id === id); if (i >= 0) state.mine[i] = c; else state.mine.unshift(c); } catch (e) {
      WA.toast('모음집이 없습니다.'); WA.show('library', { tab: 'mine' }); return;
    }
    state.mineOpen = id;
    WA.show('mine');
  };
  function current() { return state.mine.find((x) => x.id === state.mineOpen); }
  function renderMine() {
    const c = current();
    if (!c) return;
    $('mineCover').innerHTML = '';
    $('mineCover').append(WA.artNode(mineArt(c)));
    $('mineTitle').textContent = c.name;
    $('mineSub').textContent = `${c.songs.length}곡 · ${fmt.t(mineSecs(c))} · 만든 날 ${c.created}`;
    $('btnMinePlay').disabled = !c.songs.length;
    $('mineEmpty').hidden = c.songs.length > 0;
    const ol = $('mineList');
    ol.innerHTML = '';
    c.songs.forEach((s, n) => {
      const song = WA.songOfMine(c, s);
      const playing = WA.isPlaying(song.key);
      ol.append(el('li', { class: playing ? 'on' : '', onclick: () => WA.play(c.songs.map((x) => WA.songOfMine(c, x)), n) }, [
        el('span', { class: 'no', text: playing ? '♪' : String(n + 1) }),
        el('div', {}, [el('div', { class: 'tt', text: s.title }), el('div', { class: 'ts', text: WA.songLine(s) })]),
        el('span', { class: 'ts what', text: (s.album && s.album.title) || '' }),
        el('span', { class: 'tm', text: fmt.t(s.seconds) }),
        el('button', { class: 'more', title: '더 보기', text: '⋯', onclick: (e) => { e.stopPropagation(); songMenu(e.currentTarget, c, s); } }),
      ]));
    });
  }
  function songMenu(anchor, c, s) {
    WA.menu(anchor, [
      { label: '▶ 재생', run: () => WA.play([WA.songOfMine(c, s)], 0) },
      s.album && state.albums.some((a) => a.id === s.album.id) ? { label: '원래 앨범 열기', run: () => WA.openAlbum(s.album.id) } : null,
      { label: '모음집에서 삭제', danger: true, run: () => removeSong(c, s) },
    ]);
  }

  // ---------------------------------------------------------------- 앨범의 곡 → 나만의 보관함
  WA.toMine = async (a, t) => {
    if (!state.mine.length) await WA.loadMine();
    const NEW = '__new__';
    const sel = el('select', { class: 'text' }, [...state.mine.map((c) => el('option', { value: c.id, text: `${c.name} (${c.songs.length}곡)` })),
      el('option', { value: NEW, text: '＋ 새 모음집 만들기…' })]);
    const name = el('input', { class: 'text', placeholder: '새 모음집 이름', maxlength: '40', hidden: '' });
    sel.addEventListener('change', () => { name.hidden = sel.value !== NEW; if (!name.hidden) name.focus(); });
    const body = el('div', { class: 'form' }, [
      el('p', { class: 'sub', text: `'${t.title}'을(를) 담을 모음집을 고르세요. 옮기기는 앨범에서 빠지고, 앨범에도 남기기는 복사해 둡니다.` }),
      sel, name]);
    const making = WA.isMaking(a);
    const pick = await WA.dialog({ title: '나만의 보관함으로', body, buttons: [
      { label: '앨범에도 남기기', value: () => ({ move: false }) },
      { label: '옮기기', primary: true, value: () => (making ? null : { move: true }) },
    ] });
    if (!pick) { if (making) WA.toast('곡을 만드는 중인 앨범에서는 옮길 수 없습니다. "앨범에도 남기기"를 쓰세요.'); return; }
    try {
      let cid = sel.value;
      if (cid === NEW) cid = (await WA.post('/api/mine', { name: name.value.trim() || '내 모음집' })).id;
      const c = await WA.post(`/api/mine/${cid}/songs`, { album: a.id, order: t.order, move: pick.move });
      if (pick.move) {
        WA.dropFromQueue((s) => s.owner.type === 'album' && s.owner.id === a.id && s.owner.order === t.order);
        WA.replaceAlbum(await api(`/api/albums/${a.id}`));
        WA.emit('albums');
      }
      await WA.loadMine();
      WA.toast(`'${c.name}'에 ${pick.move ? '옮겼습니다' : '담았습니다'}.`, { label: '열기', run: () => WA.openMine(c.id) });
    } catch (e) { WA.toast('담지 못했습니다: ' + e.message); }
  };

  // ---------------------------------------------------------------- 모음집 만들기·이름·지우기, 곡 빼기
  async function newMine() {
    const name = await WA.prompt('새 모음집', '', '만들기');
    if (!name) return;
    try { const c = await WA.post('/api/mine', { name }); await WA.loadMine(); WA.openMine(c.id); } catch (e) { WA.toast('만들지 못했습니다: ' + e.message); }
  }
  async function renameMine(c) {
    const name = await WA.prompt('모음집 이름 바꾸기', c.name, '바꾸기');
    if (!name || name === c.name) return;
    try { await WA.post(`/api/mine/${c.id}`, { name }); await WA.loadMine(); } catch (e) { WA.toast('바꾸지 못했습니다: ' + e.message); }
  }
  async function deleteMine(c) {
    if (!await WA.confirm('모음집을 지울까요?', `'${c.name}'과(와) 담아 둔 곡 ${c.songs.length}개를 지웁니다. 되돌릴 수 없습니다. 원래 앨범에 남아 있는 곡은 그대로입니다.`, '모음집 삭제', true)) return;
    try {
      await WA.del(`/api/mine/${c.id}`);
      WA.dropFromQueue((s) => s.owner.type === 'mine' && s.owner.id === c.id);
      await WA.loadMine();
      WA.toast('모음집을 지웠습니다.');
      if (state.view === 'mine') WA.show('library', { tab: 'mine' });
    } catch (e) { WA.toast('지우지 못했습니다: ' + e.message); }
  }
  async function removeSong(c, s) {
    if (!await WA.confirm('모음집에서 지울까요?', `'${s.title}'을(를) 이 모음집에서 지웁니다(복사해 둔 곡 파일도 지움). 원래 앨범에 남아 있으면 거기서는 그대로입니다.`, '삭제', true)) return;
    try {
      await WA.del(`/api/mine/${c.id}/songs/${s.sid}`);
      WA.dropFromQueue((x) => x.owner.type === 'mine' && x.owner.sid === s.sid);
      await WA.loadMine();
      WA.toast('지웠습니다.');
    } catch (e) { WA.toast('지우지 못했습니다: ' + e.message); }
  }

  // ---------------------------------------------------------------- 화면
  WA.views.mine = { show: renderMine };
  WA.on('mine', () => {
    if (state.view === 'mine') renderMine();
    if (state.view === 'library' && WA.views.library.tab === 'mine') WA.renderMineGrid();
  });
  WA.on('playing', () => { if (state.view === 'mine') renderMine(); });
  WA.bindMine = () => {
    $('btnMinePlay').addEventListener('click', () => { const c = current(); if (c) WA.play(c.songs.map((s) => WA.songOfMine(c, s)), 0); });
    $('btnMineRename').addEventListener('click', () => { const c = current(); if (c) renameMine(c); });
    $('btnMineDelete').addEventListener('click', () => { const c = current(); if (c) deleteMine(c); });
  };
})(window.WA = window.WA || {});
