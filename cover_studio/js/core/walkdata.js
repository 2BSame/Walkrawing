/* 걸음 기록 불러오기: Sensor Logger zip, 압축 푼 폴더, walk_recorder 앱 폴더, 곡 정보(summary.json)
 *
 * music/walkmusic/data_io.py 의 규칙을 따른다.
 *  - 가속도는 TotalAcceleration > Accelerometer > AccelerometerUncalibrated 순서로 찾는다.
 *  - 시간은 time 열(epoch)을 먼저 쓰고, 가속도 첫 시각을 0초로 맞춘다. 그래서 summary.json의 구간 시각과 맞는다.
 */
(function (WC) {
  'use strict';

  const SENSOR_FILES = {
    acc: ['totalacceleration', 'accelerometer', 'accelerometeruncalibrated'],
    loc: ['location', 'locationgps'],
    ped: ['pedometer'],
    meta: ['metadata'],
  };

  const baseName = (p) => p.split(/[\\/]/).pop();
  const stem = (p) => baseName(p).replace(/\.[^.]+$/, '');

  function relPath(f) { return f.relPath || f.webkitRelativePath || ''; }

  // music 의 summary.json 은 파이썬이 쓴 NaN·Infinity 가 들어 있을 수 있다(표준 JSON 아님) → null 로 읽는다
  function parseJsonLoose(text) {
    try { return JSON.parse(text); } catch (e) {
      return JSON.parse(text.replace(/([:\[,]\s*)-?(?:NaN|Infinity)(?=\s*[,\]}])/g, '$1null'));
    }
  }

  // 파일 여러 개 → 기록별로 묶기. CSV는 필요할 때만 읽는다.
  //  - zip 하나 = 기록 하나(zip 안에 폴더가 여럿이면 폴더마다 기록 하나)
  //  - CSV는 들어 있는 폴더마다 기록 하나(walk_recorder 앱의 walk_… 폴더 여러 개를 한 번에 넣어도 된다)
  // 반환: { groups: [{ label, csv: Map(이름 → {name, text()}) }], summaries, projects, images, skipped }
  async function collect(files) {
    const out = { groups: [], summaries: [], projects: [], images: [], skipped: [] };
    const byDir = new Map();
    const dirOf = (p) => (p.includes('/') ? p.slice(0, p.lastIndexOf('/')) : '');
    for (const f of files) {
      const name = f.name.toLowerCase();
      try {
        if (name.endsWith('.zip')) {
          const entries = await WC.readZip(f);
          const sub = new Map();
          for (const e of entries) {
            if (!e.name.toLowerCase().endsWith('.csv')) continue;
            const dir = dirOf(e.name);
            if (!sub.has(dir)) sub.set(dir, new Map());
            sub.get(dir).set(stem(e.name).toLowerCase(), {
              name: e.name,
              text: async () => new TextDecoder('utf-8').decode(await e.read()),
            });
          }
          for (const [dir, csv] of sub) out.groups.push({ label: dir ? dir.split('/').pop() : stem(f.name), csv });
        } else if (name.endsWith('.csv')) {
          const dir = dirOf(relPath(f));
          if (!byDir.has(dir)) byDir.set(dir, { label: dir ? dir.split('/').pop() : stem(f.name), csv: new Map() });
          byDir.get(dir).csv.set(stem(f.name).toLowerCase(), { name: f.name, text: () => f.text() });
        } else if (name.endsWith('.json')) {
          const obj = parseJsonLoose(await f.text());
          if (obj && obj.format === 'walkrawing-cover') out.projects.push(obj);
          else if (obj && (obj.song || obj.songs_by_genre || obj.day)) out.summaries.push({ obj, name: f.name, rel: relPath(f) });
          else out.skipped.push(f.name);
        } else if ((f.type || '').startsWith('image/') || /\.(png|jpe?g|webp|gif)$/.test(name)) {
          out.images.push(f);
        } else {
          out.skipped.push(f.name);
        }
      } catch (err) {
        out.skipped.push(`${f.name} (${err.message})`);
      }
    }
    for (const g of byDir.values()) out.groups.push(g);
    // 가속도 CSV가 없는 묶음(결과 폴더 등)은 기록이 아니다
    out.groups = out.groups.filter((g) => findCsv(g, 'acc'));
    return out;
  }

  function findCsv(col, kind) {
    for (const k of SENSOR_FILES[kind]) if (col.csv.has(k)) return col.csv.get(k);
    return null;
  }

  // data_io.parse_time 과 같은 규칙. 반환: {abs: epoch 초 배열|null, rel: 기록 기준 초 배열|null}
  function parseTime(cols) {
    let rel = cols.seconds_elapsed || cols.elapsed || null;
    let abs = null;
    const raw = cols.time || cols.timestamp;
    if (raw && raw.length) {
      let m = 0;
      for (const v of raw) if (Number.isFinite(v) && Math.abs(v) > m) m = Math.abs(v);
      const div = m > 1e17 ? 1e9 : m > 1e14 ? 1e6 : m > 1e11 ? 1e3 : 1;
      const t = raw.map((v) => v / div);
      const med = WC.dsp.median(t);
      if (med > 1e9 && med < 4e9) abs = t;
      else if (!rel) {
        let mn = Infinity;
        for (const v of t) if (v < mn) mn = v;
        rel = t.map((v) => v - mn);
      }
    }
    return { abs, rel };
  }

  // 열 묶음을 t 기준으로 정렬하고 같은 시각·빈 값을 뺀다.
  function tidy(t, cols, required) {
    const n = t.length;
    const idx = [];
    for (let i = 0; i < n; i++) {
      if (!Number.isFinite(t[i])) continue;
      let ok = true;
      for (const k of required) if (!Number.isFinite(cols[k][i])) { ok = false; break; }
      if (ok) idx.push(i);
    }
    let sorted = true;
    for (let i = 1; i < idx.length; i++) if (t[idx[i]] < t[idx[i - 1]]) { sorted = false; break; }
    if (!sorted) idx.sort((a, b) => t[a] - t[b]);
    const keep = [];
    for (let i = 0; i < idx.length; i++) {
      if (keep.length && t[idx[i]] === t[keep[keep.length - 1]]) continue;
      keep.push(idx[i]);
    }
    const out = { t: Float64Array.from(keep, (i) => t[i]) };
    for (const k of Object.keys(cols)) out[k] = Float64Array.from(keep, (i) => cols[k][i]);
    return out;
  }

  async function readRecording(col) {
    const accF = findCsv(col, 'acc');
    if (!accF) return null;
    const P = WC.csv.parseNumericCsv;
    const acc = P(await accF.text(), ['time', 'timestamp', 'seconds_elapsed', 'elapsed', 'x', 'y', 'z']);
    if (!acc.cols.x || !acc.cols.y || !acc.cols.z) throw new Error(`${accF.name}: x,y,z 열을 찾지 못했습니다.`);

    const locF = findCsv(col, 'loc');
    const loc = locF ? P(await locF.text(), ['time', 'timestamp', 'seconds_elapsed', 'elapsed', 'latitude', 'longitude',
      'lat', 'lon', 'horizontalaccuracy', 'accuracy', 'speed', 'altitude']) : null;
    const pedF = findCsv(col, 'ped');
    const ped = pedF ? P(await pedF.text(), ['time', 'timestamp', 'seconds_elapsed', 'elapsed', 'steps', 'stepcount']) : null;

    const meta = {};
    const metaF = findCsv(col, 'meta');
    if (metaF) {
      const rows = WC.csv.parseTextCsv(await metaF.text());
      if (rows.length >= 2) rows[0].forEach((h, i) => { meta[h.trim().toLowerCase()] = (rows[1][i] || '').trim(); });
    }

    const frames = [acc, loc, ped].filter(Boolean).map((f) => ({ f, time: parseTime(f.cols) }));
    let origin = null;
    if (frames.every((x) => x.time.abs)) {
      origin = Infinity;
      for (const v of frames[0].time.abs) if (v < origin) origin = v;
      for (const x of frames) x.t = x.time.abs.map((v) => v - origin);
    } else if (frames.every((x) => x.time.rel)) {
      for (const x of frames) x.t = x.time.rel;
      const ms = Number(meta['recording epoch time']);
      if (ms > 1e12) origin = ms / 1000;
    } else {
      for (const x of frames) {
        const src = x.time.abs || x.time.rel;
        let mn = Infinity;
        for (const v of src) if (v < mn) mn = v;
        x.t = src.map((v) => v - mn);
      }
    }

    const a = frames[0];
    const out = {
      label: col.label || stem(accF.name),
      origin,
      timezone: meta['recording timezone'] || null,
      device: meta['device name'] || null,
      files: { acc: accF.name, loc: locF ? locF.name : null, ped: pedF ? pedF.name : null },
      acc: tidy(a.t, { x: acc.cols.x, y: acc.cols.y, z: acc.cols.z }, ['x', 'y', 'z']),
      loc: null,
      ped: null,
    };
    if (loc) {
      const fx = frames.find((x) => x.f === loc);
      const c = loc.cols;
      const lat = c.latitude || c.lat, lon = c.longitude || c.lon;
      if (lat && lon) {
        const n = lat.length;
        const nan = () => new Float64Array(n).fill(NaN);
        out.loc = tidy(fx.t, {
          lat, lon,
          acc: c.horizontalaccuracy || c.accuracy || nan(),
          speed: c.speed || nan(),
          alt: c.altitude || nan(),
        }, ['lat', 'lon']);
      }
    }
    if (ped) {
      const fx = frames.find((x) => x.f === ped);
      const steps = ped.cols.steps || ped.cols.stepcount;
      if (steps) out.ped = tidy(fx.t, { steps }, ['steps']);
    }
    return out;
  }

  // 폴더를 끌어다 놓았을 때: 안의 파일을 모두 꺼낸다.
  async function filesFromDataTransfer(dt) {
    const items = Array.from(dt.items || []);
    const entries = items.map((it) => (it.webkitGetAsEntry ? it.webkitGetAsEntry() : null)).filter(Boolean);
    if (!entries.length) return Array.from(dt.files || []);
    const out = [];
    async function walk(entry, path) {
      if (entry.isFile) {
        const file = await new Promise((res, rej) => entry.file(res, rej));
        try { file.relPath = path + file.name; } catch (e) { /* 읽기 전용이면 무시 */ }
        out.push(file);
      } else if (entry.isDirectory) {
        const reader = entry.createReader();
        let batch;
        do {
          batch = await new Promise((res, rej) => reader.readEntries(res, rej));
          for (const e of batch) await walk(e, path + entry.name + '/');
        } while (batch.length);
      }
    }
    for (const e of entries) await walk(e, '');
    return out;
  }

  WC.walkdata = { collect, readRecording, filesFromDataTransfer, stem };
})(window.WC = window.WC || {});
