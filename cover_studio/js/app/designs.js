/* 디자인 7가지: 고른 것(디자인·색·제목·기록 칸)을 그릴 레이어 목록으로 바꾼다.
 *
 * 입력: sel(고른 것), data(하루: 그날 기록을 이어 붙인 하루 — period.mergeDay), P(주간·월간 묶음), parts(그 기간의 기록들, 시간순)
 *
 * 디자인마다 기록을 다루는 방식이 다르다(2026-11-22 사용자 지시):
 *  - 포스터 · 흐름: 기록마다 길을 따로, 겹치지 않게 칸을 나눠 펼친다(기록이 하나면 화면 가득)
 *  - 레코드 · 줄무늬: 하루 전체(기록들을 이어 붙임). 주간·월간은 하루 = 한 띠 / 한 칸
 *  - 능선: 기록마다 갈래를 나눈다. 주간·월간은 하루 = 한 줄
 *  - 달력: 주간·월간 전용. 하루 한 칸에 그날 걸은 길
 *  - 붓 자국: 걸음을 붓으로 찍은 자국. 하루 = 기록마다 한 줄, 주간 = 하루 한 줄, 월간 = 한 주 한 줄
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

  // 기록마다 칸 하나씩, 겹치지 않게 펼친다. 칸이 가장 커지는 열 수를 고르고, 마지막 줄은 가운데로.
  // 칸 안에서는 스타일이 1000×1000에 그리듯 그리고, 칸 크기만큼 줄인다.
  function spread(prefix, style, params, parts, top, bottom) {
    const n = parts.length, W = 880, H = Math.max(100, bottom - top);
    let best = null;
    for (let cols = 1; cols <= n; cols++) {
      const rows = Math.ceil(n / cols), cell = Math.min(W / cols, H / rows);
      if (!best || cell > best.cell + 0.01) best = { cols, rows, cell };
    }
    const { cols, rows, cell } = best;
    const y0 = top + (H - rows * cell) / 2;
    return parts.map((d, i) => {
      const row = Math.floor(i / cols), col = i % cols;
      const inRow = Math.min(cols, n - row * cols);
      const cx = 500 - inRow * cell / 2 + (col + 0.5) * cell, cy = y0 + (row + 0.5) * cell;
      return {
        id: `${prefix}-${d.id}`, type: 'viz', style, recordId: d.id,
        params: Object.assign(WC.defaultParams(style), params(cell)),
        transform: { x: cx - 500, y: cy - 500, s: cell / 1000, r: 0 },
      };
    });
  }

  const DESIGNS = [
    {
      id: 'poster', name: '포스터', desc: '걸은 길을 겹선으로, 기록마다 펼쳐서', descDays: '그동안 걸은 길을 하나씩 펼쳐서',
      build(c) {
        const b = bottomBlock(c, { bottom: 60, titleSize: 64 });
        const L = [bg('poster-bg', { mode: 'linear', angle: 160 })];
        if (c.P) {
          // 주간·월간: 칸을 나누지 않고 날마다 걸은 길 모양을 빈 곳에 끼워 채운다(days_pack.js)
          L.push(days('poster-pack', 'days_pack', { frame: [60, 50, 940, b.artBottom] }, tf(500, 500)));
        } else if (c.parts.length > 1) {
          // 하루에 기록이 여럿: 떨어뜨려 펼치지 않고 서로 맞물려 가까이 붙인다(days_pack, 기록마다 색, 2026-11-23 사용자 지시)
          L.push(days('poster-pack-day', 'days_pack', { frame: [60, 50, 940, b.artBottom], recordIds: c.parts.map((d) => d.id) }, tf(500, 500)));
        } else {
          L.push(viz('poster-route', 'route', { width: 10, echo: 4, echoGap: 11, echoFade: 0.6, marks: 'ends', margin: 0.14 }, fitInto(40, b.artBottom, 740)));
        }
        if (c.hasTitle) L.push(title('poster-title', {}, 60, b.titleY));
        if (c.statRows) L.push(stats('poster-stats', c.keys, {}, 60, b.statsY));
        return { layers: L, effects: { grain: 0.15 } };
      },
    },
    {
      id: 'record', name: '레코드', desc: '그날 변화가 가장 큰 걸음을 레코드 홈처럼', descDays: '하루가 홈 한 띠(그날 변화가 가장 큰 걸음), 바깥이 첫날',
      build(c) {
        const b = bottomBlock(Object.assign({}, c, { hasTitle: false }), { bottom: 60, titleSize: 0 });  // 제목은 위쪽
        // 하루 중 변화가 가장 큰 기록 하나만 감는다(기록이 하나면 그 기록)
        const pick = c.parts.length > 1 ? WC.period.mostVaried(c.parts) : null;
        const src = pick || c.data;
        // 한 바퀴 ≈ 55초(30초 → 40초 → 55초: 홈이 촘촘하다는 사용자 의견, 2026-11-22)
        const turns = src ? Math.round(WC.clamp(src.duration / 55, 6, 24)) : 16;
        const top = c.hasTitle ? 130 : 50;
        const disc = viz('record-disc', 'record', { turns, outer: 0.42, inner: 0.15, colorMode: 'segment' }, fitInto(top, b.artBottom, 880));
        if (pick) { disc.recordId = pick.id; disc.id = `record-disc-${pick.id}`; }
        const L = [bg('record-bg', { mode: 'solid' }),
          c.P ? days('record-days', 'days_record', {}, fitInto(top, b.artBottom, 880)) : disc];
        if (c.hasTitle) L.push(title('record-title', { size: 46, weight: 700, maxWidth: 880 }, 60, 75));
        if (c.statRows) L.push(stats('record-stats', c.keys, { align: 'center' }, 500, b.statsY));
        return { layers: L, effects: { grain: 0.12, vignette: 0.25 } };
      },
    },
    {
      id: 'ridge', name: '능선', desc: '기록마다 갈래, 걸음마다 봉우리', descDays: '하루가 한 줄, 걸음마다 봉우리',
      build(c) {
        const b = bottomBlock(Object.assign({}, c, { hasTitle: false }), { bottom: 60, titleSize: 0 });  // 제목은 위쪽
        const top = c.hasTitle ? 140 : 40;
        const L = [bg('ridge-bg', { mode: 'solid' }),
          c.P ? days('ridge-days', 'days_ridge', {}, fitInto(top, b.artBottom, 800))
            : viz('ridge-lines', 'ridge', { rows: c.parts.length > 1 ? 42 : 36, height: 60, colorMode: c.parts.length > 1 ? 'segment' : 'time', fillColor: 'p:bg0', margin: 0.14 }, fitInto(top, b.artBottom, 760))];
        if (c.hasTitle) L.push(title('ridge-title', { size: 58, align: 'center', spacing: 0.06 }, 500, 80));
        if (c.statRows) L.push(stats('ridge-stats', c.keys, { align: 'center' }, 500, b.statsY));
        return { layers: L, effects: { grain: 0.1 } };
      },
    },
    {
      id: 'flow', name: '흐름', desc: '걸은 길을 따라 흐르는 선, 기록마다 펼쳐서', descDays: '그동안 걸은 길마다 흐르는 선',
      build(c) {
        const b = bottomBlock(c, { bottom: 60, titleSize: 64 });
        const L = [bg('flow-bg', { mode: 'mesh', blobs: 7, blobSize: 0.6, blobAlpha: 0.55 })];
        if (c.parts.length > 1) {
          L.push(...spread('flow', 'flow', (cell) => ({ lines: Math.round(WC.clamp(900 * cell / 1000, 160, 800)), length: 80, alpha: 0.6, margin: 0.12, spread: 20, clip: true, width: Math.min(3, 0.8 * Math.pow(1000 / cell, 0.7)) }), c.parts, 30, b.artBottom));
        } else {
          L.push(viz('flow-lines', 'flow', { lines: 800, length: 90, alpha: 0.5, margin: 0.16 }, fitInto(30, b.artBottom, 720)));
        }
        if (c.hasTitle) L.push(title('flow-title', { font: 'serif', weight: 700, align: 'center' }, 500, b.titleY));
        if (c.statRows) L.push(stats('flow-stats', c.keys, { align: 'center' }, 500, b.statsY));
        return { layers: L, effects: { grain: 0.3, vignette: 0.2 } };
      },
    },
    {
      id: 'stripes', name: '줄무늬', desc: '하루 걸음 빠르기 줄무늬, 테두리 액자', descDays: '하루가 한 칸, 테두리 액자',
      build(c) {
        // 액자처럼 둘레에 여백을 두고, 아래 여백에 제목과 기록 칸을 넣는다
        const b = bottomBlock(c, { bottom: 60, titleSize: 56 });
        const frameBottom = c.statRows || c.hasTitle ? b.artBottom + 10 : 940;
        const L = [bg('stripes-bg', { mode: 'solid' }),
          c.P ? days('stripes-days', 'days_stripes', { frame: [60, 60, 940, frameBottom], border: 3 }, tf(500, 500))
            : viz('stripes-art', 'stripes', { layout: 'vertical', count: 90, colorMode: 'cadence', frame: [60, 60, 940, frameBottom], border: 3, borderColor: 'p:text' }, tf(500, 500))];
        if (c.hasTitle) L.push(title('stripes-title', { size: 56, maxWidth: 880 }, 60, b.titleY));
        if (c.statRows) L.push(stats('stripes-stats', c.keys, {}, 60, b.statsY));
        return { layers: L, effects: { grain: 0.15, paper: 0.3 } };
      },
    },
    {
      id: 'calendar', name: '달력', desc: '', descDays: '하루 한 칸, 걸은 길 달력', modes: ['week', 'month'],
      build(c) {
        const b = bottomBlock(c, { bottom: 60, titleSize: 64 });
        const L = [bg('calendar-bg', { mode: 'solid' }),
          days('calendar-days', 'days_route', {}, fitInto(40, b.artBottom, calendarHeight(c.P)))];
        if (c.hasTitle) L.push(title('calendar-title', {}, 60, b.titleY));
        if (c.statRows) L.push(stats('calendar-stats', c.keys, {}, 60, b.statsY));
        return { layers: L, effects: { grain: 0.12, paper: 0.25 } };
      },
    },
    {
      // 휴대폰 앱의 앨범 표지(점 나선)와 같은 모양. 색 '자동'이면 앱 색(숯·금)으로 칠한다.
      id: 'spiral', name: '점 나선', desc: '앱 표지처럼, 걸음을 점으로 모은 나선', descDays: '앱 표지처럼, 그동안의 걸음을 점으로 모은 나선', autoPalette: 'app',
      build(c) {
        const b = bottomBlock(c, { bottom: 60, titleSize: 72 });
        const L = [bg('spiral-bg', { mode: 'solid', c1: 'p:bg0' }),
          { id: 'spiral-dots', type: 'spiral', params: {}, transform: fitInto(40, b.artBottom, 860) }];
        if (c.hasTitle) L.push(title('spiral-title', { size: 72, weight: 900 }, 60, b.titleY));
        if (c.statRows) L.push(stats('spiral-stats', c.keys, {}, 60, b.statsY));
        return { layers: L, effects: { grain: 0.08 } };
      },
    },
    {
      id: 'brush', name: '붓 자국', desc: '걸음을 붓으로 찍은 자국, 기록마다 한 줄', descDays: '걸음을 붓으로 찍은 자국, 하루(월간은 한 주) 한 줄',
      build(c) {
        const b = bottomBlock(c, { bottom: 60, titleSize: 56 });
        const L = [bg('brush-bg', { mode: 'solid' }),
          { id: 'brush-marks', type: 'brush', params: { margin: 0.07, marks: 36 }, transform: fitInto(30, b.artBottom, 1000) }];
        if (c.hasTitle) L.push(title('brush-title', { size: 56, weight: 700, font: 'serif', maxWidth: 880 }, 60, b.titleY));
        if (c.statRows) L.push(stats('brush-stats', c.keys, {}, 60, b.statsY));
        return { layers: L, effects: { paper: 0.45, grain: 0.1 } };
      },
    },
  ];

  const available = (d, mode) => !d.modes || d.modes.includes(mode);

  // 기록 날짜로 기본 제목: "11월 17일, 하루 걸음"
  function defaultTitle(data) {
    const p = WC.format.dateParts(data);
    if (!p) return '하루 걸음';
    return `${+p.m}월 ${+p.d}일, 하루 걸음`;
  }

  // sel: 고른 것. data: 하루(하루 모드). P: 기간 묶음(주간·월간). parts: 그 하루·기간의 기록들(시간순)
  function buildDoc(sel, data, P, parts) {
    const mode = P ? P.kind : 'day';
    let d = DESIGNS.find((x) => x.id === sel.design && available(x, mode)) || DESIGNS[0];
    parts = parts || (P ? P.slots.flatMap((s) => s.records) : data ? [data] : []);
    const meta = { title: sel.title == null ? (P ? P.title : defaultTitle(data)) : sel.title, genre: sel.genre };
    const keys = (P ? sel.keysPeriod : sel.keys) || [];
    const n = P ? WC.format.periodItems(P, keys).length : WC.format.statItems(data, meta, keys).length;
    const cols = Math.min(4, n <= 4 ? n : Math.ceil(n / 2));   // layers.js 의 renderStats 와 같은 규칙
    const ctx = { data: P ? null : data, P: P || null, parts, keys, hasTitle: !!meta.title.trim(), statRows: n ? Math.ceil(n / cols) : 0 };
    const b = d.build(ctx);
    return {
      palette: (!sel.palette || sel.palette === 'auto') && d.autoPalette ? d.autoPalette : (sel.palette || 'auto'),
      customPalette: null,
      meta,
      layers: b.layers,
      effects: Object.assign({ glow: 0, duotone: 0, paper: 0, grain: 0, vignette: 0, seed: 1 }, b.effects),
    };
  }

  WC.designs = { DESIGNS, buildDoc, defaultTitle, available };
})(window.WC = window.WC || {});
