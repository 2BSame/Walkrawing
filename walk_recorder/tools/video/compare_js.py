"""파이썬 기준 구현(walk3d_ref)이 원본 JS(three.js)와 같은 값을 내는지: 곡선·튜브 정점·법선.
  node check_against_js.mjs <node_modules가 있는 폴더> > js_out.json ; python compare_js.py js_out.json"""
import json, sys
import numpy as np
import walk3d_ref as W

js = json.load(open(sys.argv[1]))
pts = W.demo_path()
assert len(pts) == js["demoN"], (len(pts), js["demoN"])
assert abs(pts[0][0] - js["demo0"]["lat"]) < 1e-12 and abs(pts[-1][1] - js["demoLast"]["lon"]) < 1e-12
curve, dist, dur, _ = W.path_to_3d(pts)
print("거리", dist, js["distanceM"], "시간", dur, js["durationSec"])
assert abs(dist - js["distanceM"]) < 1e-6 and dur == js["durationSec"]
c = np.array([curve.get_point(i / 20) for i in range(21)])
d = np.abs(c - np.array(js["curve"])).max()
print("곡선 최대 차이", d); assert d < 1e-9
for shape in ("square", "circle"):
    pos, col, idx, nrm, _o, _f = W.build_tube(curve, shape, W.CFG["size"] * W.CFG["radiusRatio"], 120)
    j = js[shape]
    assert pos.shape[0] == j["nverts"] and idx.size == j["nidx"], (pos.shape, idx.shape, j["nverts"], j["nidx"])
    dp = np.abs(pos.ravel()[:600] - np.array(j["pos"])).max()      # JS는 Float32
    dn = np.abs(nrm.ravel()[:600] - np.array(j["nrm"])).max()
    print(shape, "정점 최대 차이", dp, "법선", dn)
    assert dp < 1e-3 and dn < 1e-3
print("원본 JS와 같음")
