/* 레이어 종류별 그리기: 배경, 시각화, 그리기(붓), 글자, 사진
 *
 * 모든 그리기는 1000×1000 문서 좌표 기준이다. 렌더러가 크기(미리보기 / 3000px 저장)에 맞춰 늘린다.
 * Kotlin(Android Canvas)으로 옮길 때 이 파일의 함수들이 그대로 onDraw 안의 코드가 된다.
 */
(function (WC) {
  'use strict';
  const C = () => WC.color;

  // 글꼴 목록: 이름 → CSS 글꼴 (앞 글꼴이 없으면 뒤 글꼴로)
  WC.FONTS = {
    sans: ['본고딕 (Noto Sans KR)', '"Noto Sans KR", "Malgun Gothic", sans-serif'],
    serif: ['명조 (Noto Serif KR)', '"Noto Serif KR", "Batang", serif'],
    black: ['검은고딕 (Black Han Sans)', '"Black Han Sans", "Malgun Gothic", sans-serif'],
    gowun: ['고운바탕', '"Gowun Batang", "Batang", serif'],
    pen: ['손글씨 (나눔펜)', '"Nanum Pen Script", "Malgun Gothic", cursive'],
    dohyeon: ['도현', '"Do Hyeon", "Malgun Gothic", sans-serif'],
    bebas: ['Bebas Neue (영문 굵은)', '"Bebas Neue", "Black Han Sans", sans-serif'],
    playfair: ['Playfair (영문 세리프)', '"Playfair Display", "Noto Serif KR", serif'],
    grotesk: ['Space Grotesk (영문)', '"Space Grotesk", "Noto Sans KR", sans-serif'],
    mono: ['IBM Plex Mono (고정폭)', '"IBM Plex Mono", "D2Coding", monospace'],
    system: ['시스템 기본', 'system-ui, "Malgun Gothic", sans-serif'],
  };

  WC.BLENDS = [
    ['source-over', '보통'], ['multiply', '곱하기'], ['screen', '스크린'], ['overlay', '오버레이'],
    ['soft-light', '소프트 라이트'], ['hard-light', '하드 라이트'], ['darken', '어둡게'], ['lighten', '밝게'],
    ['color-dodge', '닷지'], ['color-burn', '번'], ['difference', '차이'], ['exclusion', '제외'],
    ['hue', '색조'], ['saturation', '채도'], ['color', '색상'], ['luminosity', '광도'],
  ];

  // ---------------------------------------------------------------- 배경
  function renderBackground(ctx, L, env) {
    const pal = env.pal;
    const c1 = C().resolve(L.c1, pal), c2 = C().resolve(L.c2, pal);
    if (L.mode === 'none') return;
    if (L.mode === 'solid') {
      ctx.fillStyle = c1;
    } else if (L.mode === 'radial') {
      const g = ctx.createRadialGradient(500, 500, 0, 500, 500, 720);
      g.addColorStop(0, c2); g.addColorStop(1, c1);
      ctx.fillStyle = g;
    } else {
      const a = ((L.angle || 0) - 90) * Math.PI / 180;
      const dx = Math.cos(a) * 500, dy = Math.sin(a) * 500;
      const g = ctx.createLinearGradient(500 - dx, 500 - dy, 500 + dx, 500 + dy);
      g.addColorStop(0, c1); g.addColorStop(1, c2);
      ctx.fillStyle = g;
    }
    ctx.fillRect(-2, -2, 1004, 1004);
    if (L.mode === 'mesh') renderMeshBlobs(ctx, L, env);
  }

  // 메시: 걸은 길의 구간 중심마다 색 덩어리를 번지게 깐다
  function renderMeshBlobs(ctx, L, env) {
    const r = WC.dsp.rng((L.seed || 1) * 977);
    const n = Math.max(1, Math.round(L.blobs || 6));
    const spots = [];
    const data = env.data;
    if (data && data.path && data.path.t.length > 1) {
      const fit = WC.fitPath(data, 0.12, 0, data.duration);
      const segs = data.segments;
      for (let i = 0; i < n; i++) {
        const sg = segs[Math.floor(i * segs.length / n)] || segs[0];
        const tm = (sg.start + sg.end) / 2;
        const q = fit.map(WC.dsp.interp(tm, data.path.t, data.path.x), WC.dsp.interp(tm, data.path.t, data.path.y));
        spots.push([q[0] + (r() - 0.5) * 160, q[1] + (r() - 0.5) * 160]);
      }
    } else {
      for (let i = 0; i < n; i++) spots.push([r() * 1000, r() * 1000]);
    }
    const ink = env.pal.ink;
    spots.forEach((q, i) => {
      const rad = (L.blobSize || 0.55) * 600 * (0.7 + r() * 0.6);
      const col = ink[i % ink.length];
      const g = ctx.createRadialGradient(q[0], q[1], 0, q[0], q[1], rad);
      g.addColorStop(0, C().rgba(col, L.blobAlpha == null ? 0.7 : L.blobAlpha));
      g.addColorStop(1, C().rgba(col, 0));
      ctx.fillStyle = g;
      ctx.fillRect(q[0] - rad, q[1] - rad, rad * 2, rad * 2);
    });
  }

  // ---------------------------------------------------------------- 시각화
  function renderViz(ctx, L, env) {
    const st = WC.styles[L.style];
    if (!st || !env.data) return;
    const p = Object.assign(WC.defaultParams(L.style), L.params);
    const [t0, t1] = WC.timeWindow(env.data, p);
    const e = Object.assign({}, env, { t0, t1, color: WC.makeColorizer(env.data, p, env.pal) });
    ctx.save();
    st.draw(ctx, env.data, p, e);
    ctx.restore();
  }

  // ---------------------------------------------------------------- 그리기(붓)
  // 획 = { tool: pen|marker|spray|eraser, color, size, alpha, seed, pts: [x, y, 압력, x, y, 압력, ...] }
  // 펜: 압력에 따라 굵기가 바뀌는 짧은 조각들(둥근 끝)로 긋는다.
  function penSegments(ctx, pts, size) {
    const n = pts.length / 3;
    const wOf = (i) => size * (0.35 + 0.65 * pts[i * 3 + 2]);
    ctx.lineCap = 'round';
    ctx.lineJoin = 'round';
    if (n === 1) {
      ctx.beginPath(); ctx.arc(pts[0], pts[1], wOf(0) / 2, 0, Math.PI * 2); ctx.fill();
      return;
    }
    for (let i = 1; i < n; i++) {
      ctx.lineWidth = (wOf(i - 1) + wOf(i)) / 2;
      ctx.beginPath();
      ctx.moveTo(pts[(i - 1) * 3], pts[(i - 1) * 3 + 1]);
      ctx.lineTo(pts[i * 3], pts[i * 3 + 1]);
      ctx.stroke();
    }
  }

  // 반투명 펜은 조각이 겹친 곳만 진해지지 않게 빈 캔버스에 불투명하게 그린 뒤 한 번에 얹는다.
  let scratch = null;
  function withScratch(ctx, alpha, op, drawFn) {
    const cv = ctx.canvas;
    if (!scratch) scratch = document.createElement('canvas');
    if (scratch.width !== cv.width || scratch.height !== cv.height) { scratch.width = cv.width; scratch.height = cv.height; }
    const s = scratch.getContext('2d');
    s.setTransform(1, 0, 0, 1, 0, 0);
    s.clearRect(0, 0, scratch.width, scratch.height);
    s.setTransform(ctx.getTransform());
    drawFn(s);
    ctx.save();
    ctx.setTransform(1, 0, 0, 1, 0, 0);
    ctx.globalAlpha = alpha;
    ctx.globalCompositeOperation = op;
    ctx.drawImage(scratch, 0, 0);
    ctx.restore();
  }

  function drawStroke(ctx, s, pal) {
    const pts = s.pts;
    if (!pts || pts.length < 3) return;
    const color = C().resolve(s.color, pal);
    const alpha = s.alpha == null ? 1 : s.alpha;
    ctx.save();
    if (s.tool === 'eraser' || s.tool === 'pen' || !s.tool) {
      const op = s.tool === 'eraser' ? 'destination-out' : 'source-over';
      const paint = (c) => { c.fillStyle = color; c.strokeStyle = color; penSegments(c, pts, s.size); };
      if (alpha >= 0.999) { ctx.globalCompositeOperation = op; paint(ctx); }
      else withScratch(ctx, alpha, op, paint);
    } else if (s.tool === 'marker') {
      ctx.globalAlpha = s.alpha == null ? 0.55 : s.alpha;
      ctx.strokeStyle = color;
      ctx.lineWidth = s.size;
      ctx.lineCap = 'round'; ctx.lineJoin = 'round';
      ctx.beginPath();
      ctx.moveTo(pts[0], pts[1]);
      const n = pts.length / 3;
      if (n === 1) ctx.lineTo(pts[0] + 0.01, pts[1]);
      for (let i = 1; i < n - 1; i++) {
        const mx = (pts[i * 3] + pts[(i + 1) * 3]) / 2, my = (pts[i * 3 + 1] + pts[(i + 1) * 3 + 1]) / 2;
        ctx.quadraticCurveTo(pts[i * 3], pts[i * 3 + 1], mx, my);
      }
      if (n > 1) ctx.lineTo(pts[(n - 1) * 3], pts[(n - 1) * 3 + 1]);
      ctx.stroke();
    } else if (s.tool === 'spray') {
      const r = WC.dsp.rng(s.seed || 1);
      ctx.fillStyle = color;
      ctx.globalAlpha = s.alpha == null ? 0.8 : s.alpha;
      const n = pts.length / 3;
      const per = Math.max(3, Math.round(s.size * 0.9));
      // 마우스를 빨리 움직여 점 사이가 멀어도 끊기지 않게, 붓 크기의 절반 간격으로 채워 뿌린다
      const gap = Math.max(0.5, s.size * 0.5);
      const puff = (x, y, pr) => {
        for (let k = 0; k < per; k++) {
          const a = r() * Math.PI * 2, d = Math.sqrt(r()) * s.size;
          const rr = 0.35 + r() * 0.9 * (0.5 + pr);
          ctx.beginPath();
          ctx.arc(x + Math.cos(a) * d, y + Math.sin(a) * d, rr, 0, Math.PI * 2);
          ctx.fill();
        }
      };
      puff(pts[0], pts[1], pts[2]);
      for (let i = 1; i < n; i++) {
        const x0 = pts[(i - 1) * 3], y0 = pts[(i - 1) * 3 + 1], x1 = pts[i * 3], y1 = pts[i * 3 + 1];
        const m = Math.max(1, Math.ceil(Math.hypot(x1 - x0, y1 - y0) / gap));
        for (let j = 1; j <= m; j++) puff(x0 + (x1 - x0) * j / m, y0 + (y1 - y0) * j / m, pts[i * 3 + 2]);
      }
    }
    ctx.restore();
  }

  function renderPaint(ctx, L, env) {
    for (const s of L.strokes || []) drawStroke(ctx, s, env.pal);
  }

  // ---------------------------------------------------------------- 글자
  function fontCss(L) {
    const fam = (WC.FONTS[L.font] || WC.FONTS.sans)[1];
    return `${L.italic ? 'italic ' : ''}${L.weight || 400} ${L.size}px ${fam}`;
  }

  function layoutText(ctx, L, env) {
    let txt = WC.format.fill(L.text, env.data, env.doc && env.doc.meta);
    if (L.upper) txt = txt.toUpperCase();
    const lines = txt.split('\n');
    ctx.font = fontCss(L);
    const sp = (L.spacing || 0) * L.size;
    const charW = (ch) => ctx.measureText(ch).width;
    const lineW = (line) => {
      if (!sp) return ctx.measureText(line).width;
      const chars = Array.from(line);
      return chars.reduce((s, ch) => s + charW(ch), 0) + sp * Math.max(0, chars.length - 1);
    };
    return { lines, sp, lineW, charW };
  }

  function renderText(ctx, L, env) {
    const pal = env.pal;
    const { lines, sp, lineW, charW } = layoutText(ctx, L, env);
    const lh = L.size * (L.lineHeight || 1.2);
    const fill = C().resolve(L.color, pal);
    const asc = L.size * 0.76, desc = L.size * 0.24;
    ctx.textBaseline = 'alphabetic';
    ctx.lineJoin = 'round';
    const drawRun = (str, x, y) => {
      if (L.outline > 0) {
        ctx.strokeStyle = C().resolve(L.outlineColor, pal);
        ctx.lineWidth = L.outline;
      }
      if (!sp) {
        if (L.outline > 0) ctx.strokeText(str, x, y);
        ctx.fillText(str, x, y);
        return;
      }
      let cx = x;
      for (const ch of Array.from(str)) {
        if (L.outline > 0) ctx.strokeText(ch, cx, y);
        ctx.fillText(ch, cx, y);
        cx += charW(ch) + sp;
      }
    };

    if (L.vertical) {
      // 세로쓰기: 한 줄 = 한 세로 열, 오른쪽 열부터
      const step = L.size * (1 + (L.spacing || 0));
      const cols = lines.map((l) => Array.from(l));
      const colW = lh;
      const maxLen = Math.max(1, ...cols.map((c) => c.length));
      const blockW = colW * (cols.length - 1) + L.size, blockH = step * (maxLen - 1) + L.size;
      const left = 500 - blockW / 2, top = 500 - blockH / 2;
      if (L.box) {
        const pad = L.size * (L.boxPad == null ? 0.4 : L.boxPad);
        ctx.fillStyle = C().resolve(L.boxColor, pal);
        ctx.fillRect(left - pad, top - pad, blockW + pad * 2, blockH + pad * 2);
      }
      ctx.fillStyle = fill;
      ctx.textAlign = 'center';
      cols.forEach((chars, ci) => {
        const x = left + blockW - L.size / 2 - ci * colW;
        const offset = L.align === 'right' ? (maxLen - chars.length) * step : L.align === 'center' ? (maxLen - chars.length) * step / 2 : 0;
        chars.forEach((ch, k) => {
          const y = top + offset + k * step + asc;
          if (L.outline > 0) { ctx.strokeStyle = C().resolve(L.outlineColor, pal); ctx.lineWidth = L.outline; ctx.strokeText(ch, x, y); }
          ctx.fillText(ch, x, y);
        });
      });
      return;
    }

    const widths = lines.map(lineW);
    const maxW = Math.max(1, ...widths);
    const blockH = lh * (lines.length - 1) + asc + desc;
    const top = 500 - blockH / 2;
    // 정렬점(가로): 왼쪽 정렬 = 왼쪽 끝, 가운데 = 가운데, 오른쪽 = 오른쪽 끝
    const anchorLeft = L.align === 'left' ? 500 : L.align === 'right' ? 500 - maxW : 500 - maxW / 2;
    if (L.box) {
      const pad = L.size * (L.boxPad == null ? 0.4 : L.boxPad);
      ctx.fillStyle = C().resolve(L.boxColor, pal);
      ctx.fillRect(anchorLeft - pad, top - pad, maxW + pad * 2, blockH + pad * 2);
    }
    ctx.fillStyle = fill;
    ctx.textAlign = 'left';
    lines.forEach((line, i) => {
      const w = widths[i];
      const x = L.align === 'left' ? anchorLeft : L.align === 'right' ? anchorLeft + maxW - w : anchorLeft + (maxW - w) / 2;
      drawRun(line, x, top + asc + i * lh);
    });
  }

  // ---------------------------------------------------------------- 사진
  function renderImage(ctx, L, env) {
    const img = env.images && env.images.get(L.imageId);
    if (!img) return;
    const iw = img.naturalWidth || img.width, ih = img.naturalHeight || img.height;
    if (!iw || !ih) return;
    const sc = L.fit === 'contain' ? Math.min(1000 / iw, 1000 / ih) : Math.max(1000 / iw, 1000 / ih);
    const w = iw * sc, h = ih * sc;
    ctx.drawImage(img, 500 - w / 2, 500 - h / 2, w, h);
    if (L.gray) {
      ctx.save();
      ctx.globalCompositeOperation = 'saturation';
      ctx.fillStyle = '#808080';
      ctx.fillRect(500 - w / 2, 500 - h / 2, w, h);
      ctx.globalCompositeOperation = 'destination-in';   // 사진의 투명한 곳은 그대로 두기
      ctx.drawImage(img, 500 - w / 2, 500 - h / 2, w, h);
      ctx.restore();
    }
  }

  WC.layerRender = {
    background: renderBackground,
    viz: renderViz,
    paint: renderPaint,
    text: renderText,
    image: renderImage,
  };
  WC.drawStroke = drawStroke;
  WC.fontCss = fontCss;
})(window.WC = window.WC || {});
