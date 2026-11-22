/* 스타일: 흐름 — 걸은 길 주변에서 출발한 선들이 길 방향과 바람 같은 노이즈를 따라 흘러간다 */
(function (WC) {
  'use strict';

  // 문서를 격자로 나눠 칸마다 가장 가까운 경로의 진행 방향을 미리 구해 둔다
  function routeField(pts, G) {
    const field = new Float32Array(G * G * 2);
    const dec = [];
    const stepN = Math.max(1, Math.floor(pts.length / 500));
    for (let i = stepN; i < pts.length; i += stepN) {
      const a = pts[i - stepN], b = pts[i];
      const L = Math.hypot(b[0] - a[0], b[1] - a[1]);
      if (L > 0.01) dec.push([(a[0] + b[0]) / 2, (a[1] + b[1]) / 2, (b[0] - a[0]) / L, (b[1] - a[1]) / L]);
    }
    for (let gy = 0; gy < G; gy++) {
      for (let gx = 0; gx < G; gx++) {
        const x = (gx + 0.5) * 1000 / G, y = (gy + 0.5) * 1000 / G;
        let best = Infinity, bx = 1, by = 0;
        for (const d of dec) {
          const dd = (d[0] - x) * (d[0] - x) + (d[1] - y) * (d[1] - y);
          if (dd < best) { best = dd; bx = d[2]; by = d[3]; }
        }
        field[(gy * G + gx) * 2] = bx;
        field[(gy * G + gx) * 2 + 1] = by;
      }
    }
    return field;
  }

  WC.registerStyle('flow', {
    label: '흐름',
    hint: '걸은 길 근처에서 출발한 선이 길 방향과 노이즈를 따라 흐른다. 추상화에 가깝다.',
    params: [
      { key: 'margin', label: '여백', type: 'range', min: 0, max: 0.4, step: 0.01, default: 0.16 },
      { key: 'lines', label: '선 개수', type: 'range', min: 20, max: 3000, step: 10, default: 700 },
      { key: 'length', label: '선 길이', type: 'range', min: 5, max: 400, step: 1, default: 80 },
      { key: 'follow', label: '길 방향 따르기', type: 'range', min: 0, max: 1, step: 0.05, default: 0.55 },
      { key: 'scale', label: '노이즈 크기', type: 'range', min: 0.3, max: 10, step: 0.1, default: 2.4 },
      { key: 'curl', label: '소용돌이', type: 'range', min: 0, max: 2, step: 0.05, default: 0.8 },
      { key: 'spread', label: '출발점 흩어짐', type: 'range', min: 0, max: 150, step: 1, default: 30 },
      { key: 'width', label: '선 굵기', type: 'range', min: 0.1, max: 6, step: 0.1, default: 0.8 },
      { key: 'alpha', label: '진하기', type: 'range', min: 0.05, max: 1, step: 0.05, default: 0.55 },
      { key: 'seed', label: '모양 번호', type: 'range', min: 0, max: 999, step: 1, default: 7 },
    ],

    draw(ctx, data, p, env) {
      const fit = WC.fitPath(data, p.margin, env.t0, env.t1);
      const s = fit.slice;
      const pts = s.x.map((x, i) => fit.map(x, s.y[i]));
      if (pts.length < 2) return;
      const G = 48;
      const field = routeField(pts, G);
      const noise = WC.dsp.perlin(p.seed * 31 + 5);
      const r = WC.dsp.rng(p.seed + 101);
      const S = data.steps;
      const idx = [];
      for (let i = 0; i < S.t.length; i++) if (S.t[i] >= env.t0 && S.t[i] <= env.t1) idx.push(i);
      if (!idx.length) return;
      const stepLen = 2.2;
      ctx.lineCap = 'round';
      ctx.lineJoin = 'round';
      ctx.globalAlpha = p.alpha;
      for (let l = 0; l < p.lines; l++) {
        const i = idx[Math.floor(r() * idx.length)];
        const q = fit.map(S.x[i], S.y[i]);
        const ang0 = r() * Math.PI * 2, rad0 = Math.sqrt(r()) * p.spread;
        let x = q[0] + Math.cos(ang0) * rad0, y = q[1] + Math.sin(ang0) * rad0;
        const len = p.length * (0.5 + r());
        ctx.strokeStyle = env.color(S.t[i]);
        ctx.lineWidth = p.width * (0.6 + 0.8 * (S.amp[i] || 0));
        ctx.beginPath();
        ctx.moveTo(x, y);
        for (let k = 0; k < len; k++) {
          const gx = WC.clamp(Math.floor(x / 1000 * G), 0, G - 1), gy = WC.clamp(Math.floor(y / 1000 * G), 0, G - 1);
          const fx = field[(gy * G + gx) * 2], fy = field[(gy * G + gx) * 2 + 1];
          const na = noise(x / 1000 * p.scale, y / 1000 * p.scale) * Math.PI * 2 * p.curl;
          const vx = fx * p.follow + Math.cos(na) * (1 - p.follow);
          const vy = fy * p.follow + Math.sin(na) * (1 - p.follow);
          const vl = Math.hypot(vx, vy) || 1;
          x += vx / vl * stepLen; y += vy / vl * stepLen;
          const edge = p.clip ? 0 : -60;   // 칸에 나눠 펼칠 때는 칸 밖으로 나가지 않게
          if (x < edge || x > 1000 - edge || y < edge || y > 1000 - edge) break;
          ctx.lineTo(x, y);
        }
        ctx.stroke();
      }
      ctx.globalAlpha = 1;
    },
  });
})(window.WC = window.WC || {});
