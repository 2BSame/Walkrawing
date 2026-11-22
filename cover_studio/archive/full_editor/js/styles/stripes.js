/* 스타일: 줄무늬 — 걸은 시간을 줄무늬·동심원·바코드 막대로. 색이 그때의 빠르기·세기를 보여 준다. */
(function (WC) {
  'use strict';

  WC.registerStyle('stripes', {
    label: '줄무늬',
    hint: '시간 순서대로 줄을 세운다. 색 기준을 \'걸음 빠르기\'로 두면 빨리 걸은 때가 다른 색이 된다.',
    defaults: { colorMode: 'cadence' },
    params: [
      {
        key: 'layout', label: '모양', type: 'select', default: 'vertical',
        options: [['vertical', '세로 줄무늬'], ['horizontal', '가로 줄무늬'], ['rings', '동심원'], ['bars', '막대(바코드)']],
      },
      { key: 'count', label: '줄 수', type: 'range', min: 4, max: 400, step: 1, default: 90 },
      { key: 'gap', label: '줄 사이 틈', type: 'range', min: 0, max: 0.9, step: 0.05, default: 0 },
      {
        key: 'value', label: '막대 높이로 쓸 값', type: 'select', default: 'energy', showIf: (p) => p.layout === 'bars',
        options: [['energy', '걸음 세기'], ['cadence', '걸음 빠르기'], ['speed', '이동 속도']],
      },
      { key: 'margin', label: '여백(막대)', type: 'range', min: 0, max: 0.4, step: 0.01, default: 0.14, showIf: (p) => p.layout === 'bars' },
      { key: 'barHeight', label: '막대 최대 높이', type: 'range', min: 0.05, max: 1, step: 0.01, default: 0.5, showIf: (p) => p.layout === 'bars' },
      { key: 'mirrorBars', label: '위아래 대칭', type: 'check', default: true, showIf: (p) => p.layout === 'bars' },
    ],

    draw(ctx, data, p, env) {
      const n = Math.max(1, Math.round(p.count));
      const T = env.t1 - env.t0;
      const tAt = (i) => env.t0 + T * (i + 0.5) / n;
      const fillFrac = 1 - p.gap;
      if (p.layout === 'vertical' || p.layout === 'horizontal') {
        const w = 1000 / n;
        for (let i = 0; i < n; i++) {
          ctx.fillStyle = env.color(tAt(i));
          const a = i * w, len = w * fillFrac + (p.gap ? 0 : 0.6);
          if (p.layout === 'vertical') ctx.fillRect(a, -5, len, 1010);
          else ctx.fillRect(-5, a, 1010, len);
        }
      } else if (p.layout === 'rings') {
        const R = 710, w = R / n;
        for (let i = n - 1; i >= 0; i--) {
          ctx.fillStyle = env.color(tAt(i));
          ctx.beginPath(); ctx.arc(500, 500, (i + 1) * w, 0, Math.PI * 2);
          if (p.gap > 0) ctx.arc(500, 500, Math.max(0, (i + 1) * w - w * fillFrac), 0, Math.PI * 2, true);
          ctx.fill();
        }
      } else {
        const m = p.margin * 1000, x0 = m, x1 = 1000 - m, w = (x1 - x0) / n;
        const H = p.barHeight * (1000 - 2 * m);
        for (let i = 0; i < n; i++) {
          const t = tAt(i);
          const v = p.value === 'energy' ? WC.seriesAt(data.series.energy, t) : WC.normAt(data, p.value, t);
          const h = Math.max(1, H * WC.clamp(v, 0, 1.2));
          ctx.fillStyle = env.color(t);
          const x = x0 + i * w, bw = Math.max(0.5, w * Math.max(0.1, fillFrac));
          if (p.mirrorBars) ctx.fillRect(x, 500 - h / 2, bw, h);
          else ctx.fillRect(x, 1000 - m - h, bw, h);
        }
      }
    },
  });
})(window.WC = window.WC || {});
