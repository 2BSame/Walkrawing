/* 캔버스 위 도구: 이동(끌기·휠), 펜, 마커, 스프레이, 지우개, 단축키 */
(function (WC) {
  'use strict';
  const $ = (id) => document.getElementById(id);
  const PAINT_TOOLS = ['pen', 'marker', 'spray', 'eraser'];

  function layerMatrix(L, k) {
    const T = L.transform || { x: 0, y: 0, s: 1, r: 0 };
    return new DOMMatrix().scale(k, k).translate(500 + T.x, 500 + T.y).rotate(T.r).scale(T.s, T.s).translate(-500, -500);
  }

  function init(app) {
    const overlay = $('overlay');
    let pointer = null;      // 지금 누르고 있는 포인터
    let hover = null;        // 붓 크기 미리보기 위치(문서 좌표)
    let wheelTimer = null;

    const docPoint = (e) => {
      const r = overlay.getBoundingClientRect();
      return [(e.clientX - r.left) / r.width * 1000, (e.clientY - r.top) / r.height * 1000];
    };

    // ---------- 이동: 끄는 동안은 그려 둔 그림을 옮겨 보여 주고, 놓으면 다시 선명하게 그린다
    function beginDrag(L) {
      app.drag = { layerId: L.id, start: JSON.parse(JSON.stringify(L.transform)), matrix: null };
    }
    function updateDrag(L) {
      if (!app.drag) return;
      const k = app.view.width / 1000;
      const a = layerMatrix(Object.assign({}, L, { transform: app.drag.start }), k);
      const b = layerMatrix(L, k);
      app.drag.matrix = b.multiply(a.inverse());
      app.requestRender();
    }
    function endDrag() {
      if (!app.drag) return;
      app.drag = null;
      app.commit();
      WC.panels.renderProps(app);
    }

    function movableLayer() {
      const L = app.selectedLayer();
      if (!L || L.type === 'background') {
        app.setStatus('배경은 옮길 수 없습니다. 오른쪽 레이어 목록에서 옮길 레이어를 고르세요.');
        return null;
      }
      return L;
    }

    // ---------- 붓
    function paintTarget() {
      let L = app.selectedLayer();
      if (L && L.type === 'paint') return L;
      const paints = app.doc.layers.filter((x) => x.type === 'paint');
      if (paints.length) {
        L = paints[paints.length - 1];
        app.selectLayer(L.id);
        app.setStatus(`'${L.name}' 레이어에 그립니다.`);
        return L;
      }
      L = app.addLayer(WC.doc.make.paint(), true);
      app.setStatus('그리기 레이어를 새로 만들었습니다.');
      return L;
    }

    overlay.addEventListener('pointerdown', (e) => {
      if (!app.data && !app.doc.layers.some((l) => l.type !== 'background')) return;
      if (e.button !== 0 && e.pointerType === 'mouse') return;
      overlay.setPointerCapture(e.pointerId);
      const p = docPoint(e);
      if (app.tool === 'move') {
        const L = movableLayer();
        if (!L) return;
        pointer = { id: e.pointerId, kind: 'move', layer: L, p0: p, t0: Object.assign({}, L.transform) };
        beginDrag(L);
        return;
      }
      if (PAINT_TOOLS.includes(app.tool)) {
        const L = paintTarget();
        const s = (L.transform && L.transform.s) || 1;
        const q = WC.render.toLayerSpace(L, p[0], p[1]);
        const pr = e.pointerType === 'pen' ? Math.max(0.05, e.pressure || 0.5) : 1;
        const stroke = {
          tool: app.tool, color: app.brush.color, size: app.brush.size / s, alpha: app.brush.alpha,
          seed: Math.floor(Math.random() * 1e6), pts: [q[0], q[1], pr],
        };
        pointer = { id: e.pointerId, kind: 'paint', layer: L, stroke };
        app.live = { layerId: L.id, stroke };
        app.requestRender();
      }
    });

    overlay.addEventListener('pointermove', (e) => {
      const p = docPoint(e);
      hover = p;
      if (pointer && pointer.id === e.pointerId) {
        if (pointer.kind === 'move') {
          const L = pointer.layer;
          L.transform.x = Math.round(pointer.t0.x + (p[0] - pointer.p0[0]));
          L.transform.y = Math.round(pointer.t0.y + (p[1] - pointer.p0[1]));
          updateDrag(L);
        } else if (pointer.kind === 'paint') {
          const events = e.getCoalescedEvents ? e.getCoalescedEvents() : [e];
          const pts = pointer.stroke.pts;
          for (const ev of events.length ? events : [e]) {
            const dp = docPoint(ev);
            const q = WC.render.toLayerSpace(pointer.layer, dp[0], dp[1]);
            const lx = pts[pts.length - 3], ly = pts[pts.length - 2];
            if (Math.hypot(q[0] - lx, q[1] - ly) < 0.7) continue;
            const pr = ev.pointerType === 'pen' ? Math.max(0.05, ev.pressure || 0.5) : 1;
            pts.push(Math.round(q[0] * 100) / 100, Math.round(q[1] * 100) / 100, Math.round(pr * 100) / 100);
          }
          app.requestRender();
        }
      }
      app.drawOverlay(hover);
    });

    const finish = (e) => {
      if (!pointer || pointer.id !== e.pointerId) return;
      if (pointer.kind === 'move') endDrag();
      else if (pointer.kind === 'paint') {
        pointer.layer.strokes.push(pointer.stroke);
        app.live = null;
        app.commit();
        WC.panels.renderLayers(app);
        if (app.selectedId === pointer.layer.id) WC.panels.renderProps(app);
      }
      pointer = null;
    };
    overlay.addEventListener('pointerup', finish);
    overlay.addEventListener('pointercancel', finish);
    overlay.addEventListener('pointerleave', () => { hover = null; app.drawOverlay(null); });

    overlay.addEventListener('wheel', (e) => {
      if (app.tool !== 'move') return;
      const L = movableLayer();
      if (!L) return;
      e.preventDefault();
      if (!app.drag) beginDrag(L);
      if (e.shiftKey) L.transform.r = Math.round(((L.transform.r + (e.deltaY > 0 ? 2 : -2) + 540) % 360) - 180);
      else L.transform.s = Math.round(Math.min(5, Math.max(0.05, L.transform.s * (e.deltaY > 0 ? 0.95 : 1.05))) * 1000) / 1000;
      updateDrag(L);
      clearTimeout(wheelTimer);
      wheelTimer = setTimeout(endDrag, 300);
    }, { passive: false });

    // ---------- 도구 막대
    document.querySelectorAll('#toolbar [data-tool]').forEach((b) => b.addEventListener('click', () => app.setTool(b.dataset.tool)));
    const size = $('brushSize'), alpha = $('brushAlpha');
    size.addEventListener('input', () => { app.brush.size = +size.value; $('brushSizeOut').textContent = size.value; app.drawOverlay(hover); });
    alpha.addEventListener('input', () => { app.brush.alpha = +alpha.value; $('brushAlphaOut').textContent = alpha.value; });

    // ---------- 단축키
    let nudgeTimer = null;
    window.addEventListener('keydown', (e) => {
      const tag = (e.target && e.target.tagName) || '';
      const typing = /INPUT|TEXTAREA|SELECT/.test(tag) && !(e.target.type === 'range' || e.target.type === 'checkbox');
      const mod = e.ctrlKey || e.metaKey;
      if (mod && e.key.toLowerCase() === 'z' && !typing) { e.preventDefault(); if (e.shiftKey) app.redo(); else app.undo(); return; }
      if (mod && e.key.toLowerCase() === 'y' && !typing) { e.preventDefault(); app.redo(); return; }
      if (mod && e.key.toLowerCase() === 's') { e.preventDefault(); app.saveProject(); return; }
      if (typing || mod || e.altKey) return;
      const map = { v: 'move', b: 'pen', m: 'marker', s: 'spray', e: 'eraser' };
      const k = e.key.toLowerCase();
      if (map[k]) { app.setTool(map[k]); return; }
      if (k === '[' || k === ']') {
        const v = Math.min(120, Math.max(1, app.brush.size + (k === ']' ? 1 : -1) * Math.max(1, Math.round(app.brush.size * 0.15))));
        app.brush.size = v; size.value = v; $('brushSizeOut').textContent = v; app.drawOverlay(hover);
        return;
      }
      if (e.key.startsWith('Arrow') && app.tool === 'move' && e.target.type !== 'range') {
        const L = app.selectedLayer();
        if (!L || L.type === 'background') return;
        e.preventDefault();
        const d = e.shiftKey ? 10 : 1;
        if (e.key === 'ArrowLeft') L.transform.x -= d;
        if (e.key === 'ArrowRight') L.transform.x += d;
        if (e.key === 'ArrowUp') L.transform.y -= d;
        if (e.key === 'ArrowDown') L.transform.y += d;
        app.requestRender();
        clearTimeout(nudgeTimer);
        nudgeTimer = setTimeout(() => { app.commit(); WC.panels.renderProps(app); }, 400);
      }
    });
  }

  WC.tools = { init, PAINT_TOOLS };
})(window.WC = window.WC || {});
