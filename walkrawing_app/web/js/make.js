/* 만들기 화면: [곡 만들기] 하루·주간·월간 카드를 고르고 곡 만들기 / [걸음 기록] 기록 zip 올리기·점검.
 * 곡 만들기를 누르면 곡은 뒤에서 만들어지고 화면은 작업창(표지 편집)으로 넘어간다(work.js).
 * 장르는 고르지 않는다: 곡마다 랜덤(make_album.random_genres). 가짜 기록 보기는 설정에서.
 */
(function (WA) {
  'use strict';
  const { $, el, fmt, state, api } = WA;
  const HINT = {
    day: '그날 걸은 기록을 시간 순으로 이어 한 곡으로 만듭니다. 기록이 여럿이면 기록마다 한 곡씩 더 만듭니다.',
    week: '월요일부터 일요일까지가 곡의 흐름인 주간 테마곡과, 걸은 요일마다 한 곡씩 만듭니다. 모두 같은 조라 한 장의 앨범처럼 이어집니다.',
    month: '1주차부터가 곡의 흐름인 월간 테마곡과, 주차마다 한 곡씩 만듭니다.',
  };

  // ---------------------------------------------------------------- 곡 만들기
  WA.loadSources = async () => {
    $('sourceCards').innerHTML = '<div class="hint">기록을 읽는 중…</div>';
    try { state.sources = await api(`/api/sources?demo=${state.settings.demo ? 1 : 0}`); } catch (e) {
      $('sourceCards').innerHTML = `<div class="hint">기록을 읽지 못했습니다: ${e.message}</div>`;
      return;
    }
    renderSources();
  };
  function renderSources() {
    const list = state.sources[state.scope] || [];
    $('scopeHint').textContent = HINT[state.scope];
    $('demoNote').hidden = !state.settings.demo;
    const box = $('sourceCards');
    box.innerHTML = '';
    if (!list.length) box.append(el('div', { class: 'hint', text: '이 단위로 만들 수 있는 기록이 없습니다. "걸음 기록" 탭에서 기록을 올리세요.' }));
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
  function setScope(scope) {
    state.scope = scope;
    $('scopeSeg').querySelectorAll('button').forEach((b) => b.classList.toggle('on', b.dataset.scope === scope));
  }
  async function makeAlbum() {
    const src = (state.sources[state.scope] || []).find((x) => x.id === state.target);
    if (!src) return;
    $('btnMake').disabled = true;
    try {
      const a = await WA.post('/api/albums', { scope: state.scope, target: state.target, genre: 'random', demo: state.settings.demo || !!src.demo, title: src.title });
      a.anchor = src.anchor;
      state.albums.unshift(a);
      WA.toast(`곡을 만들기 시작했습니다(${WA.SCOPES[a.scope]}). 그동안 작업창에서 앨범표지를 고르세요.`);
      WA.openCoverEditor(a);
      WA.poll();
    } catch (e) { WA.toast('시작하지 못했습니다: ' + e.message); }
    $('btnMake').disabled = false;
  }
  // 걸음 기록에서 '이 날로 곡 만들기'
  WA.makeFromDate = (date) => {
    setScope('day');
    state.target = date;
    WA.show('make', { tab: 'songs' });
    WA.loadSources().then(() => { state.target = date; renderSources(); });
  };

  // ---------------------------------------------------------------- 걸음 기록(측정)
  // 측정은 폰의 걸음 기록 앱(walk_recorder)이 한다. 여기서는 그 zip을 받아 music/data에 넣고 점검 결과를 보여 준다.
  const rec = { list: [], open: new Set(), fresh: new Set() };
  const verdictClass = (v) => (!v ? '' : /실패|아닙/.test(v) ? 'bad' : /주의/.test(v) ? 'warn' : /통과/.test(v) ? 'ok' : '');
  WA.loadRecordings = async () => {
    try {
      const r = await api('/api/recordings');
      rec.list = r.recordings;
      const lan = r.lan || {};
      $('lanHint').textContent = lan.lan && lan.urls.length
        ? `폰에서 바로 올리기: 같은 와이파이에서 폰 브라우저로 ${lan.urls.join(' 또는 ')} 를 열고 이 화면에서 올리세요.`
        : '폰에서 바로 올리려면 PC에서 서버를 --lan 으로 띄우세요(설정 > 폰에서 열기 참고).';
    } catch (e) { $('recList').innerHTML = `<div class="hint">기록을 읽지 못했습니다: ${e.message}</div>`; return rec.list; }
    renderRecordings();
    WA.emit('recordings', rec.list);
    return rec.list;
  };
  WA.recWhen = (r) => { const [d, t] = r.start.split(' '); const [, m, dd] = d.split('-').map(Number); return `${m}월 ${dd}일 ${t.slice(0, 5)}`; };
  function renderRecordings() {
    const box = $('recList');
    box.innerHTML = '';
    if (!rec.list.length) box.append(el('div', { class: 'hint', text: '아직 올린 걸음 기록이 없습니다.' }));
    for (const r of rec.list) {
      const item = el('div', { class: 'rec' + (rec.fresh.has(r.name) ? ' new' : '') });
      const pre = el('pre', { text: '점검하는 중…' });
      const badge = el('span', { class: 'rbadge ' + verdictClass(r.verdict), text: r.verdict || '점검 전' });
      const showCheck = async () => {
        try {
          const c = await api(`/api/recordings/${encodeURIComponent(r.name)}/check`);
          pre.textContent = c.text; r.verdict = c.verdict; badge.textContent = c.verdict; badge.className = 'rbadge ' + verdictClass(c.verdict);
        } catch (e) { pre.textContent = '점검하지 못했습니다: ' + e.message; }
      };
      item.append(el('div', { class: 'row' }, [
        el('span', { class: 'when', text: WA.recWhen(r) }),
        el('span', { class: 'meta', text: `${r.app} · 걸음 ${fmt.n(r.steps)} · ${r.minutes}분 · ${r.km}km · ${r.name}` }),
        badge,
        el('button', { text: '점검 결과', onclick: () => { const on = !rec.open.has(r.name); on ? rec.open.add(r.name) : rec.open.delete(r.name); pre.hidden = !on; if (on) showCheck(); } }),
        el('button', { class: 'primary', text: '이 날로 곡 만들기', onclick: () => WA.makeFromDate(r.date) }),
      ]));
      pre.hidden = !rec.open.has(r.name);
      if (!pre.hidden) showCheck();
      item.append(pre);
      box.append(item);
    }
  }
  async function uploadRecordings(files) {
    files = Array.from(files || []).filter((f) => /\.zip$/i.test(f.name));
    if (!files.length) { WA.toast('기록 zip 파일을 골라 주세요.'); return; }
    for (const f of files) {
      WA.toast(`${f.name} 올리는 중… (점검까지 몇 초 걸립니다)`);
      try {
        const r = await fetch(`/api/recordings?name=${encodeURIComponent(f.name)}`, { method: 'POST', headers: { 'Content-Type': 'application/zip' }, body: f });
        const j = await r.json().catch(() => ({}));
        if (!r.ok) throw new Error(j.error || r.statusText);
        rec.fresh.add(j.name);
        rec.open.add(j.name);
        WA.toast(j.status === 'same' ? `${j.name}: 이미 올린 기록입니다.` : `${j.name}: 올렸습니다 · 점검 ${j.check.verdict}`);
      } catch (e) { WA.toast(`${f.name}: 올리지 못했습니다 — ${e.message}`); }
    }
    await WA.loadRecordings();
    WA.loadSources();                                // 곡 만들기 목록에도 바로 나오게
  }

  // ---------------------------------------------------------------- 화면
  WA.views.make = {
    show(opts) {
      const tab = WA.setTab('makeTabs', opts.tab || WA.views.make.tab || 'songs');
      WA.views.make.tab = tab;
      if (tab === 'records') WA.loadRecordings(); else if (!state.sources.day) WA.loadSources(); else renderSources();
    },
  };
  WA.bindMake = () => {
    $('makeTabs').querySelectorAll('button').forEach((b) => b.addEventListener('click', () => WA.show('make', { tab: b.dataset.tab })));
    $('scopeSeg').querySelectorAll('button').forEach((b) => b.addEventListener('click', () => { setScope(b.dataset.scope); state.target = null; renderSources(); }));
    $('btnMake').addEventListener('click', makeAlbum);
    $('recFile').addEventListener('change', (e) => { uploadRecordings(e.target.files); e.target.value = ''; });
    const drop = $('recDrop');
    drop.addEventListener('dragover', (e) => { e.preventDefault(); drop.classList.add('over'); });
    drop.addEventListener('dragleave', () => drop.classList.remove('over'));
    drop.addEventListener('drop', (e) => { e.preventDefault(); drop.classList.remove('over'); uploadRecordings(e.dataTransfer.files); });
  };
})(window.WA = window.WA || {});
