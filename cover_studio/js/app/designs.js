/* 디자인 5가지: 고른 것(디자인·색·제목·기록 칸)을 그릴 레이어 목록으로 바꾼다.
 *
 * 고른 것 sel = { design, palette, title, keys(기록 칸), genre }
 * 디자인마다 그림 자리, 제목 자리, 기록 칸 자리가 정해져 있고, 제목·기록 칸이 없으면 그림이 그만큼 커진다.
 * 디자인을 고치거나 더하려면 DESIGNS 의 build 를 고친다(좌표는 1000×1000).
 */
(function (WC) {
  'use strict';

  const STAT_ROW_H = 15 * 1.5 + 30 * 1.05, STAT_GAP = 18;

  // 아래쪽에 제목과 기록 칸을 쌓고, 남는 위쪽을 그림 자리로 돌려준다
  function bottomBlock(ctx, o) {
    let y = 1000 - o.bottom;
    const out = {};
    if (ctx.statRows) {
      const h = ctx.statRows * STAT_ROW_H + (ctx.statRows - 1) * STAT_GAP;
      out.statsY = y - h / 2;
      y -= h + (ctx.hasTitle ? 30 : 0);
    }
    if (ctx.hasTitle) {
      out.titleY = y - o.titleSize / 2;
      y -= o.titleSize;
    }
    out.artBottom = ctx.statRows || ctx.hasTitle ? y - 40 : 1000 - o.bottom;
    return out;
  }

  // 그림(기본 크기 boxSize, 가운데 500)을 [top, bottom] 세로 칸에 맞추는 변환
  function fitInto(top, bottom, boxSize) {
    const s = Math.min(1, (bottom - top) / boxSize);
    return { x: 0, y: (top + bottom) / 2 - 500, s, r: 0 };
  }

  // 걸은 길 달력의 실제 높이(days_route.js와 같은 계산): 주간 4×2칸, 월간은 요일 머리 + 주 수만큼
  function calendarHeight(P) {
    const W = 1000 * (1 - 2 * 0.06);
    if (P.kind === 'week') return Math.min(W / 4, W / 2) * 2 + 20;
    const rows = Math.ceil((P.lead + P.slots.length) / 7);
    return Math.min(W / 7, W / (rows + 0.3)) * (rows + 0.3) + 20;
  }

  // 문서 좌표 (x, y)에 정렬점을 두는 변환(레이어는 가운데 500,500 기준으로 그려진다)
  const tf = (x, y) => ({ x: (x == null ? 500 : x) - 500, y: (y == null ? 500 : y) - 500, s: 1, r: 0 });
  const bg = (id, o) => Object.assign({ id, type: 'background', mode: 'solid', c1: 'p:bg0', c2: 'p:bg1', angle: 160 }, o);
  const viz = (id, style, params, transform) => ({ id, type: 'viz', style, params: Object.assign(WC.defaultParams(style), params), transform });
  const title = (id, o, x, y) => Object.assign({ id, type: 'text', text: '{title}', font: 'sans', weight: 900, size: 64, color: 'p:text', align: 'left', spacing: 0, lineHeight: 1.15, maxWidth: 880, transform: tf(x, y) }, o);
  const days = (id, style, params, transform) => ({ id, type: 'days', style, params: Object.assign(WC.defaultDayParams(style), params), transform });
  const stats = (id, keys, o, x, y) => Object.assign({ id, type: 'stats', keys, width: 880, align: 'left', cols: 4, labelSize: 15, valueSize: 30, color: 'p:text', transform: tf(x, y) }, o);

  const DESIGNS = [
    {
      id: 'poster', name: '포스터', desc: '걸은 길을 겹선으로', descDays: '하루 한 칸, 걸은 길 달력',
      build(c) {
        const b = bottomBlock(c, { bottom: 60, titleSize: 64 });
        const L = [bg('poster-bg', { mode: 'linear', angle: 160 }),
          c.P ? days('poster-cal', 'days_route', {}, fitInto(40, b.artBottom, calendarHeight(c.P))) : viz('poster-route', 'route', { width: 10, echo: 4, echoGap: 11, echoFade: 0.6, marks: 'ends', margin: 0.14 }, fitInto(40, b.artBottom, 740))];
        if (c.hasTitle) L.push(title('poster-title', {}, 60, b.titleY));
        if (c.statRows) L.push(stats('poster-stats', c.keys, {}, 60, b.statsY));
        return { layers: L, effects: { grain: 0.15 } };
      },
    },
    {
      id: 'record', name: '레코드', desc: '걸음 흔들림을 레코드 홈처럼', descDays: '하루가 홈 한 띠, 바깥이 첫날',
      build(c) {
        const b = bottomBlock(Object.assign({}, c, { hasTitle: false }), { bottom: 60, titleSize: 0 });  // 제목은 위쪽
        const turns = c.data ? Math.round(WC.clamp(c.data.duration / 30, 8, 36)) : 30;
        const top = c.hasTitle ? 130 : 50;
        const L = [bg('record-bg', { mode: 'solid' }),
          c.P ? days('record-days', 'days_record', {}, fitInto(top, b.artBottom, 880)) : viz('record-disc', 'record', { turns, outer: 0.42, inner: 0.15, colorMode: 'segment' }, fitInto(top, b.artBottom, 880))];
        if (c.hasTitle) L.push(title('record-title', { size: 46, weight: 700, maxWidth: 880 }, 60, 75));
        if (c.statRows) L.push(stats('record-stats', c.keys, { align: 'center' }, 500, b.statsY));
        return { layers: L, effects: { grain: 0.12, vignette: 0.25 } };
      },
    },
    {
      id: 'ridge', name: '능선', desc: '걸음마다 봉우리, 뛴 곳이 높다', descDays: '하루가 한 줄, 걸음마다 봉우리',
      build(c) {
        const b = bottomBlock(Object.assign({}, c, { hasTitle: false }), { bottom: 60, titleSize: 0 });  // 제목은 위쪽
        const top = c.hasTitle ? 140 : 40;
        const L = [bg('ridge-bg', { mode: 'solid' }),
          c.P ? days('ridge-days', 'days_ridge', {}, fitInto(top, b.artBottom, 800)) : viz('ridge-lines', 'ridge', { rows: 36, height: 60, colorMode: 'time', fillColor: 'p:bg0', margin: 0.14 }, fitInto(top, b.artBottom, 760))];
        if (c.hasTitle) L.push(title('ridge-title', { size: 58, align: 'center', spacing: 0.06 }, 500, 80));
        if (c.statRows) L.push(stats('ridge-stats', c.keys, { align: 'center' }, 500, b.statsY));
        return { layers: L, effects: { grain: 0.1 } };
      },
    },
    {
      id: 'flow', name: '흐름', desc: '걸은 길을 따라 흐르는 선', descDays: '그동안 걸은 길을 한 지도에',
      build(c) {
        const b = bottomBlock(c, { bottom: 60, titleSize: 64 });
        const L = [bg('flow-bg', { mode: 'mesh', blobs: 7, blobSize: 0.6, blobAlpha: 0.55 }),
          c.P ? days('flow-days', 'days_flow', {}, fitInto(30, b.artBottom, 720)) : viz('flow-lines', 'flow', { lines: 800, length: 90, alpha: 0.5, margin: 0.16 }, fitInto(30, b.artBottom, 720))];
        if (c.hasTitle) L.push(title('flow-title', { font: 'serif', weight: 700, align: 'center' }, 500, b.titleY));
        if (c.statRows) L.push(stats('flow-stats', c.keys, { align: 'center' }, 500, b.statsY));
        return { layers: L, effects: { grain: 0.3, vignette: 0.2 } };
      },
    },
    {
      id: 'stripes', name: '줄무늬', desc: '걸음 빠르기 줄무늬, 테두리 액자', descDays: '하루가 한 칸, 테두리 액자',
      build(c) {
        // 액자처럼 둘레에 여백을 두고, 아래 여백에 제목과 기록 칸을 넣는다
        const b = bottomBlock(c, { bottom: 60, titleSize: 56 });
        const frameBottom = c.statRows || c.hasTitle ? b.artBottom + 10 : 940;
        const L = [bg('stripes-bg', { mode: 'solid' }),
          c.P ? days('stripes-days', 'days_stripes', { frame: [60, 60, 940, frameBottom], border: 3 }, tf(500, 500)) : viz('stripes-art', 'stripes', { layout: 'vertical', count: 90, colorMode: 'cadence', frame: [60, 60, 940, frameBottom], border: 3, borderColor: 'p:text' }, tf(500, 500))];
        if (c.hasTitle) L.push(title('stripes-title', { size: 56, maxWidth: 880 }, 60, b.titleY));
        if (c.statRows) L.push(stats('stripes-stats', c.keys, {}, 60, b.statsY));
        return { layers: L, effects: { grain: 0.15, paper: 0.3 } };
      },
    },
  ];

  // 기록 날짜로 기본 제목: "11월 17일, 하루 걸음"
  function defaultTitle(data) {
    const p = WC.format.dateParts(data);
    if (!p) return '하루 걸음';
    return `${+p.m}월 ${+p.d}일, 하루 걸음`;
  }

  // sel: 고른 것. data: 하루 기록(하루 모드). P: 기간 묶음(주간·월간 모드, js/core/period.js)
  function buildDoc(sel, data, P) {
    const d = DESIGNS.find((x) => x.id === sel.design) || DESIGNS[0];
    const meta = { title: sel.title == null ? (P ? P.title : defaultTitle(data)) : sel.title, genre: sel.genre };
    const keys = (P ? sel.keysPeriod : sel.keys) || [];
    const n = P ? WC.format.periodItems(P, keys).length : WC.format.statItems(data, meta, keys).length;
    const cols = Math.min(4, n <= 4 ? n : Math.ceil(n / 2));   // layers.js 의 renderStats 와 같은 규칙
    const ctx = { data: P ? null : data, P: P || null, keys, hasTitle: !!meta.title.trim(), statRows: n ? Math.ceil(n / cols) : 0 };
    const b = d.build(ctx);
    return {
      palette: sel.palette || 'auto',
      customPalette: null,
      meta,
      layers: b.layers,
      effects: Object.assign({ glow: 0, duotone: 0, paper: 0, grain: 0, vignette: 0, seed: 1 }, b.effects),
    };
  }

  WC.designs = { DESIGNS, buildDoc, defaultTitle };
})(window.WC = window.WC || {});
