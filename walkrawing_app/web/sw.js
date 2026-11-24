/* Walkrawing 서비스 워커(설치형 웹앱용).
 * 화면·곡은 늘 서버에서 새로 받는다(캐시하지 않음: 고친 화면이 바로 보이고, 곡은 PC 서버에 있으므로).
 * 하는 일은 하나: 앱 창을 열었는데 서버가 꺼져 있으면 빈 오류 화면 대신 다시 여는 방법을 보여 준다.
 */
const OFFLINE = `<!doctype html><html lang="ko"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Walkrawing</title><body style="margin:0;height:100vh;display:grid;place-items:center;background:#0f0f0f;color:#f1f1f1;font-family:'Malgun Gothic',system-ui,sans-serif">
<div style="max-width:440px;padding:24px;line-height:1.7"><h2 style="margin:0 0 8px">Walkrawing 서버가 꺼져 있어요</h2>
<p style="color:#a8a8a8;margin:0 0 18px">바탕화면이나 시작 메뉴의 <b>Walkrawing</b> 바로가기로 다시 열면 서버가 함께 켜집니다.
폰이라면 PC에서 서버가 <code>--lan</code>으로 켜져 있어야 합니다.</p>
<button onclick="location.reload()" style="font:inherit;padding:10px 22px;border-radius:20px;border:0;background:#f1f1f1;color:#111;font-weight:700;cursor:pointer">다시 시도</button></div></body></html>`;

self.addEventListener('install', () => self.skipWaiting());
self.addEventListener('activate', (e) => e.waitUntil(self.clients.claim()));
self.addEventListener('fetch', (e) => {
  if (e.request.mode !== 'navigate') return;          // 화면 이동만 맡고 나머지(API·곡·그림)는 그대로 서버로
  e.respondWith(fetch(e.request).catch(() => new Response(OFFLINE, { headers: { 'Content-Type': 'text/html; charset=utf-8' } })));
});
