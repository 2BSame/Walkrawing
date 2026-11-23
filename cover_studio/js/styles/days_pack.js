/* 주간·월간 스타일 days_pack: 걸은 길 채우기 — 칸을 나누지 않고, 걸은 길 모양들을 그림 자리의 빈 곳에 끼워 채운다.
 *
 *  0. 기록 하나 = 조각 하나(색은 그 기록의 날 색). 같은 날 기록이라도 몇 km 떨어져 있으면
 *     한 지도에 합칠 때 기록마다 점처럼 작아지므로 나눠서 놓는다.
 *  1. 많이 걸은 기록일수록 크게 잡고 큰 조각부터 놓는다. 첫 조각은 가운데에 둔다.
 *  2. 다음 조각은 돌려 가며, 이미 놓인 조각과 겹치지 않는 자리 중 둘레에 가장 꼭 맞는 곳에 끼운다.
 *     들어갈 자리가 없으면 조금씩 줄여 가며 다시 찾는다.
 *  3. 다 놓은 뒤 남은 빈 곳만큼 조각마다 더 키우고, 전체를 그림 자리(frame)에 꽉 맞춘다.
 *  걷지 않은 날은 그리지 않고, 날짜 글씨나 칸 선도 없다. 색은 날짜 순서(또는 걸음 수)를 따른다.
 *
 * 겹침은 그림 자리를 긴 쪽 GRID칸으로 나눈 격자에서 잰다. 길이 지나는 칸 둘레(선 굵기 + 틈)를 '차지한 칸'으로 친다.
 * 배치는 같은 기간·같은 자리면 한 번만 계산해 두고 미리보기와 저장에 같이 쓴다(가짜 한 달 34조각 ≈ 0.1초).
 */
(function (WC) {
  'use strict';

  const GRID = 120;                                           // 그림 자리 긴 쪽 칸 수
  const ANGLES = 12;                                          // 돌려 볼 각도 수(30°씩)
  const FILL = 2.2;                                           // 조각들 겉상자 넓이 합 = 그림 자리 × FILL(선이라 서로 맞물리므로 1보다 크게)
  const SHRINK = [1, 0.9, 0.8, 0.7, 0.6, 0.5, 0.42, 0.35, 0.28, 0.2];
  const GROW = 1.05, GROW_MAX = 3;                            // 빈 곳 채우기: 한 번에 5%씩, 처음 크기의 3배까지
  const SHIFTS = [[0, 0], [1, 0], [-1, 0], [0, 1], [0, -1], [1, 1], [-1, -1], [1, -1], [-1, 1], [2, 0], [-2, 0], [0, 2], [0, -2]];
  const STEP = 0.004;                                         // 겹침 재기용 점 간격(반지름 1 기준)
  const cache = new Map();

  // 기록 하나의 길을 반지름 1 원 안으로 옮긴다(화면 방향: 아래가 +y). dense = 선을 따라 촘촘히 찍은 점 [x, y, x, y, …]
  function shapeOf(d) {
    const ps = [[d.path.x, d.path.y]].filter(([xs]) => xs && xs.length >= 2);
    if (!ps.length) return null;
    let x0 = Infinity, x1 = -Infinity, y0 = Infinity, y1 = -Infinity;
    for (const [xs, ys] of ps) xs.forEach((x, k) => { const y = ys[k]; if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y; });
    const cx = (x0 + x1) / 2, cy = (y0 + y1) / 2;
    let R = 1;
    for (const [xs, ys] of ps) xs.forEach((x, k) => { R = Math.max(R, Math.hypot(x - cx, ys[k] - cy)); });
    const lines = ps.map(([xs, ys]) => [xs.map((x) => (x - cx) / R), ys.map((y) => -(y - cy) / R)]);
    const dense = [];
    for (const [xs, ys] of lines) {
      for (let k = 0; k < xs.length; k++) {
        if (k) {
          const n = Math.ceil(Math.hypot(xs[k] - xs[k - 1], ys[k] - ys[k - 1]) / STEP);
          for (let j = 1; j < n; j++) dense.push(xs[k - 1] + (xs[k] - xs[k - 1]) * j / n, ys[k - 1] + (ys[k] - ys[k - 1]) * j / n);
        }
        dense.push(xs[k], ys[k]);
      }
    }
    return { lines, dense: Float32Array.from(dense), foot: Math.max(0.3, (x1 - x0) * (y1 - y0) / (R * R)) };
  }

  // 각도 a·크기 s(반지름)로 놓을 때 선이 지나는 칸들(가운데 칸 기준 상대 위치). 겹침이 빨리 드러나게 성기게 섞은 순서로 둔다.
  function raster(sh, a, s, g) {
    const c = Math.cos(a), sn = Math.sin(a), d = sh.dense;
    const stride = 2 * Math.max(1, Math.floor(0.45 * g / s / STEP));
    const seen = new Set(), xs = [], ys = [];
    let minX = 0, maxX = 0, minY = 0, maxY = 0;
    const add = (x, y) => {
      const cx = Math.round((x * c - y * sn) * s / g), cy = Math.round((x * sn + y * c) * s / g);
      const key = (cx + 4096) * 8192 + cy + 4096;
      if (seen.has(key)) return;
      seen.add(key); xs.push(cx); ys.push(cy);
      if (cx < minX) minX = cx; if (cx > maxX) maxX = cx; if (cy < minY) minY = cy; if (cy > maxY) maxY = cy;
    };
    for (let k = 0; k < d.length; k += stride) add(d[k], d[k + 1]);
    add(d[d.length - 2], d[d.length - 1]);
    const n = xs.length, ox = new Int16Array(n), oy = new Int16Array(n);
    let m = 0;
    for (let r = 0; r < 7; r++) for (let i = r; i < n; i += 7) { ox[m] = xs[i]; oy[m] = ys[i]; m++; }
    return { ox, oy, minX, maxX, minY, maxY };
  }

  const diskOf = (r) => {
    const out = [];
    for (let y = -r; y <= r; y++) for (let x = -r; x <= r; x++) if (x * x + y * y <= r * r + 0.5) out.push(x, y);
    return out;
  };

  // occ = 차지한 칸(선 + 틈), near = 그 둘레(꼭 맞는지 재는 데 씀, 그림 자리 가장자리도 포함)
  function makeGrid(gw, gh, g, r) {
    const G = { gw, gh, g, occ: new Uint16Array(gw * gh), near: new Uint16Array(gw * gh), disk: diskOf(r), ring: diskOf(r + 3) };
    const band = 3;
    for (let y = 0; y < gh; y++) for (let x = 0; x < gw; x++) {
      if (x < band || y < band || x >= gw - band || y >= gh - band) G.near[y * gw + x] = 1;
    }
    return G;
  }

  // 길 하나를 격자에 찍는다(v = 1) / 지운다(v = -1)
  function stamp(G, R, px, py, v) {
    const put = (grid, off, x, y) => {
      for (let k = 0; k < off.length; k += 2) {
        const xx = x + off[k], yy = y + off[k + 1];
        if (xx >= 0 && yy >= 0 && xx < G.gw && yy < G.gh) grid[yy * G.gw + xx] += v;
      }
    };
    for (let i = 0; i < R.ox.length; i++) {
      put(G.occ, G.disk, px + R.ox[i], py + R.oy[i]);
      put(G.near, G.ring, px + R.ox[i], py + R.oy[i]);
    }
  }

  // 놓을 수 있으면 둘레에 맞닿는 칸 수(클수록 꼭 맞음), 못 놓으면 -1. loose면 겹친 칸 수를 음수로 돌려준다.
  function fit(G, R, px, py, loose) {
    if (px + R.minX < 0 || py + R.minY < 0 || px + R.maxX >= G.gw || py + R.maxY >= G.gh) return loose ? -Infinity : -1;
    let touch = 0, hit = 0;
    for (let i = 0; i < R.ox.length; i++) {
      const j = (py + R.oy[i]) * G.gw + px + R.ox[i];
      if (G.occ[j]) { if (!loose) return -1; hit++; } else if (G.near[j]) touch++;
    }
    return loose ? -hit : touch;
  }

  // 크기 s일 때 가장 꼭 맞는 자리(2칸 간격으로 훑고, 고른 자리 둘레 1칸을 다시 본다)
  function bestSpot(G, sh, s, angles, loose) {
    let best = null;
    const better = (t, px, py, a, R) => { if (t > (best ? best.t : (loose ? -Infinity : -1))) best = { t, px, py, a, R }; };
    for (const a of angles) {
      const R = raster(sh, a, s, G.g);
      for (let py = -R.minY; py + R.maxY < G.gh; py += 2) {
        for (let px = -R.minX; px + R.maxX < G.gw; px += 2) better(fit(G, R, px, py, loose), px, py, a, R);
      }
    }
    if (best) {
      const { px, py, a, R } = best;
      for (let dy = -1; dy <= 1; dy++) for (let dx = -1; dx <= 1; dx++) if (dx || dy) better(fit(G, R, px + dx, py + dy, loose), px + dx, py + dy, a, R);
    }
    return best;
  }

  function layout(P, frame, lwMul) {
    const [ax0, ay0, ax1, ay1] = frame, aw = ax1 - ax0, ah = ay1 - ay0;
    const items = [];
    P.slots.forEach((slot, i) => slot.records.forEach((d) => {   // i = 그 날(색), 조각은 기록마다
      const sh = shapeOf(d);
      if (sh) items.push({ i, sh, steps: (d.stats && d.stats.steps) || 0 });
    }));
    if (!items.length) return { items, lw: 3 };

    // 크기: 걸음 수의 제곱근에 비례(가장 작아도 가장 큰 기록의 0.45), 조각들 겉상자 넓이 합이 그림 자리의 FILL배쯤 되게
    const maxSteps = Math.max(1, ...items.map((it) => it.steps));
    for (const it of items) it.w = Math.max(0.45, Math.sqrt(it.steps / maxSteps));
    const k = Math.sqrt(FILL * aw * ah / items.reduce((n, it) => n + it.w * it.w * it.sh.foot, 0));
    for (const it of items) it.target = Math.min(k * it.w, 0.5 * Math.max(aw, ah));
    const meanS = items.reduce((n, it) => n + it.target, 0) / items.length;
    const lw = WC.clamp(meanS * 0.03, 2.2, 8) * lwMul;

    const g = Math.max(aw, ah) / GRID;
    const G = makeGrid(Math.max(4, Math.floor(aw / g)), Math.max(4, Math.floor(ah / g)), g, 1 + Math.ceil((lw + 4) / g));
    const angles = Array.from({ length: ANGLES }, (_, n) => n * 2 * Math.PI / ANGLES);
    const order = items.slice().sort((a, b) => b.target - a.target || a.i - b.i);

    order.forEach((it, n) => {
      let spot = null;
      for (const f of SHRINK) {
        const s = it.target * f;
        if (n === 0) {                                          // 첫 길은 가운데
          const px = Math.floor(G.gw / 2), py = Math.floor(G.gh / 2);
          for (const a of angles) {
            const R = raster(it.sh, a, s, g);
            if (fit(G, R, px, py) >= 0) { spot = { px, py, a, R }; break; }
          }
        } else spot = bestSpot(G, it.sh, s, angles, false);
        if (spot) { it.s = s; break; }
      }
      if (!spot) {                                              // 그래도 없으면 가장 덜 겹치는 곳
        it.s = it.target * SHRINK[SHRINK.length - 1];
        spot = bestSpot(G, it.sh, it.s, angles, true);
      }
      Object.assign(it, { px: spot.px, py: spot.py, a: spot.a, R: spot.R });
      stamp(G, it.R, it.px, it.py, 1);
    });

    // 남은 빈 곳만큼 키우기(조금 옮기거나 5°쯤 돌려서라도)
    for (let pass = 0; pass < 30; pass++) {
      let grew = false;
      for (const it of order) {
        if (it.s * GROW > it.target * GROW_MAX) continue;
        stamp(G, it.R, it.px, it.py, -1);
        const s = it.s * GROW;
        let ok = false;
        for (const da of [0, 1, -1]) {
          const a = it.a + da * Math.PI / 36, R = raster(it.sh, a, s, g);
          const sh = SHIFTS.find(([dx, dy]) => fit(G, R, it.px + dx, it.py + dy) >= 0);
          if (sh) { Object.assign(it, { s, a, R, px: it.px + sh[0], py: it.py + sh[1] }); ok = true; break; }
        }
        stamp(G, it.R, it.px, it.py, 1);
        grew = grew || ok;
      }
      if (!grew) break;
    }

    // 실제 선이 차지하는 범위를 그림 자리에 꽉 맞춘다(틈도 같이 커져서 겹치지 않는다)
    let x0 = Infinity, x1 = -Infinity, y0 = Infinity, y1 = -Infinity;
    for (const it of order) {
      it.cx = ax0 + (it.px + 0.5) * g; it.cy = ay0 + (it.py + 0.5) * g;
      const c = Math.cos(it.a), sn = Math.sin(it.a);
      for (const [xs, ys] of it.sh.lines) xs.forEach((x, k) => {
        const qx = it.cx + (x * c - ys[k] * sn) * it.s, qy = it.cy + (x * sn + ys[k] * c) * it.s;
        if (qx < x0) x0 = qx; if (qx > x1) x1 = qx; if (qy < y0) y0 = qy; if (qy > y1) y1 = qy;
      });
    }
    const Z = Math.min((aw - lw * 3) / Math.max(1, x1 - x0), (ah - lw * 3) / Math.max(1, y1 - y0));
    return { items, lw, Z, bx: (x0 + x1) / 2, by: (y0 + y1) / 2, fx: (ax0 + ax1) / 2, fy: (ay0 + ay1) / 2 };
  }

  function getLayout(P, frame, lwMul) {
    const key = P.slots.map((s) => `${s.key}:${s.records.map((d) => d.id || d.label).join(',')}`).join('|') + `#${frame.join(',')}#${lwMul}`;
    if (!cache.has(key)) {
      if (cache.size > 12) cache.delete(cache.keys().next().value);
      cache.set(key, layout(P, frame, lwMul));
    }
    return cache.get(key);
  }

  WC.registerDayStyle('days_pack', {
    label: '걸은 길 채우기',
    params: [
      { key: 'lineWidth', label: '선 굵기', type: 'range', min: 0.3, max: 3, step: 0.1, default: 1 },
      WC.DAY_COLOR_PARAM,
    ],

    draw(ctx, P, p, env) {
      const frame = Array.isArray(p.frame) ? p.frame : [60, 60, 940, 940];
      const L = getLayout(P, frame, p.lineWidth);
      ctx.lineWidth = L.lw; ctx.lineJoin = 'round'; ctx.lineCap = 'round';
      for (const it of L.items) {
        const col = WC.days.dayColor(P, it.i, env, p.colorBy);
        const c = Math.cos(it.a), sn = Math.sin(it.a);
        const map = (x, y) => [L.fx + (it.cx + (x * c - y * sn) * it.s - L.bx) * L.Z, L.fy + (it.cy + (x * sn + y * c) * it.s - L.by) * L.Z];
        ctx.strokeStyle = col; ctx.fillStyle = col;
        for (const [xs, ys] of it.sh.lines) {
          ctx.beginPath();
          xs.forEach((x, k) => { const q = map(x, ys[k]); if (k) ctx.lineTo(q[0], q[1]); else ctx.moveTo(q[0], q[1]); });
          ctx.stroke();
          const q0 = map(xs[0], ys[0]);
          ctx.beginPath(); ctx.arc(q0[0], q0[1], L.lw * 1.5, 0, Math.PI * 2); ctx.fill();
        }
      }
    },
  });

  WC.days.packLayout = getLayout;   // 콘솔에서 배치 살펴보기용

  // 하루 모드용: 기록 여러 개를 기간 묶음 모양으로(기록 하나 = 한 칸 → 기록마다 다른 색)
  WC.days.packPeriod = (records) => (records.length ? {
    kind: 'day',
    slots: records.map((d) => ({ key: String(d.id), records: [d], stats: { steps: (d.stats && d.stats.steps) || 0 } })),
  } : null);
})(window.WC = window.WC || {});
