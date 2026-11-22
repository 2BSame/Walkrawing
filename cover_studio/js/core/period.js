/* 기간 묶기: 여러 기록을 날짜별로 모으고, 주간(월~일) · 월간 단위로 나눠 합계를 낸다.
 *
 * 날짜는 기록한 곳의 시간대로 센다(Metadata의 timezone, 없으면 이 컴퓨터 시간대).
 * 결과(period)는 그림 스타일(styles/days_*.js)과 화면이 같이 쓴다:
 *   { kind: 'week'|'month', anchor, slots: [{ key, day, wd, records, stats }], lead, totals, rangeText, title }
 *   slots는 걷지 않은 날까지 빠짐없이 들어 있다(주간 7칸, 월간은 그달 날짜 수만큼).
 */
(function (WC) {
  'use strict';
  const pad = (n) => String(n).padStart(2, '0');
  const WD = ['월', '화', '수', '목', '금', '토', '일'];

  function dayKey(data) {
    const p = WC.format.dateParts(data);
    return p ? `${p.y}-${p.m}-${p.d}` : null;
  }
  const keyToUTC = (k) => { const [y, m, d] = k.split('-').map(Number); return Date.UTC(y, m - 1, d); };
  const utcToKey = (ms) => { const t = new Date(ms); return `${t.getUTCFullYear()}-${pad(t.getUTCMonth() + 1)}-${pad(t.getUTCDate())}`; };
  const addDays = (k, n) => utcToKey(keyToUTC(k) + n * 86400000);
  const weekday = (k) => (new Date(keyToUTC(k)).getUTCDay() + 6) % 7;   // 0 = 월요일
  const weekStart = (k) => addDays(k, -weekday(k));
  const monthKey = (k) => k.slice(0, 7);
  const daysInMonth = (mk) => { const [y, m] = mk.split('-').map(Number); return new Date(Date.UTC(y, m, 0)).getUTCDate(); };
  const md = (k) => `${+k.slice(5, 7)}.${+k.slice(8, 10)}`;

  function anchorOf(kind, key) {
    if (kind === 'week') return weekStart(key);
    if (kind === 'month') return monthKey(key);
    return key;
  }

  function slotStats(records) {
    const s = { steps: 0, distance: 0, duration: 0, cadence: 0 };
    let w = 0;
    for (const d of records) {
      s.steps += d.stats.steps;
      s.distance += d.stats.distance;
      s.duration += d.duration;
      if (Number.isFinite(d.stats.meanCadence)) { s.cadence += d.stats.meanCadence * d.stats.steps; w += d.stats.steps; }
    }
    s.cadence = w ? s.cadence / w : 0;
    return s;
  }

  // records: 분석한 기록 배열. kind: 'week' | 'month'. anchor: 주 시작일(YYYY-MM-DD) 또는 달(YYYY-MM)
  function build(records, kind, anchor) {
    const byDay = new Map();
    for (const d of records) {
      const k = dayKey(d);
      if (!k) continue;
      if (!byDay.has(k)) byDay.set(k, []);
      byDay.get(k).push(d);
    }
    for (const list of byDay.values()) list.sort((a, b) => a.startEpoch - b.startEpoch);
    let keys = [], lead = 0;
    if (kind === 'week') {
      for (let i = 0; i < 7; i++) keys.push(addDays(anchor, i));
    } else {
      const n = daysInMonth(anchor);
      for (let i = 1; i <= n; i++) keys.push(`${anchor}-${pad(i)}`);
      lead = weekday(keys[0]);
    }
    const slots = keys.map((key) => {
      const recs = byDay.get(key) || [];
      return { key, day: +key.slice(8, 10), wd: WD[weekday(key)], records: recs, stats: slotStats(recs) };
    });
    const walked = slots.filter((s) => s.records.length);
    const totals = slotStats(walked.flatMap((s) => s.records));
    totals.walkedDays = walked.length;
    totals.totalDays = slots.length;
    totals.records = walked.reduce((n, s) => n + s.records.length, 0);
    totals.avgSteps = walked.length ? totals.steps / walked.length : 0;
    totals.best = walked.length ? walked.reduce((a, b) => (b.stats.steps > a.stats.steps ? b : a)) : null;
    // 그림에서 걸음 빠르기 색을 기간 전체 기준으로 맞추려고 범위를 모은다
    const lo = walked.flatMap((s) => s.records.map((d) => d.ranges.cadence[0]));
    const hi = walked.flatMap((s) => s.records.map((d) => d.ranges.cadence[1]));
    totals.cadenceRange = [lo.length ? Math.min(...lo) : 90, hi.length ? Math.max(...hi) : 140];

    const [y, m] = anchor.split('-').map(Number);
    const rangeText = kind === 'week' ? `${md(keys[0])} – ${md(keys[6])}` : `${y}.${pad(m)}`;
    const title = kind === 'week'
      ? `${+keys[0].slice(5, 7)}월 ${+keys[0].slice(8)}일 – ${+keys[6].slice(5, 7) !== +keys[0].slice(5, 7) ? +keys[6].slice(5, 7) + '월 ' : ''}${+keys[6].slice(8)}일, 한 주 걸음`
      : `${m}월, 한 달 걸음`;
    return { kind, anchor, slots, lead, totals, rangeText, title, year: y };
  }

  // 기록이 있는 주·달 목록(최근 것이 먼저): [{ anchor, label, records, days }]
  function options(records, kind) {
    const map = new Map();
    for (const d of records) {
      const k = dayKey(d);
      if (!k) continue;
      const a = anchorOf(kind, k);
      if (!map.has(a)) map.set(a, { anchor: a, days: new Set(), records: 0 });
      map.get(a).days.add(k);
      map.get(a).records++;
    }
    return Array.from(map.values()).sort((a, b) => (a.anchor < b.anchor ? 1 : -1)).map((o) => {
      const label = kind === 'week'
        ? `${o.anchor.slice(0, 4)}. ${md(o.anchor)} – ${md(addDays(o.anchor, 6))}`
        : `${o.anchor.slice(0, 4)}년 ${+o.anchor.slice(5)}월`;
      return { anchor: o.anchor, label: `${label} · ${o.days.size}일 걸음`, days: o.days.size, records: o.records };
    });
  }

  // ---------------------------------------------------------------- 하루 묶기
  // 같은 날 기록 여러 개를 시간 순서대로 이어 붙여 기록 하나처럼 쓸 수 있게 한다(기록 사이 4초는 멈춤으로 본다).
  // 기록이 하나면 그 기록을 그대로 돌려준다. 결과의 parts = 이어 붙인 기록들의 [시작, 끝] 시각.
  const GAP = 4;
  const R_EARTH = 6371000, rad = (d) => d * Math.PI / 180;
  function geoOffset(ref, g) {
    if (!ref || !g) return [0, 0];
    return [R_EARTH * rad(g.lon0 - ref.lon0) * Math.cos(rad(ref.lat0)), R_EARTH * rad(g.lat0 - ref.lat0)];
  }

  function mergeDay(records) {
    if (records.length === 1) return records[0];
    const first = records[0];
    const fs = first.wave.fs;
    const out = {
      version: 1, merged: true, label: `${dayKey(first) || first.label} 하루(기록 ${records.length}개)`,
      device: first.device, startEpoch: first.startEpoch, timezone: first.timezone, geo: first.geo,
      id: `day:${dayKey(first) || first.id}`,
      steps: { t: [], amp: [], cad: [], x: [], y: [] },
      path: { t: [], x: [], y: [], source: records.every((d) => d.path.source === 'gps') ? 'gps' : 'gps+steps' },
      wave: { fs, v: [], env: [] },
      series: { fs: 1, cadence: [], speed: [], energy: [] },
      segments: [], segmentSource: 'auto', stops: [], turns: [], parts: [], song: null,
    };
    let off = 0;
    records.forEach((d, k) => {
      const [ox, oy] = geoOffset(first.geo, d.geo);
      const S = d.steps;
      for (let i = 0; i < S.t.length; i++) {
        out.steps.t.push(S.t[i] + off); out.steps.amp.push(S.amp[i]); out.steps.cad.push(S.cad[i]);
        out.steps.x.push(S.x[i] + ox); out.steps.y.push(S.y[i] + oy);
      }
      for (let i = 0; i < d.path.t.length; i++) { out.path.t.push(d.path.t[i] + off); out.path.x.push(d.path.x[i] + ox); out.path.y.push(d.path.y[i] + oy); }
      const w0 = Math.round(off * fs);
      while (out.wave.v.length < w0) { out.wave.v.push(0); out.wave.env.push(0); }
      for (let i = 0; i < d.wave.v.length; i++) { out.wave.v.push(d.wave.v[i]); out.wave.env.push(d.wave.env[i]); }
      const s0 = Math.round(off);
      for (const name of ['cadence', 'speed', 'energy']) {
        const a = out.series[name];
        while (a.length < s0) a.push(0);
        for (const x of d.series[name]) a.push(x);
      }
      for (const s of d.segments) out.segments.push(Object.assign({}, s, { start: s.start + off, end: s.end + off }));
      for (const s of d.stops) out.stops.push({ start: s.start + off, end: s.end + off });
      for (const t of d.turns) out.turns.push(Object.assign({}, t, { t: t.t + off, x: t.x + ox, y: t.y + oy }));
      out.parts.push({ id: d.id, label: d.label, start: off, end: off + d.duration, startEpoch: d.startEpoch });
      if (k < records.length - 1) out.stops.push({ start: off + d.duration, end: off + d.duration + GAP });
      off += d.duration + GAP;
    });
    out.duration = off - GAP;
    const sum = (f) => records.reduce((n, d) => n + (f(d) || 0), 0);
    const steps = sum((d) => d.stats.steps);
    const wavg = (f) => (steps ? records.reduce((n, d) => n + (f(d) || 0) * d.stats.steps, 0) / steps : 0);
    out.stats = {
      steps,
      pedometerSteps: records.every((d) => d.stats.pedometerSteps != null) ? sum((d) => d.stats.pedometerSteps) : null,
      distance: sum((d) => d.stats.distance),
      meanCadence: wavg((d) => d.stats.meanCadence),
      energy: wavg((d) => d.stats.energy),
      variability: wavg((d) => d.stats.variability),
      curviness: wavg((d) => d.stats.curviness),
      gpsCoverage: records.reduce((n, d) => n + d.stats.gpsCoverage * d.duration, 0) / Math.max(1, out.duration),
    };
    out.ranges = {
      cadence: [Math.min(...records.map((d) => d.ranges.cadence[0])), Math.max(...records.map((d) => d.ranges.cadence[1]))],
      speed: [Math.min(...records.map((d) => d.ranges.speed[0])), Math.max(...records.map((d) => d.ranges.speed[1]))],
      energy: [0, 1],
    };
    return out;
  }

  // 날짜별 목록(최근 날이 먼저): [{ key, records(시간순), steps }]. 날짜를 모르는 기록은 따로 한 칸.
  function days(records) {
    const map = new Map();
    for (const d of records) {
      const k = dayKey(d) || `rec:${d.id}`;
      if (!map.has(k)) map.set(k, []);
      map.get(k).push(d);
    }
    return Array.from(map.entries()).map(([key, recs]) => {
      recs.sort((a, b) => (a.startEpoch || 0) - (b.startEpoch || 0));
      return { key, records: recs, steps: recs.reduce((n, d) => n + d.stats.steps, 0) };
    }).sort((a, b) => ((b.records[0].startEpoch || 0) - (a.records[0].startEpoch || 0)));
  }

  // ---------------------------------------------------------------- 변화가 가장 큰 걸음
  // 레코드 디자인은 하루 중 변화가 가장 큰 기록 하나만 쓴다(2026-11-22 사용자 지시).
  // 변화 = 걷는 동안 분당 걸음이 얼마나 바뀌었나(변동계수) + 걸음 세기가 얼마나 바뀌었나(표준편차).
  // 멈춘 초(값 0)는 빼고 잰다. 걷기·뛰기가 섞였거나 빠르기가 자주 바뀐 기록이 뽑힌다.
  function variation(d) {
    const cad = d.series.cadence.filter((v) => v > 0), en = d.series.energy.filter((v, i) => d.series.cadence[i] > 0);
    if (cad.length < 10) return 0;
    const m = WC.dsp.mean(cad);
    return WC.dsp.std(cad) / Math.max(1, m) + WC.dsp.std(en);
  }
  function mostVaried(records) {
    let best = null, bestV = -1;
    for (const d of records) { const v = variation(d); if (v > bestV) { bestV = v; best = d; } }
    return best;
  }

  WC.period = { dayKey, anchorOf, build, options, weekday, addDays, WD, md, mergeDay, days, geoOffset, variation, mostVaried };
})(window.WC = window.WC || {});
