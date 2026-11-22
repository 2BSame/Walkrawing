/* 주간·월간 그림 스타일 공통 도구
 *
 * 스타일 하나 = WC.registerDayStyle(id, { label, params, draw(ctx, period, p, env) })
 *  - period: js/core/period.js 의 build 결과. slots[i] = 하루(걷지 않은 날도 들어 있음)
 *  - 하루에 기록이 여러 개면 시간 순서대로 이어 붙여 한 날로 본다.
 */
(function (WC) {
  'use strict';
  const R_EARTH = 6371000, rad = (d) => d * Math.PI / 180;

  WC.dayStyles = {};
  WC.registerDayStyle = (id, def) => { WC.dayStyles[id] = def; };
  WC.defaultDayParams = (id) => {
    const p = {};
    for (const d of WC.dayStyles[id].params) p[d.key] = d.default;
    return p;
  };

  const cache = new WeakMap();
  function cached(slot, key, fn) {
    let c = cache.get(slot);
    if (!c) { c = {}; cache.set(slot, c); }
    if (!(key in c)) c[key] = fn();
    return c[key];
  }

  const GAP = 4; // 기록과 기록 사이(초)

  // 하루의 걸음을 이어 붙인다: { t, amp, T }
  function steps(slot) {
    return cached(slot, 'steps', () => {
      const t = [], amp = [];
      let off = 0;
      for (const d of slot.records) {
        for (let i = 0; i < d.steps.t.length; i++) { t.push(off + d.steps.t[i]); amp.push(d.steps.amp[i] || 0); }
        off += d.duration + GAP;
      }
      return { t, amp, T: Math.max(1, off - GAP) };
    });
  }

  // 하루의 파형(10Hz)을 이어 붙인다: { v, fs, T }
  function wave(slot) {
    return cached(slot, 'wave', () => {
      const v = [];
      let fs = 10;
      for (const d of slot.records) {
        fs = d.wave.fs;
        for (const x of d.wave.v) v.push(x);
        for (let k = 0; k < GAP * fs; k++) v.push(0);
      }
      return { v, fs, T: Math.max(1, v.length / fs) };
    });
  }

  // 하루의 1초 시계열(분당 걸음 등)을 이어 붙인다
  function series(slot, name) {
    return cached(slot, 'series-' + name, () => {
      const out = [];
      for (const d of slot.records) {
        for (const x of d.series[name]) out.push(x);
        for (let k = 0; k < GAP; k++) out.push(0);
      }
      return out;
    });
  }

  // 기준점(geo)에서 이 기록 기준점까지 몇 m 떨어져 있나
  function geoOffset(ref, g) {
    if (!ref || !g) return [0, 0];
    return [R_EARTH * rad(g.lon0 - ref.lon0) * Math.cos(rad(ref.lat0)), R_EARTH * rad(g.lat0 - ref.lat0)];
  }

  // 하루의 길(여러 기록이면 같은 지도 위에): [[x[], y[]], ...] (m, 북쪽이 +y)
  function paths(slot) {
    return cached(slot, 'paths', () => {
      const ref = (slot.records.find((d) => d.geo) || {}).geo;
      return slot.records.map((d) => {
        const [ox, oy] = geoOffset(ref, d.geo);
        return [d.path.x.map((v) => v + ox), d.path.y.map((v) => v + oy)];
      });
    });
  }

  // i번째 날의 색. colorBy: 'order'(시간 순서대로 팔레트를 지나감) | 'steps'(많이 걸은 날일수록 뒤쪽 색)
  function dayColor(P, i, env, colorBy) {
    const ink = env.pal.ink;
    if (colorBy === 'steps') {
      const max = Math.max(1, ...P.slots.map((s) => s.stats.steps));
      return WC.color.gradient(ink, P.slots[i].stats.steps / max);
    }
    return WC.color.gradient(ink, P.slots.length > 1 ? i / (P.slots.length - 1) : 0);
  }

  // 점들을 상자 안에 비율을 지켜 맞춘다
  function fitBox(xsList, ysList, bx, by, bw, bh) {
    let x0 = Infinity, x1 = -Infinity, y0 = Infinity, y1 = -Infinity;
    xsList.forEach((xs, k) => xs.forEach((x, i) => {
      const y = ysList[k][i];
      if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y;
    }));
    if (!Number.isFinite(x0)) return null;
    const s = Math.min(bw, bh) / Math.max(x1 - x0, y1 - y0, 1);
    const cx = (x0 + x1) / 2, cy = (y0 + y1) / 2;
    return (x, y) => [bx + bw / 2 + (x - cx) * s, by + bh / 2 - (y - cy) * s];
  }

  WC.days = { steps, wave, series, paths, dayColor, fitBox, geoOffset };

  // 공통 설정
  WC.DAY_COLOR_PARAM = {
    key: 'colorBy', label: '날마다 색', type: 'select', default: 'order',
    options: [['order', '날짜 순서대로'], ['steps', '많이 걸은 날일수록 진하게']],
  };
})(window.WC = window.WC || {});
