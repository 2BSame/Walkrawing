/* 스타일: 햇살 — 걸음(또는 1초)마다 가운데서 바깥으로 선 하나. 시간은 시계 방향으로 돈다. */
(function (WC) {
  'use strict';

  WC.registerStyle('radial', {
    label: '햇살',
    hint: '걸음마다 가운데에서 바깥으로 선을 긋는다. 선 길이가 걸음 세기나 빠르기를 따른다.',
    params: [
      { key: 'unit', label: '선 하나 =', type: 'select', default: 'step', options: [['step', '걸음 하나'], ['second', '1초']] },
      {
        key: 'value', label: '선 길이로 쓸 값', type: 'select', default: 'energy',
        options: [['energy', '걸음 세기'], ['cadence', '걸음 빠르기'], ['speed', '이동 속도']],
      },
      { key: 'inner', label: '안쪽 반지름(표지 폭 대비)', type: 'range', min: 0, max: 0.4, step: 0.005, default: 0.08 },
      { key: 'length', label: '최대 길이(표지 폭 대비)', type: 'range', min: 0.02, max: 0.5, step: 0.005, default: 0.3 },
      { key: 'base', label: '최소 길이(비율)', type: 'range', min: 0, max: 1, step: 0.05, default: 0.12 },
      { key: 'width', label: '선 굵기', type: 'range', min: 0.2, max: 10, step: 0.1, default: 1.2 },
      { key: 'sweep', label: '펼치는 각도', type: 'range', min: 30, max: 360, step: 1, default: 360 },
      { key: 'rotate', label: '시작 각도', type: 'range', min: 0, max: 360, step: 1, default: 0 },
      { key: 'mirror', label: '안쪽으로도 긋기', type: 'check', default: false },
      { key: 'dots', label: '선 끝에 점', type: 'check', default: false },
    ],

    draw(ctx, data, p, env) {
      const items = [];
      const S = data.steps;
      if (p.unit === 'second') {
        for (let t = Math.ceil(env.t0); t <= env.t1; t++) {
          items.push([t, p.value === 'energy' ? WC.seriesAt(data.series.energy, t) : WC.normAt(data, p.value, t)]);
        }
      } else {
        const [clo, chi] = data.ranges.cadence;
        for (let i = 0; i < S.t.length; i++) {
          const t = S.t[i];
          if (t < env.t0 || t > env.t1) continue;
          let v;
          if (p.value === 'energy') v = S.amp[i];
          else if (p.value === 'cadence') v = S.cad[i] == null ? WC.normAt(data, 'cadence', t) : (S.cad[i] - clo) / Math.max(chi - clo, 1);
          else v = WC.normAt(data, 'speed', t);
          items.push([t, WC.clamp(v, 0, 1.2)]);
        }
      }
      const T = Math.max(env.t1 - env.t0, 1e-6);
      const r0 = p.inner * 1000, L = p.length * 1000;
      const a0 = (p.rotate - 90) * Math.PI / 180, sw = p.sweep * Math.PI / 180;
      ctx.lineCap = 'round';
      ctx.lineWidth = p.width;
      for (const [t, v] of items) {
        const a = a0 + sw * (t - env.t0) / T * (p.sweep >= 360 ? (items.length - 1) / items.length : 1);
        const len = L * (p.base + (1 - p.base) * v);
        const cx = Math.cos(a), sy = Math.sin(a);
        const c = env.color(t);
        ctx.strokeStyle = c;
        ctx.beginPath();
        const rIn = p.mirror ? Math.max(0, r0 - len * 0.45) : r0;
        ctx.moveTo(500 + cx * rIn, 500 + sy * rIn);
        ctx.lineTo(500 + cx * (r0 + len), 500 + sy * (r0 + len));
        ctx.stroke();
        if (p.dots) {
          ctx.fillStyle = c;
          ctx.beginPath(); ctx.arc(500 + cx * (r0 + len + p.width * 2.2), 500 + sy * (r0 + len + p.width * 2.2), p.width * 1.3, 0, Math.PI * 2); ctx.fill();
        }
      }
    },
  });
})(window.WC = window.WC || {});
