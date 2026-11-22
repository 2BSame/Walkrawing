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

  WC.period = { dayKey, anchorOf, build, options, weekday, addDays, WD, md };
})(window.WC = window.WC || {});
