/* 신호 처리 도구: 버터워스 필터, filtfilt(위상 지연 없는 필터), 피크 찾기, 시드 난수, 노이즈
 *
 * music/walkmusic/steps.py 가 쓰는 scipy 함수(butter, filtfilt, find_peaks)를
 * 브라우저에서 쓸 수 있게 옮긴 것. Kotlin으로 옮길 때도 이 파일을 그대로 따라가면 된다.
 */
(function (WC) {
  'use strict';

  // 2차 구간(biquad) 계수. type: 'low' | 'high'
  function biquad(type, fc, fs, Q) {
    const w0 = 2 * Math.PI * fc / fs;
    const cos = Math.cos(w0), sin = Math.sin(w0);
    const alpha = sin / (2 * Q);
    let b0, b1, b2;
    if (type === 'low') { b0 = (1 - cos) / 2; b1 = 1 - cos; b2 = (1 - cos) / 2; }
    else { b0 = (1 + cos) / 2; b1 = -(1 + cos); b2 = (1 + cos) / 2; }
    const a0 = 1 + alpha;
    return { b0: b0 / a0, b1: b1 / a0, b2: b2 / a0, a1: (-2 * cos) / a0, a2: (1 - alpha) / a0 };
  }

  // 버터워스 order차(짝수) = biquad 여러 개
  function butterSections(type, fc, fs, order) {
    const nyq = fs / 2;
    fc = Math.min(fc, nyq * 0.9);
    const out = [];
    const n = Math.max(2, order - (order % 2));
    for (let k = 1; k <= n / 2; k++) {
      const Q = 1 / (2 * Math.cos((2 * k - 1) * Math.PI / (2 * n)));
      out.push(biquad(type, fc, fs, Q));
    }
    return out;
  }

  // 한 방향 필터. 첫 값에서 정상 상태로 시작해 앞부분이 튀지 않게 한다.
  function runSection(c, x) {
    const n = x.length, y = new Float64Array(n);
    if (!n) return y;
    const x0 = x[0];
    const G = (c.b0 + c.b1 + c.b2) / (1 + c.a1 + c.a2);
    let z1 = (G - c.b0) * x0, z2 = (c.b2 - c.a2 * G) * x0;
    for (let i = 0; i < n; i++) {
      const xi = x[i];
      const yi = c.b0 * xi + z1;
      z1 = c.b1 * xi - c.a1 * yi + z2;
      z2 = c.b2 * xi - c.a2 * yi;
      y[i] = yi;
    }
    return y;
  }

  function runSections(secs, x) {
    let y = x;
    for (const s of secs) y = runSection(s, y);
    return y;
  }

  // 앞뒤로 한 번씩(위상 지연 0). 양 끝은 홀수 대칭으로 늘려서 가장자리 왜곡을 줄인다.
  function filtfilt(secs, x, pad) {
    const n = x.length;
    if (n < 3) return Float64Array.from(x);
    const P = Math.max(1, Math.min(n - 1, pad | 0));
    const ext = new Float64Array(n + 2 * P);
    for (let i = 0; i < P; i++) ext[i] = 2 * x[0] - x[P - i];
    ext.set(x, P);
    for (let i = 0; i < P; i++) ext[P + n + i] = 2 * x[n - 1] - x[n - 2 - i];
    let y = runSections(secs, ext);
    y.reverse();
    y = runSections(secs, y);
    y.reverse();
    return y.slice(P, P + n);
  }

  // low만: 저역 통과(high 인자), 둘 다: 대역 통과. steps.py 의 butter_filter 와 같은 인자 규칙.
  function butterFilter(x, fs, low, high, order) {
    order = order || 4;
    let secs = [];
    if (low) secs = secs.concat(butterSections('high', low, fs, order));
    if (high) secs = secs.concat(butterSections('low', high, fs, order));
    if (!secs.length) return Float64Array.from(x);
    const slowest = Math.min(low || Infinity, high || Infinity);
    return filtfilt(secs, x, Math.round(fs * 3 / slowest));
  }

  // scipy.signal.find_peaks(x, distance, prominence) 와 같은 순서: 극대 → 거리 → 돌출도
  function findPeaks(x, distance, minProm) {
    const n = x.length;
    let peaks = [];
    let i = 1;
    const imax = n - 1;
    while (i < imax) {
      if (x[i - 1] < x[i]) {
        let ia = i + 1;
        while (ia < imax && x[ia] === x[i]) ia++;
        if (x[ia] < x[i]) {
          peaks.push((i + ia - 1) >> 1);
          i = ia;
        }
      }
      i++;
    }
    if (distance > 1 && peaks.length > 1) {
      const keep = new Uint8Array(peaks.length).fill(1);
      const order = peaks.map((p, k) => k).sort((a, b) => x[peaks[a]] - x[peaks[b]]);
      for (let o = order.length - 1; o >= 0; o--) {
        const j = order[o];
        if (!keep[j]) continue;
        let k = j - 1;
        while (k >= 0 && peaks[j] - peaks[k] < distance) { keep[k] = 0; k--; }
        k = j + 1;
        while (k < peaks.length && peaks[k] - peaks[j] < distance) { keep[k] = 0; k++; }
      }
      peaks = peaks.filter((p, k) => keep[k]);
    }
    if (minProm > 0) {
      peaks = peaks.filter((p) => prominence(x, p) >= minProm);
    }
    return peaks;
  }

  function prominence(x, p) {
    const v = x[p];
    let leftMin = v;
    for (let i = p; i >= 0 && x[i] <= v; i--) if (x[i] < leftMin) leftMin = x[i];
    let rightMin = v;
    for (let i = p; i < x.length && x[i] <= v; i++) if (x[i] < rightMin) rightMin = x[i];
    return v - Math.max(leftMin, rightMin);
  }

  // ---------- 통계 ----------
  function finite(arr) {
    const out = [];
    for (const v of arr) if (Number.isFinite(v)) out.push(v);
    return out;
  }
  function quantile(arr, q) {
    const a = finite(arr).sort((p, r) => p - r);
    if (!a.length) return NaN;
    const pos = (a.length - 1) * q, lo = Math.floor(pos), hi = Math.ceil(pos);
    return a[lo] + (a[hi] - a[lo]) * (pos - lo);
  }
  const median = (arr) => quantile(arr, 0.5);
  function mean(arr) {
    let s = 0, n = 0;
    for (const v of arr) if (Number.isFinite(v)) { s += v; n++; }
    return n ? s / n : NaN;
  }
  function std(arr) {
    const m = mean(arr);
    let s = 0, n = 0;
    for (const v of arr) if (Number.isFinite(v)) { s += (v - m) * (v - m); n++; }
    return n ? Math.sqrt(s / n) : NaN;
  }

  // 정렬된 배열 a에서 v 이상이 처음 나오는 자리(numpy searchsorted left)
  function searchSorted(a, v) {
    let lo = 0, hi = a.length;
    while (lo < hi) {
      const mid = (lo + hi) >> 1;
      if (a[mid] < v) lo = mid + 1; else hi = mid;
    }
    return lo;
  }

  // numpy.interp 와 같음(범위 밖은 양 끝 값)
  function interp(t, xs, ys) {
    const n = xs.length;
    if (!n) return NaN;
    if (t <= xs[0]) return ys[0];
    if (t >= xs[n - 1]) return ys[n - 1];
    const i = searchSorted(xs, t);
    const x0 = xs[i - 1], x1 = xs[i];
    const f = x1 > x0 ? (t - x0) / (x1 - x0) : 0;
    return ys[i - 1] + (ys[i] - ys[i - 1]) * f;
  }

  // ---------- 시드 난수와 노이즈 (같은 시드면 미리보기와 저장 그림이 똑같다) ----------
  function rng(seed) {
    let a = (seed >>> 0) || 1;
    return function () {
      a = (a + 0x6D2B79F5) >>> 0;
      let t = a;
      t = Math.imul(t ^ (t >>> 15), t | 1);
      t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
      return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
    };
  }

  function hashString(s) {
    let h = 2166136261 >>> 0;
    for (let i = 0; i < s.length; i++) { h ^= s.charCodeAt(i); h = Math.imul(h, 16777619) >>> 0; }
    return h >>> 0;
  }

  // 2차원 펄린 노이즈. 반환 범위 약 -1~1
  function perlin(seed) {
    const r = rng(seed);
    const p = new Uint8Array(512);
    const base = Array.from({ length: 256 }, (_, i) => i);
    for (let i = 255; i > 0; i--) {
      const j = Math.floor(r() * (i + 1));
      [base[i], base[j]] = [base[j], base[i]];
    }
    for (let i = 0; i < 512; i++) p[i] = base[i & 255];
    const grad = (h, x, y) => {
      switch (h & 7) {
        case 0: return x + y; case 1: return -x + y; case 2: return x - y; case 3: return -x - y;
        case 4: return x; case 5: return -x; case 6: return y; default: return -y;
      }
    };
    const fade = (t) => t * t * t * (t * (t * 6 - 15) + 10);
    return function (x, y) {
      const X = Math.floor(x) & 255, Y = Math.floor(y) & 255;
      x -= Math.floor(x); y -= Math.floor(y);
      const u = fade(x), v = fade(y);
      const aa = p[p[X] + Y], ab = p[p[X] + Y + 1], ba = p[p[X + 1] + Y], bb = p[p[X + 1] + Y + 1];
      const l1 = grad(aa, x, y) + u * (grad(ba, x - 1, y) - grad(aa, x, y));
      const l2 = grad(ab, x, y - 1) + u * (grad(bb, x - 1, y - 1) - grad(ab, x, y - 1));
      return (l1 + v * (l2 - l1)) * 0.9;
    };
  }

  WC.dsp = {
    butterFilter, findPeaks, prominence, filtfilt, butterSections,
    quantile, median, mean, std, finite, searchSorted, interp,
    rng, hashString, perlin,
  };
})(window.WC = window.WC || {});
