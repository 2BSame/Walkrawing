/* CSV 읽기: Sensor Logger와 walk_recorder 앱이 저장한 CSV(따옴표 없는 숫자 표)를 빠르게 읽는다. */
(function (WC) {
  'use strict';

  function splitLines(text) {
    if (text.charCodeAt(0) === 0xfeff) text = text.slice(1);
    return text.split(/\r?\n/);
  }

  // 숫자 열만 Float64Array로. wanted: 소문자 열 이름 목록(없으면 전부)
  function parseNumericCsv(text, wanted) {
    const lines = splitLines(text);
    const header = (lines[0] || '').split(',').map((h) => h.trim().replace(/^"|"$/g, ''));
    const lower = header.map((h) => h.toLowerCase());
    const idx = {};
    lower.forEach((h, i) => {
      if (!wanted || wanted.includes(h)) idx[h] = i;
    });
    let n = 0;
    for (let i = 1; i < lines.length; i++) if (lines[i].length) n++;
    const cols = {};
    for (const k of Object.keys(idx)) cols[k] = new Float64Array(n);
    const keys = Object.keys(idx);
    let r = 0;
    for (let i = 1; i < lines.length; i++) {
      const line = lines[i];
      if (!line.length) continue;
      const parts = line.split(',');
      for (const k of keys) {
        const s = parts[idx[k]];
        cols[k][r] = s === undefined || s === '' ? NaN : Number(s);
      }
      r++;
    }
    return { header, n, cols };
  }

  // 글자 표(Metadata.csv 등). 따옴표 안의 쉼표도 처리한다.
  function parseTextCsv(text) {
    const rows = [];
    for (const line of splitLines(text)) {
      if (!line.length) continue;
      const row = [];
      let cur = '', q = false;
      for (let i = 0; i < line.length; i++) {
        const c = line[i];
        if (q) {
          if (c === '"' && line[i + 1] === '"') { cur += '"'; i++; }
          else if (c === '"') q = false;
          else cur += c;
        } else if (c === '"') q = true;
        else if (c === ',') { row.push(cur); cur = ''; }
        else cur += c;
      }
      row.push(cur);
      rows.push(row);
    }
    return rows;
  }

  WC.csv = { parseNumericCsv, parseTextCsv };
})(window.WC = window.WC || {});
