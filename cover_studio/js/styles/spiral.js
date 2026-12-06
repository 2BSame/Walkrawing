/* 스타일: 점 나선 — 휴대폰 앱(walk_recorder)의 앨범 표지·아이콘과 같은 모양을 걸음 데이터로 그린다.
 *
 * 앱의 SpiralMark(Ui.kt)와 같은 식: 해바라기 배열(황금각)로 점을 놓고, 바깥으로 갈수록 점이 커진다.
 * 여기서는 점 하나 = 걸음 몇십 개 묶음이다. 가운데가 먼저 걸은 걸음, 바깥이 나중 걸음.
 * 점 크기는 그 묶음의 걸음 세기를 따르고, 멈춘 때는 점이 작아진다. 색은 앱처럼 금색 · 연한 금색 · 흰 점 순서(팔레트 그림 1·2·3색).
 * 하루 = 그날 기록 전부, 주간·월간 = 그 기간 기록 전부(시간순). 레이어 type 'spiral'(js/render/layers.js).
 */
(function (WC) {
  'use strict';

  const PATTERN = [0, 2, 1, 0, 1, 2, 0, 1];   // 앱과 같은 색 순서
  const defaults = () => ({ spread: 1.45, minDots: 30, maxDots: 260, perDot: 60, colorBy: 'pattern' });

  // 그릴 걸음(시간순): [{ amp }]
  function stepsOf(env) {
    const recs = env.period ? env.period.slots.flatMap((s) => s.records) : env.data ? [env.data] : [];
    const out = [];
    for (const d of recs) for (let i = 0; i < d.steps.t.length; i++) out.push(d.steps.amp[i] || 0);
    return out;
  }

  // 이름마다 돌린 각이 다르게(앱의 CoverView와 같은 생각)
  function seedOf(env) {
    const key = env.period ? `${env.period.kind}:${env.period.anchor}` : env.data ? env.data.id || env.data.label : 'x';
    let h = 0;
    for (const ch of key) h = (h * 31 + ch.charCodeAt(0)) & 0x7fffffff;
    return h;
  }

  function draw(ctx, p, env) {
    const amps = stepsOf(env);
    if (!amps.length) return;
    // 점 수: 걸음 perDot개마다 하나(최소 minDots, 최대 maxDots)
    const n = Math.round(WC.clamp(amps.length / p.perDot, p.minDots, p.maxDots));
    const per = amps.length / n;
    const vals = [];
    for (let i = 0; i < n; i++) {
      const a = Math.floor(i * per), b = Math.max(a + 1, Math.floor((i + 1) * per));
      let s = 0;
      for (let k = a; k < b; k++) s += amps[k];
      vals.push(s / (b - a));
    }
    const hi = WC.dsp.quantile(vals, 0.95) || 1;
    const s = 1000, cx = 500, cy = 500;
    const R = s * (30 * 0.86 / 108) * p.spread;
    const golden = Math.PI * (3 - Math.sqrt(5));
    const rot = (seedOf(env) % 360) * Math.PI / 180;
    // 점이 많아지면 겹치지 않게 크기를 줄인다(앱 표지 30점 기준)
    const scale = Math.sqrt(30 / n);
    const ink = env.pal.ink;
    for (let i = 0; i < n; i++) {
      const t = (i + 0.6) / n;
      const r = R * Math.sqrt(t);
      const a = i * golden + rot;
      const strength = WC.clamp(vals[i] / hi, 0.15, 1.15);
      const size = s / 108 * p.spread * (1 + 3.2 * t) * scale * (0.45 + 0.65 * strength);
      ctx.fillStyle = p.colorBy === 'time' ? WC.color.gradient(ink, t) : ink[PATTERN[i % PATTERN.length] % ink.length];
      ctx.beginPath();
      ctx.arc(cx + r * Math.cos(a), cy + r * Math.sin(a), size, 0, Math.PI * 2);
      ctx.fill();
    }
  }

  WC.spiral = { draw, defaults };
})(window.WC = window.WC || {});
