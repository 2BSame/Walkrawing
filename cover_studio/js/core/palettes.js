/* 색 팔레트와 색 도구
 *
 * 팔레트 하나 = 배경 2색(bg) + 그림 5색(ink) + 글자색(text).
 * 레이어의 색은 '#rrggbb' 또는 팔레트 자리('p:bg0', 'p:ink2', 'p:text')로 저장한다.
 * 팔레트 자리로 저장하면 팔레트만 바꿔도 그림 전체 색이 같이 바뀐다.
 * 팔레트를 추가하려면 PALETTES 에 한 줄을 더하면 된다.
 */
(function (WC) {
  'use strict';

  const PALETTES = [
    // 휴대폰 앱과 같은 색: 숯색 바탕 + 금색 · 연한 금색 · 흰 점(walk_recorder Ui.kt의 C.DOTS)
    { id: 'app', name: '앱 색(숯·금)', bg: ['#282623', '#1e1d1b'], ink: ['#e09a3a', '#ebc277', '#e9e6df', '#a39a8a', '#c9853a'], text: '#f4ecdc' },
    { id: 'dawn', name: '새벽', bg: ['#26315a', '#e9a28f'], ink: ['#fde2c8', '#f6b89a', '#e98a8a', '#b689c0', '#8fa6d8'], text: '#fff6ee' },
    { id: 'noon', name: '한낮', bg: ['#f4efe6', '#dfe9f0'], ink: ['#1f4e79', '#2f7fb5', '#e4572e', '#f3a712', '#29335c'], text: '#1b1b1b' },
    { id: 'sunset', name: '노을', bg: ['#2b1638', '#f26b38'], ink: ['#ffd166', '#ff9f43', '#ef476f', '#c33c8f', '#7b2d8b'], text: '#fff1e0' },
    { id: 'night', name: '밤거리', bg: ['#0b0f1a', '#1c2340'], ink: ['#5ef2ff', '#7a7cff', '#ff5ec4', '#ffe45e', '#4dffa6'], text: '#e8ecff' },
    { id: 'forest', name: '숲길', bg: ['#e9e4d4', '#c9d3b8'], ink: ['#2f4a3a', '#5b7f4e', '#a3b86c', '#d9a441', '#8a5a44'], text: '#1f2a22' },
    { id: 'paper', name: '종이와 먹', bg: ['#f3efe6', '#e8e1d2'], ink: ['#111111', '#3a3a3a', '#6b6b6b', '#c0392b', '#1d3557'], text: '#111111' },
    { id: 'mono', name: '흑백', bg: ['#101010', '#222222'], ink: ['#f5f5f5', '#cfcfcf', '#9a9a9a', '#6a6a6a', '#ffffff'], text: '#f5f5f5' },
    { id: 'sea', name: '바다', bg: ['#03256c', '#06bee1'], ink: ['#ffffff', '#b8f3ff', '#7ee8fa', '#ffd23f', '#ee4266'], text: '#ffffff' },
    { id: 'candy', name: '사탕', bg: ['#ffe5ec', '#cdeffd'], ink: ['#ff5d8f', '#ffb703', '#3a86ff', '#8338ec', '#06d6a0'], text: '#2b2d42' },
    { id: 'rust', name: '녹슨 철', bg: ['#1d1a16', '#3b2f25'], ink: ['#e76f51', '#f4a261', '#e9c46a', '#2a9d8f', '#d8d1c3'], text: '#f1e9dc' },
  ];

  // 기록 시작 시각으로 고르는 '자동' 팔레트. 시간대 → 팔레트
  function autoPaletteId(data) {
    const h = WC.format.startHour(data);
    if (h == null) return 'noon';
    if (h >= 4 && h < 8) return 'dawn';
    if (h >= 8 && h < 16) return (data && data.stats && data.stats.energy > 0.62) ? 'candy' : 'noon';
    if (h >= 16 && h < 20) return 'sunset';
    return 'night';
  }

  function getPalette(doc, data) {
    if (doc.palette === 'custom' && doc.customPalette) return doc.customPalette;
    const id = doc.palette === 'auto' || !doc.palette ? autoPaletteId(data) : doc.palette;
    return PALETTES.find((p) => p.id === id) || PALETTES[1];
  }

  // ---------------- 색 계산
  function hexToRgb(h) {
    h = (h || '#000').replace('#', '');
    if (h.length === 3) h = h.split('').map((c) => c + c).join('');
    const n = parseInt(h.slice(0, 6), 16);
    return [(n >> 16) & 255, (n >> 8) & 255, n & 255];
  }
  function rgbToHex(r, g, b) {
    const c = (v) => Math.max(0, Math.min(255, Math.round(v))).toString(16).padStart(2, '0');
    return '#' + c(r) + c(g) + c(b);
  }
  function mix(a, b, t) {
    const A = hexToRgb(a), B = hexToRgb(b);
    return rgbToHex(A[0] + (B[0] - A[0]) * t, A[1] + (B[1] - A[1]) * t, A[2] + (B[2] - A[2]) * t);
  }
  function gradient(colors, t) {
    if (!colors.length) return '#000000';
    if (colors.length === 1) return colors[0];
    t = Math.max(0, Math.min(1, Number.isFinite(t) ? t : 0));
    const p = t * (colors.length - 1), i = Math.min(colors.length - 2, Math.floor(p));
    return mix(colors[i], colors[i + 1], p - i);
  }
  function rgba(hex, a) {
    const [r, g, b] = hexToRgb(hex);
    return `rgba(${r},${g},${b},${a})`;
  }
  function luminance(hex) {
    const [r, g, b] = hexToRgb(hex).map((v) => {
      v /= 255;
      return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    });
    return 0.2126 * r + 0.7152 * g + 0.0722 * b;
  }

  // 'p:ink2' 같은 팔레트 자리를 실제 색으로
  function resolve(value, pal) {
    if (!value) return '#000000';
    if (value.startsWith('p:')) {
      const k = value.slice(2);
      if (k === 'text') return pal.text;
      if (k.startsWith('bg')) return pal.bg[+k.slice(2)] || pal.bg[0];
      if (k.startsWith('ink')) return pal.ink[+k.slice(3)] || pal.ink[0];
    }
    return value;
  }

  // 팔레트 자리 목록(색 고르기 칸에 보여 줄 순서)
  const SLOTS = ['p:bg0', 'p:bg1', 'p:ink0', 'p:ink1', 'p:ink2', 'p:ink3', 'p:ink4', 'p:text'];

  WC.palettes = { PALETTES, SLOTS, getPalette, autoPaletteId };
  WC.color = { hexToRgb, rgbToHex, mix, gradient, rgba, luminance, resolve };
})(window.WC = window.WC || {});
