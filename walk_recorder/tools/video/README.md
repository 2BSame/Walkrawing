# 걸음 3D 영상 (2-8)

하루 걸음을 3D 튜브로 그려, 카메라가 걸은 순서대로 따라가는 영상 + 그날의 곡(MP4). 앱의 **영상** 탭에서 폰 안에서 만든다.
원본은 `walk3d_original.html`(걸음 3D 뷰어, three.js)이고, 변환 로직(CORE)과 따라가기 카메라를 옮겼다.

## 코드

| 파일 | 하는 일 |
| --- | --- |
| `app/.../engine/Walk3D.kt` | 위경도 → 미터 → 이동평균 → 시간 리샘플 → 3D 배치 → Catmull-Rom 곡선 → 튜브 메시, 따라가기 카메라, **깊이 버퍼 렌더러**(ARGB 배열에 직접 그림). 안드로이드 없이 JVM에서 돈다 |
| `app/.../engine/VideoPlan.kt` | 프레임 수(곡 길이 = 영상 길이), 소리 나눔, 화면 글자, ARGB → YUV420 |
| `app/.../app/VideoMaker.kt` | 기록 → 곡(폰에서 작곡·FluidSynth) → 장면 그리기 → MediaCodec(H.264 + AAC) → MediaMuxer |
| `app/.../app/VideoScreen.kt`, `VideoPlayerActivity.kt` | 새 탭 "영상": 날짜·모양·해상도·장르 고르기, 만든 영상 재생·갤러리 저장·삭제 |

원본과 다른 점: three.js 대신 직접 그린다(오프라인·영상 파일 저장). 안쪽 면은 그리지 않고(닫힌 튜브) 법선은 바깥으로 맞춘다.
조명은 반구광 + 직사광(1.6) 확산 근사이고 안개(120~420)는 원본과 같다.

## 파이썬 시험 (이 폴더)

```
walk3d_ref.py          파이썬 기준 구현(numpy). Kotlin이 맞춰야 할 값을 낸다
check_against_js.mjs   원본 JS CORE를 three.js 0.174 로 그대로 돌려 값을 뽑는다(node)
compare_js.py          기준 구현 == 원본 JS (곡선·튜브 정점·법선)
make_golden.py         기준값 → app/src/test/resources/golden/walk3d*.json·png
preview.py             기준 구현으로 영상을 그려 본다(ffmpeg)
verify_video.py        Kotlin이 그린 프레임·YUV·소리를 mp4로 묶어 길이·색·화소를 점검
```

```
npm install three@0.174.0          # 한 번만(작업 폴더에)
node check_against_js.mjs <node_modules가 있는 폴더> > js_out.json
python compare_js.py js_out.json   # 원본 JS와 같음
python make_golden.py              # 기준값 다시 만들기
python verify_video.py             # kotlinc 가 /tmp/kotlinc 에 있어야 함
```

JUnit: `Walk3DGoldenTest`(곡선·튜브·카메라 수치, 4개 프레임 그림이 파이썬과 화소 단위로 같은지), `VideoPlanTest`(프레임·소리 나눔, YUV 색).

## 시험 결과 (2026-11-24)

- 파이썬 기준 구현 == 원본 JS: 곡선 1e-14, 튜브 정점·법선 2e-6(JS는 Float32).
- Kotlin == 파이썬: 수치 1e-8 안, 프레임 4장(사각 3장, 원형 1장) 다른 화소 0.
- 프레임 그리기: 540×960 에서 프레임당 약 5~8ms(JVM) → 곡 2분, 24fps 영상 약 3천 프레임을 그리는 데 폰에서도 1분 안쪽으로 예상(실기 확인 필요).
- 안드로이드 쪽(MediaCodec 인코딩)은 이 PC에서 돌려 볼 수 없다. Kotlin 코드는 Android 14 프레임워크·androidx 에 대해 컴파일만 확인했다.
