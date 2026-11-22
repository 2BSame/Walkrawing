/* 시작 템플릿: 한 번 눌러서 바로 앨범표지 모양을 잡는 레이어 조합. 고른 뒤 무엇이든 고칠 수 있다.
 * 템플릿을 추가하려면 PRESETS 에 항목을 하나 더한다(layers는 아래에서 위 순서).
 */
(function (WC) {
  'use strict';
  const M = () => WC.doc.make;

  const titleL = (o) => M().text('{title}', Object.assign({ name: '제목', weight: 900, size: 72 }, o));
  const infoL = (text, o) => M().text(text, Object.assign({ name: '기록 정보', weight: 400, size: 24 }, o));

  const PRESETS = [
    {
      id: 'route', name: '걸은 길 포스터',
      build: () => ({
        layers: [
          M().background({ mode: 'linear', angle: 160 }),
          M().viz('route', { width: 10, echo: 4, echoGap: 11, echoFade: 0.6, marks: 'ends', margin: 0.17 }, { transform: { x: 0, y: -40, s: 1, r: 0 } }),
          titleL({ align: 'left', transform: { x: -430, y: 360, s: 1, r: 0 } }),
          infoL('{date} · {distance} · {steps}걸음', { align: 'left', transform: { x: -430, y: 430, s: 1, r: 0 } }),
          M().paint(),
        ],
        effects: { grain: 0.18 },
      }),
    },
    {
      id: 'record', name: '레코드판',
      // 한 바퀴가 약 30초가 되게 감는다(짧은 기록은 바퀴 수를 줄여 홈이 뭉치지 않게)
      build: (data) => ({
        layers: [
          M().background({ mode: 'solid', c1: 'p:bg0' }),
          M().viz('record', { turns: data ? Math.round(WC.clamp(data.duration / 30, 8, 36)) : 30, colorMode: 'segment' }),
          titleL({ align: 'left', size: 44, transform: { x: -450, y: -445, s: 1, r: 0 } }),
          infoL('{date_ko}\n{key} · {bpm} BPM', { align: 'right', size: 22, transform: { x: 450, y: 435, s: 1, r: 0 } }),
          M().paint(),
        ],
        effects: { grain: 0.12, vignette: 0.25 },
      }),
    },
    {
      id: 'ridge', name: '능선',
      build: () => ({
        layers: [
          M().background({ mode: 'solid', c1: 'p:bg0' }),
          M().viz('ridge', { rows: 40, height: 56, colorMode: 'time', fillColor: 'p:bg0', margin: 0.15 }, { transform: { x: 0, y: 30, s: 1, r: 0 } }),
          titleL({ size: 64, spacing: 0.08, transform: { x: 0, y: -425, s: 1, r: 0 } }),
          infoL('{date} · {duration} · {cadence} 걸음/분', { size: 20, spacing: 0.1, transform: { x: 0, y: 462, s: 1, r: 0 } }),
          M().paint(),
        ],
        effects: { grain: 0.1 },
      }),
    },
    {
      id: 'stripes', name: '줄무늬',
      build: () => ({
        layers: [
          M().background({ mode: 'solid' }),
          M().viz('stripes', { layout: 'vertical', count: 96, colorMode: 'cadence' }),
          titleL({ size: 60, box: true, boxColor: 'p:bg0', color: 'p:text', boxPad: 0.45 }),
          infoL('{date} · {steps}걸음', { size: 22, box: true, boxColor: 'p:bg0', transform: { x: 0, y: 92, s: 1, r: 0 } }),
          M().paint(),
        ],
        effects: { grain: 0.2 },
      }),
    },
    {
      id: 'footprints', name: '발자국',
      build: () => ({
        layers: [
          M().background({ mode: 'solid', c1: 'p:bg0' }),
          M().viz('route', { width: 1.6, widthByStep: 0, colorMode: 'single', color: 'p:ink1', marks: 'none', margin: 0.16 }, { opacity: 0.35, name: '걸은 길(옅게)' }),
          M().viz('footprints', { shape: 'foot', size: 8, spacing: 15, side: 5, margin: 0.16 }),
          titleL({ font: 'pen', weight: 400, size: 96, align: 'left', transform: { x: -440, y: -420, s: 1, r: 0 } }),
          infoL('{date_ko} {time} · {distance}', { align: 'left', size: 22, transform: { x: -440, y: -350, s: 1, r: 0 } }),
          M().paint(),
        ],
        effects: { paper: 0.35 },
      }),
    },
    {
      id: 'flow', name: '흐름',
      build: () => ({
        layers: [
          M().background({ mode: 'mesh', c1: 'p:bg0', blobs: 7, blobSize: 0.6, blobAlpha: 0.55 }),
          M().viz('flow', { lines: 800, length: 90, alpha: 0.5 }),
          titleL({ font: 'serif', weight: 700, size: 76, transform: { x: 0, y: 380, s: 1, r: 0 } }),
          infoL('{date} · {distance}', { size: 22, spacing: 0.15, transform: { x: 0, y: 445, s: 1, r: 0 } }),
          M().paint(),
        ],
        effects: { grain: 0.3, vignette: 0.2 },
      }),
    },
    {
      id: 'radial', name: '햇살',
      build: () => ({
        layers: [
          M().background({ mode: 'radial', c1: 'p:bg0', c2: 'p:bg1' }),
          M().viz('radial', { unit: 'step', inner: 0.07, length: 0.25, width: 1.1, value: 'energy' }, { transform: { x: 0, y: -50, s: 1, r: 0 } }),
          infoL('{time}', { name: '시각', size: 22, weight: 700, spacing: 0.05, transform: { x: 0, y: -50, s: 1, r: 0 } }),
          titleL({ size: 54, weight: 700, transform: { x: 0, y: 375, s: 1, r: 0 } }),
          infoL('{date} · {steps}걸음', { size: 20, spacing: 0.12, transform: { x: 0, y: 440, s: 1, r: 0 } }),
          M().paint(),
        ],
        effects: { grain: 0.12, glow: 0.25 },
      }),
    },
  ];

  // 템플릿 → 새 문서(팔레트·앨범 정보는 지금 것을 그대로)
  function buildDoc(presetId, current, data) {
    const p = PRESETS.find((x) => x.id === presetId) || PRESETS[0];
    const doc = WC.doc.newDoc();
    const b = p.build(data);
    doc.layers = b.layers;
    Object.assign(doc.effects, b.effects || {});
    if (current) {
      doc.palette = current.palette;
      doc.customPalette = current.customPalette;
      doc.meta = JSON.parse(JSON.stringify(current.meta));
    }
    return doc;
  }

  WC.presets = { PRESETS, buildDoc };
})(window.WC = window.WC || {});
