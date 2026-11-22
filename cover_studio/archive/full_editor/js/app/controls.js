/* 설정 칸 만들기: 설정 목록(defs)만 주면 슬라이더·선택·색·체크 칸을 만든다.
 * def: { key, label, type: range|select|check|color|textarea|text, min, max, step, options, showIf(obj) }
 * on.input(): 값이 바뀌는 중(미리보기만 다시 그림), on.commit(): 바꾸기 끝(되돌리기 기록에 남김)
 */
(function (WC) {
  'use strict';

  function el(tag, attrs, children) {
    const e = document.createElement(tag);
    if (attrs) {
      for (const [k, v] of Object.entries(attrs)) {
        if (k === 'class') e.className = v;
        else if (k === 'text') e.textContent = v;
        else if (k.startsWith('on')) e.addEventListener(k.slice(2), v);
        else if (v !== undefined && v !== null && v !== false) e.setAttribute(k, v === true ? '' : v);
      }
    }
    for (const c of [].concat(children || [])) if (c) e.append(c);
    return e;
  }

  const decimals = (step) => (String(step).includes('.') ? String(step).split('.')[1].length : 0);

  function rangeField(d, obj, on) {
    const val = obj[d.key] == null ? d.default : obj[d.key];
    const range = el('input', { type: 'range', min: d.min, max: d.max, step: d.step || 1, value: val, 'aria-label': d.label });
    const num = el('input', { type: 'number', class: 'num', min: d.min, max: d.max, step: d.step || 1, value: (+val).toFixed(decimals(d.step || 1)), 'aria-label': d.label });
    const set = (v, commit) => {
      v = Math.min(d.max, Math.max(d.min, Number(v)));
      if (!Number.isFinite(v)) return;
      obj[d.key] = v;
      range.value = v;
      if (document.activeElement !== num) num.value = v.toFixed(decimals(d.step || 1));
      on.input(d.key);
      if (commit) on.commit(d.key);
    };
    range.addEventListener('input', () => set(range.value, false));
    range.addEventListener('change', () => set(range.value, true));
    num.addEventListener('change', () => set(num.value, true));
    range.addEventListener('dblclick', () => { if (d.default != null) set(d.default, true); });
    return el('div', { class: 'field' }, [el('span', { text: d.label }), el('div', { class: 'row' }, [range, num])]);
  }

  function selectField(d, obj, on) {
    const opts = typeof d.options === 'function' ? d.options() : d.options;
    const cur = obj[d.key] == null ? d.default : obj[d.key];
    const sel = el('select', { 'aria-label': d.label });
    for (const [v, label] of opts) {
      const o = el('option', { value: v, text: label });
      if (String(v) === String(cur)) o.selected = true;
      sel.append(o);
    }
    sel.addEventListener('change', () => {
      const orig = opts.find(([v]) => String(v) === sel.value);
      obj[d.key] = orig ? orig[0] : sel.value;
      on.input(d.key);
      on.commit(d.key);
      on.rebuild && on.rebuild();
    });
    return el('label', { class: 'field' }, [el('span', { text: d.label }), sel]);
  }

  function checkField(d, obj, on) {
    const cb = el('input', { type: 'checkbox' });
    cb.checked = !!(obj[d.key] == null ? d.default : obj[d.key]);
    cb.addEventListener('change', () => {
      obj[d.key] = cb.checked;
      on.input(d.key);
      on.commit(d.key);
      on.rebuild && on.rebuild();
    });
    return el('label', { class: 'field inline' }, [el('span', { text: d.label }), cb]);
  }

  // 색: 팔레트 자리 8개 + 직접 고르기
  function colorPicker(value, pal, onPick, onCommit) {
    const wrap = el('div', { class: 'swatches' });
    const names = { 'p:bg0': '배경 1', 'p:bg1': '배경 2', 'p:text': '글자색' };
    const render = (v) => {
      wrap.textContent = '';
      for (const slot of WC.palettes.SLOTS) {
        const c = WC.color.resolve(slot, pal);
        const b = el('button', {
          type: 'button', class: 'swatch' + (v === slot ? ' on' : ''), title: names[slot] || '그림 ' + (+slot.slice(5) + 1),
          'aria-label': names[slot] || '그림 색 ' + (+slot.slice(5) + 1),
        });
        b.style.background = c;
        b.addEventListener('click', () => { onPick(slot); onCommit(); render(slot); });
        wrap.append(b);
      }
      const isHex = v && v.startsWith('#');
      const inp = el('input', { type: 'color', value: isHex ? v : WC.color.resolve(v, pal), title: '직접 고르기', 'aria-label': '색 직접 고르기' });
      inp.addEventListener('input', () => { onPick(inp.value); wrap.querySelectorAll('.swatch').forEach((s) => s.classList.remove('on')); box.classList.add('on'); });
      inp.addEventListener('change', () => onCommit());
      const box = el('span', { class: 'swatch-custom' + (isHex ? ' on' : '') }, [inp]);
      wrap.append(box);
    };
    render(value);
    return wrap;
  }

  function colorField(d, obj, on, ctx) {
    const v = obj[d.key] == null ? d.default : obj[d.key];
    const picker = colorPicker(v, ctx.pal, (nv) => { obj[d.key] = nv; on.input(d.key); }, () => on.commit(d.key));
    return el('div', { class: 'field' }, [el('span', { text: d.label }), picker]);
  }

  function textareaField(d, obj, on) {
    const ta = el('textarea', { rows: 3, 'aria-label': d.label });
    ta.value = obj[d.key] || '';
    ta.addEventListener('input', () => { obj[d.key] = ta.value; on.input(d.key); });
    ta.addEventListener('change', () => on.commit(d.key));
    const tokens = el('div', { class: 'tokens' });
    for (const [k, [desc]] of Object.entries(WC.format.TOKENS)) {
      const b = el('button', { type: 'button', class: 'token', text: `{${k}}`, title: desc });
      b.addEventListener('click', () => {
        const s = ta.selectionStart == null ? ta.value.length : ta.selectionStart;
        const e = ta.selectionEnd == null ? s : ta.selectionEnd;
        ta.value = ta.value.slice(0, s) + `{${k}}` + ta.value.slice(e);
        obj[d.key] = ta.value;
        on.input(d.key); on.commit(d.key);
        ta.focus();
        ta.selectionStart = ta.selectionEnd = s + k.length + 2;
      });
      tokens.append(b);
    }
    return el('div', { class: 'field' }, [el('span', { text: d.label }), ta, tokens]);
  }

  function textField(d, obj, on) {
    const inp = el('input', { type: 'text', placeholder: d.placeholder || '', 'aria-label': d.label });
    inp.value = obj[d.key] || '';
    inp.addEventListener('input', () => { obj[d.key] = inp.value; on.input(d.key); });
    inp.addEventListener('change', () => on.commit(d.key));
    return el('label', { class: 'field' }, [el('span', { text: d.label }), inp]);
  }

  function build(container, defs, obj, on, ctx) {
    for (const d of defs) {
      if (d.showIf && !d.showIf(obj)) continue;
      let f;
      switch (d.type) {
        case 'range': f = rangeField(d, obj, on); break;
        case 'select': f = selectField(d, obj, on); break;
        case 'check': f = checkField(d, obj, on); break;
        case 'color': f = colorField(d, obj, on, ctx); break;
        case 'textarea': f = textareaField(d, obj, on); break;
        case 'text': f = textField(d, obj, on); break;
        default: continue;
      }
      container.append(f);
    }
  }

  WC.controls = { build, el, colorPicker };
})(window.WC = window.WC || {});
