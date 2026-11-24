/* 설정: 동시에 만들 곡 수 · 가짜 기록 보기 · 폰에서 열기 · 앱 설치/바로가기 · 저장 공간 · 앱 끄기.
 * 값은 서버의 library/settings.json에 둔다(곡 만들기 프로세스도 같은 값을 쓴다).
 */
(function (WA) {
  'use strict';
  const { $, state, api } = WA;
  let installEvent = null;
  window.addEventListener('beforeinstallprompt', (e) => { e.preventDefault(); installEvent = e; updateInstall(); });
  window.addEventListener('appinstalled', () => { installEvent = null; WA.toast('앱을 설치했습니다. 시작 메뉴·바탕화면에서 Walkrawing으로 열 수 있습니다.'); updateInstall(); });
  const standalone = () => window.matchMedia('(display-mode: standalone)').matches;

  function updateInstall() {
    $('btnInstall').disabled = !installEvent;
    $('setInstallHint').textContent = standalone() ? '지금 앱 창으로 열려 있습니다.'
      : installEvent ? '이 PC에 Walkrawing을 앱으로 설치합니다(작업 표시줄·시작 메뉴에서 앱 창으로 열림).'
        : '이미 설치했거나 이 브라우저가 설치를 지원하지 않습니다. Edge·Chrome 주소창 오른쪽의 앱 설치 아이콘을 쓰세요.';
  }
  WA.loadSettings = async () => {
    try { Object.assign(state.settings, await api('/api/settings')); } catch (e) { /* 기본값 */ }
    return state.settings;
  };
  async function render() {
    const s = await WA.loadSettings();
    $('setWorkers').value = String(s.workers);
    $('setDemo').checked = !!s.demo;
    $('setCode').textContent = s.phone_code || '이 PC에서만 보임';
    const lan = s.lan || {};
    $('setLan').textContent = lan.lan && lan.urls && lan.urls.length
      ? `같은 와이파이의 폰 앱이 이 PC를 찾을 수 있습니다. 폰 브라우저로는 ${lan.urls.map((u) => `${u}?code=${s.phone_code || '연결코드'}`).join(' 또는 ')} 를 엽니다.`
      : 'PC에서 "launch.py --lan"(또는 server.py --lan)으로 켜면 같은 와이파이의 폰 브라우저로 열 수 있습니다. 지금은 이 PC에서만 열립니다.';
    const st = s.storage || {};
    $('setStorage').textContent = `앨범 ${st.albums || 0}개(곡 ${st.tracks || 0}개) · 나만의 보관함 ${st.mine || 0}개(곡 ${st.mine_songs || 0}개) · ${WA.fmt.bytes(st.bytes || 0)} 사용(walkrawing_app/library)`;
    updateInstall();
  }
  async function save(changes) {
    try { Object.assign(state.settings, await WA.post('/api/settings', changes)); WA.toast('설정을 바꿨습니다.'); } catch (e) { WA.toast('바꾸지 못했습니다: ' + e.message); }
  }
  WA.views.settings = { show: render };
  WA.bindSettings = () => {
    $('setWorkers').addEventListener('change', (e) => save({ workers: Number(e.target.value) }));
    $('setDemo').addEventListener('change', async (e) => { await save({ demo: e.target.checked }); state.sources = {}; state.target = null; });
    $('btnInstall').addEventListener('click', async () => { if (!installEvent) return; installEvent.prompt(); await installEvent.userChoice; installEvent = null; updateInstall(); });
    $('btnShortcut').addEventListener('click', async () => {
      try { const r = await WA.post('/api/shortcut'); WA.toast(r.made.length ? `바로가기를 만들었습니다(${r.made.length}곳).` : '바로가기를 만들 곳을 찾지 못했습니다.'); } catch (e) { WA.toast('만들지 못했습니다: ' + e.message); }
    });
    $('btnQuit').addEventListener('click', async () => {
      if (!await WA.confirm('앱을 끌까요?', '뒤에서 돌던 서버까지 끕니다. 다시 열려면 바탕화면·시작 메뉴의 Walkrawing을 누르세요.', '앱 끄기', true)) return;
      try { await WA.post('/api/shutdown'); } catch (e) { /* 꺼지면서 끊길 수 있음 */ }
      document.body.innerHTML = '<div style="height:100vh;display:grid;place-items:center;color:#a8a8a8;font-family:Malgun Gothic,sans-serif">Walkrawing을 껐습니다. 이 창을 닫아도 됩니다.</div>';
      setTimeout(() => window.close(), 800);
    });
  };
})(window.WA = window.WA || {});
