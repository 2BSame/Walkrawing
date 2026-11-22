/* 걸음 기록 그래프: 시간에 따른 분당 걸음(케이던스). 멈춘 때는 회색 띠. 마우스를 올리면 그 시각의 값.
 * 화면에만 쓰는 그래프라 앨범표지에는 들어가지 않는다.
 */
(function (WC) {
  'use strict';

  const INK = '#e0652e';            // 선 색(어두운 바탕에서 검증한 주황)
  const GRID = '#3a3e48', MUTED = '#9a9fac', STOP = 'rgba(154,159,172,0.16)';

  function niceRange(vals) {
    const v = vals.filter((x) => x > 0);
    if (!v.length) return [60, 180];
    let lo = Math.floor((Math.min(...v) - 5) / 20) * 20, hi = Math.ceil((Math.max(...v) + 5) / 20) * 20;
    if (hi - lo < 40) hi = lo + 40;
    return [Math.max(0, lo), hi];
  }

  function mmss(t) {
    const m = Math.floor(t / 60), s = Math.round(t % 60);
    return m ? `${m}분 ${s}초` : `${s}초`;
  }

  // box: 그래프를 넣을 칸. 다시 부르면 새 데이터로 다시 그린다.
  function cadenceChart(box, data) {
    box.textContent = '';
    if (!data) return;
    const wrap = document.createElement('div');
    wrap.className = 'chart';
    const cv = document.createElement('canvas');
    cv.setAttribute('role', 'img');
    const tip = document.createElement('div');
    tip.className = 'chart-tip';
    tip.hidden = true;
    wrap.append(cv, tip);
    box.append(wrap);

    const cad = data.series.cadence, spd = data.series.speed;
    const T = data.duration;
    const [lo, hi] = niceRange(cad);
    cv.setAttribute('aria-label', `시간에 따른 분당 걸음. 평균 ${Math.round(data.stats.meanCadence)}, 범위 ${lo}~${hi}`);
    const pad = { l: 34, r: 8, t: 8, b: 20 };
    let W = 0, H = 0, dpr = 1;
    const X = (t) => pad.l + (W - pad.l - pad.r) * t / T;
    const Y = (v) => pad.t + (H - pad.t - pad.b) * (1 - (v - lo) / (hi - lo));

    function draw(hoverT) {
      W = wrap.clientWidth; H = 130; dpr = window.devicePixelRatio || 1;
      cv.width = Math.round(W * dpr); cv.height = Math.round(H * dpr);
      cv.style.width = W + 'px'; cv.style.height = H + 'px';
      const ctx = cv.getContext('2d');
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
      ctx.clearRect(0, 0, W, H);
      ctx.font = '11px "Noto Sans KR", "Malgun Gothic", sans-serif';
      // 멈춤
      ctx.fillStyle = STOP;
      for (const s of data.stops) ctx.fillRect(X(s.start), pad.t, Math.max(1, X(s.end) - X(s.start)), H - pad.t - pad.b);
      // 눈금
      ctx.strokeStyle = GRID; ctx.lineWidth = 1; ctx.fillStyle = MUTED; ctx.textAlign = 'right'; ctx.textBaseline = 'middle';
      const step = (hi - lo) / 2;
      for (let v = lo; v <= hi + 0.1; v += step) {
        const y = Math.round(Y(v)) + 0.5;
        ctx.beginPath(); ctx.moveTo(pad.l, y); ctx.lineTo(W - pad.r, y); ctx.stroke();
        ctx.fillText(String(Math.round(v)), pad.l - 5, y);
      }
      ctx.textAlign = 'center'; ctx.textBaseline = 'alphabetic';
      const minutes = T / 60;
      const tickEvery = minutes > 20 ? 10 : minutes > 8 ? 5 : minutes > 3 ? 1 : 0.5;
      for (let m = 0; m <= minutes + 1e-6; m += tickEvery) ctx.fillText(`${+m.toFixed(1)}분`, Math.min(W - 14, Math.max(pad.l + 8, X(m * 60))), H - 5);
      // 선과 옅은 면(멈춘 곳에서는 끊는다)
      const runs = [];
      let cur = null;
      for (let i = 0; i < cad.length; i++) {
        if (cad[i] > 0) { if (!cur) { cur = []; runs.push(cur); } cur.push([X(i), Y(Math.min(hi, Math.max(lo, cad[i])))]); }
        else cur = null;
      }
      for (const r of runs) {
        ctx.beginPath();
        ctx.moveTo(r[0][0], Y(lo));
        for (const q of r) ctx.lineTo(q[0], q[1]);
        ctx.lineTo(r[r.length - 1][0], Y(lo));
        ctx.closePath();
        ctx.fillStyle = 'rgba(224,101,46,0.10)';
        ctx.fill();
        ctx.beginPath();
        r.forEach((q, k) => (k ? ctx.lineTo(q[0], q[1]) : ctx.moveTo(q[0], q[1])));
        ctx.strokeStyle = INK; ctx.lineWidth = 2; ctx.lineJoin = 'round'; ctx.lineCap = 'round';
        ctx.stroke();
      }
      // 마우스 위치
      if (hoverT != null) {
        const x = Math.round(X(hoverT)) + 0.5;
        ctx.strokeStyle = MUTED; ctx.lineWidth = 1;
        ctx.beginPath(); ctx.moveTo(x, pad.t); ctx.lineTo(x, H - pad.b); ctx.stroke();
        const c = cad[Math.round(hoverT)];
        if (c > 0) {
          ctx.fillStyle = INK; ctx.strokeStyle = '#23262d'; ctx.lineWidth = 2;
          ctx.beginPath(); ctx.arc(x, Y(Math.min(hi, Math.max(lo, c))), 4.5, 0, Math.PI * 2); ctx.fill(); ctx.stroke();
        }
      }
    }

    function hover(e) {
      const r = cv.getBoundingClientRect();
      const t = Math.max(0, Math.min(T, (e.clientX - r.left - pad.l) / (W - pad.l - pad.r) * T));
      draw(t);
      const i = Math.round(t);
      const c = cad[i] || 0;
      const inStop = data.stops.some((s) => t >= s.start && t <= s.end);
      tip.textContent = `${mmss(t)} · ` + (c > 0 && !inStop ? `분당 ${Math.round(c)}걸음 · ${(spd[i] || 0).toFixed(1)} m/s` : '멈춤');
      tip.hidden = false;
      const x = X(t);
      tip.style.left = Math.min(Math.max(0, x - tip.offsetWidth / 2), W - tip.offsetWidth) + 'px';
    }
    cv.addEventListener('pointermove', hover);
    cv.addEventListener('pointerdown', hover);
    cv.addEventListener('pointerleave', () => { tip.hidden = true; draw(null); });
    draw(null);
    new ResizeObserver(() => draw(null)).observe(wrap);
  }

  // 주간·월간: 날마다 걸음 수 막대. 마우스를 올리면 그날 값, 누르면 onPick(그날).
  function daysChart(box, P, onPick) {
    box.textContent = '';
    if (!P) return;
    const wrap = document.createElement('div');
    wrap.className = 'chart';
    const cv = document.createElement('canvas');
    cv.setAttribute('role', 'img');
    const tip = document.createElement('div');
    tip.className = 'chart-tip';
    tip.hidden = true;
    wrap.append(cv, tip);
    box.append(wrap);
    const vals = P.slots.map((s) => s.stats.steps);
    const raw = Math.max(1, ...vals);
    const unit = raw > 5000 ? 2000 : raw > 2000 ? 1000 : raw > 800 ? 500 : 200;
    const hi = Math.ceil(raw / unit) * unit;
    cv.setAttribute('aria-label', `날마다 걸음 수. ${P.rangeText}, 걸은 날 ${P.totals.walkedDays}일, 가장 많이 걸은 날 ${P.totals.best ? WC.period.md(P.totals.best.key) : '없음'}`);
    const pad = { l: 40, r: 6, t: 8, b: 20 };
    let W = 0, H = 130, hover = -1;
    const bw = () => (W - pad.l - pad.r) / vals.length;
    const Y = (v) => pad.t + (H - pad.t - pad.b) * (1 - v / hi);

    function draw() {
      W = wrap.clientWidth;
      const dpr = window.devicePixelRatio || 1;
      cv.width = Math.round(W * dpr); cv.height = Math.round(H * dpr);
      cv.style.width = W + 'px'; cv.style.height = H + 'px';
      const ctx = cv.getContext('2d');
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
      ctx.clearRect(0, 0, W, H);
      ctx.font = '11px "Noto Sans KR", "Malgun Gothic", sans-serif';
      ctx.strokeStyle = GRID; ctx.lineWidth = 1; ctx.fillStyle = MUTED; ctx.textAlign = 'right'; ctx.textBaseline = 'middle';
      for (const v of [0, hi / 2, hi]) {
        const y = Math.round(Y(v)) + 0.5;
        ctx.beginPath(); ctx.moveTo(pad.l, y); ctx.lineTo(W - pad.r, y); ctx.stroke();
        ctx.fillText(v >= 1000 ? `${+(v / 1000).toFixed(1)}천` : String(v), pad.l - 5, y);
      }
      const w = bw(), gap = Math.min(2, w * 0.25);
      vals.forEach((v, i) => {
        if (!v) return;
        const x = pad.l + i * w + gap / 2, y = Y(v), h = Y(0) - y, bwid = Math.max(1, w - gap);
        const rr = Math.min(4, bwid / 2, h);
        ctx.fillStyle = i === hover ? '#f08350' : INK;
        ctx.beginPath();
        ctx.moveTo(x, Y(0)); ctx.lineTo(x, y + rr); ctx.quadraticCurveTo(x, y, x + rr, y);
        ctx.lineTo(x + bwid - rr, y); ctx.quadraticCurveTo(x + bwid, y, x + bwid, y + rr); ctx.lineTo(x + bwid, Y(0));
        ctx.closePath(); ctx.fill();
      });
      ctx.fillStyle = MUTED; ctx.textAlign = 'center'; ctx.textBaseline = 'alphabetic';
      P.slots.forEach((s, i) => {
        const show = P.kind === 'week' || s.day === 1 || s.day % 5 === 0;
        if (show) ctx.fillText(P.kind === 'week' ? s.wd : String(s.day), pad.l + (i + 0.5) * w, H - 5);
      });
    }

    function onMove(e) {
      const r = cv.getBoundingClientRect();
      const i = Math.floor((e.clientX - r.left - pad.l) / bw());
      if (i < 0 || i >= vals.length) { hover = -1; tip.hidden = true; draw(); return; }
      hover = i;
      draw();
      const s = P.slots[i];
      tip.textContent = `${WC.period.md(s.key)} (${s.wd}) · ` + (s.records.length
        ? `${WC.format.num(s.stats.steps)}걸음 · ${WC.format.distance(s.stats.distance)}${s.records.length > 1 ? ` · 기록 ${s.records.length}개` : ''}`
        : '걷지 않음');
      tip.hidden = false;
      const x = pad.l + (i + 0.5) * bw();
      tip.style.left = Math.min(Math.max(0, x - tip.offsetWidth / 2), W - tip.offsetWidth) + 'px';
    }
    cv.addEventListener('pointermove', onMove);
    cv.addEventListener('pointerleave', () => { hover = -1; tip.hidden = true; draw(); });
    cv.addEventListener('click', (e) => { onMove(e); if (hover >= 0 && P.slots[hover].records.length && onPick) onPick(P.slots[hover]); });
    cv.style.cursor = 'pointer';
    draw();
    new ResizeObserver(draw).observe(wrap);
  }

  WC.chart = { cadenceChart, daysChart };
})(window.WC = window.WC || {});
