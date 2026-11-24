/* 플레이어: 아래 재생 막대 · 지금 재생 중 화면 · 표지 뒷면(걸음 데이터).
 *
 * 재생 목록의 곡 하나(song) = { key, title, src, art, info{genre,form,key,bpm,...}, owner{type,id,order|sid}, ctx }
 *   ctx = 표지 뒷면에 쓸 앨범 정보 { title, kind, scope, detail, coverUrl }
 * 앨범의 곡은 WA.songOfTrack(앨범, 곡), 나만의 보관함의 곡은 WA.songOfMine(모음집, 곡)으로 만든다.
 */
(function (WA) {
  'use strict';
  const { $, el, fmt, state } = WA;
  const audio = $('audio');

  WA.songOfTrack = (a, t) => ({
    key: `a:${a.id}:${t.order}`, title: t.title, src: `/library/${a.id}/${t.file}`, art: WA.albumArt(a),
    info: t, owner: { type: 'album', id: a.id, order: t.order },
    ctx: { title: a.title, kind: WA.albumKind(a), scope: a.scope, detail: a.detail, coverUrl: WA.albumArt(a).url },
  });
  WA.songOfMine = (c, s) => {
    const base = `/library/_mine/${c.id}/`;
    const art = { url: s.cover ? base + s.cover : null, key: s.sid, title: s.title };
    const al = s.album || {};
    return {
      key: `m:${c.id}:${s.sid}`, title: s.title, src: base + s.file, art, info: s, owner: { type: 'mine', id: c.id, sid: s.sid },
      ctx: { title: al.title || s.title, kind: `${WA.SCOPES[al.scope] || ''} 앨범에서 · ${WA.gname(s.genre)} · ${c.name}`, scope: al.scope, detail: al.detail, coverUrl: art.url },
    };
  };
  const songLine = (i) => `${WA.gname(i.genre)} ${i.form || ''} · ${i.key || ''} · ${i.bpm || ''}→${i.bpm_peak || ''} BPM${i.progression ? ' · ' + i.progression : ''}`;
  WA.songLine = songLine;

  // ---------------------------------------------------------------- 재생
  WA.play = (songs, index) => {
    if (!songs.length) return;
    state.queue = songs;
    state.idx = Math.max(0, Math.min(songs.length - 1, index || 0));
    playCurrent();
  };
  WA.isPlaying = (key) => !!(state.queue[state.idx] && state.queue[state.idx].key === key);
  // 곡·앨범·모음집을 지웠을 때 재생 목록에서도 뺀다(지금 곡이 빠지면 멈춤)
  WA.dropFromQueue = (pred) => {
    const cur = state.queue[state.idx];
    state.queue = state.queue.filter((s) => !pred(s));
    if (cur && pred(cur)) {
      audio.pause(); audio.removeAttribute('src');
      state.idx = -1;
      $('player').hidden = true;
      document.body.classList.remove('has-player');
    } else state.idx = state.queue.indexOf(cur);
  };

  function playCurrent() {
    const s = state.queue[state.idx];
    if (!s) return;
    audio.src = s.src;
    audio.play().catch(() => {});
    document.body.classList.add('has-player');
    $('player').hidden = false;
    $('pCover').innerHTML = '';
    $('pCover').append(WA.artNode(s.art));
    $('pTitle').textContent = s.title;
    $('pSub').textContent = `${s.ctx.title} · ${WA.gname(s.info.genre)} · ${s.info.key || ''}`;
    if ('mediaSession' in navigator) {
      navigator.mediaSession.metadata = new MediaMetadata({ title: s.title, artist: 'Walkrawing', album: s.ctx.title,
        artwork: s.art.url ? [{ src: s.art.url, sizes: '1000x1000' }] : [] });
      navigator.mediaSession.setActionHandler('previoustrack', prev);
      navigator.mediaSession.setActionHandler('nexttrack', next);
    }
    WA.emit('playing', s);
    if (state.view === 'now') renderNow();
  }
  function next() { if (state.idx < state.queue.length - 1) { state.idx++; playCurrent(); } }
  function prev() { if (audio.currentTime > 3 || state.idx <= 0) audio.currentTime = 0; else { state.idx--; playCurrent(); } }

  // ---------------------------------------------------------------- 지금 재생 중
  function renderNow() {
    const s = state.queue[state.idx];
    if (!s) return;
    $('nowFlip').classList.remove('flipped');
    $('nowCover').innerHTML = '';
    $('nowCover').append(WA.artNode(s.art));
    WA.renderDetail($('nowDetail'), s.ctx, s);
    $('nowTitle').textContent = s.title;
    $('nowSub').textContent = `${s.ctx.title} · ${WA.gname(s.info.genre)} ${s.info.form || ''} · ${s.info.key || ''}`;
    const ol = $('nowQueue');
    ol.innerHTML = '';
    state.queue.forEach((q, i) => ol.append(el('li', { class: i === state.idx ? 'on' : '', onclick: () => { state.idx = i; playCurrent(); } }, [
      el('span', { class: 'no', text: i === state.idx ? '♪' : String(i + 1) }),
      el('div', {}, [el('div', { class: 'tt', text: q.title }), el('div', { class: 'ts', text: `${WA.gname(q.info.genre)} · ${q.info.key || ''} · ${q.info.bpm || ''} BPM` })]),
      el('span', { class: 'tm', text: fmt.t(q.info.seconds) }),
    ])));
  }
  WA.views.now = { show: renderNow };

  // ---------------------------------------------------------------- 표지 뒷면: 걸음 데이터 + 곡 정보
  WA.renderDetail = (box, ctx, song) => {
    const d = ctx.detail || {};
    box.innerHTML = '';
    const wrap = el('div', { class: 'detail' });
    if (ctx.coverUrl) wrap.append(el('div', { class: 'bgimg', style: `background-image:url('${ctx.coverUrl}')` }));
    wrap.append(el('div', { class: 'd-title', text: ctx.title }));
    wrap.append(el('div', { class: 'd-sub', text: ctx.kind + (d.recordings ? ` · 기록 ${d.recordings}개` : '') }));
    const stats = [['걸음', fmt.n(d.steps)], ['거리', d.distance_km != null ? `${d.distance_km}km` : '-'], ['걸은 시간', d.minutes != null ? `${d.minutes}분` : '-'],
      ['분당 걸음', d.cadence != null ? Math.round(d.cadence) : '-'], ['에너지', d.energy != null ? d.energy.toFixed(2) : '-'],
      ctx.scope === 'day' ? ['구간', (d.slots || []).length] : ['걸은 날', d.walked_days != null ? `${d.walked_days}/${d.total_days}` : '-']];
    wrap.append(el('div', { class: 'd-stats' }, stats.map(([k, v]) => el('div', {}, [el('small', { text: k }), el('b', { text: String(v) })]))));
    const cv = el('canvas');
    wrap.append(cv);
    const moods = Object.entries(d.mood || {}).sort((x, y) => y[1] - x[1]).slice(0, 3);
    const MOOD = { bright: '밝음', calm: '차분', sad: '쓸쓸', dreamy: '몽환', tense: '긴장' };
    const i = song && song.info;
    const box2 = el('div', { class: 'd-song' });
    if (i) box2.innerHTML = `<b></b> · ${WA.gname(i.genre)} ${i.form || ''}<br>${i.key || ''} · ${i.bpm}→${i.bpm_peak} BPM · 진행 ${i.progression || ''}` + (i.chords ? `<br>코드 ${i.chords.join(' ')}` : '');
    if (i) box2.querySelector('b').textContent = song.title;
    if (moods.length) box2.append(el('br'), `성격 ${moods.map(([k, v]) => `${MOOD[k] || k} ${v.toFixed(2)}`).join(' · ')}`);
    wrap.append(box2);
    wrap.append(el('div', { class: 'd-hint', text: '표지를 누르면 돌아갑니다' }));
    box.append(wrap);
    box._redraw = () => drawSlots(cv, d, i);
    requestAnimationFrame(box._redraw);
  };
  function drawSlots(cv, d, t) {
    const slots = d.slots || [];
    const r = cv.getBoundingClientRect();
    if (!r.width || !slots.length) return;
    const dpr = window.devicePixelRatio || 1;
    cv.width = r.width * dpr; cv.height = r.height * dpr;
    const g = cv.getContext('2d');
    g.scale(dpr, dpr);
    const W = r.width, H = r.height, pad = 16;
    const max = Math.max(1, ...slots.map((s) => s.steps || 0));
    const bw = W / slots.length;
    g.font = '10px "Malgun Gothic", sans-serif';
    g.textAlign = 'center';
    slots.forEach((s, k) => {
      const h = ((s.steps || 0) / max) * (H - pad - 10);
      const hi = t && t.slot === k;
      g.fillStyle = !s.walked ? 'rgba(255,255,255,.12)' : hi ? '#ffb347' : `hsla(${340 - (s.energy || 0) * 120},80%,62%,.9)`;
      g.fillRect(k * bw + bw * 0.15, H - pad - Math.max(h, 2), bw * 0.7, Math.max(h, 2));
      if (slots.length <= 12) {
        g.fillStyle = hi ? '#ffb347' : 'rgba(255,255,255,.6)';
        g.fillText(String(s.label).split('(')[0].replace('주차', '주').slice(0, 6), k * bw + bw / 2, H - 3);
      }
    });
    g.textAlign = 'left';
    g.fillStyle = 'rgba(255,255,255,.55)';
    g.fillText(`${d.slot_kind || ''}별 걸음`, 0, 10);
  }
  // 표지 뒤집기: .flip 안에 뒷면(.back)이 있으면 누를 때 뒤집고 그래프를 다시 그린다
  WA.bindFlip = (flipId, backId) => $(flipId).addEventListener('click', () => {
    if (!$(backId)) return;
    $(flipId).classList.toggle('flipped');
    if ($(backId)._redraw) $(backId)._redraw();
  });

  // ---------------------------------------------------------------- 연결
  WA.bindPlayer = () => {
    WA.bindFlip('nowFlip', 'nowDetail');
    $('pOpen').addEventListener('click', () => WA.show('now'));
    $('pPlay').addEventListener('click', () => (audio.paused ? audio.play() : audio.pause()));
    $('pNext').addEventListener('click', next);
    $('pPrev').addEventListener('click', prev);
    let vol = 0.9;
    try { vol = Number(localStorage.getItem('walkrawing/volume') || 0.9); } catch (e) { /* 저장 공간 없음 */ }
    audio.volume = vol;
    $('pVol').value = Math.round(vol * 100);
    $('pVol').addEventListener('input', (e) => { audio.volume = e.target.value / 100; try { localStorage.setItem('walkrawing/volume', audio.volume); } catch (x) { /* 무시 */ } });
    audio.addEventListener('play', () => { $('pPlay').textContent = '⏸'; });
    audio.addEventListener('pause', () => { $('pPlay').textContent = '▶'; });
    audio.addEventListener('ended', next);
    let seeking = false;
    audio.addEventListener('timeupdate', () => {
      $('pCur').textContent = fmt.t(audio.currentTime);
      $('pDur').textContent = fmt.t(audio.duration);
      if (audio.duration && !seeking) $('pSeek').value = Math.round((audio.currentTime / audio.duration) * 1000);
    });
    $('pSeek').addEventListener('input', () => { seeking = true; });
    $('pSeek').addEventListener('change', (e) => { if (audio.duration) audio.currentTime = (e.target.value / 1000) * audio.duration; seeking = false; });
  };
})(window.WA = window.WA || {});
