/* 레이어 종류별 그리기: 배경, 시각화, 글자(제목), 기록 칸(걸음 데이터)
 *
 * 모든 그리기는 1000×1000 문서 좌표 기준이다. 렌더러가 크기(미리보기 / 3000px 저장)에 맞춰 늘린다.
 * Kotlin(Android Canvas)으로 옮길 때 이 파일의 함수들이 그대로 onDraw 안의 코드가 된다.
 */
(function (WC) {
  'use strict';
  const C = () => WC.color;

  // 글꼴: 이름 → CSS 글꼴 (앞 글꼴이 없으면 뒤 글꼴로)
  WC.FONTS = {
    sans: '"Noto Sans KR", "Malgun Gothic", sans-serif',
    serif: '"Noto Serif KR", "Batang", serif',
    black: '"Black Han Sans", "Noto Sans KR", "Malgun Gothic", sans-serif',
  };

  // ---------------------------------------------------------------- 배경
  function renderBackground(ctx, L, env) {
    const pal = env.pal;
    const c1 = C().resolve(L.c1, pal), c2 = C().resolve(L.c2, pal);
    if (L.mode === 'solid') {
      ctx.fillStyle = c1;
    } else if (L.mode === 'radial') {
      const g = ctx.createRadialGradient(500, 500, 0, 500, 500, 720);
      g.addColorStop(0, c2); g.addColorStop(1, c1);
      ctx.fillStyle = g;
    } else {
      const a = ((L.angle || 0) - 90) * Math.PI / 180;
      const dx = Math.cos(a) * 500, dy = Math.sin(a) * 500;
      const g = ctx.createLinearGradient(500 - dx, 500 - dy, 500 + dx, 500 + dy);
      g.addColorStop(0, c1); g.addColorStop(1, c2);
      ctx.fillStyle = g;
    }
    ctx.fillRect(-2, -2, 1004, 1004);
    if (L.mode === 'mesh') renderMeshBlobs(ctx, L, env);
  }

  // 메시: 걸은 길의 구간 중심마다 색 덩어리를 번지게 깐다
  function renderMeshBlobs(ctx, L, env) {
    const r = WC.dsp.rng((L.seed || 1) * 977);
    const n = Math.max(1, Math.round(L.blobs || 6));
    const spots = [];
    const data = env.data;
    if (data && data.path && data.path.t.length > 1) {
      const fit = WC.fitPath(data, 0.12, 0, data.duration);
      const segs = data.segments;
      for (let i = 0; i < n; i++) {
        const sg = segs[Math.floor(i * segs.length / n)] || segs[0];
        const tm = (sg.start + sg.end) / 2;
        const q = fit.map(WC.dsp.interp(tm, data.path.t, data.path.x), WC.dsp.interp(tm, data.path.t, data.path.y));
        spots.push([q[0] + (r() - 0.5) * 160, q[1] + (r() - 0.5) * 160]);
      }
    } else {
      for (let i = 0; i < n; i++) spots.push([r() * 1000, r() * 1000]);
    }
    const ink = env.pal.ink;
    spots.forEach((q, i) => {
      const rad = (L.blobSize || 0.55) * 600 * (0.7 + r() * 0.6);
      const col = ink[i % ink.length];
      const g = ctx.createRadialGradient(q[0], q[1], 0, q[0], q[1], rad);
      g.addColorStop(0, C().rgba(col, L.blobAlpha == null ? 0.7 : L.blobAlpha));
      g.addColorStop(1, C().rgba(col, 0));
      ctx.fillStyle = g;
      ctx.fillRect(q[0] - rad, q[1] - rad, rad * 2, rad * 2);
    });
  }

  // ---------------------------------------------------------------- 시각화
  // L.recordId가 있으면 그 기록 하나를 그린다(하루·기간의 기록을 칸마다 펼칠 때). 없으면 env.data.
  function renderViz(ctx, L, env) {
    const st = WC.styles[L.style];
    const data = L.recordId ? env.records && env.records.get(L.recordId) : env.data;
    if (!st || !data) return;
    const p = Object.assign(WC.defaultParams(L.style), L.params);
    const [t0, t1] = WC.timeWindow(data, p);
    const e = Object.assign({}, env, { data, t0, t1, color: WC.makeColorizer(data, p, env.pal) });
    ctx.save();
    st.draw(ctx, data, p, e);
    ctx.restore();
  }

  // 점 나선(styles/spiral.js) — 휴대폰 앱 표지와 같은 모양
  function renderSpiral(ctx, L, env) {
    if (!WC.spiral) return;
    ctx.save();
    WC.spiral.draw(ctx, Object.assign(WC.spiral.defaults(), L.params), env);
    ctx.restore();
  }

  // 붓 자국(styles/brush.js)
  function renderBrush(ctx, L, env) {
    if (!WC.brush) return;
    ctx.save();
    WC.brush.draw(ctx, Object.assign(WC.brush.defaults(), L.params), env);
    ctx.restore();
  }

  // ---------------------------------------------------------------- 주간·월간 그림
  function renderDays(ctx, L, env) {
    const st = WC.dayStyles[L.style];
    // 하루 모드에서도 쓸 수 있게: params.recordIds가 있으면 그 기록들로 기간 묶음을 대신 만든다(days_pack.js)
    const P = env.period || (L.params && L.params.recordIds && env.records && WC.days.packPeriod
      ? WC.days.packPeriod(L.params.recordIds.map((id) => env.records.get(id)).filter(Boolean)) : null);
    if (!st || !P) return;
    ctx.save();
    st.draw(ctx, P, Object.assign(WC.defaultDayParams(L.style), L.params), env);
    ctx.restore();
  }

  // ---------------------------------------------------------------- 글자(제목)
  // 정렬점(가로): 왼쪽 정렬 = 왼쪽 끝, 가운데 = 가운데, 오른쪽 = 오른쪽 끝. 세로는 글자 덩어리의 가운데.
  function fontCss(L) {
    return `${L.weight || 400} ${L.size}px ${WC.FONTS[L.font] || WC.FONTS.sans}`;
  }

  function renderText(ctx, L, env) {
    let txt = WC.format.fill(L.text, env.data, env.doc && env.doc.meta);
    if (!txt) return;
    if (L.upper) txt = txt.toUpperCase();
    const lines = txt.split('\n');
    ctx.font = fontCss(L);
    const sp = (L.spacing || 0) * L.size;
    const charsW = (line) => Array.from(line).reduce((s, ch) => s + ctx.measureText(ch).width, 0) + sp * Math.max(0, Array.from(line).length - 1);
    const lineW = (line) => (sp ? charsW(line) : ctx.measureText(line).width);
    // 너무 긴 제목은 칸에 맞게 글자를 줄인다
    if (L.maxWidth) {
      const w = Math.max(...lines.map(lineW));
      if (w > L.maxWidth) {
        L = Object.assign({}, L, { size: L.size * L.maxWidth / w });
        ctx.font = fontCss(L);
      }
    }
    const spx = (L.spacing || 0) * L.size;
    const widths = lines.map((line) => (spx ? Array.from(line).reduce((s, ch) => s + ctx.measureText(ch).width, 0) + spx * Math.max(0, Array.from(line).length - 1) : ctx.measureText(line).width));
    const maxW = Math.max(1, ...widths);
    const lh = L.size * (L.lineHeight || 1.2);
    const asc = L.size * 0.76, desc = L.size * 0.24;
    const top = 500 - (lh * (lines.length - 1) + asc + desc) / 2;
    const anchorLeft = L.align === 'left' ? 500 : L.align === 'right' ? 500 - maxW : 500 - maxW / 2;
    ctx.fillStyle = C().resolve(L.color, env.pal);
    ctx.textBaseline = 'alphabetic';
    ctx.textAlign = 'left';
    lines.forEach((line, i) => {
      const w = widths[i];
      let x = L.align === 'left' ? anchorLeft : L.align === 'right' ? anchorLeft + maxW - w : anchorLeft + (maxW - w) / 2;
      const y = top + asc + i * lh;
      if (!spx) { ctx.fillText(line, x, y); return; }
      for (const ch of Array.from(line)) { ctx.fillText(ch, x, y); x += ctx.measureText(ch).width + spx; }
    });
  }

  // ---------------------------------------------------------------- 기록 칸(걸음 데이터)
  // L: { keys: ['date', 'distance', ...], width, align, cols, labelSize, valueSize, color }
  // 칸마다 위에 작은 이름(거리), 아래에 큰 값(1.13 km). 칸 사이에 가는 세로줄.
  function renderStats(ctx, L, env) {
    const items = env.period
      ? WC.format.periodItems(env.period, L.keys || [])
      : WC.format.statItems(env.data, env.doc && env.doc.meta, L.keys || []);
    if (!items.length) return;
    // 줄마다 칸 수를 고르게: 5개 → 3+2, 6개 → 3+3, 7개 → 4+3
    const n = items.length;
    const cols = Math.min(L.cols || 4, n <= 4 ? n : Math.ceil(n / 2));
    const rows = Math.ceil(n / cols);
    const W = L.width || 860, cellW = W / cols;
    const ls = L.labelSize || 15, vs = L.valueSize || 30;
    const rowH = ls * 1.5 + vs * 1.05, gapY = vs * 0.6;
    const totalH = rows * rowH + (rows - 1) * gapY;
    const left = L.align === 'center' ? 500 - W / 2 : L.align === 'right' ? 500 - W : 500;
    const top = 500 - totalH / 2;
    const col = C().resolve(L.color || 'p:text', env.pal);
    const pad = Math.min(16, cellW * 0.08);
    ctx.textBaseline = 'alphabetic';
    items.forEach(([label, value], i) => {
      const r = Math.floor(i / cols), c = i % cols;
      const centered = L.align === 'center';
      const inRow = Math.min(cols, n - r * cols);
      const x = left + c * cellW + (centered ? (cols - inRow) * cellW / 2 : 0), y = top + r * (rowH + gapY);
      const tx = centered ? x + cellW / 2 : x + (c ? pad : 0);
      ctx.textAlign = centered ? 'center' : 'left';
      if (c > 0) {
        ctx.strokeStyle = C().rgba(col, 0.3);
        ctx.lineWidth = 1.2;
        ctx.beginPath(); ctx.moveTo(x, y + 2); ctx.lineTo(x, y + rowH - 2); ctx.stroke();
      }
      ctx.fillStyle = C().rgba(col, 0.68);
      ctx.font = `500 ${ls}px ${WC.FONTS.sans}`;
      ctx.fillText(label, tx, y + ls);
      ctx.fillStyle = col;
      let size = vs;
      ctx.font = `700 ${size}px ${WC.FONTS.sans}`;
      const room = cellW - pad * (centered ? 2 : (c ? 2 : 1));
      const w = ctx.measureText(value).width;
      if (w > room) { size = Math.max(10, size * room / w); ctx.font = `700 ${size}px ${WC.FONTS.sans}`; }
      ctx.fillText(value, tx, y + ls * 1.5 + vs * 0.82);
    });
  }

  WC.layerRender = {
    background: renderBackground,
    viz: renderViz,
    days: renderDays,
    brush: renderBrush,
    spiral: renderSpiral,
    text: renderText,
    stats: renderStats,
  };
  WC.fontCss = fontCss;
})(window.WC = window.WC || {});
