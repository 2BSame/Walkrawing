/* 주간·월간 스타일: 걸은 길 달력 — 하루 한 칸에 그날 걸은 길. 주간은 4×2 칸, 월간은 요일 맞춘 달력. */
(function (WC) {
  'use strict';

  WC.registerDayStyle('days_route', {
    label: '걸은 길 달력',
    params: [
      { key: 'margin', label: '여백', type: 'range', min: 0, max: 0.3, step: 0.01, default: 0.06 },
      { key: 'lineWidth', label: '선 굵기', type: 'range', min: 0.3, max: 3, step: 0.1, default: 1 },
      { key: 'labels', label: '날짜 표시', type: 'check', default: true },
      WC.DAY_COLOR_PARAM,
    ],

    draw(ctx, P, p, env) {
      const week = P.kind === 'week';
      const cols = week ? 4 : 7;
      const n = P.slots.length;
      const cellsUsed = week ? n : P.lead + n;
      const rows = Math.ceil(cellsUsed / cols);
      const m = p.margin * 1000, W = 1000 - 2 * m;
      const headerK = week ? 0 : 0.3;
      const cell = Math.min(W / cols, (1000 - 2 * m) / (rows + headerK));
      const headerH = cell * headerK;
      const gx = 500 - cell * cols / 2, gy = 500 - (cell * rows + headerH) / 2;
      const txt = WC.color.resolve('p:text', env.pal);
      ctx.textBaseline = 'alphabetic';
      if (!week && p.labels) {
        ctx.fillStyle = WC.color.rgba(txt, 0.55);
        ctx.font = `500 ${cell * 0.15}px ${WC.FONTS.sans}`;
        ctx.textAlign = 'center';
        WC.period.WD.forEach((w, c) => ctx.fillText(w, gx + (c + 0.5) * cell, gy + headerH * 0.7));
      }
      P.slots.forEach((s, i) => {
        const pos = week ? i : P.lead + i;
        const cx = gx + (pos % cols) * cell, cy = gy + headerH + Math.floor(pos / cols) * cell;
        const pad = cell * 0.12, fs = cell * (week ? 0.1 : 0.15);
        if (p.labels) {
          ctx.fillStyle = WC.color.rgba(txt, s.records.length ? 0.75 : 0.35);
          ctx.font = `500 ${fs}px ${WC.FONTS.sans}`;
          ctx.textAlign = 'left';
          ctx.fillText(week ? `${s.day} ${s.wd}` : String(s.day), cx + pad * 0.5, cy + pad * 0.5 + fs * 0.8);
        }
        if (!s.records.length) {
          ctx.fillStyle = WC.color.rgba(txt, 0.22);
          ctx.beginPath(); ctx.arc(cx + cell / 2, cy + cell / 2 + fs * 0.3, Math.max(1.5, cell * 0.018), 0, Math.PI * 2); ctx.fill();
          return;
        }
        const ps = WC.days.paths(s);
        const top = p.labels ? fs * 0.9 : 0;
        const map = WC.days.fitBox(ps.map((q) => q[0]), ps.map((q) => q[1]), cx + pad, cy + pad + top, cell - 2 * pad, cell - 2 * pad - top);
        if (!map) return;
        const col = WC.days.dayColor(P, i, env, p.colorBy);
        const lw = Math.max(0.8, cell * 0.022 * p.lineWidth);
        ctx.strokeStyle = col; ctx.fillStyle = col;
        ctx.lineWidth = lw; ctx.lineJoin = 'round'; ctx.lineCap = 'round';
        for (const [xs, ys] of ps) {
          ctx.beginPath();
          xs.forEach((x, k) => { const q = map(x, ys[k]); if (k) ctx.lineTo(q[0], q[1]); else ctx.moveTo(q[0], q[1]); });
          ctx.stroke();
          const q0 = map(xs[0], ys[0]);
          ctx.beginPath(); ctx.arc(q0[0], q0[1], lw * 1.5, 0, Math.PI * 2); ctx.fill();
        }
      });
    },
  });
})(window.WC = window.WC || {});
