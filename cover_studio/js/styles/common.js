/* 시각화 스타일 공통 도구
 *
 * 스타일 하나 = WC.registerStyle(id, { label, hint, params, defaults, draw(ctx, data, p, env) })
 *  - params: 오른쪽 패널에 자동으로 만들어지는 설정 목록 (type: range | select | color | check)
 *  - draw: 1000×1000 문서 좌표로 그린다. 저장 크기(3000px 등)는 렌더러가 알아서 맞춘다.
 *  - env: { pal(팔레트), color(t)(시각 → 색), t0, t1(그릴 시간 범위, 초), k(1 문서 단위의 픽셀 수), bg(배경색) }
 * 새 스타일을 만들려면 js/styles/ 에 파일을 하나 더하고 index.html 에 <script> 한 줄을 넣는다.
 */
(function (WC) {
  'use strict';
  const D = WC.dsp;

  WC.styles = {};
  WC.styleOrder = [];
  WC.registerStyle = function (id, def) {
    WC.styles[id] = def;
    if (!WC.styleOrder.includes(id)) WC.styleOrder.push(id);
  };

  // 모든 시각화에 들어가는 설정
  WC.VIZ_COMMON = [
    {
      key: 'colorMode', label: '색을 정하는 기준', type: 'select', default: 'segment',
      options: [['segment', '구간마다 다른 색'], ['part', '기록마다 다른 색'], ['cadence', '걸음 빠르기(분당 걸음)'], ['speed', '이동 속도'],
        ['energy', '걸음 세기'], ['time', '시간 흐름'], ['single', '한 가지 색']],
    },
    { key: 'color', label: '색', type: 'color', default: 'p:ink0', showIf: (p) => p.colorMode === 'single' },
    { key: 'from', label: '그릴 부분: 시작(%)', type: 'range', min: 0, max: 99, step: 1, default: 0 },
    { key: 'to', label: '그릴 부분: 끝(%)', type: 'range', min: 1, max: 100, step: 1, default: 100 },
  ];

  WC.defaultParams = function (styleId) {
    const st = WC.styles[styleId];
    const p = {};
    for (const d of WC.VIZ_COMMON.concat(st.params)) p[d.key] = d.default;
    return Object.assign(p, st.defaults || {});
  };

  const clamp = (v, a, b) => Math.max(a, Math.min(b, v));
  WC.clamp = clamp;

  // 1초 간격 시계열에서 t초 값
  function seriesAt(arr, t) {
    if (!arr || !arr.length) return 0;
    if (t <= 0) return arr[0];
    const i = Math.floor(t);
    if (i >= arr.length - 1) return arr[arr.length - 1];
    return arr[i] + (arr[i + 1] - arr[i]) * (t - i);
  }
  WC.seriesAt = seriesAt;

  // 값 → 0~1 (data.ranges 기준)
  WC.normAt = function (data, name, t) {
    const v = seriesAt(data.series[name], t);
    const [lo, hi] = data.ranges[name] || [0, 1];
    return clamp((v - lo) / Math.max(hi - lo, 1e-6), 0, 1);
  };

  // 파형(10Hz) 값
  WC.waveAt = function (data, which, t) {
    const a = data.wave[which];
    const p = t * data.wave.fs;
    if (p <= 0) return a[0];
    const i = Math.floor(p);
    if (i >= a.length - 1) return a[a.length - 1];
    return a[i] + (a[i + 1] - a[i]) * (p - i);
  };

  WC.segmentIndexAt = function (data, t) {
    const segs = data.segments;
    let lo = 0, hi = segs.length - 1;
    while (lo < hi) {
      const mid = (lo + hi + 1) >> 1;
      if (segs[mid].start <= t) lo = mid; else hi = mid - 1;
    }
    return lo;
  };

  // 시각 t → 색
  WC.makeColorizer = function (data, p, pal) {
    const ink = pal.ink;
    const mode = p.colorMode || 'segment';
    if (mode === 'single') {
      const c = WC.color.resolve(p.color, pal);
      return () => c;
    }
    if (mode === 'segment') {
      return (t) => {
        const i = WC.segmentIndexAt(data, t);
        const c = ink[i % ink.length];
        return data.segments[i] && data.segments[i].kind === 'stop' ? WC.color.mix(c, pal.bg[0], 0.45) : c;
      };
    }
    if (mode === 'time') return (t) => WC.color.gradient(ink, t / Math.max(data.duration, 1));
    // 기록마다 한 색(하루에 이어 붙인 기록이 여럿일 때 data.parts). 기록 사이 틈은 앞 기록 색.
    if (mode === 'part') {
      const parts = data.parts || [{ start: 0, end: data.duration }];
      // 기록끼리 잘 구분되게 팔레트에서 서로 가장 다른 색을 차례로 고른다(가운데 라벨 색은 피함)
      const dist = (a, b) => { const A = WC.color.hexToRgb(a), B = WC.color.hexToRgb(b); return Math.hypot(A[0] - B[0], A[1] - B[1], A[2] - B[2]); };
      const avoid = p.label && p.labelColor ? [WC.color.resolve(p.labelColor, pal)] : [];
      const picked = [ink[0]];
      while (picked.length < Math.min(parts.length, ink.length)) {
        let best = null, bestD = -1;
        for (const c of ink) {
          if (picked.includes(c)) continue;
          const d = Math.min(...picked.concat(avoid).map((x) => dist(c, x)));
          if (d > bestD) { bestD = d; best = c; }
        }
        picked.push(best);
      }
      return (t) => {
        let i = 0;
        while (i < parts.length - 1 && t >= parts[i + 1].start) i++;
        return picked[i % picked.length];
      };
    }
    return (t) => WC.color.gradient(ink, WC.normAt(data, mode, t));
  };

  WC.timeWindow = function (data, p) {
    const T = data.duration;
    let a = clamp((p.from || 0) / 100, 0, 0.99) * T;
    let b = clamp((p.to == null ? 100 : p.to) / 100, 0.01, 1) * T;
    if (b - a < Math.min(5, T * 0.05)) b = Math.min(T, a + Math.min(5, T * 0.05));
    return [a, b];
  };

  // 경로 중 [t0, t1] 부분
  WC.pathSlice = function (data, t0, t1) {
    const P = data.path;
    const t = [], x = [], y = [];
    const n = P.t.length;
    if (!n) return { t, x, y };
    const at = (tt) => [D.interp(tt, P.t, P.x), D.interp(tt, P.t, P.y)];
    if (t0 > P.t[0]) { const q = at(t0); t.push(t0); x.push(q[0]); y.push(q[1]); }
    for (let i = 0; i < n; i++) {
      if (P.t[i] < t0 || P.t[i] > t1) continue;
      t.push(P.t[i]); x.push(P.x[i]); y.push(P.y[i]);
    }
    if (t1 < P.t[n - 1]) { const q = at(t1); t.push(t1); x.push(q[0]); y.push(q[1]); }
    return { t, x, y };
  };

  // 경로를 정사각형 안에 맞추는 변환. 같은 여백이면 경로·발자국·흐름이 같은 자리에 겹친다.
  WC.fitPath = function (data, margin, t0, t1) {
    const s = WC.pathSlice(data, t0, t1);
    let minx = Infinity, maxx = -Infinity, miny = Infinity, maxy = -Infinity;
    for (let i = 0; i < s.x.length; i++) {
      if (s.x[i] < minx) minx = s.x[i]; if (s.x[i] > maxx) maxx = s.x[i];
      if (s.y[i] < miny) miny = s.y[i]; if (s.y[i] > maxy) maxy = s.y[i];
    }
    if (!Number.isFinite(minx)) { minx = maxx = miny = maxy = 0; }
    const size = 1000 * (1 - 2 * clamp(margin, 0, 0.45));
    const k = size / Math.max(maxx - minx, maxy - miny, 1);
    const cx = (minx + maxx) / 2, cy = (miny + maxy) / 2;
    return {
      k, slice: s,
      map: (x, y) => [500 + (x - cx) * k, 500 - (y - cy) * k],
    };
  };

  WC.movingAverage = function (arr, w) {
    w = Math.max(0, Math.round(w));
    if (!w) return arr.slice();
    const n = arr.length, out = new Array(n);
    let s = 0, lo = 0, hi = -1;
    for (let i = 0; i < n; i++) {
      const a = Math.max(0, i - w), b = Math.min(n - 1, i + w);
      while (hi < b) { hi++; s += arr[hi]; }
      while (lo < a) { s -= arr[lo]; lo++; }
      out[i] = s / (hi - lo + 1);
    }
    return out;
  };

  // 색이 같은 점끼리 묶어 한 번에 긋는다(빠르고 이음새가 안 보임)
  WC.strokeColored = function (ctx, pts, colors, width) {
    if (pts.length < 2) return;
    ctx.lineWidth = width;
    let start = 0;
    for (let i = 1; i <= pts.length; i++) {
      if (i < pts.length && colors[i] === colors[start]) continue;
      ctx.beginPath();
      ctx.moveTo(pts[Math.max(0, start - 1)][0], pts[Math.max(0, start - 1)][1]);
      for (let j = start; j < Math.min(i + 1, pts.length); j++) ctx.lineTo(pts[j][0], pts[j][1]);
      ctx.strokeStyle = colors[start];
      ctx.stroke();
      start = i;
    }
  };
})(window.WC = window.WC || {});
