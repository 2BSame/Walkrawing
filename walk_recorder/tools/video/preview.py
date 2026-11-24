"""파이썬 기준 구현으로 3D 걸음 영상을 만들어 본다(앱 영상과 같은 장면 규칙). 소리는 넣을 mp3/wav가 있으면 함께 묶는다.
  python preview.py out.mp4 [--sec 10] [--fps 15] [--size 360x640] [--shape square|circle] [--audio song.mp3]"""
import argparse, subprocess, os
import numpy as np
from PIL import Image, ImageDraw
import walk3d_ref as W


def render_frame(curve, tube, cam, u, dt, w, h, hud=None):
    img, _ = W.render_scene(curve, tube, cam, u, dt, w, h)
    im = Image.fromarray(img)
    if hud:
        d = ImageDraw.Draw(im)
        d.text((12, 12), hud, fill=(232, 234, 240))
        d.rectangle([0, h - 6, int(w * u), h], fill=(217, 83, 79))
    return im


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("out"); ap.add_argument("--sec", type=float, default=10); ap.add_argument("--fps", type=int, default=15)
    ap.add_argument("--size", default="360x640"); ap.add_argument("--shape", default="square"); ap.add_argument("--audio")
    a = ap.parse_args()
    w, h = map(int, a.size.split("x"))
    curve, dist, dur, _ = W.path_to_3d(W.demo_path())
    tube = W.build_tube(curve, a.shape, W.CFG["size"] * W.CFG["radiusRatio"], 300)
    cam = W.FlyCamera(curve)
    n = int(a.sec * a.fps)
    cmd = ["ffmpeg", "-y", "-loglevel", "error", "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", f"{w}x{h}", "-r", str(a.fps), "-i", "-"]
    if a.audio: cmd += ["-i", a.audio, "-shortest", "-c:a", "aac"]
    cmd += ["-c:v", "libx264", "-pix_fmt", "yuv420p", a.out]
    p = subprocess.Popen(cmd, stdin=subprocess.PIPE)
    for i in range(n):
        u = i / (n - 1) if n > 1 else 0
        im = render_frame(curve, tube, cam, u, 1 / a.fps, w, h, f"{round(dist)} m  {int(dur // 60)}:{int(round(dur % 60)):02d}")
        p.stdin.write(im.tobytes())
        if i in (0, n // 2, n - 1): im.save(os.path.splitext(a.out)[0] + f"_f{i}.png")
    p.stdin.close(); p.wait()
    print("완료", a.out, n, "프레임")

if __name__ == "__main__":
    main()
