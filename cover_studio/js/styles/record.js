/* 스타일: 레코드판 — 걸음 신호를 레코드 홈처럼 나선으로 감는다. 바깥에서 안으로 시간이 흐른다. */
(function (WC) {
  'use strict';

  WC.registerStyle('record', {
    label: '레코드판',
    hint: '걸음 흔들림을 레코드 홈처럼 감는다. 처음이 바깥, 끝이 안쪽이다.',
    params: [
      { key: 'turns', label: '감는 바퀴 수', type: 'range', min: 2, max: 90, step: 1, default: 30 },
      { key: 'outer', label: '바깥 반지름(표지 폭 대비)', type: 'range', min: 0.1, max: 0.5, step: 0.005, default: 0.42 },
      { key: 'inner', label: '안쪽 반지름(표지 폭 대비)', type: 'range', min: 0.02, max: 0.45, step: 0.005, default: 0.15 },
      { key: 'amp', label: '흔들림 크기', type: 'range', min: 0, max: 40, step: 0.5, default: 5 },
      {
        key: 'source', label: '흔들림으로 쓸 값', type: 'select', default: 'wave',
        options: [['wave', '걸음 흔들림(가속도)'], ['env', '걸음 세기 포락선'], ['cadence', '걸음 빠르기'], ['speed', '이동 속도']],
      },
      { key: 'width', label: '홈 굵기', type: 'range', min: 0.2, max: 8, step: 0.1, default: 1.1 },
      { key: 'label', label: '가운데 라벨', type: 'check', default: true },
      { key: 'labelColor', label: '라벨 색', type: 'color', default: 'p:ink2', showIf: (p) => p.label },
      { key: 'sheen', label: '광택', type: 'range', min: 0, max: 1, step: 0.05, default: 0.25 },
    ],

    draw(ctx, data, p, env) {
      const rout = Math.max(p.outer, p.inner + 0.01) * 1000, rin = p.inner * 1000;
      const T = env.t1 - env.t0;
      const N = Math.round(WC.clamp(p.turns * 720, 2000, 60000));
      const val = (t) => {
        switch (p.source) {
          case 'env': return WC.waveAt(data, 'env', t) * 2 - 0.6;
          case 'cadence': return WC.normAt(data, 'cadence', t) * 2 - 1;
          case 'speed': return WC.normAt(data, 'speed', t) * 2 - 1;
          default: return WC.waveAt(data, 'v', t);
        }
      };
      ctx.lineJoin = 'round';
      ctx.lineCap = 'round';
      ctx.lineWidth = p.width;
      const chunk = 60;
      let prev = null;
      for (let c0 = 0; c0 < N; c0 += chunk) {
        const tMid = env.t0 + T * Math.min(1, (c0 + chunk / 2) / N);
        ctx.strokeStyle = env.color(tMid);
        ctx.beginPath();
        if (prev) ctx.moveTo(prev[0], prev[1]);
        for (let i = c0; i <= Math.min(N, c0 + chunk); i++) {
          const s = i / N;
          const t = env.t0 + T * s;
          const ang = -Math.PI / 2 + p.turns * Math.PI * 2 * s;
          const r = rout - (rout - rin) * s + p.amp * val(t);
          const x = 500 + Math.cos(ang) * r, y = 500 + Math.sin(ang) * r;
          if (!prev && i === c0) ctx.moveTo(x, y); else ctx.lineTo(x, y);
          prev = [x, y];
        }
        ctx.stroke();
      }
      if (p.sheen > 0) {
        for (const base of [-0.6, Math.PI - 0.6]) {
          const g = ctx.createRadialGradient(500, 500, rin, 500, 500, rout);
          g.addColorStop(0, 'rgba(255,255,255,0)');
          g.addColorStop(0.5, `rgba(255,255,255,${0.22 * p.sheen})`);
          g.addColorStop(1, 'rgba(255,255,255,0)');
          ctx.fillStyle = g;
          ctx.beginPath();
          ctx.moveTo(500, 500);
          ctx.arc(500, 500, rout + p.amp, base, base + 0.55);
          ctx.closePath();
          ctx.fill();
        }
      }
      if (p.label) {
        ctx.fillStyle = WC.color.resolve(p.labelColor, env.pal);
        ctx.beginPath(); ctx.arc(500, 500, Math.max(4, rin - p.amp - 6), 0, Math.PI * 2); ctx.fill();
        ctx.fillStyle = env.bg;
        ctx.beginPath(); ctx.arc(500, 500, 6, 0, Math.PI * 2); ctx.fill();
      }
    },
  });
})(window.WC = window.WC || {});
