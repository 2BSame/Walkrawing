/* 주간·월간 스타일: 줄무늬 액자 — 하루가 세로 한 칸. 칸 안은 위에서 아래로 그날 걸은 시간, 색 = 걸음 빠르기.
 * 걷지 않은 날은 빈 칸으로 남는다. 둘레에 여백과 테두리 선(frame, border).
 */
(function (WC) {
  'use strict';

  WC.registerDayStyle('days_stripes', {
    label: '줄무늬 액자(하루 = 한 칸)',
    params: [
      { key: 'count', label: '하루 줄 수', type: 'range', min: 4, max: 120, step: 1, default: 40 },
      { key: 'border', label: '테두리 굵기', type: 'range', min: 0, max: 20, step: 0.5, default: 3 },
      { key: 'borderColor', label: '테두리 색', type: 'color', default: 'p:text' },
    ],

    draw(ctx, P, p, env) {
      const [ax0, ay0, ax1, ay1] = Array.isArray(p.frame) ? p.frame : [60, 60, 940, 940];
      const aw = ax1 - ax0, ah = ay1 - ay0;
      const n = P.slots.length, gap = n > 10 ? 1.5 : 3;
      const colW = (aw - gap * (n - 1)) / n;
      const [lo, hi] = P.totals.cadenceRange;
      const ink = env.pal.ink;
      const rest = WC.color.mix(env.pal.bg[0], env.pal.text, 0.12);
      P.slots.forEach((s, i) => {
        if (!s.records.length) return;
        const cad = WC.days.series(s, 'cadence');
        const x = ax0 + i * (colW + gap), h = ah / p.count;
        for (let k = 0; k < p.count; k++) {
          const v = cad[Math.min(cad.length - 1, Math.floor((k + 0.5) / p.count * cad.length))] || 0;
          ctx.fillStyle = v > 0 ? WC.color.gradient(ink, (v - lo) / Math.max(1, hi - lo)) : rest;
          ctx.fillRect(x, ay0 + k * h, colW, h + 0.6);
        }
      });
      if (p.border > 0) {
        ctx.strokeStyle = WC.color.resolve(p.borderColor, env.pal);
        ctx.lineWidth = p.border;
        ctx.strokeRect(ax0, ay0, aw, ah);
      }
    },
  });
})(window.WC = window.WC || {});
