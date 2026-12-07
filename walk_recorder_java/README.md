# walk_recorder_java: Walkrawing 안드로이드 앱 (자바 판)

과제 요구사항(자바)에 맞춰 `walk_recorder`를 통째로 복사한 뒤, **걸음 측정 · 엔진 · 3D 엔진**을 자바로 바꾼 판이다.
**앱 화면**과 **작곡 엔진**은 Kotlin 그대로 두었다. 기능과 결과는 원래 앱(`walk_recorder`)과 같다. 같은 시험 69개가 모두 통과한다.

| 나눔 | 언어 | 줄 수(대략) |
| --- | --- | --- |
| 걸음 측정 `recorder/`, `recorder/core/` | **Java** 16개 | 2,200 |
| 엔진: 분석·소리·기간 묶기·3D `engine/` | **Java** 31개 | 9,300 |
| 작곡 엔진 `engine/` (Composer 등 7개) | Kotlin | 3,000 |
| 앱 화면 `recorder/app/` | Kotlin 31개 | 4,500 |
| 소리 라이브러리 연결 `cpp/` | C | - |

## 폴더 안내

```
walk_recorder_java/
├─ app/src/main/java/com/walkrawing/
│  ├─ recorder/            [Java] 걸음 측정: 기록 화면, 기록 서비스, 자동 기록, 설정값·상태
│  │  ├─ core/             [Java] 측정 저장: CSV 쓰기, 시간 맞추기, 방향, 만보기, 기록 폴더
│  │  └─ app/              [Kotlin] 앱 화면: 홈·만들기·보관함·통계·설정, 곡·영상 만들기 순서
│  └─ engine/              [Java] 분석·소리·기간·3D  +  [Kotlin] 작곡
├─ app/src/main/cpp/       [C] FluidSynth 연주, MP3(LAME), Ogg 읽기 → NativeAudio(Java)가 부른다
├─ app/src/test/           시험(PC에서 돈다, Kotlin): 파이썬 기준 결과와 비교, 믹스, 3D, 긴 하루 메모리
└─ tools/                  개발 도구(파이썬): 소리 파일 만들기, 시험 정답 만들기
```

### recorder/ — 걸음 측정 (Java)

| 하는 일 | 파일 |
| --- | --- |
| 센서 기록 + 자동 걸음 기록(시작·연장·멈춤) | `RecordingService.java` |
| 기록 화면(걸음 재기) | `MainActivity.java` |
| 설정값 · 상태 · 자동 기록 켜기 · 기록 폴더 위치 | `RecorderConfig.java`, `RecorderStatus.java`, `AutoRecord.java`, `RecorderPaths.java` |
| CSV 쓰기 · 파일 형식(Sensor Logger와 같음) | `core/CsvSink.java`, `core/SensorLoggerFormat.java` |
| 센서 시각 → 벽시계 시각 | `core/TimeBase.java`, `core/SensorClock.java` |
| 방향(사원수 → roll·pitch·yaw) · 만보기 기준 · 끊김 통계 | `core/Orientation.java`, `core/StepBaseline.java`, `core/StreamStats.java` |
| 기록 정보 · 기록 폴더 목록 | `core/SessionMetadata.java`, `core/SessionInfo.java`, `core/SessionStore.java` |

### engine/ — 엔진 (Java)

| 하는 일 | 파일 |
| --- | --- |
| 기록 zip 읽기 · 시각 맞추기 | `RecordingReader.java`, `Table.java`, `Frame.java` |
| 걸음 감지 · GPS 정리 · 구간 나누기 · 하루 요약 | `Analysis.java`, `Config.java` + 결과 `Steps`, `StepInfo`, `Gps`, `Turn`, `SegRow`, `Day`, `WalkAnalysis` |
| 신호 처리(scipy와 같은 식) · 난수(numpy PCG64와 같음) | `Signal.java`, `NpRandom.java` |
| 하루·주간·월간 묶기, 곡 작업 계획 | `Period.java` |
| 소리 마무리(lofi·jazz·pop), pop 신스 | `Mixdown.java`, `PopSynth.java` |
| 새 장르 소리 섞기(도시 소음 등) | `NgMix.java` |
| 필터·FFT 합성곱 · 스테레오 소리 · MIDI 다시 읽기 | `Dsp.java`, `Stereo.java`, `MidiFile.java` |
| FluidSynth·MP3 부르기(C 연결) | `NativeAudio.java` |

### engine/ — 3D 엔진 (Java)

| 하는 일 | 파일 |
| --- | --- |
| 걸음 경로 → 3D 곡선·튜브 | `Walk3D.java` |
| 3D 작품 장면(구조물·좌대·바닥 그림) | `ArtScene.java` |
| 그리기(깊이 버퍼, 그림자, 여러 스레드) | `ArtRenderer.java` |
| 카메라 연출(전체 ↔ 따라가기, 가림 피하기) | `ArtCamera.java` |
| 구조물 움직임(박자·템포 색) | `ArtMotion.java` |
| 인포그래픽(붙임표·데이터 패널) | `ArtInfo.java` |
| 걸음 조각 재료(가속도 궤적) · 템포·시각 표 · 영상 계산 | `GaitClips.java`, `ArtTimeline.java`, `VideoPlan.java` |

### engine/ — 작곡 엔진 (Kotlin, 그대로 둠)

`Composer.kt`, `Skeleton.kt`, `Harmony.kt`, `Theory.kt`, `MidiWriter.kt`, `NewGenres.kt`, 그리고 `PeriodCompose.kt`.
`PeriodCompose.kt`는 기간 묶기(Java)의 작업 하나를 작곡 엔진에 넘기는 입구다(원래 `Period.compose`에 있던 부분).

## 자바로 바꾸며 지킨 것

- **결과가 같다.** 계산 순서·반올림·난수 호출 순서를 그대로 옮겼다. 파이썬 기준 결과와 비교하는 시험(걸음 감지, 신호 처리, 기간 묶기, 3D 경로 등)이 원래 앱과 똑같이 통과한다.
- **Kotlin 쪽 코드는 거의 그대로다.** 자바 클래스에 `getX()`를 두어 Kotlin에서 `x`로 읽히게 했다. Kotlin의 기본값 인자는 자바에서 여러 생성자·메서드(오버로드)로 나눴다. Kotlin에서 이름 붙인 인자(`threads = 4` 같은 것)로 부르던 몇 군데만 순서대로 넘기게 고쳤다.
- **아이콘·화면·기본 데이터는 원래 앱과 같다.** 점 나선 아이콘(`tools/make_icon.py`), 숯색·금색 화면, 처음 열 때 한 번 가져오는 기본 데이터(`Starter.kt`, 기록 4개·하루 앨범·3D 영상). 기본 데이터 zip은 `starter/`에 두고 git에는 올리지 않는다(`tools/make_starter.py`).
- **풍악은 뺐다.** 앱에서 풍악을 만들지 않고 국악 녹음 파일도 넣지 않는다. 작곡 엔진(Kotlin)은 아직 풍악 곡을 쓸 수 있어서 `NgMix`의 풍악 섞기 코드는 남아 있다(시험이 쓴다).

## 빌드

```powershell
cd walk_recorder_java
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat testDebugUnitTest assembleDebug --offline
```

APK: `app\build\outputs\apk\debug\app-debug.apk`

- 패키지 이름·서명 키가 원래 앱과 같다. 폰에 깔면 원래 앱 위에 **업데이트로** 깔리고 기록·보관함은 그대로 남는다(둘을 따로 깔 수는 없다).
- 처음 빌드하는 PC는 `tools\fetch_native.py`(C 라이브러리)와 `tools\make_sound_assets.py`(소리 파일)를 먼저 돌리고, `keystore\`를 복사해 둔다.

걸음 기록 방법, 저장 형식, 폰 시험 순서는 원래 앱의 `walk_recorder/README.md`와 같다.
