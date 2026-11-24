"""Walk3D.kt 비교용 기준값: 파이썬 기준 구현(walk3d_ref)이 낸 곡선·튜브·카메라·장면 그림
→ app/src/test/resources/golden/walk3d.json + walk3d_*.png"""
import json, os
import numpy as np
from PIL import Image
import walk3d_ref as W

OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "app", "src", "test", "resources", "golden")
W_, H_ = 180, 320
pts = W.demo_path()
curve, dist, dur, vecs = W.path_to_3d(pts)
g = {"points": [list(p) for p in pts], "distanceM": dist, "durationSec": dur, "vecs": vecs[::30].tolist(),
     "curve": [curve.get_point(i / 20).tolist() for i in range(21)], "size": [W_, H_]}
r = W.CFG["size"] * W.CFG["radiusRatio"]
for shape in ("square", "circle"):
    pos, col, idx, nrm, nrm_out, fn = W.build_tube(curve, shape, r, 60)
    g[shape] = {"nverts": len(pos), "ntris": len(idx), "pos": pos.ravel()[:300].tolist(), "col": col.ravel()[:12].tolist(),
                "nrm": nrm.ravel()[:300].tolist(), "nrmOut": nrm_out.ravel()[:300].tolist(), "fn": fn.ravel()[:150].tolist(),
                "idx": idx.ravel()[:60].tolist()}
cams = []
cam = W.FlyCamera(curve)
tube = W.build_tube(curve, "square", r, W.CFG["tubeSamples"])
tube_c = W.build_tube(curve, "circle", r, W.CFG["tubeSamples"])
frames = {}
for i in range(30):
    u = i / 29
    eye, target = cam.update(u, 1 / 30)
    cams.append({"u": u, "eye": eye.tolist(), "target": target.tolist()})
    if i in (0, 15, 29):
        scr, invz, rgb8, sel = W.frame_triangles(tube, eye, target, W_, H_)
        img = W.rasterize(scr, invz, rgb8, W_, H_, W.marker_params(curve.get_point(u), eye, target, W_, H_, r * 2.2))
        name = f"walk3d_square_{i}.png"; Image.fromarray(img).save(os.path.join(OUT, name))
        frames[str(i)] = {"png": name, "tris": int(len(sel)), "first": scr[:3].tolist(), "rgb": rgb8[:3].tolist()}
        if i == 15:
            scr, invz, rgb8, sel = W.frame_triangles(tube_c, eye, target, W_, H_)
            img = W.rasterize(scr, invz, rgb8, W_, H_, W.marker_params(curve.get_point(u), eye, target, W_, H_, r * 2.2))
            Image.fromarray(img).save(os.path.join(OUT, "walk3d_circle_15.png"))
            frames["circle15"] = {"png": "walk3d_circle_15.png", "tris": int(len(sel))}
g["cams"] = cams; g["frames"] = frames
json.dump(g, open(os.path.join(OUT, "walk3d.json"), "w"))
print("ok", {k: v.get("tris") for k, v in frames.items()})
