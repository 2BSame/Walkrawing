/* 스타일: 능선 — 걸은 시간을 여러 줄로 잘라 위에서 아래로 쌓는다. 줄마다 걸음 세기가 산처럼 솟는다. */
(function (WC) {
  'use strict';

  // 걷는 동안 걸음 세기는 거의 일정해서 그대로 쓰면 줄이 평평하다. 기록 전체의 범위로 늘려 차이를 키운다.
  const rangeCache = new WeakMap();
  function envRange(data) {
    if (!rangeCache.has(data)) {
      const e = data.wave.env;
      rangeCache.set(data, [WC.dsp.quantile(e, 0.15), WC.dsp.quantile(e, 0.995)]);
    }
    return rangeCache.get(data);
  }

  WC.registerStyle('ridge', {
    label: '능선',
    hint: '시간을 여러 줄로 잘라 쌓은 산등성이. 위가 처음, 아래가 끝이다.',
    params: [
      { key: 'rows', label: '줄 수', type: 'range', min: 4, max: 120, step: 1, default: 42 },
      { key: 'height', label: '높이', type: 'range', min: 2, max: 220, step: 1, default: 60 },
      { key: 'contrast', label: '높낮이 대비', type: 'range', min: 0, max: 1, step: 0.05, default: 0.8 },
      {
        key: 'source', label: '높이로 쓸 값', type: 'select', default: 'steps',
        options: [['steps', '걸음마다 봉우리'], ['env', '걸음 세기 포락선'], ['wave', '걸음 흔들림(가속도)'], ['cadence', '걸음 빠르기'], ['speed', '이동 속도']],
      },
      { key: 'peak', label: '봉우리 폭', type: 'range', min: 0.3, max: 6, step: 0.1, default: 1.4, showIf: (p) => p.source === 'steps' },
      { key: 'margin', label: '여백', type: 'range', min: 0, max: 0.4, step: 0.01, default: 0.14 },
      { key: 'center', label: '가운데로 모으기', type: 'range', min: 0, max: 1, step: 0.05, default: 0.6 },
      { key: 'smooth', label: '부드럽게', type: 'range', min: 0, max: 1, step: 0.05, default: 0.3 },
      { key: 'width', label: '선 굵기', type: 'range', min: 0.2, max: 6, step: 0.1, default: 1.4 },
      { key: 'fill', label: '뒷줄 가리기', type: 'check', default: true },
      { key: 'fillColor', label: '가리는 색', type: 'color', default: 'p:bg0', showIf: (p) => p.fill },
    ],

    draw(ctx, data, p, env) {
      const rows = Math.max(2, Math.round(p.rows));
      const m = p.margin * 1000;
      const x0 = m, x1 = 1000 - m;
      const yTop = m + p.height * 0.7, yBot = 1000 - m;
      const P = 180;
      const T = env.t1 - env.t0, rowDur = T / rows;
      const [elo, ehi] = envRange(data);
      const contrast = p.contrast == null ? 0.8 : p.contrast;
      const S = data.steps;
      let sigma = rowDur / P * (p.peak || 1.4);
      const stepPeaks = (t) => {
        let i = WC.dsp.searchSorted(S.t, t - sigma * 3), v = 0;
        for (; i < S.t.length && S.t[i] <= t + sigma * 3; i++) {
          const d = (t - S.t[i]) / sigma;
          const a = S.amp[i] || 0;
          v = Math.max(v, (a + (Math.pow(a, 2) * 1.2 - a) * contrast) * Math.exp(-d * d));
        }
        return v;
      };
      const sample = (t) => {
        switch (p.source) {
          case 'steps': return stepPeaks(t);
          case 'wave': return Math.abs(WC.waveAt(data, 'v', t));
          case 'cadence': return WC.normAt(data, 'cadence', t);
          case 'speed': return WC.normAt(data, 'speed', t);
          default: {
            const v = WC.waveAt(data, 'env', t);
            const s = Math.max(0, (v - elo) / Math.max(ehi - elo, 1e-6));
            return v + (Math.pow(s, 1.6) * 1.1 - v) * contrast;
          }
        }
      };
      const fillC = WC.color.resolve(p.fillColor, env.pal);
      ctx.lineJoin = 'round';
      ctx.lineWidth = p.width;
      const sw = p.source === 'steps' ? 0 : Math.round(p.smooth * 8);
      // 줄 목록. 하루에 기록이 여러 개면(data.parts) 기록마다 갈래를 나누고 갈래 사이를 띄운다.
      const lines = [];
      const parts = (data.parts || []).filter((q) => q.end > env.t0 && q.start < env.t1);
      if (parts.length > 1 && p.branches !== false) {
        const total = parts.reduce((n, q) => n + (Math.min(q.end, env.t1) - Math.max(q.start, env.t0)), 0);
        const per = parts.map((q) => Math.max(3, Math.round(rows * (Math.min(q.end, env.t1) - Math.max(q.start, env.t0)) / total)));
        const count = per.reduce((a, b) => a + b, 0);
        const gapK = 4;     // 갈래 사이 = 줄 간격의 몇 배
        const step = (yBot - yTop) / Math.max(1, count - 1 + (parts.length - 1) * (gapK - 1));
        let y = yTop;
        parts.forEach((q, gi) => {
          const a = Math.max(q.start, env.t0), b = Math.min(q.end, env.t1), d = (b - a) / per[gi];
          // 갈래마다 한 색, 첫 줄 왼쪽에 시작 시각
          const col = env.pal.ink[gi % env.pal.ink.length];
          const tp = q.startEpoch != null ? WC.format.dateParts({ startEpoch: q.startEpoch, timezone: data.timezone }) : null;
          for (let r = 0; r < per[gi]; r++) { lines.push({ t: a + r * d, dur: d, y, col, label: r === 0 && tp ? `${tp.hh}:${tp.mm}` : null }); y += step; }
          y += step * (gapK - 1);
        });
      } else {
        for (let r = 0; r < rows; r++) lines.push({ t: env.t0 + r * rowDur, dur: rowDur, y: rows === 1 ? yBot : yTop + (yBot - yTop) * r / (rows - 1) });
      }
      for (const ln of lines) {
        const y = ln.y, tr = ln.t, rowDur = ln.dur;
        sigma = rowDur / P * (p.peak || 1.4);
        let vals = [];
        for (let j = 0; j < P; j++) vals.push(sample(tr + rowDur * j / (P - 1)));
        vals = WC.movingAverage(vals, sw);
        const pts = vals.map((v, j) => {
          const s = j / (P - 1);
          const bell = (1 - p.center) + p.center * Math.pow(Math.sin(Math.PI * s), 2);
          return [x0 + (x1 - x0) * s, y - p.height * Math.min(1.4, v) * bell];
        });
        if (p.fill) {
          ctx.fillStyle = fillC;
          ctx.beginPath();
          ctx.moveTo(pts[0][0], y + 2);
          for (const q of pts) ctx.lineTo(q[0], q[1]);
          ctx.lineTo(pts[P - 1][0], y + 2);
          ctx.closePath();
          ctx.fill();
        }
        ctx.strokeStyle = ln.col || env.color(tr + rowDur / 2);
        ctx.beginPath();
        ctx.moveTo(pts[0][0], pts[0][1]);
        for (const q of pts) ctx.lineTo(q[0], q[1]);
        ctx.stroke();
        if (ln.label) {
          ctx.fillStyle = WC.color.rgba(WC.color.resolve('p:text', env.pal), 0.7);
          ctx.font = `500 16px ${WC.FONTS.sans}`;
          ctx.textAlign = 'right'; ctx.textBaseline = 'middle';
          ctx.fillText(ln.label, x0 - 10, y);
        }
      }
    },
  });
})(window.WC = window.WC || {});
