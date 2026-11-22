/* 스타일: 붓 자국 — 걸은 시간을 몇 줄로 나누고, 걸음을 모아 붓으로 한 번씩 찍은 자국으로 그린다.
 * 자국 하나 = 짧은 시간 동안의 걸음. 위쪽 머리는 진하고 아래로 갈수록 옅어지며, 붓털 결이 남는다.
 * 세게 걸은 때일수록 자국이 길고, 멈춘 때는 자국이 비어 있다.
 *
 * 줄 나누기: 하루 = 기록마다 한 줄(기록이 하나면 시간을 5줄로), 주간 = 하루 한 줄(7줄), 월간 = 한 주 한 줄.
 * 레이어 type 'brush' 가 쓴다(js/render/layers.js).
 */
(function (WC) {
  'use strict';

  const defaults = () => ({ margin: 0.1, marks: 36, width: 0.58, fade: 0.92, color: 'p:ink0', colorBy: 'single', seed: 3 });

  // 기록 d의 [a, b) 동안 걸음(시각은 a부터 0초)
  function slice(d, a, b) {
    const S = d.steps, t = [], amp = [];
    for (let i = WC.dsp.searchSorted(S.t, a); i < S.t.length && S.t[i] < b; i++) { t.push(S.t[i] - a); amp.push(S.amp[i] || 0); }
    return { t, amp, T: Math.max(1, b - a) };
  }

  // 여러 날의 걸음을 이어 붙인 한 줄
  function joinSlots(slots) {
    const t = [], amp = [];
    let off = 0;
    for (const s of slots) {
      if (!s.records.length) continue;
      const S = WC.days.steps(s);
      for (let i = 0; i < S.t.length; i++) { t.push(S.t[i] + off); amp.push(S.amp[i]); }
      off += S.T + 20;
    }
    return t.length ? { t, amp, T: Math.max(1, off - 20) } : null;
  }

  function rows(env) {
    const P = env.period;
    if (P) {
      if (P.kind === 'week') return P.slots.map((s) => (s.records.length ? WC.days.steps(s) : null));
      const weeks = [];
      P.slots.forEach((s, i) => { const w = Math.floor((P.lead + i) / 7); (weeks[w] = weeks[w] || []).push(s); });
      return weeks.map(joinSlots);
    }
    const d = env.data;
    if (!d) return [];
    // 하루: 6줄 안팎. 기록이 여럿이면 기록 길이만큼 줄을 나눠 주고(기록마다 1줄 이상) 기록 사이에서 줄을 바꾼다.
    const parts = d.parts && d.parts.length > 1 ? d.parts : [{ start: 0, end: d.duration }];
    const total = parts.reduce((n, q) => n + (q.end - q.start), 0);
    const want = Math.max(6, parts.length);
    const out = [];
    for (const q of parts) {
      const k = Math.max(1, Math.round(want * (q.end - q.start) / total));
      for (let i = 0; i < k; i++) out.push(slice(d, q.start + (q.end - q.start) * i / k, q.start + (q.end - q.start) * (i + 1) / k));
    }
    return out;
  }

  function mark(ctx, x, y, w, len, col, r, fade) {
    const C = WC.color;
    const g = ctx.createLinearGradient(0, y, 0, y + len);
    // 머리는 물감이 뭉쳐 진하고, 꼬리로 갈수록 빨리 옅어진다
    const head = Math.min(0.35, w * 1.1 / len);
    g.addColorStop(0, C.rgba(col, 1));
    g.addColorStop(head, C.rgba(col, 0.97));
    g.addColorStop(Math.min(0.9, head + 0.12), C.rgba(col, 0.62));
    g.addColorStop(1, C.rgba(col, 0.9 * (1 - fade)));
    ctx.fillStyle = g;
    const rr = w / 2;
    ctx.beginPath();
    ctx.moveTo(x, y + rr);
    ctx.quadraticCurveTo(x, y, x + rr, y);
    ctx.quadraticCurveTo(x + w, y, x + w, y + rr);
    ctx.lineTo(x + w * 0.95, y + len);
    ctx.lineTo(x + w * 0.05, y + len);
    ctx.closePath();
    ctx.fill();
    // 붓털 결: 세로로 가늘게 긁어 낸다(이 레이어만 지워지고 바탕은 그대로)
    ctx.save();
    ctx.globalCompositeOperation = 'destination-out';
    for (let i = 0; i < 4; i++) {
      ctx.globalAlpha = 0.12 + r() * 0.3;
      ctx.fillRect(x + w * (0.12 + r() * 0.76), y + len * (0.12 + r() * 0.3), Math.max(0.3, w * 0.06), len);
    }
    ctx.restore();
  }

  function draw(ctx, p, env) {
    const R = rows(env);
    if (!R.length) return;
    const m = p.margin * 1000, x0 = m, x1 = 1000 - m, top = m, bot = 1000 - m;
    const n = R.length, rowH = (bot - top) / n;
    const M = Math.max(4, Math.round(p.marks)), slot = (x1 - x0) / M, w = slot * p.width;
    const r = WC.dsp.rng(p.seed * 7 + 1), noise = WC.dsp.perlin(p.seed * 13 + 2);
    const base = WC.color.resolve(p.color, env.pal);
    R.forEach((row, ri) => {
      if (!row || !row.t.length) return;   // 걷지 않은 날 · 빈 줄
      const col = p.colorBy === 'rows' ? WC.color.gradient(env.pal.ink, n > 1 ? ri / (n - 1) : 0) : base;
      const yBase = top + rowH * (ri + 0.2);
      // 자국마다 그동안의 걸음 세기(평균)와 걸음 밀도
      const cells = [];
      let i0 = 0;
      for (let k = 0; k < M; k++) {
        const a = row.T * k / M, b = row.T * (k + 1) / M;
        while (i0 < row.t.length && row.t[i0] < a) i0++;
        let cnt = 0, sum = 0;
        for (let i = i0; i < row.t.length && row.t[i] < b; i++) { cnt++; sum += row.amp[i]; }
        cells.push(cnt ? { v: sum / cnt, dens: WC.clamp(cnt / ((b - a) * 2.2), 0, 1.2) } : null);
      }
      // 한 줄 안에서 상대적으로 센 때·약한 때가 잘 보이게 줄 평균으로 나눠 본다
      const vs = cells.filter(Boolean).map((c) => c.v);
      const mean = WC.dsp.mean(vs), sd = WC.dsp.std(vs) || 0.05;
      cells.forEach((c, k) => {
        const jx = r() - 0.5, jl = r() - 0.5;
        if (!c) return;                       // 멈춘 때는 비워 둔다
        const z = WC.clamp((c.v - mean) / (sd + 0.05), -2, 2);
        // 머리 높이: 줄을 따라 천천히 오르내리는 물결 + 센 때는 조금 위로
        const lift = rowH * 0.3 * noise(k * 0.07, ri * 3.7 + 0.5) - rowH * 0.06 * z;
        // 길이: 붓 폭의 2.5~8배. 센 때·촘촘히 걸은 때일수록 길게
        const len = Math.min(rowH * 1.05, w * WC.clamp(4.6 + 1.5 * z + 1.2 * (c.dens - 0.8) + jl * 1.4, 2.4, 8));
        mark(ctx, x0 + slot * (k + 0.5) - w / 2 + jx * slot * 0.16, yBase + lift, w, len, col, r, p.fade);
      });
    });
  }

  WC.brush = { draw, defaults, rows };
})(window.WC = window.WC || {});
