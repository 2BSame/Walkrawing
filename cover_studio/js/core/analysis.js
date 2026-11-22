/* 걸음 분석: 가속도 → 걸음, GPS 정리 → 경로, 멈춤·모퉁이 → 구간, 그림용 시계열
 *
 * 규칙과 숫자는 music/walkmusic/steps.py, segments.py, config.py 를 그대로 옮겼다.
 * (곡과 그림이 같은 걸음·구간을 보도록). 음악 코드는 고치지 않았다.
 *
 * 결과(data)는 그림 그리기에 필요한 것만 담은 가벼운 객체이고, 프로젝트 파일에 그대로 저장된다.
 */
(function (WC) {
  'use strict';
  const D = WC.dsp;

  // music/walkmusic/config.py 의 CONFIG 중 걸음·GPS·구간 부분
  const CONFIG = {
    gravity_lowpass_hz: 0.3,
    highpass_hz: 0.5,
    lowpass_hz: 4.0,
    min_step_gap_sec: 0.3,
    prominence_ratio: 0.5,
    min_prominence: 0.3,
    isolated_step_sec: 2.0,
    cadence_range: [60, 180],
    pca_window_sec: 10.0,
    default_stride_m: 0.7,
    max_gps_accuracy_m: 25.0,
    gps_smooth_points: 5,
    moving_step_sec: 1.5,
    stop_gap_sec: 5.0,
    turn_angle_deg: 60.0,
    turn_window_m: 15.0,
    max_segment_sec: 90.0,
    min_segment_sec: 15.0,
    curviness_step_m: 20.0,
    curviness_deadzone_deg: 5.0,
    curviness_norm: 2.0,
    variability_norm: 0.25,
  };

  const R_EARTH = 6371000;
  const rad = (d) => d * Math.PI / 180;
  const clamp = (v, a, b) => Math.max(a, Math.min(b, v));
  const round = (v, k) => { const m = Math.pow(10, k); return Math.round(v * m) / m; };

  // ---------------------------------------------------------------- 걸음 감지 (steps.py)
  function resampleUniform(t, arr, tu) {
    const n = t.length, m = tu.length, out = new Float64Array(m);
    let j = 0;
    for (let i = 0; i < m; i++) {
      const ti = tu[i];
      while (j < n - 2 && t[j + 1] < ti) j++;
      const span = t[j + 1] - t[j];
      const f = span > 0 ? clamp((ti - t[j]) / span, 0, 1) : 0;
      out[i] = arr[j] + (arr[j + 1] - arr[j]) * f;
    }
    return out;
  }

  // 중력 정보가 없을 때: 창마다 가장 크게 흔들리는 축으로 투영(steps.pca_projection)
  function pcaProjection(x, y, z, fs, winSec) {
    const n = x.length, w = Math.max(Math.round(winSec * fs), 20), out = new Float64Array(n);
    let prev = null;
    for (let s = 0; s < n; s += w) {
      const e = Math.min(n, s + w), len = e - s;
      let mx = 0, my = 0, mz = 0;
      for (let i = s; i < e; i++) { mx += x[i]; my += y[i]; mz += z[i]; }
      mx /= len; my /= len; mz /= len;
      let ax = prev || [0, 0, 1];
      if (len >= 5) {
        const C = [0, 0, 0, 0, 0, 0]; // xx xy xz yy yz zz
        for (let i = s; i < e; i++) {
          const a = x[i] - mx, b = y[i] - my, c = z[i] - mz;
          C[0] += a * a; C[1] += a * b; C[2] += a * c; C[3] += b * b; C[4] += b * c; C[5] += c * c;
        }
        let v = [1, 0.5, 0.25];
        for (let it = 0; it < 50; it++) {
          const nv = [C[0] * v[0] + C[1] * v[1] + C[2] * v[2],
            C[1] * v[0] + C[3] * v[1] + C[4] * v[2],
            C[2] * v[0] + C[4] * v[1] + C[5] * v[2]];
          const nn = Math.hypot(nv[0], nv[1], nv[2]) || 1;
          v = [nv[0] / nn, nv[1] / nn, nv[2] / nn];
        }
        ax = v;
      }
      if (prev && ax[0] * prev[0] + ax[1] * prev[1] + ax[2] * prev[2] < 0) ax = [-ax[0], -ax[1], -ax[2]];
      for (let i = s; i < e; i++) out[i] = (x[i] - mx) * ax[0] + (y[i] - my) * ax[1] + (z[i] - mz) * ax[2];
      prev = ax;
    }
    return out;
  }

  function detectSteps(acc, cfg) {
    const t = acc.t, n = t.length;
    if (n < 200) throw new Error(`가속도 행이 ${n}개뿐이라 걸음을 찾을 수 없습니다.`);
    const dts = new Float64Array(n - 1);
    for (let i = 1; i < n; i++) dts[i - 1] = t[i] - t[i - 1];
    const fsRaw = 1 / D.median(dts);
    const fs = clamp(Math.round(fsRaw), 20, 200);
    const m = Math.ceil((t[n - 1] - t[0]) * fs);
    const tu = new Float64Array(m);
    for (let i = 0; i < m; i++) tu[i] = t[0] + i / fs;
    const x = resampleUniform(t, acc.x, tu), y = resampleUniform(t, acc.y, tu), z = resampleUniform(t, acc.z, tu);

    const mag = new Float64Array(m);
    for (let i = 0; i < m; i++) mag[i] = Math.hypot(x[i], y[i], z[i]);
    let v, mode;
    if (D.median(mag) > 5) {
      const gx = D.butterFilter(x, fs, null, cfg.gravity_lowpass_hz);
      const gy = D.butterFilter(y, fs, null, cfg.gravity_lowpass_hz);
      const gz = D.butterFilter(z, fs, null, cfg.gravity_lowpass_hz);
      v = new Float64Array(m);
      for (let i = 0; i < m; i++) {
        const gn = Math.max(Math.hypot(gx[i], gy[i], gz[i]), 1e-9);
        v[i] = ((x[i] - gx[i]) * gx[i] + (y[i] - gy[i]) * gy[i] + (z[i] - gz[i]) * gz[i]) / gn;
      }
      mode = '중력 포함 가속도 → 수직 성분';
    } else {
      v = pcaProjection(x, y, z, fs, cfg.pca_window_sec);
      mode = '선형 가속도 → 주 흔들림 축';
    }
    const sm = D.butterFilter(v, fs, cfg.highpass_hz, cfg.lowpass_hz);
    const prom = Math.max(cfg.prominence_ratio * D.std(sm), cfg.min_prominence);
    const peaks = D.findPeaks(sm, Math.max(1, Math.floor(fs * cfg.min_step_gap_sec)), prom)
      .filter((p) => p > 0 && p < m - 1);

    let st = [], amp = [];
    for (const p of peaks) {
      const y0 = sm[p - 1], y1 = sm[p], y2 = sm[p + 1];
      const den = y0 - 2 * y1 + y2;
      const off = Math.abs(den) > 1e-12 ? clamp(0.5 * (y0 - y2) / den, -0.5, 0.5) : 0;
      st.push(tu[p] + off / fs);
      amp.push(y1 - 0.25 * (y0 - y2) * off);
    }
    let removed = 0;
    if (st.length >= 3) {
      const keepT = [], keepA = [];
      for (let i = 0; i < st.length; i++) {
        const gp = i > 0 ? st[i] - st[i - 1] : Infinity;
        const gn = i < st.length - 1 ? st[i + 1] - st[i] : Infinity;
        if (Math.min(gp, gn) <= cfg.isolated_step_sec) { keepT.push(st[i]); keepA.push(amp[i]); } else removed++;
      }
      st = keepT; amp = keepA;
    }
    const [lo, hi] = cfg.cadence_range;
    const cad = st.map((ti, i) => {
      if (i === 0) return NaN;
      const c = 60 / (ti - st[i - 1]);
      return c >= lo && c <= hi ? c : NaN;
    });
    return { t: st, amp, cad, tu, sm, fs, info: { fsRaw: round(fsRaw, 2), fs, mode, prominence: round(prom, 3), removed } };
  }

  // ---------------------------------------------------------------- GPS 정리 (segments.clean_gps)
  function haversine(lat1, lon1, lat2, lon2) {
    const p1 = rad(lat1), p2 = rad(lat2), dphi = p2 - p1, dl = rad(lon2 - lon1);
    const a = Math.sin(dphi / 2) ** 2 + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) ** 2;
    return 2 * R_EARTH * Math.asin(Math.sqrt(clamp(a, 0, 1)));
  }
  function bearing(lat1, lon1, lat2, lon2) {
    const p1 = rad(lat1), p2 = rad(lat2), dl = rad(lon2 - lon1);
    const y = Math.sin(dl) * Math.cos(p2);
    const x = Math.cos(p1) * Math.sin(p2) - Math.sin(p1) * Math.cos(p2) * Math.cos(dl);
    return (Math.atan2(y, x) * 180 / Math.PI + 360) % 360;
  }
  const angleDiff = (a, b) => Math.abs(((a - b + 180) % 360 + 360) % 360 - 180);

  function nearStep(stepT, t, within) {
    if (!stepT.length) return false;
    const i = D.searchSorted(stepT, t);
    const l = Math.abs(t - stepT[Math.max(0, i - 1)]);
    const r = Math.abs(stepT[Math.min(stepT.length - 1, i)] - t);
    return Math.min(l, r) <= within;
  }

  function rollingMedian3(a) {
    const n = a.length, out = new Float64Array(n);
    for (let i = 0; i < n; i++) {
      const w = [a[i - 1], a[i], a[i + 1]].filter((v) => v !== undefined);
      w.sort((p, q) => p - q);
      out[i] = w.length === 3 ? w[1] : (w[0] + w[1]) / 2;
    }
    return out;
  }
  function rollingMean(a, k) {
    const n = a.length, h = Math.floor(k / 2), out = new Float64Array(n);
    for (let i = 0; i < n; i++) {
      let s = 0, c = 0;
      for (let j = Math.max(0, i - h); j <= Math.min(n - 1, i - h + k - 1); j++) { s += a[j]; c++; }
      out[i] = s / c;
    }
    return out;
  }

  function cleanGps(loc, stepT, cfg) {
    if (!loc || loc.t.length < 2) return null;
    const anyAcc = Array.prototype.some.call(loc.acc, Number.isFinite);
    const idx = [];
    for (let i = 0; i < loc.t.length; i++) {
      const la = loc.lat[i], lo = loc.lon[i];
      if (!Number.isFinite(la) || !Number.isFinite(lo)) continue;
      if (Math.abs(la) <= 1e-6 && Math.abs(lo) <= 1e-6) continue;
      if (anyAcc && Number.isFinite(loc.acc[i]) && loc.acc[i] > cfg.max_gps_accuracy_m) continue;
      idx.push(i);
    }
    if (idx.length < 2) return null;
    const t = Float64Array.from(idx, (i) => loc.t[i]);
    const lat = rollingMean(rollingMedian3(Float64Array.from(idx, (i) => loc.lat[i])), cfg.gps_smooth_points);
    const lon = rollingMean(rollingMedian3(Float64Array.from(idx, (i) => loc.lon[i])), cfg.gps_smooth_points);
    const n = t.length;
    const moving = Array.from(t, (ti) => nearStep(stepT, ti, cfg.moving_step_sec));
    const cum = new Float64Array(n);
    for (let i = 1; i < n; i++) {
      const d = moving[i - 1] && moving[i] ? haversine(lat[i - 1], lon[i - 1], lat[i], lon[i]) : 0;
      cum[i] = cum[i - 1] + d;
    }
    let gs = Float64Array.from(idx, (i) => loc.speed[i]).map((v) => (v < 0 ? NaN : v));
    let speed;
    const finiteRatio = Array.prototype.filter.call(gs, Number.isFinite).length / n;
    if (finiteRatio > 0.5) {
      const fx = [], fy = [];
      gs.forEach((v, i) => { if (Number.isFinite(v)) { fx.push(t[i]); fy.push(v); } });
      speed = rollingMedian3(Float64Array.from(t, (ti, i) => (Number.isFinite(gs[i]) ? gs[i] : D.interp(ti, fx, fy))));
    } else {
      speed = new Float64Array(n);
      for (let i = 0; i < n; i++) {
        const i0 = Math.max(0, i - 2), i1 = Math.min(n - 1, i + 2);
        speed[i] = (cum[i1] - cum[i0]) / Math.max(t[i1] - t[i0], 1e-6);
      }
    }
    for (let i = 0; i < n; i++) if (!moving[i]) speed[i] = 0;

    let lat0 = 0, lon0 = 0;
    for (let i = 0; i < n; i++) { lat0 += lat[i]; lon0 += lon[i]; }
    lat0 /= n; lon0 /= n;
    const cosLat = Math.cos(rad(lat0));
    const x = Float64Array.from(lon, (v) => R_EARTH * rad(v - lon0) * cosLat);
    const y = Float64Array.from(lat, (v) => R_EARTH * rad(v - lat0));
    return { t, lat, lon, x, y, moving, cum, speed, lat0, lon0 };
  }

  // ---------------------------------------------------------------- 구간 (segments.py)
  function detectTurns(gps, cfg) {
    if (!gps || gps.t.length < 5) return [];
    const { cum, lat, lon, t, moving } = gps;
    const n = t.length, L = cfg.turn_window_m;
    const ang = new Float64Array(n);
    for (let i = 0; i < n; i++) {
      if (!moving[i]) continue;
      // searchsorted(cum, cum[i]-L, 'right') - 1
      let j = D.searchSorted(cum, cum[i] - L);
      while (j < n && cum[j] <= cum[i] - L) j++;
      j -= 1;
      const k = D.searchSorted(cum, cum[i] + L);
      if (j < 0 || k >= n) continue;
      ang[i] = angleDiff(bearing(lat[j], lon[j], lat[i], lon[i]), bearing(lat[i], lon[i], lat[k], lon[k]));
    }
    const turns = [];
    let group = [];
    const flush = () => {
      if (!group.length) return;
      let best = group[0];
      for (const q of group) if (ang[q] > ang[best]) best = q;
      turns.push({ t: t[best], x: gps.x[best], y: gps.y[best], angle: round(ang[best], 1) });
    };
    for (let i = 0; i < n; i++) {
      if (!(ang[i] > cfg.turn_angle_deg)) continue;
      if (group.length && cum[i] - cum[group[group.length - 1]] > L) { flush(); group = []; }
      group.push(i);
    }
    flush();
    return turns;
  }

  function findStops(stepT, t0, t1, cfg) {
    const edges = [t0, ...stepT, t1];
    const out = [];
    for (let i = 0; i < edges.length - 1; i++) {
      if (edges[i + 1] - edges[i] >= cfg.stop_gap_sec) out.push({ start: edges[i], end: edges[i + 1] });
    }
    return out;
  }
  function overlap(a, b, spans) {
    let s = 0;
    for (const sp of spans) s += Math.max(0, Math.min(b, sp.end) - Math.max(a, sp.start));
    return s;
  }
  function mergeShort(bounds, minLen) {
    const b = bounds.slice();
    while (b.length > 2) {
      let i = 0, best = Infinity;
      for (let k = 0; k < b.length - 1; k++) { const l = b[k + 1] - b[k]; if (l < best) { best = l; i = k; } }
      if (best >= minLen) break;
      const nl = b.length - 1;
      if (i === 0) b.splice(1, 1);
      else if (i === nl - 1) b.splice(b.length - 2, 1);
      else if (b[i] - b[i - 1] <= b[i + 2] - b[i + 1]) b.splice(i, 1);
      else b.splice(i + 1, 1);
    }
    return b;
  }
  function splitLong(bounds, maxLen, stops) {
    const out = [bounds[0]];
    for (let k = 0; k < bounds.length - 1; k++) {
      const a = bounds[k], c = bounds[k + 1];
      if (overlap(a, c, stops) < 0.8 * (c - a)) {
        const nn = Math.ceil((c - a) / maxLen);
        for (let j = 1; j < nn; j++) out.push(a + (c - a) * j / nn);
      }
      out.push(c);
    }
    return out;
  }
  function segmentBounds(stepT, gps, t0, t1, cfg) {
    const stops = findStops(stepT, t0, t1, cfg);
    const turns = detectTurns(gps, cfg);
    let cands = [];
    for (const s of stops) {
      if (s.end - s.start >= cfg.min_segment_sec) cands.push(s.start, s.end);
      else cands.push((s.start + s.end) / 2);
    }
    cands = cands.concat(turns.map((x) => x.t));
    cands = Array.from(new Set(cands.filter((c) => c > t0 + 1e-6 && c < t1 - 1e-6))).sort((a, b) => a - b);
    let bounds = mergeShort([t0, ...cands, t1], cfg.min_segment_sec);
    bounds = splitLong(bounds, cfg.max_segment_sec, stops);
    return { bounds, stops, turns };
  }

  // ---------------------------------------------------------------- 그림용 경로
  // GPS가 있으면 GPS, 일부만 있으면 나머지는 마지막 방향으로 이어 그리고, 없으면 걸음으로 길을 만든다.
  function buildPath(gps, steps, cfg) {
    const st = steps.t;
    if (gps && gps.t.length >= 2) {
      const n = gps.t.length;
      const t = Array.from(gps.t), x = Array.from(gps.x), y = Array.from(gps.y);
      // 멈춘 동안의 GPS 흔들림은 그림에서 낙서처럼 보이므로 직전 위치에 고정한다.
      let firstMove = gps.moving.indexOf(true);
      if (firstMove < 0) firstMove = 0;
      let hx = x[firstMove], hy = y[firstMove];
      for (let i = 0; i < n; i++) {
        if (gps.moving[i]) { hx = x[i]; hy = y[i]; } else { x[i] = hx; y[i] = hy; }
      }
      const inside = st.filter((v) => v >= gps.t[0] && v <= gps.t[n - 1]).length;
      const stride = inside > 20 && gps.cum[n - 1] > 10 ? gps.cum[n - 1] / inside : cfg.default_stride_m;
      const headingNear = (fromEnd) => {
        const L = 15;
        let a, b;
        if (fromEnd) { b = n - 1; a = b; while (a > 0 && gps.cum[b] - gps.cum[a] < L) a--; }
        else { a = 0; b = 0; while (b < n - 1 && gps.cum[b] - gps.cum[a] < L) b++; }
        const dx = x[b] - x[a], dy = y[b] - y[a];
        return Math.hypot(dx, dy) > 1 ? Math.atan2(dx, dy) : 0;
      };
      let source = 'gps';
      const after = st.filter((v) => v > gps.t[n - 1] + 2);
      if (after.length > 5) {
        const h = headingNear(true);
        let px = x[n - 1], py = y[n - 1];
        for (const ti of after) { px += stride * Math.sin(h); py += stride * Math.cos(h); t.push(ti); x.push(px); y.push(py); }
        source = 'gps+steps';
      }
      const before = st.filter((v) => v < gps.t[0] - 2);
      if (before.length > 5) {
        const h = headingNear(false);
        let px = x[0], py = y[0];
        const bt = [], bx = [], by = [];
        for (let i = before.length - 1; i >= 0; i--) {
          px -= stride * Math.sin(h); py -= stride * Math.cos(h);
          bt.unshift(before[i]); bx.unshift(px); by.unshift(py);
        }
        t.unshift(...bt); x.unshift(...bx); y.unshift(...by);
        source = 'gps+steps';
      }
      return { t, x, y, source, stride };
    }
    // GPS 없음: 걸음마다 0.7m씩, 케이던스 변화와 부드러운 노이즈로 방향을 틀며 걷는 길
    const noise = D.perlin(st.length * 7919 + 17);
    const t = [], x = [], y = [];
    let h = 0, px = 0, py = 0;
    for (let i = 0; i < st.length; i++) {
      const c = steps.cad[i];
      const dc = Number.isFinite(c) && i > 0 && Number.isFinite(steps.cad[i - 1]) ? (c - steps.cad[i - 1]) / 60 : 0;
      h += noise(i / 90, 0.5) * 0.07 + clamp(dc, -0.2, 0.2) * 0.3;
      px += cfg.default_stride_m * Math.sin(h);
      py += cfg.default_stride_m * Math.cos(h);
      t.push(st[i]); x.push(px); y.push(py);
    }
    return { t, x, y, source: 'steps', stride: cfg.default_stride_m };
  }

  // ---------------------------------------------------------------- 시계열 (1초 간격)
  function windowStats(stepT, vals, center, half, fn) {
    const a = D.searchSorted(stepT, center - half);
    const b = D.searchSorted(stepT, center + half);
    const w = [];
    for (let i = a; i < b; i++) if (Number.isFinite(vals[i])) w.push(vals[i]);
    return w.length ? fn(w) : NaN;
  }

  function curvinessOf(path, cfg) {
    // 경로를 20m마다 다시 찍고 방향 변화를 더한다(summary.py 와 같은 생각)
    const pts = [[path.x[0], path.y[0]]];
    let acc = 0;
    for (let i = 1; i < path.x.length; i++) {
      acc += Math.hypot(path.x[i] - path.x[i - 1], path.y[i] - path.y[i - 1]);
      if (acc >= cfg.curviness_step_m) { pts.push([path.x[i], path.y[i]]); acc = 0; }
    }
    if (pts.length < 3) return { degPerM: 0, norm: 0 };
    let turn = 0;
    for (let i = 1; i < pts.length - 1; i++) {
      const h1 = Math.atan2(pts[i][0] - pts[i - 1][0], pts[i][1] - pts[i - 1][1]) * 180 / Math.PI;
      const h2 = Math.atan2(pts[i + 1][0] - pts[i][0], pts[i + 1][1] - pts[i][1]) * 180 / Math.PI;
      const d = angleDiff(h1, h2);
      if (d > cfg.curviness_deadzone_deg) turn += d;
    }
    const len = (pts.length - 1) * cfg.curviness_step_m;
    const degPerM = turn / Math.max(len, 1);
    return { degPerM, norm: clamp(degPerM / cfg.curviness_norm, 0, 1) };
  }

  // ---------------------------------------------------------------- 전체
  function analyze(rec, cfgOverride) {
    const cfg = Object.assign({}, CONFIG, cfgOverride || {});
    const steps = detectSteps(rec.acc, cfg);
    if (steps.t.length < 10) throw new Error(`걸음이 ${steps.t.length}개만 감지되었습니다. 걷는 동안 기록한 파일인지 확인하세요.`);
    const t0 = rec.acc.t[0], t1 = rec.acc.t[rec.acc.t.length - 1];
    const gps = cleanGps(rec.loc, steps.t, cfg);
    const seg = segmentBounds(steps.t, gps, t0, t1, cfg);
    const path = buildPath(gps, steps, cfg);

    // 걸음 위치
    const sx = steps.t.map((ti) => D.interp(ti, path.t, path.x));
    const sy = steps.t.map((ti) => D.interp(ti, path.t, path.y));

    // 파형(10Hz): 걸음 신호와 1초 RMS 포락선
    const wfs = 10, dec = Math.max(1, Math.round(steps.fs / wfs));
    const wv = [], we = [];
    const half = Math.round(steps.fs / 2);
    let sq = 0, lo = 0, hi = -1;
    for (let i = 0; i < steps.sm.length; i += dec) {
      const a = Math.max(0, i - half), b = Math.min(steps.sm.length - 1, i + half);
      while (hi < b) { hi++; sq += steps.sm[hi] * steps.sm[hi]; }
      while (lo < a) { sq -= steps.sm[lo] * steps.sm[lo]; lo++; }
      wv.push(steps.sm[i]);
      we.push(Math.sqrt(Math.max(0, sq) / (hi - lo + 1)));
    }
    const vScale = D.quantile(wv.map(Math.abs), 0.99) || 1;
    const eScale = D.quantile(we, 0.99) || 1;
    const wave = {
      fs: wfs, // 첫 표본 = 0초(가속도 시작)
      v: wv.map((v) => round(clamp(v / vScale, -1.5, 1.5), 3)),
      env: we.map((v) => round(clamp(v / eScale, 0, 1.5), 3)),
    };

    // 1초 시계열
    const nSec = Math.ceil(t1 - t0) + 1;
    const cadence = [], energy = [], speed = [];
    const stride = path.stride || cfg.default_stride_m;
    for (let s = 0; s < nSec; s++) {
      const tc = t0 + s;
      const c = windowStats(steps.t, steps.cad, tc, 4, D.median);
      cadence.push(Number.isFinite(c) ? round(c, 1) : 0);
      const e = windowStats(steps.t, steps.amp, tc, 3, D.mean);
      energy.push(Number.isFinite(e) ? e : 0);
      let sp;
      if (gps && tc >= gps.t[0] && tc <= gps.t[gps.t.length - 1]) sp = D.interp(tc, gps.t, gps.speed);
      else sp = (Number.isFinite(c) ? c : 0) / 60 * stride;
      speed.push(round(sp, 2));
    }
    const ampHi = D.quantile(steps.amp, 0.95) || 1;
    const energyN = energy.map((v) => round(clamp(v / ampHi, 0, 1), 3));
    const ampN = steps.amp.map((v) => round(clamp(v / ampHi, 0, 1.3), 3));

    // 구간
    const segments = [];
    for (let k = 0; k < seg.bounds.length - 1; k++) {
      const a = seg.bounds[k], b = seg.bounds[k + 1];
      const i0 = D.searchSorted(steps.t, a), i1 = D.searchSorted(steps.t, b);
      const cads = steps.cad.slice(i0, i1), amps = ampN.slice(i0, i1);
      const kind = overlap(a, b, seg.stops) >= 0.5 * (b - a) ? 'stop' : 'walk';
      const c = D.median(cads);
      segments.push({
        start: round(a - t0, 2), end: round(b - t0, 2), kind,
        steps: i1 - i0,
        cadence: Number.isFinite(c) ? round(c, 1) : 0,
        energy: Number.isFinite(D.mean(amps)) ? round(D.mean(amps), 3) : 0,
      });
    }

    const pathDist = (() => {
      let d = 0;
      for (let i = 1; i < path.x.length; i++) d += Math.hypot(path.x[i] - path.x[i - 1], path.y[i] - path.y[i - 1]);
      return d;
    })();
    let pedSteps = null;
    if (rec.ped && rec.ped.steps.length > 1) pedSteps = Math.round(rec.ped.steps[rec.ped.steps.length - 1] - rec.ped.steps[0]);
    const segEnergy = segments.filter((s) => s.kind === 'walk').map((s) => s.energy);
    const curv = curvinessOf(path, cfg);

    const rel = (v) => round(v - t0, 3);
    const data = {
      version: 1,
      label: rec.label,
      device: rec.device,
      startEpoch: rec.origin != null ? rec.origin + t0 : null,
      timezone: rec.timezone,
      duration: round(t1 - t0, 2),
      steps: {
        t: steps.t.map(rel),
        amp: ampN,
        cad: steps.cad.map((v) => (Number.isFinite(v) ? round(v, 1) : null)),
        x: sx.map((v) => round(v, 2)),
        y: sy.map((v) => round(v, 2)),
      },
      path: {
        t: path.t.map(rel), x: path.x.map((v) => round(v, 2)), y: path.y.map((v) => round(v, 2)),
        source: path.source,
      },
      wave,
      series: { fs: 1, cadence, speed, energy: energyN },
      segments,
      segmentSource: 'auto',
      stops: seg.stops.map((s) => ({ start: rel(s.start), end: rel(s.end) })),
      turns: seg.turns.map((x) => ({ t: rel(x.t), x: round(x.x, 2), y: round(x.y, 2), angle: x.angle })),
      stats: {
        steps: steps.t.length,
        pedometerSteps: pedSteps,
        distance: round(gps ? pathDist : steps.t.length * cfg.default_stride_m, 1),
        meanCadence: round(D.median(steps.cad), 1),
        energy: round(D.mean(segEnergy.length ? segEnergy : [0.5]), 3),
        variability: round(clamp(D.std(segEnergy.length > 1 ? segEnergy : [0, 0]) / cfg.variability_norm, 0, 1), 3),
        curviness: round(curv.norm, 3),
        gpsCoverage: gps ? round((gps.t[gps.t.length - 1] - gps.t[0]) / Math.max(1, t1 - t0), 3) : 0,
        detect: steps.info,
      },
      ranges: {
        cadence: [D.quantile(cadence.filter((v) => v > 0), 0.05) || 80, D.quantile(cadence.filter((v) => v > 0), 0.95) || 140],
        speed: [D.quantile(speed, 0.05) || 0, D.quantile(speed, 0.95) || 2],
        energy: [0, 1],
      },
      song: null,
    };
    // 경로 좌표(m)의 기준점. 여러 날의 길을 한 지도에 겹치거나 곡 정보의 모퉁이를 옮길 때 쓴다.
    // 이 브라우저 안(IndexedDB)에만 저장되고, 앨범표지 그림에는 좌표가 들어가지 않는다.
    data.geo = gps ? { lat0: round(gps.lat0, 5), lon0: round(gps.lon0, 5) } : null;
    data.id = `${rec.label}@${data.startEpoch != null ? Math.round(data.startEpoch) : 'x'}`;
    return data;
  }

  // ---------------------------------------------------------------- music 결과(summary.json) 붙이기
  function attachSummary(data, summary) {
    const genres = summary.songs_by_genre || (summary.song ? { [summary.song.genre || 'song']: summary.song } : {});
    const pick = (s) => s && ({
      genre: s.genre, key: s.key, bpm: s.bpm, mode: s.mode, progression: s.progression,
      chords: s.chords, form: s.form || null, length: s.song_length_sec || null,
    });
    const out = {};
    for (const k of Object.keys(genres)) out[k] = pick(genres[k]);
    data.song = {
      label: summary.label || null,
      genres: out,
      defaultGenre: (summary.song && summary.song.genre) || Object.keys(out)[0] || null,
      mood: summary.day && summary.day.mood ? summary.day.mood : null,
    };
    if (Array.isArray(summary.segments) && summary.segments.length) {
      data.segments = summary.segments.map((s) => ({
        start: s.start, end: s.end, kind: s.kind || 'walk', steps: s.steps || 0,
        cadence: s.cadence || 0, energy: s.energy != null ? s.energy : 0.5,
      }));
      data.segmentSource = 'song';
    }
    if (Array.isArray(summary.stops)) data.stops = summary.stops.map((s) => ({ start: s.start, end: s.end }));
    if (Array.isArray(summary.turns) && data.geo) {
      const { lat0, lon0 } = data.geo, cosLat = Math.cos(rad(lat0));
      data.turns = summary.turns.map((x) => ({
        t: x.t, angle: x.angle,
        x: round(R_EARTH * rad(x.lon - lon0) * cosLat, 2), y: round(R_EARTH * rad(x.lat - lat0), 2),
      }));
    }
    return data;
  }

  // ---------------------------------------------------------------- 예시 데이터 (기록 없이 시험)
  // opts: { seed, origin(epoch 초), label, plan: [[시작, 끝, 케이던스, 세기, 속도], ...], heading(도), turnsAt: {초: 각도} }
  function makeSynthetic(opts) {
    opts = opts || {};
    const r = D.rng(opts.seed || 20261121);
    const fs = 50;
    // [시작, 끝, 케이던스, 세기, 속도(m/s)]
    const plan = opts.plan || [[0, 80, 108, 1.0, 1.2], [80, 150, 122, 1.25, 1.45], [150, 175, 0, 0, 0],
      [175, 245, 162, 2.4, 2.6], [245, 330, 102, 0.9, 1.1]];
    const dur = plan[plan.length - 1][1];
    const at = (t) => plan.find((p) => t >= p[0] && t < p[1]) || plan[plan.length - 1];
    const n = dur * fs;
    const acc = { t: new Float64Array(n), x: new Float64Array(n), y: new Float64Array(n), z: new Float64Array(n) };
    let phase = 0, steps = 0, lastCycle = 0;
    const pedT = [], pedS = [];
    for (let i = 0; i < n; i++) {
      const t = i / fs, p = at(t);
      const f = p[2] / 60;
      phase += 2 * Math.PI * f / fs;
      const cyc = Math.floor(phase / (2 * Math.PI));
      if (p[2] > 0 && cyc > lastCycle) steps++;
      lastCycle = cyc;
      const a = p[3] * (2.2 + 0.4 * Math.sin(t * 0.3)) * Math.sin(phase) + (r() - 0.5) * 0.25;
      const tilt = 0.25 * Math.sin(t * 0.05);
      acc.t[i] = t;
      acc.z[i] = (9.81 + a) * Math.cos(tilt);
      acc.y[i] = (9.81 + a) * Math.sin(tilt) + (r() - 0.5) * 0.2;
      acc.x[i] = 0.6 * p[3] * Math.sin(phase / 2) + (r() - 0.5) * 0.2;
      if (i % fs === 0) { pedT.push(t); pedS.push(steps); }
    }
    // GPS: 1초마다. 모퉁이 몇 번, 공원 한 바퀴처럼 휘는 길
    const lat0 = 37.5665, lon0 = 126.978;
    const turnsAt = opts.turnsAt || { 80: 78, 120: -35, 175: 95, 210: 30, 245: -110, 290: 50 };
    const loc = { t: [], lat: [], lon: [], acc: [], speed: [], alt: [] };
    let h = rad(opts.heading == null ? 20 : opts.heading), px = 0, py = 0;
    for (let s = 0; s <= dur; s++) {
      const p = at(s);
      if (turnsAt[s]) h += rad(turnsAt[s]);
      h += Math.sin(s / 17) * 0.012;
      px += p[4] * Math.sin(h); py += p[4] * Math.cos(h);
      loc.t.push(s);
      loc.lat.push(lat0 + (py + (r() - 0.5) * 1.5) / R_EARTH * 180 / Math.PI);
      loc.lon.push(lon0 + (px + (r() - 0.5) * 1.5) / (R_EARTH * Math.cos(rad(lat0))) * 180 / Math.PI);
      loc.acc.push(4 + r() * 3); loc.speed.push(p[4]); loc.alt.push(40);
    }
    const F = (a) => Float64Array.from(a);
    return {
      label: opts.label || '예시_데이터', origin: opts.origin || Date.UTC(2026, 10, 21, 0, 30, 0) / 1000,
      timezone: 'Asia/Seoul', device: '예시', files: {}, acc,
      loc: { t: F(loc.t), lat: F(loc.lat), lon: F(loc.lon), acc: F(loc.acc), speed: F(loc.speed), alt: F(loc.alt) },
      ped: { t: F(pedT), steps: F(pedS) },
    };
  }

  // 한 달치 예시 기록(2026년 10월). 집 근처에서 출발하는 4~12분 산책, 가끔 뛰기·멈춤, 하루 두 번 걷는 날도 있다.
  function makeExampleMonth() {
    const r = D.rng(202610);
    const recs = [];
    for (let day = 1; day <= 31; day++) {
      if (r() > 0.6) continue;
      const walks = r() < 0.2 ? 2 : 1;
      for (let w = 0; w < walks; w++) {
        const hour = w === 0 ? 7 + Math.floor(r() * 5) : 17 + Math.floor(r() * 4);
        const minute = Math.floor(r() * 60);
        const plan = [];
        let t = 0;
        const total = 240 + Math.floor(r() * 480);
        while (t < total) {
          const len = 40 + Math.floor(r() * 90);
          const kind = r();
          const end = Math.min(total, t + len);
          if (kind < 0.12 && t > 0) plan.push([t, end, 0, 0, 0]);
          else if (kind < 0.3) plan.push([t, end, 155 + r() * 15, 2.2, 2.5]);
          else { const c = 98 + r() * 28; plan.push([t, end, c, 0.8 + (c - 98) / 60, 1.0 + (c - 98) / 50]); }
          t = end;
        }
        if (plan[plan.length - 1][2] === 0) plan[plan.length - 1] = [plan[plan.length - 1][0], total, 110, 1, 1.2];
        const turnsAt = {};
        for (let k = 0; k < 4; k++) turnsAt[30 + Math.floor(r() * (total - 40))] = Math.round((r() - 0.5) * 200);
        recs.push(makeSynthetic({
          seed: day * 100 + w + 7, plan, turnsAt, heading: Math.floor(r() * 360),
          origin: Date.UTC(2026, 9, day, hour - 9, minute, 0) / 1000,
          label: `예시_10-${String(day).padStart(2, '0')}_${String(hour).padStart(2, '0')}${String(minute).padStart(2, '0')}`,
        }));
      }
    }
    return recs;
  }

  WC.analysis = { CONFIG, analyze, attachSummary, makeSynthetic, makeExampleMonth, detectSteps, cleanGps };
})(window.WC = window.WC || {});
