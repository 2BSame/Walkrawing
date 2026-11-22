/* 마감 효과: 그림 전체에 마지막으로 거는 효과(빛 번짐 → 두 색 → 종이 질감 → 필름 입자 → 가장자리 어둡게) */
(function (WC) {
  'use strict';

  WC.EFFECTS = [
    { key: 'glow', label: '빛 번짐', type: 'range', min: 0, max: 1, step: 0.01, default: 0 },
    { key: 'duotone', label: '두 색으로(듀오톤)', type: 'range', min: 0, max: 1, step: 0.01, default: 0 },
    { key: 'paper', label: '종이 질감', type: 'range', min: 0, max: 1, step: 0.01, default: 0 },
    { key: 'grain', label: '필름 입자', type: 'range', min: 0, max: 1, step: 0.01, default: 0 },
    { key: 'vignette', label: '가장자리 어둡게', type: 'range', min: 0, max: 1, step: 0.01, default: 0 },
    { key: 'seed', label: '질감 모양 번호', type: 'range', min: 1, max: 99, step: 1, default: 1 },
  ];

  function canvas(w, h) {
    const c = document.createElement('canvas');
    c.width = w; c.height = h || w;
    return c;
  }

  // 질감은 문서 기준 크기로 한 번 만들어 두고 늘려 쓴다(미리보기와 저장 그림이 같게 보이도록)
  const textureCache = new Map();
  function grainTexture(seed) {
    const key = 'grain' + seed;
    if (textureCache.has(key)) return textureCache.get(key);
    const N = 1400, c = canvas(N), x = c.getContext('2d');
    const img = x.createImageData(N, N), r = WC.dsp.rng(seed * 7 + 3);
    for (let i = 0; i < N * N; i++) {
      const v = (r() + r() + r()) / 3 * 255;
      img.data[i * 4] = img.data[i * 4 + 1] = img.data[i * 4 + 2] = v;
      img.data[i * 4 + 3] = 255;
    }
    x.putImageData(img, 0, 0);
    textureCache.set(key, c);
    return c;
  }
  function paperTexture(seed) {
    const key = 'paper' + seed;
    if (textureCache.has(key)) return textureCache.get(key);
    const N = 1000, c = canvas(N), x = c.getContext('2d');
    const img = x.createImageData(N, N);
    const n1 = WC.dsp.perlin(seed * 13 + 1), n2 = WC.dsp.perlin(seed * 13 + 2), r = WC.dsp.rng(seed * 5 + 9);
    for (let yy = 0; yy < N; yy++) {
      for (let xx = 0; xx < N; xx++) {
        const lo = n1(xx / 180, yy / 180) * 0.5 + n1(xx / 60, yy / 60) * 0.25;
        const fib = n2(xx / 6, yy / 40) * 0.35;
        const v = 236 + lo * 22 + fib * 14 + (r() - 0.5) * 10;
        const i = (yy * N + xx) * 4;
        img.data[i] = v + 4; img.data[i + 1] = v + 1; img.data[i + 2] = v - 6; img.data[i + 3] = 255;
      }
    }
    x.putImageData(img, 0, 0);
    textureCache.set(key, c);
    return c;
  }

  function apply(target, fx, pal) {
    if (!fx) return;
    const size = target.width;
    const ctx = target.getContext('2d');
    ctx.save();
    ctx.setTransform(1, 0, 0, 1, 0, 0);
    ctx.imageSmoothingEnabled = true;
    ctx.imageSmoothingQuality = 'high';

    if (fx.glow > 0) {
      // 작게 줄였다가 키우면 흐려진다(브라우저마다 다른 ctx.filter 대신)
      const a = canvas(Math.max(8, Math.round(size / 6))), b = canvas(Math.max(4, Math.round(size / 24)));
      const ax = a.getContext('2d'), bx = b.getContext('2d');
      ax.imageSmoothingQuality = 'high'; bx.imageSmoothingQuality = 'high';
      ax.drawImage(target, 0, 0, a.width, a.height);
      bx.drawImage(a, 0, 0, b.width, b.height);
      ax.clearRect(0, 0, a.width, a.height);
      ax.drawImage(b, 0, 0, a.width, a.height);
      ctx.globalCompositeOperation = 'screen';
      ctx.globalAlpha = Math.min(1, fx.glow * 0.9);
      ctx.drawImage(a, 0, 0, size, size);
      ctx.globalAlpha = Math.min(1, fx.glow * 0.5);
      ctx.drawImage(b, 0, 0, size, size);
    }

    if (fx.duotone > 0) {
      const cols = [pal.bg[0], pal.bg[1], ...pal.ink, pal.text];
      cols.sort((p, q) => WC.color.luminance(p) - WC.color.luminance(q));
      const dark = WC.color.hexToRgb(cols[0]), light = WC.color.hexToRgb(cols[cols.length - 1]);
      const img = ctx.getImageData(0, 0, size, size), d = img.data, k = fx.duotone;
      for (let i = 0; i < d.length; i += 4) {
        const l = (0.299 * d[i] + 0.587 * d[i + 1] + 0.114 * d[i + 2]) / 255;
        d[i] += (dark[0] + (light[0] - dark[0]) * l - d[i]) * k;
        d[i + 1] += (dark[1] + (light[1] - dark[1]) * l - d[i + 1]) * k;
        d[i + 2] += (dark[2] + (light[2] - dark[2]) * l - d[i + 2]) * k;
      }
      ctx.putImageData(img, 0, 0);
    }

    if (fx.paper > 0) {
      ctx.globalCompositeOperation = 'multiply';
      ctx.globalAlpha = Math.min(1, fx.paper);
      ctx.drawImage(paperTexture(fx.seed || 1), 0, 0, size, size);
    }

    if (fx.grain > 0) {
      ctx.globalCompositeOperation = 'overlay';
      ctx.globalAlpha = Math.min(1, fx.grain * 0.7);
      ctx.drawImage(grainTexture(fx.seed || 1), 0, 0, size, size);
    }

    if (fx.vignette > 0) {
      ctx.globalCompositeOperation = 'source-over';
      ctx.globalAlpha = 1;
      const g = ctx.createRadialGradient(size / 2, size / 2, size * 0.3, size / 2, size / 2, size * 0.75);
      g.addColorStop(0, 'rgba(0,0,0,0)');
      g.addColorStop(1, `rgba(0,0,0,${Math.min(0.92, fx.vignette * 0.85)})`);
      ctx.fillStyle = g;
      ctx.fillRect(0, 0, size, size);
    }
    ctx.restore();
  }

  WC.effects = { apply, canvas };
})(window.WC = window.WC || {});
