/* Walkrawing 앱 화면
 *  곡 만들기(하루·주간·월간) → 곡을 만드는 동안 표지 편집(cover_studio를 화면 안에 품음) → 보관함 → 플레이어
 *  표지를 누르면 표지 안에서 걸음 데이터와 곡 정보를 본다.
 */
(function () {
  'use strict';
  const $ = (id) => document.getElementById(id);
  const SCOPES = { day: '하루', week: '주간', month: '월간' };
  const HINT = {
    day: '그날 걸은 기록을 시간 순으로 이어 한 곡으로 만듭니다. 기록이 여럿이면 기록마다 한 곡씩 더 만듭니다.',
    week: '월요일부터 일요일까지가 곡의 흐름인 주간 테마곡과, 걸은 요일마다 한 곡씩 만듭니다. 모두 같은 조라 한 장의 앨범처럼 이어집니다.',
    month: '1주차부터가 곡의 흐름인 월간 테마곡과, 주차마다 한 곡씩 만듭니다.',
  };
  const GENRE_HINT = {
    random: '곡마다 pop · lofi · jazz 중 하나를 랜덤으로 고릅니다. pop은 최소 2곡입니다.',
    pop: '모든 곡을 pop으로 만듭니다.', lofi: '모든 곡을 lofi로 만듭니다.', jazz: '모든 곡을 jazz로 만듭니다.',
    ambient: '모든 곡을 앰비언트 피아노로 만듭니다(드럼 없이 피아노·패드).',
    citypop: '모든 곡을 밤 시티팝으로 만듭니다(누디스코 그루브 + 걸음 데이터로 만든 도시 소음).',
    bossa: '모든 곡을 보사노바로 만듭니다.',
    dnb: '모든 곡을 드럼앤베이스로 만듭니다(뛴 구간이 절정).',
    pungak: '모든 곡을 풍악으로 만듭니다(평소 시나위, 고조 풍물, 풀이 산조 · 음원 출처: 국립국악원).',
  };
  const COVER_SEL_KEY = 'walkrawing-cover/sel/v2';
  const state = {
    view: 'make', scope: 'day', target: null, genre: 'random', demo: false, sources: {},
    albums: [], album: null, coverAlbum: null, coverReady: false,
    queue: [], idx: -1, playingAlbum: null,
  };
  const fmt = {
    n: (x) => (x == null ? '-' : Number(x).toLocaleString('ko-KR')),
    t: (s) => { s = Math.max(0, Math.round(s || 0)); return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`; },
  };
  const el = (tag, attrs, kids) => {
    const e = document.createElement(tag);
    for (const [k, v] of Object.entries(attrs || {})) {
      if (k === 'class') e.className = v; else if (k === 'text') e.textContent = v; else if (k === 'html') e.innerHTML = v;
      else if (k.startsWith('on')) e.addEventListener(k.slice(2), v); else if (v != null) e.setAttribute(k, v);
    }
    for (const c of [].concat(kids || [])) if (c != null) e.append(c);
    return e;
  };
  const api = async (url, opt) => {
    const r = await fetch(url, Object.assign({ headers: { 'Content-Type': 'application/json' } }, opt || {}));
    const j = await r.json().catch(() => ({}));
    if (!r.ok) throw new Error(j.error || r.statusText);
    return j;
  };
  let toastTimer = 0;
  function toast(msg, action) {
    const t = $('toast');
    t.innerHTML = '';
    t.append(el('span', { text: msg }));
    if (action) t.append(el('button', { text: action.label, onclick: () => { t.hidden = true; action.run(); } }));
    t.hidden = false;
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => { t.hidden = true; }, action ? 9000 : 4000);
  }

  // ---------------------------------------------------------------- 화면 전환
  function show(view) {
    state.view = view;
    document.querySelectorAll('.view').forEach((v) => v.classList.toggle('on', v.id === `view-${view}`));
    document.querySelectorAll('.nav-btn').forEach((b) => b.classList.toggle('on', b.dataset.view === view));
    if (view === 'library') renderLibrary();
    if (view === 'cover') { $('coverEmpty').hidden = !!state.coverAlbum; document.querySelector('.cover-top').hidden = !state.coverAlbum; document.querySelector('.frame-wrap').hidden = !state.coverAlbum; }
  }

  // 앨범 표지(없으면 제목으로 만든 색 그림)
  function hashHue(s) { let h = 0; for (const c of s) h = (h * 31 + c.charCodeAt(0)) >>> 0; return h % 360; }
  function coverNode(a) {
    if (a.cover) return el('img', { src: `/library/${a.id}/${a.cover}`, alt: a.title });
    const h = hashHue(a.id);
    return el('div', { class: 'art-ph', style: `background:linear-gradient(135deg,hsl(${h},60%,42%),hsl(${(h + 60) % 360},55%,22%))`, text: a.title });
  }
  const coverUrl = (a) => (a && a.cover ? `/library/${a.id}/${a.cover}` : null);
  // 장르: 랜덤이면 곡마다 고른 장르를 세어서 "랜덤(pop 3 · lofi 2 · jazz 2)"
  function genreText(a) {
    if (a.genre !== 'random') return a.genre;
    const n = {};
    for (const t of a.tracks || []) if (t.genre) n[t.genre] = (n[t.genre] || 0) + 1;
    const parts = ['pop', 'lofi', 'jazz'].filter((g) => n[g]).map((g) => `${g} ${n[g]}`);
    return parts.length ? `랜덤(${parts.join(' · ')})` : '랜덤';
  }
  const albumKind = (a) => `${SCOPES[a.scope]} 앨범 · ${genreText(a)}${a.demo ? ' · 가짜 기록' : ''}`;

  // ---------------------------------------------------------------- 곡 만들기
  async function loadSources() {
    $('sourceCards').innerHTML = '<div class="hint">기록을 읽는 중…</div>';
    try {
      state.sources = await api(`/api/sources?demo=${state.demo ? 1 : 0}`);
    } catch (e) {
      $('sourceCards').innerHTML = `<div class="hint">기록을 읽지 못했습니다: ${e.message}</div>`;
      return;
    }
    renderSources();
  }
  function renderSources() {
    const list = state.sources[state.scope] || [];
    $('scopeHint').textContent = HINT[state.scope];
    const box = $('sourceCards');
    box.innerHTML = '';
    if (!list.length) box.append(el('div', { class: 'hint', text: '이 단위로 만들 수 있는 기록이 없습니다. music/data에 기록을 넣거나 시험용 가짜 기록을 켜세요.' }));
    if (!list.some((x) => x.id === state.target)) state.target = list.length ? list[0].id : null;
    for (const x of list) {
      box.append(el('button', { class: 'card' + (x.id === state.target ? ' on' : ''), onclick: () => { state.target = x.id; renderSources(); } }, [
        x.demo ? el('span', { class: 'tag', text: '가짜' }) : null,
        el('div', { class: 't', text: x.title }), el('div', { class: 's', text: x.sub }),
        el('div', { class: 'n' }, [el('div', {}, [el('b', { text: fmt.n(x.steps) }), '걸음']), el('div', {}, [el('b', { text: `${x.minutes}분` }), '걸은 시간'])]),
      ]));
    }
    $('btnMake').disabled = !state.target;
  }
  async function makeAlbum() {
    const src = (state.sources[state.scope] || []).find((x) => x.id === state.target);
    if (!src) return;
    $('btnMake').disabled = true;
    try {
      const a = await api('/api/albums', { method: 'POST', body: JSON.stringify({ scope: state.scope, target: state.target, genre: state.genre, demo: state.demo || !!src.demo, title: src.title }) });
      a.anchor = src.anchor;
      state.albums.unshift(a);
      toast(`곡을 만들기 시작했습니다(${SCOPES[a.scope]} · ${genreText(a)}). 그동안 앨범표지를 고르세요.`);
      openCoverEditor(a);
      poll();
    } catch (e) { toast('시작하지 못했습니다: ' + e.message); }
    $('btnMake').disabled = false;
  }

  // ---------------------------------------------------------------- 표지 편집(cover_studio를 품기)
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
  async function openCoverEditor(a) {
    state.coverAlbum = a;
    state.coverReady = false;
    show('cover');
    $('coverTitle').textContent = `앨범표지 · ${a.title || a.target}`;
    $('coverSub').textContent = '곡을 만드는 동안 디자인·색·제목·표지에 넣을 기록을 고르고 "이 표지로 확정"을 누르세요.';
    $('btnCoverOk').disabled = true;
    $('frameCover').hidden = false;
    $('frameCover').textContent = '표지 편집기를 여는 중…';
    updateCoverProgress();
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
      state.coverReady = true;
      $('btnCoverOk').disabled = false;
    } catch (e) {
      $('frameCover').textContent = '표지 편집기를 열지 못했습니다: ' + e.message;
    }
    updateBadges();
  }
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
      const saved = await api(`/api/albums/${a.id}/cover`, { method: 'POST', body: JSON.stringify({ image, title: custom || null, sel: { design: sel.design, palette: sel.palette } }) });
      replaceAlbum(saved);
      state.coverAlbum = null;
      updateBadges();
      if (saved.status === 'done' || saved.status === 'partial') { toast('표지를 저장했습니다. 앨범이 완성됐습니다.'); openAlbum(saved.id); }
      else { toast('표지를 저장했습니다. 곡이 다 만들어지면 알려 드릴게요.', { label: '보관함', run: () => show('library') }); openAlbum(saved.id); }
    } catch (e) { toast('표지를 저장하지 못했습니다: ' + e.message); $('btnCoverOk').disabled = false; }
  }
  function updateCoverProgress() {
    const a = state.coverAlbum && state.albums.find((x) => x.id === state.coverAlbum.id);
    setProgress($('coverProgress'), a);
  }
  function setProgress(box, a) {
    if (!a) { box.hidden = true; return; }
    box.hidden = false;
    const total = a.total || 0;
    const done = a.done || 0;
    const fin = ['done', 'partial'].includes(a.status);
    box.classList.toggle('done', fin);
    box.querySelector('i').style.width = `${fin ? 100 : total ? (done / total) * 100 : 3}%`;
    box.querySelector('span').textContent = a.status === 'failed' ? `실패: ${a.error || ''}` : fin ? `곡 ${total}개 완성` : total ? `곡 만드는 중 ${done}/${total}` : '준비 중…';
  }

  // ---------------------------------------------------------------- 보관함·앨범
  function replaceAlbum(a) {
    const i = state.albums.findIndex((x) => x.id === a.id);
    if (i >= 0) state.albums[i] = Object.assign(state.albums[i], a); else state.albums.unshift(a);
  }
  function renderLibrary() {
    const g = $('albumGrid');
    g.innerHTML = '';
    $('libEmpty').hidden = state.albums.length > 0;
    for (const a of state.albums) {
      const making = !['done', 'partial', 'failed'].includes(a.status);
      g.append(el('div', { class: 'album-card', onclick: () => openAlbum(a.id) }, [
        el('div', { class: 'art' }, [coverNode(a), making ? el('div', { class: 'making', text: a.total ? `곡 만드는 중 ${a.done}/${a.total}` : '준비 중…' }) : null,
          a.status === 'failed' ? el('div', { class: 'making', text: '만들지 못함' }) : null]),
        el('div', { class: 'name', text: a.title }),
        el('div', { class: 'meta', text: `${albumKind(a)}${a.tracks && a.tracks.length ? ` · ${a.tracks.length}곡` : ''}` }),
      ]));
    }
  }
  async function openAlbum(id) {
    let a = state.albums.find((x) => x.id === id);
    try { a = await api(`/api/albums/${id}`); replaceAlbum(a); } catch (e) { /* 목록 값으로 */ }
    state.album = a;
    show('album');
    renderAlbum();
  }
  function renderAlbum() {
    const a = state.album;
    if (!a) return;
    $('albumFlip').classList.remove('flipped');
    $('albumCover').innerHTML = '';
    $('albumCover').append(coverNode(a));
    renderDetail($('albumDetail'), a, null);
    $('albumKind').textContent = albumKind(a);
    $('albumTitle').textContent = a.title;
    const secs = (a.tracks || []).reduce((s, t) => s + (t.seconds || 0), 0);
    const d = a.detail || {};
    $('albumSub').textContent = `${(a.tracks || []).length}곡 · ${fmt.t(secs)} · 걸음 ${fmt.n(d.steps)} · 만든 날 ${a.created || ''}`;
    setProgress($('albumProgress'), ['done', 'partial'].includes(a.status) ? null : a);
    $('btnPlayAll').disabled = !(a.tracks || []).some((t) => t.status === 'done');
    const ol = $('trackList');
    ol.innerHTML = '';
    for (const t of a.tracks || []) {
      const ok = t.status === 'done';
      const playing = state.playingAlbum === a.id && state.queue[state.idx] && state.queue[state.idx].order === t.order;
      ol.append(el('li', { class: (ok ? '' : 'wait') + (playing ? ' on' : ''), onclick: () => ok && playAlbum(a, t.order) }, [
        el('span', { class: 'no', text: playing ? '♪' : String(t.order) }),
        el('div', {}, [el('div', { class: 'tt', text: t.title }), el('div', { class: 'ts', text: ok ? `${t.genre} ${t.form || ''} · ${t.key} · ${t.bpm}→${t.bpm_peak} BPM · ${t.progression}` : t.status === 'failed' ? `만들지 못함: ${t.error || ''}` : `${t.genre ? `${t.genre} · ` : ''}만드는 중…` })]),
        el('span', { class: 'ts', text: t.what || '' }),
        el('span', { class: 'tm', text: ok ? fmt.t(t.seconds) : '' }),
      ]));
    }
  }

  // 표지 뒷면: 걸음 데이터 + 지금 곡 정보
  function renderDetail(box, a, track) {
    const d = a.detail || {};
    box.innerHTML = '';
    const wrap = el('div', { class: 'detail' });
    if (a.cover) wrap.append(el('div', { class: 'bgimg', style: `background-image:url('${coverUrl(a)}')` }));
    wrap.append(el('div', { class: 'd-title', text: a.title }));
    wrap.append(el('div', { class: 'd-sub', text: albumKind(a) + (d.recordings ? ` · 기록 ${d.recordings}개` : '') }));
    const stats = [['걸음', fmt.n(d.steps)], ['거리', d.distance_km != null ? `${d.distance_km}km` : '-'], ['걸은 시간', d.minutes != null ? `${d.minutes}분` : '-'],
      ['분당 걸음', d.cadence != null ? Math.round(d.cadence) : '-'], ['에너지', d.energy != null ? d.energy.toFixed(2) : '-'],
      a.scope === 'day' ? ['구간', (d.slots || []).length] : ['걸은 날', d.walked_days != null ? `${d.walked_days}/${d.total_days}` : '-']];
    wrap.append(el('div', { class: 'd-stats' }, stats.map(([k, v]) => el('div', {}, [el('small', { text: k }), el('b', { text: String(v) })]))));
    const cv = el('canvas');
    wrap.append(cv);
    const moods = Object.entries(d.mood || {}).sort((x, y) => y[1] - x[1]).slice(0, 3);
    const MOOD = { bright: '밝음', calm: '차분', sad: '쓸쓸', dreamy: '몽환', tense: '긴장' };
    const t = track || (a.tracks || []).find((x) => x.status === 'done');
    const song = el('div', { class: 'd-song' });
    if (t) song.innerHTML = `<b>${t.title}</b> · ${t.genre} ${t.form || ''}<br>${t.key} · ${t.bpm}→${t.bpm_peak} BPM · 진행 ${t.progression}` +
      (t.chords ? `<br>코드 ${t.chords.join(' ')}` : '');
    song.innerHTML += `<br>성격 ${moods.map(([k, v]) => `${MOOD[k] || k} ${v.toFixed(2)}`).join(' · ')}`;
    wrap.append(song);
    wrap.append(el('div', { class: 'd-hint', text: '표지를 누르면 돌아갑니다' }));
    box.append(wrap);
    requestAnimationFrame(() => drawSlots(cv, d, t));
  }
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
    slots.forEach((s, i) => {
      const h = ((s.steps || 0) / max) * (H - pad - 10);
      const hi = t && t.slot === i;
      g.fillStyle = !s.walked ? 'rgba(255,255,255,.12)' : hi ? '#ffb347' : `hsla(${340 - (s.energy || 0) * 120},80%,62%,.9)`;
      g.fillRect(i * bw + bw * 0.15, H - pad - Math.max(h, 2), bw * 0.7, Math.max(h, 2));
      if (slots.length <= 12) {
        g.fillStyle = hi ? '#ffb347' : 'rgba(255,255,255,.6)';
        g.fillText(String(s.label).split('(')[0].replace('주차', '주').slice(0, 6), i * bw + bw / 2, H - 3);
      }
    });
    g.textAlign = 'left';
    g.fillStyle = 'rgba(255,255,255,.55)';
    g.fillText(`${d.slot_kind || ''}별 걸음`, 0, 10);
  }

  // ---------------------------------------------------------------- 플레이어
  const audio = $('audio');
  function playAlbum(a, order) {
    const ok = (a.tracks || []).filter((t) => t.status === 'done' && t.file);
    if (!ok.length) return;
    state.queue = ok.map((t) => Object.assign({ album: a }, t));
    state.playingAlbum = a.id;
    state.idx = Math.max(0, state.queue.findIndex((t) => t.order === order));
    playCurrent();
  }
  function playCurrent() {
    const t = state.queue[state.idx];
    if (!t) return;
    const a = t.album;
    audio.src = `/library/${a.id}/${t.file}`;
    audio.play().catch(() => {});
    document.body.classList.add('has-player');
    $('player').hidden = false;
    $('pCover').innerHTML = '';
    $('pCover').append(coverNode(a));
    $('pTitle').textContent = t.title;
    $('pSub').textContent = `${a.title} · ${t.key} · ${t.bpm} BPM`;
    if ('mediaSession' in navigator) {
      navigator.mediaSession.metadata = new MediaMetadata({ title: t.title, artist: 'Walkrawing', album: a.title, artwork: coverUrl(a) ? [{ src: coverUrl(a), sizes: '1000x1000' }] : [] });
      navigator.mediaSession.setActionHandler('previoustrack', prev);
      navigator.mediaSession.setActionHandler('nexttrack', next);
    }
    if (state.view === 'album') renderAlbum();
    renderNow();
  }
  function next() { if (state.idx < state.queue.length - 1) { state.idx++; playCurrent(); } }
  function prev() { if (audio.currentTime > 3 || state.idx === 0) audio.currentTime = 0; else { state.idx--; playCurrent(); } }
  function renderNow() {
    const t = state.queue[state.idx];
    if (!t) return;
    const a = t.album;
    $('nowFlip').classList.remove('flipped');
    $('nowCover').innerHTML = '';
    $('nowCover').append(coverNode(a));
    renderDetail($('nowDetail'), a, t);
    $('nowTitle').textContent = t.title;
    $('nowSub').textContent = `${a.title} · ${t.genre} ${t.form || ''} · ${t.key}`;
    const ol = $('nowQueue');
    ol.innerHTML = '';
    state.queue.forEach((q, i) => ol.append(el('li', { class: i === state.idx ? 'on' : '', onclick: () => { state.idx = i; playCurrent(); } }, [
      el('span', { class: 'no', text: i === state.idx ? '♪' : String(q.order) }),
      el('div', {}, [el('div', { class: 'tt', text: q.title }), el('div', { class: 'ts', text: `${q.key} · ${q.bpm} BPM` })]),
      el('span', { class: 'tm', text: fmt.t(q.seconds) }),
    ])));
  }

  // ---------------------------------------------------------------- 진행 상황 확인
  let pollTimer = 0;
  async function poll() {
    clearTimeout(pollTimer);
    try {
      const before = new Map(state.albums.map((a) => [a.id, a.status]));
      const list = await api('/api/albums');
      for (const a of list) {
        const was = before.get(a.id);
        replaceAlbum(a);
        if (was && !['done', 'partial'].includes(was) && ['done', 'partial'].includes(a.status)) {
          toast(`앨범이 완성됐습니다: ${a.title}`, { label: '들어보기', run: () => { openAlbum(a.id).then(() => playAlbum(state.album, 1)); } });
        }
      }
      state.albums = state.albums.filter((a) => list.some((x) => x.id === a.id));
      if (state.view === 'library') renderLibrary();
      if (state.view === 'album' && state.album) { state.album = state.albums.find((x) => x.id === state.album.id) || state.album; renderAlbum(); }
      updateCoverProgress();
      updateBadges();
    } catch (e) { /* 서버가 잠깐 바쁨 */ }
    const busy = state.albums.some((a) => !['done', 'partial', 'failed'].includes(a.status));
    pollTimer = setTimeout(poll, busy ? 2000 : 10000);
  }
  function updateBadges() {
    const making = state.albums.filter((a) => !['done', 'partial', 'failed'].includes(a.status));
    $('libBadge').hidden = !making.length;
    $('libBadge').textContent = making.length;
    $('coverBadge').hidden = !state.coverAlbum;
    $('coverBadge').textContent = '1';
    const box = $('navJobs');
    box.innerHTML = '';
    for (const a of making) {
      const p = el('div', { class: 'progress' }, [el('div', { class: 'bar' }, [el('i')]), el('span')]);
      setProgress(p, a);
      box.append(el('div', { class: 'job', onclick: () => openAlbum(a.id) }, [el('b', { text: a.title }), p]));
    }
  }

  // ---------------------------------------------------------------- 연결
  function bind() {
    document.querySelectorAll('.nav-btn').forEach((b) => b.addEventListener('click', () => show(b.dataset.view)));
    $('scopeSeg').querySelectorAll('button').forEach((b) => b.addEventListener('click', () => {
      state.scope = b.dataset.scope;
      $('scopeSeg').querySelectorAll('button').forEach((x) => x.classList.toggle('on', x === b));
      state.target = null;
      renderSources();
    }));
    $('genreChips').querySelectorAll('button').forEach((b) => b.addEventListener('click', () => {
      state.genre = b.dataset.genre;
      $('genreChips').querySelectorAll('button').forEach((x) => x.classList.toggle('on', x === b));
      $('genreHint').textContent = GENRE_HINT[state.genre];
    }));
    $('genreHint').textContent = GENRE_HINT[state.genre];
    $('demoToggle').addEventListener('change', (e) => { state.demo = e.target.checked; state.target = null; loadSources(); });
    $('btnMake').addEventListener('click', makeAlbum);
    $('btnCoverOk').addEventListener('click', confirmCover);
    $('btnPlayAll').addEventListener('click', () => playAlbum(state.album, 1));
    $('btnRecover').addEventListener('click', () => openCoverEditor(state.album));
    $('btnDelete').addEventListener('click', async () => {
      const a = state.album;
      if (!a || !window.confirm(`'${a.title}' 앨범(곡과 표지)을 보관함에서 지울까요? 되돌릴 수 없습니다.`)) return;
      await api(`/api/albums/${a.id}`, { method: 'DELETE' });
      state.albums = state.albums.filter((x) => x.id !== a.id);
      if (state.playingAlbum === a.id) { audio.pause(); }
      toast('앨범을 지웠습니다.');
      show('library');
    });
    for (const id of ['albumFlip', 'nowFlip']) $(id).addEventListener('click', () => {
      $(id).classList.toggle('flipped');
      const box = id === 'albumFlip' ? $('albumDetail') : $('nowDetail');
      const cv = box.querySelector('canvas');
      const a = id === 'albumFlip' ? state.album : (state.queue[state.idx] || {}).album;
      if (cv && a) drawSlots(cv, a.detail || {}, id === 'nowFlip' ? state.queue[state.idx] : null);
    });
    $('pOpen').addEventListener('click', () => { show('now'); renderNow(); });
    $('pPlay').addEventListener('click', () => (audio.paused ? audio.play() : audio.pause()));
    $('pNext').addEventListener('click', next);
    $('pPrev').addEventListener('click', prev);
    $('pVol').addEventListener('input', (e) => { audio.volume = e.target.value / 100; });
    audio.volume = 0.9;
    audio.addEventListener('play', () => { $('pPlay').textContent = '⏸'; });
    audio.addEventListener('pause', () => { $('pPlay').textContent = '▶'; });
    audio.addEventListener('ended', next);
    audio.addEventListener('timeupdate', () => {
      $('pCur').textContent = fmt.t(audio.currentTime);
      $('pDur').textContent = fmt.t(audio.duration);
      if (audio.duration && !seeking) $('pSeek').value = Math.round((audio.currentTime / audio.duration) * 1000);
    });
    let seeking = false;
    $('pSeek').addEventListener('input', () => { seeking = true; });
    $('pSeek').addEventListener('change', (e) => { if (audio.duration) audio.currentTime = (e.target.value / 1000) * audio.duration; seeking = false; });
  }

  async function start() {
    bind();
    show('make');
    loadSources();
    try { state.albums = await api('/api/albums'); } catch (e) { state.albums = []; }
    updateBadges();
    poll();
  }
  start();
  window.walkrawingApp = state;   // 콘솔에서 살펴보기용
})();
