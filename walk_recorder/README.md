# walk_recorder: Walkrawing 안드로이드 앱

폰 하나로 걸음을 기록하고, 그 기록으로 곡·앨범 표지·3D 영상을 만든다. 앱 코드는 모두 Kotlin이고(소리 라이브러리를 잇는 C 파일 하나 제외), 파이썬은 쓰지 않는다.

## 폴더 안내 (Kotlin 코드)

```
walk_recorder/
├─ app/src/main/
│  ├─ java/com/walkrawing/
│  │  ├─ engine/          작곡·분석·믹스·3D 엔진 (화면 없음, PC 시험에서도 그대로 돈다)
│  │  └─ recorder/
│  │     ├─ *.kt          걸음 측정: 기록 화면(MainActivity), 기록 서비스(RecordingService), 자동 기록
│  │     ├─ core/         측정 저장: CSV 쓰기, 기록 폴더 관리
│  │     └─ app/          앱 화면: 홈·만들기·보관함·통계·설정, 곡 만들기, 영상, 재생
│  ├─ cpp/                C: FluidSynth 연주, MP3(LAME), Ogg 읽기 → Kotlin에서 부른다(NativeAudio)
│  ├─ assets/             사운드폰트·국악 녹음(빌드 전에 만듦, git에 없음), 표지 편집기(빌드 때 복사)
│  └─ AndroidManifest.xml
├─ app/src/test/          시험(PC에서 돈다): 파이썬 엔진과 결과 비교, 믹스, 백업, 3D, 긴 하루 메모리
├─ tools/                 개발 도구(파이썬): 소리 파일 만들기, 시험 정답 만들기, 3D 영상 확인
└─ keystore/              앱 서명 키(git에 없음, 따로 백업)
```

### engine/ (약 9,600줄)

| 하는 일 | 파일 |
| --- | --- |
| 기록 읽기 · 걸음 감지 · 구간 나누기 | `Recording.kt`, `Analysis.kt`, `Signal.kt` |
| 하루·주간·월간 묶기, 곡 하나 작곡 | `Period.kt` |
| 작곡(팝·로파이·재즈) | `Composer.kt`, `Skeleton.kt`, `Harmony.kt`, `Theory.kt`, `MidiWriter.kt` |
| 새 장르 5종(앰비언트·밤 시티팝·보사노바·DnB·풍악) | `NewGenres.kt` |
| 소리 다듬기 | `Mixdown.kt`, `NgMix.kt`, `PopSynth.kt`, `Dsp.kt`, `GugakBank.kt`, `MidiReader.kt`, `NativeAudio.kt` |
| 난수(numpy PCG64와 같음) | `NpRandom.kt` |
| 3D 작품·영상 | `Walk3D.kt`, `ArtScene.kt`, `ArtRender.kt`, `ArtCamera.kt`, `ArtMotion.kt`, `ArtInfo.kt`, `ArtTimeline.kt`, `GaitClips.kt`, `VideoPlan.kt` |

### recorder/app/ (앱 화면, 약 4,500줄)

| 하는 일 | 파일 |
| --- | --- |
| 앱 뼈대: 아래 탭 4개, 설정 서랍, 재생 막대, 새로고침 | `AppActivity.kt` |
| 홈 · 만들기 · 보관함 · 통계 · 설정 | `HomeScreen.kt`, `MakeScreen.kt`, `LibraryScreens.kt`, `StatsScreen.kt`, `SettingsScreen.kt` |
| 앨범 만들기(한 곡씩 저장, 덮어쓰기) | `PhoneMaker.kt` |
| 곡 소리 만들기(연주 → 믹스 → MP3) | `SongRenderer.kt` |
| 진행 알림 · 진행 단계 · 오류 코드 | `WorkService.kt`, `Step.kt` |
| 기록·곡 고르기(날짜별·앨범별) | `RecordPicker.kt` |
| 영상 · 3D 작품 | `VideoPart.kt`, `VideoMaker.kt`, `Works3D.kt`, `Sculpture3DActivity.kt`, `GaitReader.kt`, `SongAudio.kt`, `VideoPlayerActivity.kt` |
| 보관함 데이터 · 나만의 보관함 · 걸음 기록 목록 | `Library.kt`(Offline), `LocalMine.kt`, `Sessions.kt`, `Models.kt` |
| 앱에 든 기본 데이터(처음 열 때 한 번: 기록 4개·하루 앨범·3D 영상) | `Starter.kt` (만들기: `tools/make_starter.py`, 파일은 `starter/`에 두고 git에는 올리지 않음) |
| 재생 · 지금 재생 화면 | `Player.kt`, `NowPlaying.kt` |
| 표지 편집기(앱 안 웹 화면) | `CoverActivity.kt` |
| 기록 백업(내보내기·가져오기) | `Backup.kt` |
| 보관함 일(삭제·담기) · 카드 · 화면 도구 | `Actions.kt`, `Cards.kt`, `Ui.kt`, `AutoRecordUi.kt` |

### recorder/ (걸음 측정, 약 1,900줄)

| 하는 일 | 파일 |
| --- | --- |
| 센서 기록 + 자동 걸음 기록(시작·연장·멈춤) | `RecordingService.kt` |
| 기록 화면(걸음 재기) | `MainActivity.kt` |
| 설정값 · 상태 · 자동 기록 켜기 | `RecorderConfig.kt`, `RecorderStatus.kt`, `AutoRecord.kt` |
| CSV 저장 · 기록 폴더 | `core/` |

기능과 동작 원리는 `docs/`의 PDF(기능 정리, 작동 원리)에 있다.

## 빌드

```
cd walk_recorder
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat testDebugUnitTest assembleDebug --offline
```

APK: `app\build\outputs\apk\debug\app-debug.apk`. 처음 빌드하는 PC는 `tools\fetch_native.py`(C 라이브러리)와 `tools\make_sound_assets.py`(소리 파일)를 먼저 돌리고, `keystore\`를 복사해 둔다.

---

# 걸음 기록(측정) 기능

폰에서 걸음 데이터를 기록하고 저장한다. 화면을 끄거나 최근 앱 목록에서 앱을 지워도 기록은 계속된다.
기록하는 센서는 Sensor Logger로 기록하던 구성과 같다: **Accelerometer(중력 제외 가속도), Gyroscope, Orientation, Location, Pedometer**. 여기에 음악 쪽이 걸음 감지에 쓰는 TotalAcceleration(중력 포함 가속도)을 더한다.
저장 형식은 Sensor Logger와 같다. 그래서 음악 프로그램(`music/walk_music.py --dir`)이 코드를 고치지 않고 그대로 읽는다. 음악 쪽 코드는 한 줄도 바꾸지 않았다.

## 폴더 구성

| 경로 | 내용 |
| --- | --- |
| `app/src/main/java/com/walkrawing/recorder/RecordingService.kt` | 기록 본체. 포그라운드 서비스이고 센서·GPS·화면·배터리 이벤트를 받아 CSV로 쓴다. |
| `app/src/main/java/com/walkrawing/recorder/MainActivity.kt` | 화면 하나. 시작·표시·정지 버튼, 배터리 최적화 해제, 기록 목록(누르면 zip으로 보내기)이 있다. |
| `app/src/main/java/com/walkrawing/recorder/RecorderConfig.kt` | 설정. 기록할 센서(`RECORD_*`), 샘플링, 배치, GPS 간격, 저장 간격, 최대 기록 시간이다. |
| `app/src/main/java/com/walkrawing/recorder/core/` | 안드로이드와 상관없는 순수 Kotlin이다. 파일 형식, 시간 변환, 방향 계산, 만보기, 끊김 통계, 저장소가 있다. 단위 테스트 대상이다. |
| `app/src/test/` | JVM 단위 테스트 25개다. |
| `tools/check_session.py` | PC에서 기록 zip을 점검한다. 백그라운드 끊김과 음악 호환을 본다. |

## 빌드와 설치

- **Android Studio**: `walk_recorder` 폴더를 열고, 폰을 USB 디버깅으로 연결한 뒤 Run을 누른다.
- **터미널**: 이 폴더에서 실행한다. JDK는 Android Studio에 들어 있는 것을 쓴다.

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat assembleDebug
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" install -r app\build\outputs\apk\debug\app-debug.apk
```

버전은 이 PC에 이미 받아 둔 것에 맞췄다. AGP 9.4.0, Gradle 9.6.0, compileSdk 37, targetSdk 36, minSdk 26(안드로이드 8)이다.

## 기록하기

1. **기록 시작**을 누르고 권한을 허용한다.
   - 위치는 "앱 사용 중에만 허용"과 "정확한 위치"면 된다. 포그라운드 서비스라서 화면이 꺼져도 GPS를 받는다.
   - 신체 활동은 폰 만보기용이다. 알림은 기록 중 알림을 띄우는 데 쓴다.
2. **배터리 최적화 끄기**를 눌러 허용한다. 삼성 폰은 앱 정보 > 배터리에서 **제한 없음**도 고른다. 설정 > 배터리 > 백그라운드 사용 제한에서 이 앱이 "절전 앱"에 없는지도 확인한다.
3. 화면을 꺼도 된다. 알림에 있는 **표시** 버튼은 Events.csv에 지점을 남긴다. 100m 보정의 시작·끝을 표시할 때 쓴다. **정지**를 누르면 저장된다.
4. 최대 6시간이 지나면 저장하고 저절로 멈춘다(`MAX_RECORDING_MS`).

### 자동 걸음 기록 (2026-11-24)

설정 또는 만들기 > 걸음 기록에서 **자동 걸음 기록 켜기**를 켠다. 켜져 있는 동안 "자동 걸음 기록 켜짐" 알림이 떠 있고, 알림의 **자동 끄기**로 끌 수 있다.

- **기다리기**: 폰 만보기만 본다. 값을 몇십 초씩 모아 받아 배터리를 적게 쓴다.
- **시작**: 2분 안에 40걸음을 걸으면 GPS로 밖인지 확인한다.
  - ±30m 안으로 잡히면 밖으로 보고 기록을 시작한다.
  - 90초 안에 안 잡히면 실내로 보고 3분 뒤에 다시 본다.
  - 위치 권한이 없거나 위치가 꺼져 있으면 걷기만으로 시작한다.
- **길이**: 1시간 기록한다. 1시간이 됐을 때 최근 2분 안에 움직였으면 1시간을 더하고(최대 6시간), 아니면 멈춘다.
- **멈춤**: 정해 둔 시간(5·7·10분, 기본 7분) 동안 걸음이 없고 흔들림도 없으면 멈춘다. 멈춘 뒤에는 다시 기다린다.
- 숫자는 `RecorderConfig`의 `AUTO_*`에 모여 있다. 기록 파일은 손으로 한 기록과 같다. Events.csv에 `auto_start`·`auto_extend`·`auto_stop`가 남는다.
- **제약**: 안드로이드는 위치를 쓰는 서비스를 앱 화면이 보일 때만 새로 시작하게 한다.
  - 그래서 폰을 다시 켜거나 앱이 정리되면, 앱을 한 번 열어야 자동 기록이 다시 켜진다(앱을 열면 저절로 다시 켬).

## 저장 위치와 PC로 옮기기

- 폰 안의 위치는 `Android/data/com.walkrawing.recorder/files/sessions/walk_<날짜>_<시각>/`이다.
- 폴더 이름은 **폰의 현지 시각(한국 시간)**이다. Sensor Logger는 이름이 UTC라서 헷갈렸다. 예: `walk_2026-11-21_15-30-00`
- 앱 목록에서 기록을 누르면 zip으로 묶여 공유 시트가 뜬다. 카카오톡, 드라이브, Quick Share 등으로 PC에 보내서 `music/data/`에 넣는다.
- USB로 꺼낼 수도 있다: `adb pull /sdcard/Android/data/com.walkrawing.recorder/files/sessions/ .`

## 파일 형식

| 파일 | 내용 | 음악 쪽 |
| --- | --- | --- |
| `TotalAcceleration.csv` | 중력 포함 가속도(`TYPE_ACCELEROMETER`, m/s²). `time,seconds_elapsed,z,y,x`, 요청 100Hz | 걸음 감지에 쓴다(가장 먼저 찾는 파일) |
| `Accelerometer.csv` | 중력을 뺀 가속도(`TYPE_LINEAR_ACCELERATION`, m/s²). Sensor Logger의 Accelerometer와 같은 뜻과 열 | TotalAcceleration이 있으면 쓰지 않음 |
| `Gyroscope.csv` | 자이로(`TYPE_GYROSCOPE`, rad/s). `time,seconds_elapsed,z,y,x` | 읽지 않음 |
| `Orientation.csv` | 방향(`TYPE_ROTATION_VECTOR`, 없으면 `GAME_ROTATION_VECTOR`). `time,seconds_elapsed,qz,qy,qx,qw,roll,pitch,yaw`, 각도는 라디안 | 읽지 않음 |
| `Location.csv` | GPS 1초 간격. Sensor Logger 열에서 `mslAltitude*`만 뺐다 | 지도, 거리, 모퉁이 |
| `Pedometer.csv` | 폰 만보기. 기록 시작 뒤 걸음 수(0부터) | 감지 걸음과 비교(`[검증]`) |
| `Events.csv` | 이 앱만의 파일. 아래 표 참고 | 읽지 않음 |
| `Metadata.csv` | 기기, 시작 시각, 시간대, 상태(`completed`/`interrupted`), 끝난 이유 | 읽지 않음 |
| `Gravity.csv` | 중력 벡터. 기본으로는 끔(`RECORD_GRAVITY`) | 있으면 수직 방향에 쓴다 |

- `time`은 epoch 나노초, `seconds_elapsed`는 기록 시작 뒤 초다. 모든 센서의 시각은 기록 시작 때 한 번 맞춘 같은 기준이다.
- `Orientation.csv`의 roll·pitch·yaw는 안드로이드 `getOrientation`과 같은 공식이다. yaw는 방위각(회전 벡터면 자북 기준)이다. Sensor Logger 실제 기록(10:11)의 값과 소수 넷째 자리까지 같다.
- 폰에 없는 센서(값싼 폰의 자이로 등)는 빼고 기록한다. 무엇이 빠졌는지는 화면 경고와 `Events.csv`의 `sensor_missing`에 남는다. 센서를 끄려면 `RecorderConfig`의 `RECORD_LINEAR_ACC`, `RECORD_GYROSCOPE`, `RECORD_ORIENTATION`을 `false`로 바꾼다.
- `Pedometer.csv`의 첫 줄(0걸음)은 값을 받은 시각이다. 만보기 센서는 첫 값에 "마지막으로 걸은 시각"을 붙여 보내서, 그 시각이 몇 시간 전일 수도 있기 때문이다.
- GPS를 한 번도 못 잡으면 `Location.csv`가 생기지 않는다(음악 쪽은 "위치 없음"으로 진행).
- 2초마다 파일로 내려 쓴다. 앱이 강제로 죽어도 그 전까지는 남는다.

| Events.csv `event` | 뜻 |
| --- | --- |
| `start`, `stop` | 시작과 끝. `stop`의 detail에 이유, 행 수, 평균 Hz, 최대 끊김, 걸음이 있다 |
| `screen_off`, `screen_on` | 화면 꺼짐/켜짐. 백그라운드 점검의 기준이다 |
| `gap` | 가속도 1초, GPS 10초를 넘는 끊김(센서 시각 기준) |
| `battery` | 1분마다 배터리 %, 충전, 절전, Doze, 배터리 최적화 해제 여부 |
| `device_idle`, `power_save` | Doze와 절전 모드가 바뀐 때 |
| `mark` | 표시 버튼 |
| `task_removed`, `trim_memory` | 최근 앱에서 지움, 메모리 부족 알림 |
| `provider_enabled/disabled`, `location`, `sensor`, `sensor_missing`, `clock_offset` | GPS 켜짐/꺼짐, 쓴 센서, 센서 시각 보정 |

## PC에서 점검

Walkrawing 폴더에서 실행한다.

```powershell
.\.venv\Scripts\python.exe walk_recorder\tools\check_session.py music\data\walk_2026-11-21_15-30-00.zip
```

출력에서 볼 것:
- `[형식]`: 파일 이름과 머리줄이 앱 형식과 같은지 본다.
- `[가속도]`: 빈도와 1초 넘는 끊김(화면이 꺼진 중인지 켜진 중인지)을 본다.
- `[화면]`: 화면이 꺼진 동안 기록이 몇 % 이어졌는지, 꺼짐·켜짐일 때 빈도를 본다. **백그라운드 시험의 핵심 줄이다.**
- `[센서]`: 중력 제외 가속도·자이로·방향 각각의 행 수, 빈도, 끊김, 화면 꺼진 동안 기록률을 본다. 방향은 사원수 크기가 1인지도 본다.
- `[배터리]`: 시간당 소모를 본다.
- `[음악 호환]`: 음악 프로그램이 실제로 불러서 낸 `[점검]`/`[경고]`다.

곡을 만드는 방법은 Sensor Logger 기록과 같다: `walk_music.py --dir data\walk_....zip`

## 테스트 방법

### PC에서 (폰 없이)

| 무엇 | 명령 | 결과(2026-11-22) |
| --- | --- | --- |
| 단위 테스트(형식·시간·방향·만보기·끊김·저장·zip) | `.\gradlew.bat testDebugUnitTest` | 25개 통과 |
| 린트(매니페스트·권한·API 레벨) | `.\gradlew.bat lintDebug` | 오류 0, 경고 8(버전·버튼 모양) |
| 점검 스크립트 자체 시험(화면 꺼짐·3초 끊김이 든 가짜 기록, 센서 6종) | `check_session.py --self-test` | 11개 통과 |
| 음악 프로그램 전체 흐름 | `check_session.py --make-fake 가짜.zip` 다음에 `walk_music.py --dir 가짜.zip` | 감지 543 / 만보기 541(+0.4%), 구간 5개, song.mid 생성 |

단위 테스트는 `core/`만 다룬다. 서비스와 화면(센서·GPS·알림·권한)은 폰에서만 시험할 수 있다.

### 폰에서 (순서대로)

| 회차 | 방법 | 통과 기준(`check_session.py` 출력) |
| --- | --- | --- |
| 1 | 화면 켠 채 야외에서 2분 | `[형식] 통과`, 가속도 45Hz 이상, `[센서]` 세 줄(중력 제외 가속도·자이로·방향)이 모두 나옴, GPS 정확도 중앙 10m 안쪽 |
| 2 | 주머니에 넣고 **화면 끈 채 10분** (가이드라인의 3회차) | `[화면] 꺼진 동안 가속도 기록 100%`, 꺼짐/켜짐 빈도가 거의 같음, GPS 끊김 0 |
| 3 | 기록 중 최근 앱 목록에서 앱을 지운다 | `task_removed` 뒤에도 기록이 이어지고 `status=completed` |
| 4 | Doze 강제 (아래 명령) 5분 | `device_idle on`이 찍혀도 가속도 끊김 0 |
| 5 | 설정 > 앱 > 강제 중지 | 다시 열면 목록에 "중간에 끊김", 끝 2초 안쪽까지 데이터가 남음 |
| 6 | 100m 직선: 시작·끝에 **표시**, 걸음 직접 세기 | `[표시]` 사이 시간, 그다음 `walk_music.py --true-steps N --true-dist 100` |
| 7 | Sensor Logger와 **동시에** 15분 기록 | 두 기록의 감지 걸음·빈도·GPS 점 수가 비슷함 |
| 8 | 30~60분 걷기 | `[배터리]` 시간당 소모. 깨우기 잠금, GPS, 자이로, 지자기를 켜 두므로 Sensor Logger와 비슷하거나 조금 더 쓸 것으로 본다(아직 안 잼). 너무 많으면 `RECORD_*`로 센서를 줄여 다시 잰다 |
| 9 | 절전 모드 켜고 10분 | `power_save on`, 빈도·GPS가 떨어지는지 |

Doze 강제 명령(폰을 USB로 연결하고 화면을 끈 뒤):

```powershell
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" shell dumpsys battery unplug
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" shell dumpsys deviceidle force-idle
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" shell dumpsys deviceidle unforce
& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" shell dumpsys battery reset
```

## 백그라운드에서 끊기지 않게 한 장치

1. 포그라운드 서비스(type `location|health`)를 쓴다. 알림이 떠 있는 동안 시스템이 앱을 함부로 죽이지 않는다. 안드로이드 14+는 타입별 권한이 필요하다. 위치 권한이 없으면 health 타입만 쓴다.
2. 부분 깨우기 잠금(`PARTIAL_WAKE_LOCK`)을 건다. 화면이 꺼져도 CPU가 잠들지 않아 센서 FIFO 값이 버려지지 않는다. 대신 배터리를 더 쓴다.
3. 센서를 1초 배치로 받는다. 센서 칩이 모았다가 한 번에 보내고, 각 값의 시각은 센서가 잰 시각 그대로다.
4. 센서 콜백은 별도 작업 스레드에서 받는다.
5. 시간은 시작할 때 벽시계와 경과 시계를 한 번 맞춘다. 기록 중에 폰 시계가 바뀌어도 센서끼리 어긋나지 않는다.

## 부족한 것 (아직 안 한 것)

- **실기기 시험을 안 했다.** 이 PC에는 폰이 연결되어 있지 않고 에뮬레이터 이미지도 없다. 백그라운드 동작은 기종과 One UI 버전마다 달라서 위 폰 시험이 필요하다.
- 앱이 죽으면 다시 켜지지 않는다(`START_NOT_STICKY`). 끊긴 기록은 다음에 앱을 열 때 "중간에 끊김"으로 표시만 한다. 재부팅 뒤 이어 기록하는 기능도 없다. 안드로이드 12+는 백그라운드에서 위치 포그라운드 서비스를 다시 시작할 수 없어서 따로 설계가 필요하다.
- 삼성 "절전 앱"이나 "사용하지 않는 앱 절전" 설정은 앱이 대신 바꿀 수 없다. 사용자가 직접 확인해야 한다.
- PC로 자동 업로드하는 기능이 없다. 지금은 공유 시트로 직접 보낸다(가이드라인의 다음 단계인 "서버/파이썬 연동").
- 폰에서 곡을 만들지 않는다(Kotlin 이식은 나중 단계).
- 기록 삭제, 용량 관리, 일시정지와 이어하기가 없다. 15분 기록은 실제 빈도가 60Hz일 때 약 17MB, 100Hz일 때 약 28MB로 추정한다(zip으로 보내면 절반쯤). 아직 실기기로 재지 않았다.
- GPS는 `LocationManager`의 GPS만 쓴다(Google Fused Location은 안 씀). 도심·실내에서는 정확도가 떨어질 수 있다.
- 중력 제외 가속도·자이로·방향은 기록만 한다. 음악 쪽은 아직 쓰지 않는다(가이드라인의 "방향 표현(확장용)").
- Sensor Logger에 있던 `AccelerometerUncalibrated`, `GyroscopeUncalibrated`, `Annotation`은 기록하지 않는다. 표시 버튼(`Events.csv`의 `mark`)이 Annotation을 대신한다.
- 스토어에 올리려면 더 필요한 것이 있다: 릴리스 서명 키, 배터리 최적화 요청과 health 서비스 타입의 사용 이유, 위치 개인정보 처리방침, 백업 설정(`dataExtractionRules`).
- iOS 앱은 없다.
- targetSdk 37(안드로이드 17)의 동작 변경은 검토하지 않았다. 라이브러리도 캐시에 있던 예전 버전이다(core-ktx 1.9.0, appcompat 1.6.1).
