"""폰에서 소리를 내는 데 필요한 외부 파일 받기(2-5, 2026-11-24 사용자 허락): FluidSynth 안드로이드 빌드 + LAME(MP3) 소스.

  ..\\.venv\\Scripts\\python.exe walk_recorder\\tools\\fetch_native.py

받는 것(체크섬이 다르면 멈춘다)
  - FluidSynth 2.6.2 android24 (GitHub 공식 릴리스, LGPL-2.1). PC의 fluidsynth.exe와 같은 버전이다.
    → app/src/main/jniLibs/arm64-v8a/*.so, app/src/main/cpp/third_party/fluidsynth/include
  - LAME 3.100 소스 (SourceForge 공식, LGPL). PC의 lameenc와 같은 버전이다. 앱 빌드 때 CMake가 libmp3lame.so로 만든다.
    → app/src/main/cpp/third_party/lame
받은 파일과 풀어 놓은 파일은 저장소에 넣지 않는다(.gitignore). 받은 압축 파일은 build/downloads에 둔다.
libc++_shared.so는 Android NDK가 넣는다(build.gradle.kts의 ANDROID_STL=c++_shared).
"""
import hashlib
import os
import shutil
import tarfile
import urllib.request
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
APP = os.path.join(os.path.dirname(HERE), "app")
DL = os.path.join(APP, "build", "downloads")
THIRD = os.path.join(APP, "src", "main", "cpp", "third_party")
JNI = os.path.join(APP, "src", "main", "jniLibs")
ABIS = ["arm64-v8a"]
FS = ("https://github.com/FluidSynth/fluidsynth/releases/download/v2.6.2/fluidsynth-v2.6.2-android24.zip",
      "f29d1fe9c46c8528c65d22b2bfcd15997960f908370531a5a9427a73ab9e5313")
LAME = ("https://downloads.sourceforge.net/project/lame/lame/3.100/lame-3.100.tar.gz",
        "ddfe36cab873794038ae2c1210557ad34857a4b6bdc515785d1da9e175b1da1e")
# libfluidsynth.so가 실제로 쓰는 것만(DT_NEEDED를 따라감). assetloader·vorbisfile은 안 씀
FS_LIBS = ["libfluidsynth.so", "liboboe.so", "libsndfile.so", "libFLAC.so", "libogg.so", "libopus.so", "libvorbis.so",
           "libvorbisenc.so"]


def fetch(url, sha, name):
    os.makedirs(DL, exist_ok=True)
    path = os.path.join(DL, name)
    if not os.path.isfile(path) or hashlib.sha256(open(path, "rb").read()).hexdigest() != sha:
        print(f"받는 중: {url}")
        req = urllib.request.Request(url, headers={"User-Agent": "walkrawing-build"})
        with urllib.request.urlopen(req) as r, open(path + ".part", "wb") as f:
            shutil.copyfileobj(r, f)
        os.replace(path + ".part", path)
    got = hashlib.sha256(open(path, "rb").read()).hexdigest()
    if got != sha:
        raise SystemExit(f"체크섬이 다름: {name} ({got})")
    return path


def main():
    z = fetch(*FS, "fluidsynth-v2.6.2-android24.zip")
    with zipfile.ZipFile(z) as zf:
        for abi in ABIS:
            os.makedirs(os.path.join(JNI, abi), exist_ok=True)
            for lib in FS_LIBS:
                with zf.open(f"lib/{abi}/{lib}") as s, open(os.path.join(JNI, abi, lib), "wb") as d:
                    shutil.copyfileobj(s, d)
        inc = os.path.join(THIRD, "fluidsynth", "include")
        shutil.rmtree(inc, ignore_errors=True)
        for n in zf.namelist():
            if n.startswith("include/") and n.endswith(".h"):
                out = os.path.join(inc, n[len("include/"):])
                os.makedirs(os.path.dirname(out), exist_ok=True)
                with zf.open(n) as s, open(out, "wb") as d:
                    shutil.copyfileobj(s, d)
    print(f"FluidSynth 2.6.2: {', '.join(ABIS)} 라이브러리 {len(FS_LIBS)}개 + 헤더")

    t = fetch(*LAME, "lame-3.100.tar.gz")
    dst = os.path.join(THIRD, "lame")
    shutil.rmtree(dst, ignore_errors=True)
    keep = ("lame-3.100/libmp3lame/", "lame-3.100/include/lame.h", "lame-3.100/COPYING", "lame-3.100/LICENSE")
    with tarfile.open(t) as tf:
        for m in tf.getmembers():
            if m.isfile() and m.name.startswith(keep) and "/i386/" not in m.name and m.name.endswith((".c", ".h", "COPYING", "LICENSE")):
                out = os.path.join(dst, m.name[len("lame-3.100/"):])
                os.makedirs(os.path.dirname(out), exist_ok=True)
                with tf.extractfile(m) as s, open(out, "wb") as d:
                    shutil.copyfileobj(s, d)
    print("LAME 3.100: libmp3lame 소스")


if __name__ == "__main__":
    main()
