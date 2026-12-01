"""영상 만들기 점검(파이썬): 앱과 같은 Kotlin 코드(Walk3D·VideoPlan)가 그린 프레임 + 소리를 mp4로 묶어 본다.
  1) Kotlin이 쓴 YUV420 프레임을 ffmpeg로 풀어 원래 RGB와 비교(색 변환이 맞는지)
  2) 프레임 수·소리 길이가 VideoPlan 계획과 같게 mp4 길이가 맞는지(영상·소리 길이 차이 < 1프레임)
  3) 파이썬 기준 구현이 그린 같은 프레임과 화소가 같은지(첫·중간·끝 프레임)
사용: python verify_video.py [kotlinc가 있는 폴더 /tmp/kotlinc]"""
import math, os, subprocess, sys, tempfile, wave
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
KC = sys.argv[1] if len(sys.argv) > 1 else "/tmp/kotlinc"
SRC = os.path.join(HERE, "..", "..", "app", "src", "main", "java", "com", "walkrawing", "engine")
W, H, FPS, SEC = 180, 320, 12, 6
tmp = tempfile.mkdtemp()
cls = os.path.join(tmp, "cls")
subprocess.run([f"{KC}/bin/kotlinc", f"{SRC}/Walk3D.kt", f"{SRC}/VideoPlan.kt", os.path.join(HERE, "Walk3DPreview.kt"), "-d", cls],
               check=True, stderr=subprocess.DEVNULL)
rgb_path = os.path.join(tmp, "k.rgb")
print(subprocess.run(["java", "-cp", f"{cls}:{KC}/lib/kotlin-stdlib.jar", "Walk3DPreviewKt", rgb_path, str(W), str(H), str(FPS), str(SEC)],
                     check=True, capture_output=True, text=True).stdout.strip())
n = FPS * SEC
rgb = np.fromfile(rgb_path, np.uint8).reshape(n, H, W, 3)

# 1) YUV → RGB
dec = subprocess.run(["ffmpeg", "-loglevel", "error", "-f", "rawvideo", "-pix_fmt", "yuv420p", "-s", f"{W}x{H}", "-i", rgb_path[:-4] + ".yuv",
                      "-vf", "scale=in_color_matrix=bt601:in_range=limited:out_range=full,format=rgb24", "-f", "rawvideo", "-"],
                     check=True, capture_output=True).stdout
back = np.frombuffer(dec, np.uint8).reshape(n, H, W, 3)
err = np.abs(back.astype(int) - rgb.astype(int))
print(f"[1] YUV 변환 평균 오차 {err.mean():.2f}, 최대 {err.max()} (4:2:0 색 줄이기로 가장자리만 큼)")
assert err.mean() < 2.5

# 2) 소리(사인파 SEC초 + 조금) 와 묶어 길이 확인
samples = int(44100 * (SEC + 0.0123))
t = np.arange(samples) / 44100
pcm = (np.sin(2 * math.pi * 440 * t) * 12000).astype("<i2")
wav = os.path.join(tmp, "a.wav")
with wave.open(wav, "wb") as f:
    f.setnchannels(1); f.setsampwidth(2); f.setframerate(44100); f.writeframes(pcm.tobytes())
frames = math.ceil(samples / 44100 * FPS)                     # VideoPlan.plan 과 같은 식
print("[2] 계획 프레임", frames, "그린 프레임", n)
mp4 = os.path.join(tmp, "out.mp4")
subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-f", "rawvideo", "-pix_fmt", "yuv420p", "-s", f"{W}x{H}", "-r", str(FPS), "-i", rgb_path[:-4] + ".yuv",
                "-i", wav, "-c:v", "libx264", "-c:a", "aac", "-pix_fmt", "yuv420p", mp4], check=True)
probe = subprocess.run(["ffprobe", "-v", "error", "-show_entries", "stream=codec_type,duration,nb_frames", "-of", "csv=p=0", mp4], capture_output=True, text=True).stdout
print("   ", probe.strip().replace("\n", " | "))
d = {l.split(",")[0]: float(l.split(",")[1]) for l in probe.strip().splitlines() if l.split(",")[1] not in ("N/A", "")}
assert abs(d["video"] - SEC) < 1 / FPS + 0.01 and abs(d["audio"] - samples / 44100) < 0.05

# 3) 파이썬 기준 구현과 화소 비교
sys.path.insert(0, HERE)
import walk3d_ref as Wr
way = [(0, 0), (100, 0), (100, 60), (40, 60), (40, 140), (160, 140)]
lat0, lon0 = 36.5684, 128.7294
pts = []; tt = 0.0
def push(x, y):
    global tt
    pts.append((lat0 + y / 110540, lon0 + x / (111320 * math.cos(lat0 * math.pi / 180)), tt)); tt += 1000.0
for i in range(len(way) - 1):
    (x0, y0), (x1, y1) = way[i], way[i + 1]
    k = round(math.hypot(x1 - x0, y1 - y0) / 1.3)
    for s in range(k):
        push(x0 + (x1 - x0) * s / k, y0 + (y1 - y0) * s / k)
    if i == 1:
        for _ in range(25): push(x1, y1)
push(*way[-1])
curve, _, _, _ = Wr.path_to_3d(pts)
r = Wr.CFG["size"] * Wr.CFG["radiusRatio"]
tube = Wr.build_tube(curve, "square", r, Wr.CFG["tubeSamples"])
cam = Wr.FlyCamera(curve)
bad = 0
for i in range(n):
    u = i / (n - 1)
    img, _ = Wr.render_scene(curve, tube, cam, u, 1 / FPS, W, H)
    if i in (0, n // 2, n - 1):
        diff = int(np.any(img != rgb[i], axis=2).sum())
        print(f"[3] 프레임 {i}: 파이썬과 다른 화소 {diff}/{W * H}")
        bad = max(bad, diff)
assert bad <= W * H * 0.002
print("영상 점검 통과")
