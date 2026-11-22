/* 문서 모델: 앨범표지 한 장 = 팔레트 + 앨범 정보 + 레이어 목록 + 마감 효과
 *
 * 문서는 JSON으로 그대로 저장된다(프로젝트 파일, 되돌리기 기록, 자동 저장).
 * 레이어 순서: doc.layers[0]이 맨 아래(배경), 마지막이 맨 위.
 */
(function (WC) {
  'use strict';

  const newId = () => Math.random().toString(36).slice(2, 9);
  const tf = () => ({ x: 0, y: 0, s: 1, r: 0 });
  const base = (type, name) => ({ id: newId(), type, name, visible: true, opacity: 1, blend: 'source-over' });

  const make = {
    background(o) {
      return Object.assign(base('background', '배경'), {
        mode: 'linear', c1: 'p:bg0', c2: 'p:bg1', angle: 160, blobs: 6, blobSize: 0.55, blobAlpha: 0.7, seed: 1,
      }, o || {});
    },
    viz(style, params, o) {
      return Object.assign(base('viz', WC.styles[style].label), {
        transform: tf(), style, params: Object.assign(WC.defaultParams(style), params || {}),
      }, o || {});
    },
    paint(o) {
      return Object.assign(base('paint', '그리기'), { transform: tf(), strokes: [] }, o || {});
    },
    text(text, o) {
      return Object.assign(base('text', '글자'), {
        transform: tf(), text: text || '{title}', font: 'sans', weight: 700, size: 64, italic: false,
        color: 'p:text', align: 'center', spacing: 0, lineHeight: 1.2, upper: false, vertical: false,
        outline: 0, outlineColor: 'p:bg0', box: false, boxColor: 'p:bg0', boxPad: 0.4,
      }, o || {});
    },
    image(imageId, o) {
      return Object.assign(base('image', '사진'), { transform: tf(), imageId, fit: 'cover', gray: false }, o || {});
    },
  };

  // 레이어 종류별 설정 목록(오른쪽 패널에 자동으로 만들어짐). 시각화 설정은 styles/ 에 있다.
  const LAYER_PARAMS = {
    background: [
      { key: 'mode', label: '배경 종류', type: 'select', options: [['solid', '한 색'], ['linear', '그라데이션'], ['radial', '원형 그라데이션'], ['mesh', '번지는 색(걸은 길 따라)'], ['none', '없음(투명)']] },
      { key: 'c1', label: '색 1', type: 'color', showIf: (L) => L.mode !== 'none' },
      { key: 'c2', label: '색 2', type: 'color', showIf: (L) => L.mode === 'linear' || L.mode === 'radial' },
      { key: 'angle', label: '방향(도)', type: 'range', min: 0, max: 360, step: 1, showIf: (L) => L.mode === 'linear' || L.mode === 'mesh' },
      { key: 'blobs', label: '색 덩어리 수', type: 'range', min: 1, max: 14, step: 1, showIf: (L) => L.mode === 'mesh' },
      { key: 'blobSize', label: '덩어리 크기', type: 'range', min: 0.1, max: 1.2, step: 0.01, showIf: (L) => L.mode === 'mesh' },
      { key: 'blobAlpha', label: '덩어리 진하기', type: 'range', min: 0.05, max: 1, step: 0.01, showIf: (L) => L.mode === 'mesh' },
      { key: 'seed', label: '모양 번호', type: 'range', min: 1, max: 99, step: 1, showIf: (L) => L.mode === 'mesh' },
    ],
    text: [
      { key: 'text', label: '글자 ({토큰}은 기록 값으로 바뀜)', type: 'textarea' },
      { key: 'font', label: '글꼴', type: 'select', options: () => Object.entries(WC.FONTS).map(([k, v]) => [k, v[0]]) },
      { key: 'weight', label: '굵기', type: 'select', options: [[300, '가늘게'], [400, '보통'], [700, '굵게'], [900, '아주 굵게']] },
      { key: 'size', label: '크기', type: 'range', min: 8, max: 400, step: 1 },
      { key: 'color', label: '글자색', type: 'color' },
      { key: 'align', label: '정렬', type: 'select', options: [['left', '왼쪽'], ['center', '가운데'], ['right', '오른쪽']] },
      { key: 'spacing', label: '자간', type: 'range', min: -0.15, max: 1, step: 0.01 },
      { key: 'lineHeight', label: '줄 간격', type: 'range', min: 0.7, max: 3, step: 0.05 },
      { key: 'upper', label: '영문 대문자로', type: 'check' },
      { key: 'italic', label: '기울임', type: 'check' },
      { key: 'vertical', label: '세로쓰기', type: 'check' },
      { key: 'outline', label: '테두리 굵기', type: 'range', min: 0, max: 20, step: 0.5 },
      { key: 'outlineColor', label: '테두리 색', type: 'color', showIf: (L) => L.outline > 0 },
      { key: 'box', label: '글자 뒤 상자', type: 'check' },
      { key: 'boxColor', label: '상자 색', type: 'color', showIf: (L) => L.box },
      { key: 'boxPad', label: '상자 여백', type: 'range', min: 0, max: 2, step: 0.05, showIf: (L) => L.box },
    ],
    image: [
      { key: 'fit', label: '맞추기', type: 'select', options: [['cover', '꽉 채우기'], ['contain', '전체 보이기']] },
      { key: 'gray', label: '흑백', type: 'check' },
    ],
    paint: [],
  };

  function newDoc() {
    return {
      format: 'walkrawing-cover-doc',
      version: 1,
      palette: 'auto',
      customPalette: null,
      meta: { title: '', artist: '', genre: null },
      layers: [make.background()],
      effects: { glow: 0, duotone: 0, paper: 0, grain: 0, vignette: 0, seed: 1 },
    };
  }

  // 기록 시각으로 기본 제목: "11월 17일, 아침 걸음"
  function defaultTitle(data) {
    const p = WC.format.dateParts(data);
    if (!p) return '어느 날의 걸음';
    const h = +p.hh;
    const when = h < 4 ? '밤' : h < 7 ? '새벽' : h < 11 ? '아침' : h < 16 ? '낮' : h < 20 ? '저녁' : '밤';
    return `${+p.m}월 ${+p.d}일, ${when} 걸음`;
  }

  class History {
    constructor(limit) { this.limit = limit || 150; this.stack = []; this.i = -1; }
    reset(state) { this.stack = [state]; this.i = 0; }
    push(state) {
      if (this.stack[this.i] === state) return false;
      this.stack = this.stack.slice(0, this.i + 1);
      this.stack.push(state);
      if (this.stack.length > this.limit) this.stack.shift();
      this.i = this.stack.length - 1;
      return true;
    }
    undo() { return this.i > 0 ? this.stack[--this.i] : null; }
    redo() { return this.i < this.stack.length - 1 ? this.stack[++this.i] : null; }
    get canUndo() { return this.i > 0; }
    get canRedo() { return this.i < this.stack.length - 1; }
  }

  WC.doc = { newId, make, newDoc, LAYER_PARAMS, defaultTitle, History };
})(window.WC = window.WC || {});
