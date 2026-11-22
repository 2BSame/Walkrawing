/* 주간·월간 스타일: 흐름 — 기간 동안 걸은 길을 모두 한 지도에 겹치고, 그 길들을 따라 선이 흐른다. 색 = 날짜.
 * 기록에 GPS 기준점이 있고 모두 5km 안이면 실제 위치대로 겹치고, 아니면 길마다 가운데에 맞춰 겹친다.
 */
(function (WC) {
  'use strict';

  WC.registerDayStyle('days_flow', {
    label: '흐름(모든 길 겹치기)',
    params: [
      { key: 'margin', label: '여백', type: 'range', min: 0, max: 0.4, step: 0.01, default: 0.16 },
      { key: 'lines', label: '선 개수', type: 'range', min: 50, max: 4000, step: 10, default: 1100 },
      { key: 'length', label: '선 길이', type: 'range', min: 5, max: 300, step: 1, default: 70 },
      { key: 'follow', label: '길 방향 따르기', type: 'range', min: 0, max: 1, step: 0.05, default: 0.6 },
      { key: 'scale', label: '노이즈 크기', type: 'range', min: 0.3, max: 10, step: 0.1, default: 2.4 },
      { key: 'curl', label: '소용돌이', type: 'range', min: 0, max: 2, step: 0.05, default: 0.8 },
      { key: 'spread', label: '출발점 흩어짐', type: 'range', min: 0, max: 100, step: 1, default: 18 },
      { key: 'width', label: '선 굵기', type: 'range', min: 0.1, max: 4, step: 0.1, default: 0.7 },
      { key: 'alpha', label: '진하기', type: 'range', min: 0.05, max: 1, step: 0.05, default: 0.5 },
      { key: 'seed', label: '모양 번호', type: 'range', min: 0, max: 999, step: 1, default: 7 },
      WC.DAY_COLOR_PARAM,
    ],

    draw(ctx, P, p, env) {
      // 기록마다 길(m)과 걸음 위치(m)를 같은 좌표로
      const items = [];
      P.slots.forEach((s, i) => s.records.forEach((d) => items.push({ d, i })));
      if (!items.length) return;
      const ref = (items.find((it) => it.d.geo) || {}).d;
      const geoOK = items.every((it) => it.d.geo) && ref;
      for (const it of items) it.off = geoOK ? WC.days.geoOffset(ref.geo, it.d.geo) : [0, 0];
      const ext = (xs) => Math.max(...xs) - Math.min(...xs);
      const allX = items.flatMap((it) => it.d.path.x.map((v) => v + it.off[0]));
      const allY = items.flatMap((it) => it.d.path.y.map((v) => v + it.off[1]));
      const overlay = geoOK && Math.max(ext(allX), ext(allY)) < 5000;
      for (const it of items) {
        if (overlay) { it.tx = (x) => x + it.off[0]; it.ty = (y) => y + it.off[1]; continue; }
        const xs = it.d.path.x, ys = it.d.path.y;
        const cx = (Math.max(...xs) + Math.min(...xs)) / 2, cy = (Math.max(...ys) + Math.min(...ys)) / 2;
        const k = 1000 / Math.max(ext(xs), ext(ys), 1);
        it.tx = (x) => (x - cx) * k; it.ty = (y) => (y - cy) * k;
      }
      const box = 1000 * (1 - 2 * p.margin);
      const map = WC.days.fitBox(items.map((it) => it.d.path.x.map(it.tx)), items.map((it) => it.d.path.y.map(it.ty)), 500 - box / 2, 500 - box / 2, box, box);
      // 길 방향 격자
      const G = 40, field = new Float32Array(G * G * 2);
      const segs = [];
      const per = Math.max(1, Math.floor(items.reduce((n, it) => n + it.d.path.x.length, 0) / 900));
      for (const it of items) {
        const xs = it.d.path.x, ys = it.d.path.y;
        for (let j = per; j < xs.length; j += per) {
          const a = map(it.tx(xs[j - per]), it.ty(ys[j - per])), b = map(it.tx(xs[j]), it.ty(ys[j]));
          const L = Math.hypot(b[0] - a[0], b[1] - a[1]);
          if (L > 0.01) segs.push([(a[0] + b[0]) / 2, (a[1] + b[1]) / 2, (b[0] - a[0]) / L, (b[1] - a[1]) / L]);
        }
      }
      for (let gy = 0; gy < G; gy++) for (let gx = 0; gx < G; gx++) {
        const x = (gx + 0.5) * 1000 / G, y = (gy + 0.5) * 1000 / G;
        let best = Infinity, bx = 1, by = 0;
        for (const sg of segs) { const dd = (sg[0] - x) ** 2 + (sg[1] - y) ** 2; if (dd < best) { best = dd; bx = sg[2]; by = sg[3]; } }
        field[(gy * G + gx) * 2] = bx; field[(gy * G + gx) * 2 + 1] = by;
      }
      const noise = WC.dsp.perlin(p.seed * 31 + 5), r = WC.dsp.rng(p.seed + 101);
      const totalSteps = items.reduce((n, it) => n + it.d.steps.t.length, 0) || 1;
      ctx.lineCap = 'round'; ctx.lineJoin = 'round';
      ctx.globalAlpha = p.alpha;
      for (const it of items) {
        const S = it.d.steps, count = Math.round(p.lines * S.t.length / totalSteps);
        ctx.strokeStyle = WC.days.dayColor(P, it.i, env, p.colorBy);
        for (let l = 0; l < count && S.t.length; l++) {
          const j = Math.floor(r() * S.t.length);
          const q = map(it.tx(S.x[j]), it.ty(S.y[j]));
          const a0 = r() * Math.PI * 2, r0 = Math.sqrt(r()) * p.spread;
          let x = q[0] + Math.cos(a0) * r0, y = q[1] + Math.sin(a0) * r0;
          ctx.lineWidth = p.width * (0.6 + 0.8 * (S.amp[j] || 0));
          ctx.beginPath(); ctx.moveTo(x, y);
          const len = p.length * (0.5 + r());
          for (let k = 0; k < len; k++) {
            const gx = WC.clamp(Math.floor(x / 1000 * G), 0, G - 1), gy = WC.clamp(Math.floor(y / 1000 * G), 0, G - 1);
            const na = noise(x / 1000 * p.scale, y / 1000 * p.scale) * Math.PI * 2 * p.curl;
            const vx = field[(gy * G + gx) * 2] * p.follow + Math.cos(na) * (1 - p.follow);
            const vy = field[(gy * G + gx) * 2 + 1] * p.follow + Math.sin(na) * (1 - p.follow);
            const vl = Math.hypot(vx, vy) || 1;
            x += vx / vl * 2.2; y += vy / vl * 2.2;
            if (x < -60 || x > 1060 || y < -60 || y > 1060) break;
            ctx.lineTo(x, y);
          }
          ctx.stroke();
        }
      }
      ctx.globalAlpha = 1;
    },
  });
})(window.WC = window.WC || {});
