// 원본 walk3d.html 의 CORE(three.js 0.174)를 그대로 돌려 값을 뽑는다 → 파이썬 기준 구현과 비교(compare_js.py)
// 사용: node check_against_js.mjs <three 폴더 위치(node_modules가 있는 곳)> > js_out.json
import fs from 'fs';
import path from 'path';
import { createRequire } from 'module';
const base = process.argv[2] || '.';
const THREE = await import(path.resolve(base, 'node_modules/three/build/three.module.js'));
const html = fs.readFileSync(new URL('./walk3d_original.html', import.meta.url), 'utf8');
const core = html.split('// ===== CORE START')[1].split('// ===== CORE END =====')[0].replace(/^[^\n]*\n/, '');
const demo = html.split('function demoData() {')[1].split('\npost({ type')[0];
const fn = new Function('THREE', core + '\nreturn { CFG, pathTo3D, buildTubeGeometry };');
const { CFG, pathTo3D, buildTubeGeometry } = fn(THREE);
const demoFn = new Function('return function demoData() {' + demo);
const pts = demoFn()();
const { curve, distanceM, durationSec } = pathTo3D(pts, CFG);
const M = 120;
const out = { demoN: pts.length, demo0: pts[0], demoLast: pts[pts.length - 1], distanceM, durationSec,
  curve: Array.from({ length: 21 }, (_, i) => curve.getPoint(i / 20).toArray()) };
for (const shape of ['square', 'circle']) {
  const g = buildTubeGeometry(curve, shape, CFG.size * CFG.radiusRatio, M);
  out[shape] = { pos: Array.from(g.attributes.position.array.slice(0, 600)), nrm: Array.from(g.attributes.normal.array.slice(0, 600)),
    col: Array.from(g.attributes.color.array.slice(0, 12)), nverts: g.attributes.position.count, nidx: g.index.count };
}
console.log(JSON.stringify(out));
