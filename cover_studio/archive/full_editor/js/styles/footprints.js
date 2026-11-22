/* 스타일: 발자국 — 감지한 걸음 하나하나를 걸은 자리에 찍는다 */
(function (WC) {
  'use strict';

  function drawFoot(ctx, size, left) {
    const m = left ? -1 : 1;
    ctx.beginPath();
    ctx.ellipse(0.04 * size * m, -0.2 * size, 0.3 * size, 0.5 * size, 0.12 * m, 0, Math.PI * 2);
    ctx.fill();
    ctx.beginPath();
    ctx.ellipse(-0.02 * size * m, 0.55 * size, 0.22 * size, 0.26 * size, 0, 0, Math.PI * 2);
    ctx.fill();
  }

  WC.registerStyle('footprints', {
    label: '발자국',
    hint: '걸음마다 하나씩 찍는다. 크기는 걸음 세기를 따른다. 여백을 \'걸은 길\'과 같게 두면 길 위에 겹친다.',
    params: [
      { key: 'margin', label: '여백', type: 'range', min: 0, max: 0.4, step: 0.01, default: 0.14 },
      {
        key: 'shape', label: '모양', type: 'select', default: 'foot',
        options: [['foot', '발자국'], ['dot', '점'], ['ring', '동그라미'], ['dash', '가로 막대'], ['cross', '십자']],
      },
      { key: 'size', label: '크기', type: 'range', min: 1, max: 40, step: 0.5, default: 7 },
      { key: 'sizeByStep', label: '걸음 세기 → 크기 변화', type: 'range', min: 0, max: 1, step: 0.05, default: 0.5 },
      { key: 'spacing', label: '발자국 간격', type: 'range', min: 1, max: 80, step: 0.5, default: 15 },
      { key: 'side', label: '왼발·오른발 간격', type: 'range', min: 0, max: 30, step: 0.5, default: 5 },
      { key: 'jitter', label: '흩뿌리기', type: 'range', min: 0, max: 40, step: 0.5, default: 0 },
      { key: 'alpha', label: '진하기', type: 'range', min: 0.05, max: 1, step: 0.05, default: 0.9 },
      { key: 'seed', label: '흩뿌리기 모양 번호', type: 'range', min: 0, max: 999, step: 1, default: 3 },
    ],

    draw(ctx, data, p, env) {
      const fit = WC.fitPath(data, p.margin, env.t0, env.t1);
      const S = data.steps;
      const r = WC.dsp.rng(p.seed + 1);
      const n = S.t.length;
      // 그림 위 거리로 간격을 맞춘다(같은 기록이라도 크게 그리면 발자국이 더 많이 보이게)
      const spacing = Math.max(0.5, p.spacing == null ? 15 : p.spacing);
      ctx.globalAlpha = p.alpha;
      let walked = spacing, last = null, placed = 0;
      for (let i = 0; i < n; i++) {
        const t = S.t[i];
        const j1 = r() - 0.5, j2 = r() - 0.5;
        if (t < env.t0 || t > env.t1) continue;
        const q = fit.map(S.x[i], S.y[i]);
        if (last) walked += Math.hypot(q[0] - last[0], q[1] - last[1]);
        last = q;
        if (walked < spacing) continue;
        walked = 0;
        placed++;
        const a = fit.map(S.x[Math.max(0, i - 3)], S.y[Math.max(0, i - 3)]);
        const b = fit.map(S.x[Math.min(n - 1, i + 3)], S.y[Math.min(n - 1, i + 3)]);
        let hd = Math.atan2(b[1] - a[1], b[0] - a[0]);
        if (!Number.isFinite(hd) || (a[0] === b[0] && a[1] === b[1])) hd = -Math.PI / 2;
        const left = placed % 2 === 0;
        const nx = -Math.sin(hd), ny = Math.cos(hd);
        const off = (left ? -1 : 1) * p.side;
        const x = q[0] + nx * off + j1 * p.jitter * 2, y = q[1] + ny * off + j2 * p.jitter * 2;
        const size = p.size * ((1 - p.sizeByStep) + p.sizeByStep * (0.35 + (S.amp[i] || 0)));
        const c = env.color(t);
        ctx.save();
        ctx.translate(x, y);
        ctx.rotate(hd + Math.PI / 2);
        ctx.fillStyle = c; ctx.strokeStyle = c;
        switch (p.shape) {
          case 'dot': ctx.beginPath(); ctx.arc(0, 0, size * 0.5, 0, Math.PI * 2); ctx.fill(); break;
          case 'ring':
            ctx.lineWidth = Math.max(0.6, size * 0.14);
            ctx.beginPath(); ctx.arc(0, 0, size * 0.5, 0, Math.PI * 2); ctx.stroke(); break;
          case 'dash':
            ctx.lineWidth = Math.max(0.6, size * 0.22); ctx.lineCap = 'round';
            ctx.beginPath(); ctx.moveTo(-size * 0.7, 0); ctx.lineTo(size * 0.7, 0); ctx.stroke(); break;
          case 'cross':
            ctx.lineWidth = Math.max(0.6, size * 0.16); ctx.lineCap = 'round';
            ctx.beginPath(); ctx.moveTo(-size * 0.5, 0); ctx.lineTo(size * 0.5, 0);
            ctx.moveTo(0, -size * 0.5); ctx.lineTo(0, size * 0.5); ctx.stroke(); break;
          default: drawFoot(ctx, size, left);
        }
        ctx.restore();
      }
      ctx.globalAlpha = 1;
    },
  });
})(window.WC = window.WC || {});
