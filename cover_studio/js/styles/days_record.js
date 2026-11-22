/* 주간·월간 스타일: 레코드 — 하루가 홈 한 띠(그날 변화가 가장 큰 기록 하나, period.mostVaried). 바깥 띠가 첫날, 안쪽으로 갈수록 뒷날. 걷지 않은 날은 가는 빈 원. */
(function (WC) {
  'use strict';

  WC.registerDayStyle('days_record', {
    label: '레코드(하루 = 한 띠)',
    params: [
      { key: 'outer', label: '바깥 반지름', type: 'range', min: 0.2, max: 0.5, step: 0.005, default: 0.42 },
      { key: 'inner', label: '안쪽 반지름', type: 'range', min: 0.05, max: 0.4, step: 0.005, default: 0.15 },
      { key: 'amp', label: '흔들림 크기', type: 'range', min: 0, max: 2, step: 0.05, default: 1 },
      { key: 'label', label: '가운데 라벨', type: 'check', default: true },
      { key: 'labelColor', label: '라벨 색', type: 'color', default: 'p:ink2' },
      WC.DAY_COLOR_PARAM,
    ],

    draw(ctx, P, p, env) {
      const n = P.slots.length;
      const R = p.outer * 1000, rin = p.inner * 1000, band = (R - rin) / n;
      const txt = WC.color.resolve('p:text', env.pal);
      ctx.lineJoin = 'round'; ctx.lineCap = 'round';
      P.slots.forEach((s, i) => {
        const rb = R - (i + 0.5) * band;
        if (!s.records.length) {
          ctx.strokeStyle = WC.color.rgba(txt, 0.16);
          ctx.lineWidth = 0.6;
          ctx.beginPath(); ctx.arc(500, 500, rb, 0, Math.PI * 2); ctx.stroke();
          return;
        }
        // 그날 변화가 가장 큰 기록 하나의 걸음 흔들림만 감는다
        const pick = WC.period.mostVaried(s.records);
        const W = { v: pick.wave.v, T: Math.max(1, pick.wave.v.length / pick.wave.fs) };
        const turns = Math.round(WC.clamp(W.T / 150, 1, P.kind === 'week' ? 5 : 2));
        const N = turns * 720, amp = band * 0.2 * p.amp;
        ctx.strokeStyle = WC.days.dayColor(P, i, env, p.colorBy);
        ctx.lineWidth = Math.max(0.45, Math.min(1.4, band / turns * 0.28));
        ctx.beginPath();
        for (let k = 0; k <= N; k++) {
          const f = k / N, idx = Math.min(W.v.length - 1, Math.floor(f * W.v.length));
          const ang = -Math.PI / 2 + turns * Math.PI * 2 * f;
          const r = rb + band * 0.34 - band * 0.68 * f + amp * (W.v[idx] || 0);
          const x = 500 + Math.cos(ang) * r, y = 500 + Math.sin(ang) * r;
          if (k) ctx.lineTo(x, y); else ctx.moveTo(x, y);
        }
        ctx.stroke();
      });
      if (p.label) {
        ctx.fillStyle = WC.color.resolve(p.labelColor, env.pal);
        ctx.beginPath(); ctx.arc(500, 500, Math.max(4, rin - 8), 0, Math.PI * 2); ctx.fill();
        ctx.fillStyle = env.bg;
        ctx.beginPath(); ctx.arc(500, 500, 6, 0, Math.PI * 2); ctx.fill();
      }
    },
  });
})(window.WC = window.WC || {});
