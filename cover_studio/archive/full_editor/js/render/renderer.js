/* 렌더러: 문서(레이어 목록)를 원하는 크기의 캔버스에 그린다.
 *
 *  - 미리보기: 레이어마다 그림을 캐시해 두고, 바뀐 레이어만 다시 그린다.
 *  - 저장(3000px 등): 캐시 없이 레이어를 하나씩 그려 바로 합친다(메모리 절약).
 * 레이어 변환(transform): 문서 가운데(500, 500)를 기준으로 x, y만큼 옮기고 r도 돌리고 s배 키운다.
 */
(function (WC) {
  'use strict';

  function applyLayerTransform(ctx, L, k) {
    ctx.setTransform(k, 0, 0, k, 0, 0);
    const T = L.transform;
    if (!T || L.type === 'background') return;
    ctx.translate(500 + (T.x || 0), 500 + (T.y || 0));
    ctx.rotate(((T.r || 0) * Math.PI) / 180);
    ctx.scale(T.s || 1, T.s || 1);
    ctx.translate(-500, -500);
  }

  // 문서 좌표의 점을 레이어 안쪽 좌표로(그리기 레이어에 붓으로 그릴 때)
  function toLayerSpace(L, x, y) {
    const T = L.transform;
    if (!T) return [x, y];
    const a = (-(T.r || 0) * Math.PI) / 180, s = T.s || 1;
    const dx = x - 500 - (T.x || 0), dy = y - 500 - (T.y || 0);
    return [500 + (dx * Math.cos(a) - dy * Math.sin(a)) / s, 500 + (dx * Math.sin(a) + dy * Math.cos(a)) / s];
  }

  function drawLayer(ctx, L, env) {
    const k = ctx.canvas.width / 1000;
    ctx.save();
    applyLayerTransform(ctx, L, k);
    const fn = WC.layerRender[L.type];
    if (fn) fn(ctx, L, Object.assign({}, env, { k }));
    ctx.restore();
  }

  class Renderer {
    constructor() {
      this.cache = new Map();   // layer id → { key, canvas }
      this.work = null;         // 붓질 중에 쓰는 임시 캔버스
    }

    keyOf(L, env, size) {
      let extra = '';
      if (L.type === 'text') extra = JSON.stringify(env.doc.meta) + '|' + env.fontVersion;
      if (L.type === 'image') extra = env.images.has(L.imageId) ? 'img' : 'noimg';
      if (L.type === 'background' && L.mode === 'mesh') extra = String(env.dataVersion);
      return `${size}|${env.palKey}|${L.type === 'viz' ? env.dataVersion : ''}|${extra}|${JSON.stringify(L)}`;
    }

    layerCanvas(L, env, size) {
      const key = this.keyOf(L, env, size);
      let c = this.cache.get(L.id);
      if (c && c.key === key) return c.canvas;
      if (!c) { c = { key: '', canvas: WC.effects.canvas(size) }; this.cache.set(L.id, c); }
      if (c.canvas.width !== size) { c.canvas.width = size; c.canvas.height = size; }
      const ctx = c.canvas.getContext('2d');
      ctx.setTransform(1, 0, 0, 1, 0, 0);
      ctx.clearRect(0, 0, size, size);
      drawLayer(ctx, L, env);
      c.key = key;
      return c.canvas;
    }

    prune(doc) {
      const ids = new Set(doc.layers.map((l) => l.id));
      for (const id of this.cache.keys()) if (!ids.has(id)) this.cache.delete(id);
    }

    // live: { layerId, stroke } — 붓질 중인 획을 그 레이어 위에 얹어서 보여 준다
    composite(target, doc, env, opts) {
      opts = opts || {};
      const size = target.width;
      const ctx = target.getContext('2d');
      ctx.setTransform(1, 0, 0, 1, 0, 0);
      ctx.globalAlpha = 1;
      ctx.globalCompositeOperation = 'source-over';
      ctx.clearRect(0, 0, size, size);
      let tmp = null;
      for (const L of doc.layers) {
        if (!L.visible) continue;
        let src = null, dragM = null;
        if (opts.cache === false) {
          if (!tmp) tmp = WC.effects.canvas(size);
          const tx = tmp.getContext('2d');
          tx.setTransform(1, 0, 0, 1, 0, 0);
          tx.clearRect(0, 0, size, size);
          drawLayer(tx, L, env);
          src = tmp;
        } else {
          // 끌어서 옮기는 중: 그려 둔 그림을 옮기기만 한다(놓으면 다시 선명하게 그림)
          if (opts.drag && opts.drag.layerId === L.id && opts.drag.matrix) {
            const c = this.cache.get(L.id);
            if (c && c.canvas.width === size) { src = c.canvas; dragM = opts.drag.matrix; }
          }
          if (!src) src = this.layerCanvas(L, env, size);
          if (opts.live && opts.live.layerId === L.id) {
            if (!this.work) this.work = WC.effects.canvas(size);
            if (this.work.width !== size) { this.work.width = size; this.work.height = size; }
            const wx = this.work.getContext('2d');
            wx.setTransform(1, 0, 0, 1, 0, 0);
            wx.clearRect(0, 0, size, size);
            wx.drawImage(src, 0, 0);
            wx.save();
            applyLayerTransform(wx, L, size / 1000);
            WC.drawStroke(wx, opts.live.stroke, env.pal);
            wx.restore();
            src = this.work;
          }
        }
        ctx.globalAlpha = L.opacity == null ? 1 : L.opacity;
        ctx.globalCompositeOperation = L.blend || 'source-over';
        if (dragM) {
          ctx.setTransform(dragM);
          ctx.drawImage(src, 0, 0);
          ctx.setTransform(1, 0, 0, 1, 0, 0);
        } else {
          ctx.drawImage(src, 0, 0);
        }
      }
      ctx.globalAlpha = 1;
      ctx.globalCompositeOperation = 'source-over';
      if (!opts.noEffects) WC.effects.apply(target, doc.effects, env.pal);
    }
  }

  WC.Renderer = Renderer;
  WC.render = { applyLayerTransform, toLayerSpace, drawLayer };
})(window.WC = window.WC || {});
