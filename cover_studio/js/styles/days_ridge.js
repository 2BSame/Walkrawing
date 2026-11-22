/* 주간·월간 스타일: 능선 — 하루가 한 줄. 그날 걸음마다 봉우리가 서고, 걷지 않은 날은 평평한 줄. 왼쪽에 날짜. */
(function (WC) {
  'use strict';

  WC.registerDayStyle('days_ridge', {
    label: '능선(하루 = 한 줄)',
    params: [
      { key: 'margin', label: '여백', type: 'range', min: 0, max: 0.3, step: 0.01, default: 0.12 },
      { key: 'height', label: '높이', type: 'range', min: 5, max: 200, step: 1, default: 70 },
      { key: 'contrast', label: '높낮이 대비', type: 'range', min: 0, max: 1, step: 0.05, default: 0.8 },
      { key: 'labels', label: '날짜 표시', type: 'check', default: true },
      { key: 'fillColor', label: '가리는 색', type: 'color', default: 'p:bg0' },
      WC.DAY_COLOR_PARAM,
    ],

    draw(ctx, P, p, env) {
      const rows = P.slots.length;
      const m = p.margin * 1000, lab = p.labels ? 46 : 0;
      const x0 = m + lab, x1 = 1000 - m;
      // 줄 간격에 맞춰 높이를 정한다(주간 7줄은 높게, 월간 31줄은 낮게)
      const height = p.height * (P.kind === 'week' ? 1.6 : 0.65);
      const yTop = m + height * 0.7, yBot = 1000 - m;
      const gap = (yBot - yTop) / Math.max(1, rows - 1);
      const PTS = 220;
      const txt = WC.color.resolve('p:text', env.pal), fill = WC.color.resolve(p.fillColor, env.pal);
      ctx.lineJoin = 'round';
      P.slots.forEach((s, r) => {
        const y = yTop + gap * r;
        const vals = new Array(PTS).fill(0);
        if (s.records.length) {
          const S = WC.days.steps(s);
          const sigma = S.T / PTS * 1.4;
          let i0 = 0;
          for (let j = 0; j < PTS; j++) {
            const t = S.T * j / (PTS - 1);
            while (i0 < S.t.length && S.t[i0] < t - sigma * 3) i0++;
            let v = 0;
            for (let i = i0; i < S.t.length && S.t[i] <= t + sigma * 3; i++) {
              const d = (t - S.t[i]) / sigma, a = S.amp[i];
              v = Math.max(v, (a + (a * a * 1.2 - a) * p.contrast) * Math.exp(-d * d));
            }
            vals[j] = v;
          }
        }
        const pts = vals.map((v, j) => [x0 + (x1 - x0) * j / (PTS - 1), y - height * Math.min(1.4, v)]);
        ctx.fillStyle = fill;
        ctx.beginPath();
        ctx.moveTo(pts[0][0], y + 2);
        for (const q of pts) ctx.lineTo(q[0], q[1]);
        ctx.lineTo(pts[PTS - 1][0], y + 2);
        ctx.closePath(); ctx.fill();
        ctx.strokeStyle = s.records.length ? WC.days.dayColor(P, r, env, p.colorBy) : WC.color.rgba(txt, 0.28);
        ctx.lineWidth = P.kind === 'week' ? 2 : 1.4;
        ctx.beginPath();
        pts.forEach((q, j) => (j ? ctx.lineTo(q[0], q[1]) : ctx.moveTo(q[0], q[1])));
        ctx.stroke();
        if (p.labels) {
          const fs = Math.min(20, Math.max(9, gap * 0.62));
          ctx.fillStyle = WC.color.rgba(txt, s.records.length ? 0.75 : 0.35);
          ctx.font = `500 ${fs}px ${WC.FONTS.sans}`;
          ctx.textAlign = 'right'; ctx.textBaseline = 'alphabetic';
          ctx.fillText(P.kind === 'week' ? `${s.day} ${s.wd}` : String(s.day), x0 - 10, y);
        }
      });
    },
  });
})(window.WC = window.WC || {});
