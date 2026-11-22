/* 스타일: 걸은 길 — GPS 경로를 선으로. 굵기는 걸음 세기, 겹선으로 등고선처럼 */
(function (WC) {
  'use strict';

  WC.registerStyle('route', {
    label: '걸은 길',
    hint: 'GPS 경로를 선으로 그린다. 선 굵기는 그때의 걸음 세기를 따른다.',
    params: [
      { key: 'margin', label: '여백', type: 'range', min: 0, max: 0.4, step: 0.01, default: 0.14 },
      { key: 'width', label: '선 굵기', type: 'range', min: 0.5, max: 60, step: 0.5, default: 9 },
      { key: 'widthByStep', label: '걸음 세기 → 굵기 변화', type: 'range', min: 0, max: 1, step: 0.05, default: 0.6 },
      { key: 'smooth', label: '부드럽게', type: 'range', min: 0, max: 1, step: 0.05, default: 0.3 },
      { key: 'echo', label: '겹선 수', type: 'range', min: 0, max: 16, step: 1, default: 0 },
      { key: 'echoGap', label: '겹선 간격', type: 'range', min: 1, max: 60, step: 0.5, default: 9 },
      { key: 'echoFade', label: '겹선 흐려짐', type: 'range', min: 0, max: 1, step: 0.05, default: 0.55 },
      { key: 'glowLine', label: '선 번짐', type: 'range', min: 0, max: 1, step: 0.05, default: 0 },
      {
        key: 'marks', label: '표시', type: 'select', default: 'ends',
        options: [['none', '없음'], ['ends', '시작·끝'], ['stops', '멈춘 곳'], ['all', '시작·끝·멈춤·모퉁이']],
      },
      { key: 'markSize', label: '표시 크기', type: 'range', min: 2, max: 60, step: 1, default: 14 },
    ],

    draw(ctx, data, p, env) {
      const fit = WC.fitPath(data, p.margin, env.t0, env.t1);
      const s = fit.slice;
      if (s.t.length < 2) return;
      const w = p.smooth * 25;
      const xs = WC.movingAverage(s.x, w), ys = WC.movingAverage(s.y, w);
      // 문서 좌표로 옮기고 너무 가까운 점은 합친다
      const pts = [], ts = [];
      for (let i = 0; i < xs.length; i++) {
        const q = fit.map(xs[i], ys[i]);
        if (pts.length && i < xs.length - 1) {
          const l = pts[pts.length - 1];
          if (Math.hypot(q[0] - l[0], q[1] - l[1]) < 0.8) continue;
        }
        pts.push(q); ts.push(s.t[i]);
      }
      if (pts.length < 2) return;
      const colors = ts.map(env.color);
      const widthAt = (t) => p.width * ((1 - p.widthByStep) + p.widthByStep * (0.25 + 1.1 * WC.seriesAt(data.series.energy, t)));
      ctx.lineCap = 'round';
      ctx.lineJoin = 'round';

      // 겹선: 경로를 양옆으로 밀어낸 선
      if (p.echo > 0) {
        const nrm = pts.map((q, i) => {
          const a = pts[Math.max(0, i - 1)], b = pts[Math.min(pts.length - 1, i + 1)];
          const dx = b[0] - a[0], dy = b[1] - a[1], L = Math.hypot(dx, dy) || 1;
          return [-dy / L, dx / L];
        });
        const half = Math.ceil(p.echo / 2);
        for (let k = p.echo; k >= 1; k--) {
          const ring = Math.ceil(k / 2), side = k % 2 ? 1 : -1;
          const off = ring * p.echoGap * side;
          const ep = pts.map((q, i) => [q[0] + nrm[i][0] * off, q[1] + nrm[i][1] * off]);
          ctx.globalAlpha = Math.max(0.05, 1 - p.echoFade * ring / (half + 0.0001));
          WC.strokeColored(ctx, ep, colors, Math.max(0.6, p.width * 0.32));
        }
        ctx.globalAlpha = 1;
      }

      // 번짐: 넓고 옅은 선을 먼저 깐다
      if (p.glowLine > 0) {
        for (const [mul, a] of [[4.5, 0.05], [3, 0.08], [1.9, 0.14]]) {
          ctx.globalAlpha = a * p.glowLine * 2;
          WC.strokeColored(ctx, pts, colors, p.width * mul + 6 * p.glowLine);
        }
        ctx.globalAlpha = 1;
      }

      // 본선: 굵기가 바뀌므로 짧은 조각으로 긋는다
      for (let i = 1; i < pts.length; i++) {
        ctx.beginPath();
        ctx.moveTo(pts[i - 1][0], pts[i - 1][1]);
        ctx.lineTo(pts[i][0], pts[i][1]);
        ctx.strokeStyle = colors[i];
        ctx.lineWidth = widthAt(ts[i]);
        ctx.stroke();
      }

      // 표시
      const at = (t) => fit.map(WC.dsp.interp(t, data.path.t, data.path.x), WC.dsp.interp(t, data.path.t, data.path.y));
      const ms = p.markSize;
      if (p.marks === 'ends' || p.marks === 'all') {
        const a = pts[0], b = pts[pts.length - 1];
        ctx.fillStyle = colors[0];
        ctx.beginPath(); ctx.arc(a[0], a[1], ms * 0.5, 0, Math.PI * 2); ctx.fill();
        ctx.strokeStyle = colors[colors.length - 1];
        ctx.lineWidth = Math.max(1.5, ms * 0.16);
        ctx.beginPath(); ctx.arc(b[0], b[1], ms * 0.55, 0, Math.PI * 2); ctx.stroke();
      }
      if (p.marks === 'stops' || p.marks === 'all') {
        for (const st of data.stops) {
          if (st.end < env.t0 || st.start > env.t1) continue;
          const q = at(Math.max(st.start, env.t0));
          const r = ms * (0.45 + Math.sqrt((st.end - st.start) / 60) * 0.6);
          ctx.strokeStyle = env.color(st.start);
          ctx.lineWidth = Math.max(1.2, ms * 0.12);
          ctx.beginPath(); ctx.arc(q[0], q[1], r, 0, Math.PI * 2); ctx.stroke();
        }
      }
      if (p.marks === 'all') {
        for (const tr of data.turns) {
          if (tr.t < env.t0 || tr.t > env.t1) continue;
          const q = at(tr.t), r = ms * 0.35;
          ctx.fillStyle = env.color(tr.t);
          ctx.beginPath();
          ctx.moveTo(q[0], q[1] - r); ctx.lineTo(q[0] + r, q[1]); ctx.lineTo(q[0], q[1] + r); ctx.lineTo(q[0] - r, q[1]);
          ctx.closePath(); ctx.fill();
        }
      }
    },
  });
})(window.WC = window.WC || {});
