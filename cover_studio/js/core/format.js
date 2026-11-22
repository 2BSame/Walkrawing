/* 글자로 보여 줄 값: 날짜·시각(기록한 곳의 시간대), 거리, 걸음 수, 곡 정보, 그리고 글자 레이어의 {토큰} */
(function (WC) {
  'use strict';

  function dateParts(data) {
    if (!data || data.startEpoch == null) return null;
    const d = new Date(data.startEpoch * 1000);
    const opts = { year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', weekday: 'long', hourCycle: 'h23' };
    let fmt;
    try { fmt = new Intl.DateTimeFormat('ko-KR', Object.assign({ timeZone: data.timezone || undefined }, opts)); }
    catch (e) { fmt = new Intl.DateTimeFormat('ko-KR', opts); }
    const o = {};
    for (const p of fmt.formatToParts(d)) o[p.type] = p.value;
    return { y: o.year, m: o.month, d: o.day, hh: o.hour, mm: o.minute, weekday: o.weekday };
  }

  function startHour(data) {
    const p = dateParts(data);
    return p ? Number(p.hh) : null;
  }

  const num = (v) => (v == null || !Number.isFinite(v) ? '' : Math.round(v).toLocaleString('ko-KR'));
  function distance(m) {
    if (!Number.isFinite(m)) return '';
    return m >= 1000 ? `${(m / 1000).toFixed(2)} km` : `${Math.round(m)} m`;
  }
  function duration(s) {
    if (!Number.isFinite(s)) return '';
    const mm = Math.floor(s / 60), ss = Math.round(s % 60);
    return mm ? `${mm}분 ${ss}초` : `${ss}초`;
  }

  function currentSong(data, meta) {
    if (!data || !data.song) return null;
    const g = (meta && meta.genre) || data.song.defaultGenre;
    return data.song.genres[g] || data.song.genres[data.song.defaultGenre] || null;
  }

  // 토큰 이름 → [설명, 값 함수]
  const TOKENS = {
    title: ['앨범 제목', (d, m) => (m && m.title) || ''],
    artist: ['아티스트', (d, m) => (m && m.artist) || ''],
    date: ['날짜 2026.11.17', (d) => { const p = dateParts(d); return p ? `${p.y}.${p.m}.${p.d}` : ''; }],
    date_ko: ['날짜 2026년 11월 17일', (d) => { const p = dateParts(d); return p ? `${p.y}년 ${+p.m}월 ${+p.d}일` : ''; }],
    time: ['시작 시각 10:11', (d) => { const p = dateParts(d); return p ? `${p.hh}:${p.mm}` : ''; }],
    weekday: ['요일', (d) => { const p = dateParts(d); return p ? p.weekday : ''; }],
    steps: ['걸음 수', (d) => (d ? num(d.stats.steps) : '')],
    distance: ['거리', (d) => (d ? distance(d.stats.distance) : '')],
    duration: ['걸은 시간', (d) => (d ? duration(d.duration) : '')],
    cadence: ['분당 걸음', (d) => (d ? num(d.stats.meanCadence) : '')],
    key: ['곡의 조', (d, m) => { const s = currentSong(d, m); return s && s.key ? s.key : ''; }],
    bpm: ['곡의 BPM', (d, m) => { const s = currentSong(d, m); return s && s.bpm ? String(s.bpm) : ''; }],
    genre: ['곡 장르', (d, m) => { const s = currentSong(d, m); return s && s.genre ? s.genre : ''; }],
    progression: ['코드 진행 이름', (d, m) => { const s = currentSong(d, m); return s && s.progression ? s.progression : ''; }],
    label: ['기록 이름', (d) => (d ? d.label : '')],
  };

  // {토큰}을 값으로 바꾼다. ' · ' 나 ' | ' 로 나눈 칸에서 토큰이 모두 비면 그 칸을 통째로 뺀다.
  // 예: '{key} · {bpm} BPM' 인데 곡 정보가 없으면 'BPM'만 남지 않고 빈 줄이 되어 빠진다.
  function fillPart(part, data, meta) {
    let tokens = 0, empty = 0;
    const out = part.replace(/\{(\w+)\}/g, (all, k) => {
      if (!TOKENS[k]) return all;
      tokens++;
      const v = TOKENS[k][1](data, meta);
      if (!v) empty++;
      return v;
    });
    return tokens && tokens === empty ? null : out;
  }
  function fill(text, data, meta) {
    const lines = [];
    for (const line of String(text || '').split('\n')) {
      const sep = line.includes('·') ? '·' : line.includes('|') ? '|' : null;
      const parts = (sep ? line.split(sep) : [line]).map((p) => fillPart(p, data, meta));
      const kept = parts.filter((p) => p !== null).map((p) => (sep ? p.trim() : p));
      if (!kept.length) continue;
      lines.push(sep ? kept.filter(Boolean).join(` ${sep} `) : kept[0]);
    }
    return lines.join('\n');
  }

  // 표지 아래 '기록 칸'에 넣을 수 있는 값. [이름, 값 함수]. 순서대로 칸이 놓인다.
  const STATS = {
    date: ['날짜', (d) => TOKENS.date[1](d)],
    time: ['시작', (d) => TOKENS.time[1](d)],
    duration: ['걸은 시간', (d) => (d ? duration(d.duration) : '')],
    distance: ['거리', (d) => (d ? distance(d.stats.distance) : '')],
    steps: ['걸음', (d) => (d ? num(d.stats.steps) : '')],
    cadence: ['분당 걸음', (d) => (d ? num(d.stats.meanCadence) : '')],
    song: ['곡', (d, m) => { const s = currentSong(d, m); return s && s.key ? `${s.key} · ${s.bpm} BPM` : ''; }],
  };

  function statItems(data, meta, keys) {
    const out = [];
    for (const k of Object.keys(STATS)) {
      if (!keys.includes(k)) continue;
      const v = STATS[k][1](data, meta);
      if (v) out.push([STATS[k][0], v]);
    }
    return out;
  }

  // 주간·월간 표지의 기록 칸. 값 함수는 period(js/core/period.js의 build 결과)를 받는다.
  function longDuration(s) {
    if (!Number.isFinite(s)) return '';
    const h = Math.floor(s / 3600), m = Math.round((s % 3600) / 60);
    return h ? `${h}시간 ${m}분` : `${m}분`;
  }
  const PERIOD_STATS = {
    range: ['기간', (P) => P.rangeText],
    days: ['걸은 날', (P) => `${P.totals.walkedDays}일 / ${P.totals.totalDays}일`],
    steps: ['총 걸음', (P) => num(P.totals.steps)],
    distance: ['총 거리', (P) => distance(P.totals.distance)],
    duration: ['총 시간', (P) => longDuration(P.totals.duration)],
    avg: ['하루 평균', (P) => (P.totals.walkedDays ? `${num(P.totals.avgSteps)}걸음` : '')],
    best: ['가장 많이 걸은 날', (P) => (P.totals.best ? `${WC.period.md(P.totals.best.key)} · ${num(P.totals.best.stats.steps)}` : '')],
  };
  function periodItems(P, keys) {
    const out = [];
    if (!P) return out;
    for (const k of Object.keys(PERIOD_STATS)) {
      if (!keys.includes(k)) continue;
      const v = PERIOD_STATS[k][1](P);
      if (v) out.push([PERIOD_STATS[k][0], v]);
    }
    return out;
  }

  WC.format = { dateParts, startHour, distance, duration, longDuration, num, TOKENS, fill, currentSong, STATS, statItems, PERIOD_STATS, periodItems };
})(window.WC = window.WC || {});
