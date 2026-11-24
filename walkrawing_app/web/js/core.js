/* 공통: 상태 · 도구 · 화면 전환 · 메뉴(⋯) · 확인 창. 다른 파일은 모두 window.WA 에 기능을 붙인다.
 *
 *   화면(view) = index.html의 <section id="view-이름">. WA.show('이름', {tab}) 로 바꾼다.
 *   화면마다 WA.views.이름 = { show(opts) } 를 두면 그 화면이 열릴 때 불린다.
 *   WA.on('albums', fn) 처럼 데이터가 바뀔 때 다시 그릴 함수를 걸어 둔다(main.js의 poll이 알린다).
 */
(function (WA) {
  'use strict';
  const $ = (id) => document.getElementById(id);
  WA.$ = $;

  WA.state = {
    view: 'home', scope: 'day', target: null, sources: {}, settings: { demo: false, workers: 3 },
    albums: [], album: null, mine: [], mineOpen: null, coverAlbum: null,
    queue: [], idx: -1,
  };

  WA.SCOPES = { day: '하루', week: '주간', month: '월간' };
  WA.GENRE_NAME = { pop: 'pop', lofi: 'lofi', jazz: 'jazz', ambient: '앰비언트', citypop: '밤 시티팝', bossa: '보사노바', dnb: 'DnB', pungak: '풍악' };
  WA.gname = (g) => WA.GENRE_NAME[g] || g || '';
  WA.FINISHED = ['done', 'partial', 'failed'];
  WA.isMaking = (a) => !WA.FINISHED.includes(a.status);

  WA.fmt = {
    n: (x) => (x == null ? '-' : Number(x).toLocaleString('ko-KR')),
    t: (s) => { s = Math.max(0, Math.round(s || 0)); return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`; },
    bytes: (b) => (b > 1e9 ? `${(b / 1e9).toFixed(1)}GB` : `${Math.round(b / 1e6)}MB`),
  };

  WA.el = (tag, attrs, kids) => {
    const e = document.createElement(tag);
    for (const [k, v] of Object.entries(attrs || {})) {
      if (k === 'class') e.className = v; else if (k === 'text') e.textContent = v; else if (k === 'html') e.innerHTML = v;
      else if (k.startsWith('on')) e.addEventListener(k.slice(2), v); else if (v != null) e.setAttribute(k, v);
    }
    for (const c of [].concat(kids || [])) if (c != null) e.append(c);
    return e;
  };
  const el = WA.el;

  WA.api = async (url, opt) => {
    const r = await fetch(url, Object.assign({ headers: { 'Content-Type': 'application/json' } }, opt || {}));
    const j = await r.json().catch(() => ({}));
    if (!r.ok) throw new Error(j.error || r.statusText);
    return j;
  };
  WA.post = (url, body) => WA.api(url, { method: 'POST', body: JSON.stringify(body || {}) });
  WA.del = (url) => WA.api(url, { method: 'DELETE' });

  let toastTimer = 0;
  WA.toast = (msg, action) => {
    const t = $('toast');
    t.innerHTML = '';
    t.append(el('span', { text: msg }));
    if (action) t.append(el('button', { text: action.label, onclick: () => { t.hidden = true; action.run(); } }));
    t.hidden = false;
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => { t.hidden = true; }, action ? 9000 : 4000);
  };

  // ---------------------------------------------------------------- 데이터가 바뀌면 다시 그리기
  const listeners = {};
  WA.on = (ev, fn) => { (listeners[ev] = listeners[ev] || []).push(fn); };
  WA.emit = (ev, data) => (listeners[ev] || []).forEach((fn) => { try { fn(data); } catch (e) { console.error(e); } });

  // ---------------------------------------------------------------- 화면 전환
  WA.views = {};
  const NAV_OF = { album: 'library', mine: 'library', now: null };
  WA.show = (view, opts) => {
    opts = opts || {};
    WA.closeMenu();
    WA.state.view = view;
    document.querySelectorAll('.view').forEach((v) => v.classList.toggle('on', v.id === `view-${view}`));
    const navView = view in NAV_OF ? NAV_OF[view] : view;
    document.querySelectorAll('.nav-btn').forEach((b) => b.classList.toggle('on', b.dataset.view === navView));
    if (WA.views[view] && WA.views[view].show) WA.views[view].show(opts);
    $('main').scrollTop = 0;
    if (['home', 'make', 'library', 'work', 'settings'].includes(view)) history.replaceState(null, '', `#${view}${opts.tab ? '/' + opts.tab : ''}`);
  };
  // 화면 안 탭(만들기: 곡 만들기/걸음 기록, 보관함: 앨범/나만의 보관함)
  WA.setTab = (segId, tab) => {
    const seg = $(segId);
    const btns = [...seg.querySelectorAll('button')];
    if (!btns.some((b) => b.dataset.tab === tab)) tab = btns[0].dataset.tab;
    btns.forEach((b) => {
      b.classList.toggle('on', b.dataset.tab === tab);
      $(`tab-${b.dataset.tab}`).hidden = b.dataset.tab !== tab;
    });
    return tab;
  };

  // ---------------------------------------------------------------- 표지 그림
  function hashHue(s) { let h = 0; for (const c of String(s)) h = (h * 31 + c.charCodeAt(0)) >>> 0; return h % 360; }
  // art = { url, key, title }: url이 없으면 제목으로 만든 색 그림
  WA.artNode = (art) => {
    if (art.url) return el('img', { src: art.url, alt: art.title || '', loading: 'lazy' });
    const h = hashHue(art.key || art.title || '');
    return el('div', { class: 'art-ph', style: `background:linear-gradient(135deg,hsl(${h},60%,42%),hsl(${(h + 60) % 360},55%,22%))`, text: art.title || '' });
  };
  WA.albumArt = (a) => ({ url: a && a.cover ? `/library/${a.id}/${a.cover}` : null, key: a.id, title: a.title });

  // 장르: 랜덤이면 곡마다 고른 장르를 세어서 "랜덤(pop 2 · 풍악 1 · DnB 1)"
  WA.genreText = (a) => {
    if (a.genre !== 'random') return WA.gname(a.genre);
    const n = {};
    for (const t of a.tracks || []) if (t.genre) n[t.genre] = (n[t.genre] || 0) + 1;
    const parts = Object.keys(WA.GENRE_NAME).filter((g) => n[g]).map((g) => `${WA.gname(g)} ${n[g]}`);
    return parts.length ? `랜덤(${parts.join(' · ')})` : '랜덤';
  };
  WA.albumKind = (a) => `${WA.SCOPES[a.scope] || ''} 앨범 · ${WA.genreText(a)}${a.demo ? ' · 가짜 기록' : ''}`;

  WA.setProgress = (box, a) => {
    if (!a) { box.hidden = true; return; }
    box.hidden = false;
    const total = a.total || 0, done = a.done || 0;
    const fin = ['done', 'partial'].includes(a.status);
    box.classList.toggle('done', fin);
    box.querySelector('i').style.width = `${fin ? 100 : total ? (done / total) * 100 : 3}%`;
    box.querySelector('span').textContent = a.status === 'failed' ? `실패: ${a.error || ''}` : fin ? `곡 ${total}개 완성` : total ? `곡 만드는 중 ${done}/${total}` : '준비 중…';
  };
  WA.progressNode = (a) => {
    const p = el('div', { class: 'progress' }, [el('div', { class: 'bar' }, [el('i')]), el('span')]);
    WA.setProgress(p, a);
    return p;
  };

  // ---------------------------------------------------------------- ⋯ 메뉴
  WA.closeMenu = () => { $('menu').hidden = true; };
  WA.menu = (anchor, items) => {
    const m = $('menu');
    m.innerHTML = '';
    for (const it of items) {
      if (!it) continue;
      m.append(el('button', { class: it.danger ? 'danger' : '', text: it.label, disabled: it.disabled ? '' : null,
        onclick: (e) => { e.stopPropagation(); WA.closeMenu(); it.run(); } }));
    }
    m.hidden = false;
    const r = anchor.getBoundingClientRect();
    const w = m.offsetWidth, h = m.offsetHeight;
    m.style.left = `${Math.max(8, Math.min(window.innerWidth - w - 8, r.right - w))}px`;
    m.style.top = `${r.bottom + h + 8 > window.innerHeight ? r.top - h - 4 : r.bottom + 4}px`;
  };
  document.addEventListener('click', (e) => { if (!e.target.closest('#menu')) WA.closeMenu(); });
  window.addEventListener('resize', WA.closeMenu);

  // ---------------------------------------------------------------- 확인 창 / 고르기 창
  // WA.dialog({ title, body(노드 또는 글), buttons: [{label, value, primary, danger}] }) → 누른 버튼의 value(닫으면 null)
  WA.dialog = (o) => new Promise((resolve) => {
    const modal = $('modal'), sheet = $('sheet');
    sheet.innerHTML = '';
    const done = (v) => { modal.hidden = true; document.removeEventListener('keydown', onKey); resolve(v); };
    const onKey = (e) => { if (e.key === 'Escape') done(null); };
    sheet.append(el('h3', { text: o.title }));
    if (o.body) sheet.append(typeof o.body === 'string' ? el('p', { class: 'sub', text: o.body }) : o.body);
    sheet.append(el('div', { class: 'sheet-btns' }, [el('button', { class: 'ghost', text: '취소', onclick: () => done(null) }),
      ...o.buttons.map((b) => el('button', { class: (b.primary ? 'primary' : '') + (b.danger ? ' danger-fill' : ''), text: b.label, onclick: () => done(typeof b.value === 'function' ? b.value() : b.value) }))]));
    modal.onclick = (e) => { if (e.target === modal) done(null); };
    document.addEventListener('keydown', onKey);
    modal.hidden = false;
    const first = sheet.querySelector('input, select');
    if (first) first.focus();
  });
  WA.confirm = (title, body, label, danger) => WA.dialog({ title, body, buttons: [{ label: label || '확인', value: true, primary: !danger, danger }] }).then((v) => v === true);
  WA.prompt = (title, value, label) => {
    const input = el('input', { class: 'text', value: value || '', maxlength: '40' });
    input.addEventListener('keydown', (e) => { if (e.key === 'Enter') e.target.closest('.sheet').querySelector('.primary').click(); });
    return WA.dialog({ title, body: input, buttons: [{ label: label || '확인', primary: true, value: () => input.value.trim() || null }] });
  };
})(window.WA = window.WA || {});
