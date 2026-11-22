/* 스타일: 줄무늬 — 걸은 시간을 줄무늬·동심원·바코드 막대로. 색이 그때의 빠르기·세기를 보여 준다.
 * frame: [x0, y0, x1, y1]을 주면 그 사각형 안에만 그리고, border > 0 이면 겉에 테두리 선을 긋는다.
 */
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
      { key: 'border', label: '테두리 굵기', type: 'range', min: 0, max: 20, step: 0.5, default: 0 },
      { key: 'borderColor', label: '테두리 색', type: 'color', default: 'p:text', showIf: (p) => p.border > 0 },
    ],

    draw(ctx, data, p, env) {
      const n = Math.max(1, Math.round(p.count));
      const T = env.t1 - env.t0;
      const tAt = (i) => env.t0 + T * (i + 0.5) / n;
      const fillFrac = 1 - p.gap;
      const framed = Array.isArray(p.frame);
      const [ax0, ay0, ax1, ay1] = framed ? p.frame : [-5, -5, 1005, 1005];
      const aw = ax1 - ax0, ah = ay1 - ay0;
      ctx.save();
      if (framed) { ctx.beginPath(); ctx.rect(ax0, ay0, aw, ah); ctx.clip(); }
      if (p.layout === 'vertical' || p.layout === 'horizontal') {
        const len = (p.layout === 'vertical' ? aw : ah) / n;
        for (let i = 0; i < n; i++) {
          ctx.fillStyle = env.color(tAt(i));
          const a = i * len, w = len * fillFrac + (p.gap ? 0 : 0.6);
          if (p.layout === 'vertical') ctx.fillRect(ax0 + a, ay0, w, ah);
          else ctx.fillRect(ax0, ay0 + a, aw, w);
        }
      } else if (p.layout === 'rings') {
        const cx = ax0 + aw / 2, cy = ay0 + ah / 2, R = Math.hypot(aw, ah) / 2 + 2, w = R / n;
        for (let i = n - 1; i >= 0; i--) {
          ctx.fillStyle = env.color(tAt(i));
          ctx.beginPath(); ctx.arc(cx, cy, (i + 1) * w, 0, Math.PI * 2);
          if (p.gap > 0) ctx.arc(cx, cy, Math.max(0, (i + 1) * w - w * fillFrac), 0, Math.PI * 2, true);
          ctx.fill();
        }
      } else {
        const m = p.margin * Math.min(aw, ah), x0 = ax0 + m, x1 = ax1 - m, w = (x1 - x0) / n;
        const H = p.barHeight * (ah - 2 * m), mid = ay0 + ah / 2;
        for (let i = 0; i < n; i++) {
          const t = tAt(i);
          const v = p.value === 'energy' ? WC.seriesAt(data.series.energy, t) : WC.normAt(data, p.value, t);
          const h = Math.max(1, H * WC.clamp(v, 0, 1.2));
          ctx.fillStyle = env.color(t);
          const x = x0 + i * w, bw = Math.max(0.5, w * Math.max(0.1, fillFrac));
          if (p.mirrorBars) ctx.fillRect(x, mid - h / 2, bw, h);
          else ctx.fillRect(x, ay1 - m - h, bw, h);
        }
      }
      ctx.restore();
      if (p.border > 0) {
        ctx.strokeStyle = WC.color.resolve(p.borderColor, env.pal);
        ctx.lineWidth = p.border;
        ctx.strokeRect(ax0, ay0, aw, ah);
      }
    },
  });
})(window.WC = window.WC || {});
