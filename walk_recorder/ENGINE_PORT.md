# 작곡 엔진 Kotlin 이식 (2단계)

목표: PC 없이 **폰에서 직접** 걸음 기록 → 곡 + 표지를 만든다. 1단계(곡은 PC가 만듦)는 끝났다(README 맨 위).

## 원칙

- **같은 입력이면 PC와 똑같은 결과.** 같은 기록·같은 시드를 넣으면 파이썬 엔진(`music/walkmusic`)과 같은 음표가 나와야 한다.
  - 그동안 귀로 다듬은 소리(4마디 격자, 진행, 기타 보이싱 등)를 잃지 않기 위해서다.
  - 옮긴 부분마다 파이썬 결과를 `app/src/test/resources/golden/`에 저장하고, Kotlin 단위 테스트로 비교한다.
- **코드 위치**: `app/src/main/java/com/walkrawing/engine/`. 안드로이드와 상관없는 순수 Kotlin이라 PC의 JVM 단위 테스트로 돌린다(`gradlew testDebugUnitTest`).
- **파이썬 코드는 바꾸지 않는다.** 기준이 되는 원본이다.
- **실제 걸음 기록은 저장소에 넣지 않는다**(GPS). 테스트 기준값은 합성 기록(`data_io.make_synthetic`)으로 만들고, 실제 기록 비교는 이 PC에만 둔다.

## 순서

| 단계 | 옮길 것(파이썬) | 크기 | 확인 방법 | 상태 |
| --- | --- | --- | --- | --- |
| 2-1 | numpy 난수 `default_rng`(PCG64 + SeedSequence): random · uniform · normal(ziggurat) · integers · choice · permutation · poisson | — | numpy 값과 비트 단위 비교(`NpRandomTest`) | **완료 2026-11-24** |
| 2-2 | 분석: `data_io`(zip·CSV·시간 맞추기), `steps`(필터·걸음 찾기), `segments`(GPS·모퉁이·멈춤·구간), `summary`(구간·하루 요약) | 약 780줄 | 걸음 시각·구간표·하루 요약 비교. scipy `butter`·`filtfilt`·`find_peaks`도 직접 옮긴다 | **완료 2026-11-24** |
| 2-3 | 작곡 공통: `config`, `progressions`, `harmony`, `structure`, `forms`, `voicing`, `genres` | 약 1,000줄 | 진행·코드·구성 비교 | **완료 2026-11-24** |
| 2-4 | 장르: pop(`composer`) → lofi·jazz → 새 장르 5개(`newgenres`), MIDI 쓰기 | 약 2,800줄 | 장르마다 MIDI 음표(시각·음·세기·길이) 비교 | **완료 2026-11-24** |
| 2-5 | 소리(진행 중: 재료·FluidSynth·MP3 끝, 믹스 처리 남음): FluidSynth(안드로이드용) + 사운드폰트, pop 신스(`synth.py`), 풍악 국악 녹음(`sampler`), 도시 소음, 저장 형식 | 약 860줄 | 파형 비교(같은 음표 → 비슷한 소리), 귀로 확인 | |
| 2-6 | 기간 묶기(`period_music`): 주간·월간 | 약 680줄 | 단위·시드 비교 | `Period.kt` 작성 + `PeriodGoldenTest`(기준값 tools/make_period_golden.py). 빌드·실행은 PC에서 확인 필요. 그래프·작품.md는 앱에서 만들지 않음 |
| 2-8 | 걸음 3D 영상(새 탭 '영상'): `walk3d.html` 변환 로직 → `Walk3D.kt`, 하루 영상 만들기(`VideoMaker`) | — | 파이썬 기준 구현·원본 JS와 비교, 영상 묶기 점검 | **코드·JVM 시험 완료**, 폰 시험 전 → `tools/video/README.md` |
| 2-7 | 앱 연결: 폰에서 곡 만들기(옮긴 장르는 폰, 나머지는 PC), 표지 편집기(cover_studio JS)를 앱에 넣어 오프라인으로 | — | 폰에서 시험 | 진행 중: 만들기 > '폰에서 만들기' 탭 작성(`PhoneMaker.kt`: 폰 기록 → Period → 작곡 → 소리 → offline/phone_* 앨범). 표지 편집기도 앱에 넣음: Gradle이 `cover_studio`를 assets로 복사하고, `CoverActivity.openLocal`이 오프라인으로 연다(폰 기록 zip은 `/rec/<세션>.zip` 가짜 주소로 내줌, `assets/cover_local.js`가 work.js와 같은 순서로 기간을 맞춤). 폰 앨범은 보관함에서 곡·표지·삭제까지 폰에서 처리. 아직 빌드·폰 시험 전 |

## 2-5 정한 것 (2026-11-24 사용자)

- **사운드폰트**: 지금 쓰는 MuseScore_General에서 쓰는 악기만 추린다.
  - 쓰는 악기는 32개(프로그램 31개 + 드럼)다. 압축 없이 추리면 144MB(그랜드 피아노만 100MB)라서 SF3(Ogg Vorbis 0.8)로 압축했다. 결과는 24MB다.
  - 같은 곡을 PC FluidSynth로 원본과 비교하면 SNR이 34–38dB다(25곡). MP3 192kbps 저장 손실과 비슷한 수준이다.
  - 압축하지 않은 sf2로 추리면 원본과 WAV가 비트까지 같다. 추리는 방법 자체는 정확하다.
- **풍악 국악 녹음**: sampler가 실제로 고르는 음만 남긴다. 층마다 반음 하나, 그리고 타악 한 타격씩이다. 1.8GB → 197개, 17MB(Ogg)다.
- **저장 형식**: MP3다. LAME 3.100은 PC lameenc와 같은 버전이고, 192kbps·품질 2로 맞췄다.
- **FluidSynth**: 2.6.2 android24 공식 빌드를 쓴다(PC와 같은 버전, arm64만).
  - NDK(28.2, Gradle이 설치)로 JNI 연결과 LAME을 빌드한다. libc++_shared도 NDK가 넣는다.
- 파일 만들기
  - `tools/fetch_native.py`: 체크섬을 확인하며 받아 jniLibs·third_party에 푼다.
  - `tools/make_sound_assets.py [--check]`: assets/sound를 만든다.
  - 셋 다 저장소에 넣지 않는다(.gitignore). APK는 약 48MB다.
- 폰 시험: 설정 > "폰에서 곡 만들기 시험"이다. 마지막 기록 → 작곡 → MIDI → FluidSynth → MP3 → 재생까지 PC 없이 돈다. 아직 실기기에서 확인하지 않았다.
- 믹스 처리 Kotlin 코드 작성 끝: Dsp(필터·합성곱), PopSynth, Mixdown(lofi·jazz·pop), NgMix(도시 소음·사물놀이·국악 샘플러·믹스다운), GugakBank(폰의 Ogg 읽기). SoundTest가 8장르 모두 이 경로로 만든다.
- 남은 것: Android 빌드·폰 실행 확인, 파이썬 결과와 파형 비교 테스트(같은 MIDI → 비슷한 소리).
  - `render.py`: 로파이 질감, pop 신스 엔진(`synth.py`), 베이스 덕킹·에코.
  - 새 장르 `song.render`: EQ·글루·덕킹·공간 잔향·필터. 도시 소음(`city.py`), 사물놀이 합성(`korean.py`), 국악 녹음 샘플러(`sampler.render_track`).

## 2-4 기록 (새 장르 5개)

- 파일: `engine/NewGenres.kt`
  - `theory.py`: 화음·음계·보이싱.
  - `walk.py`: 4마디 프레이즈 나누기(시간 흐름·파트 고정), 걸음 세기 곡선, 편곡 단계·역할.
  - `styles.py`: 앰비언트·밤 시티팝·보사노바·드럼앤베이스·풍악 편곡. 풍악은 장단·시작 방식·독주·농현·누름(피치 벤드)·태평소 가락까지 옮겼다.
  - `song.py`의 `Song`: 박 단위로 음을 담고, 마디별 템포와 피치 벤드를 다룬다.
  - MIDI는 파이썬처럼 템포 하나로 쓴다(`MidiWriter.bytesConstant`).
- 결과: 기록 4개 × 13가지 = 52곡이 같다. 경우는 5장르 × 시간 흐름·파트 고정, 그리고 풍악 시작 방식 3가지다. 음표, 피치 벤드(풍악은 곡마다 최대 약 5,800개), MIDI 바이트가 모두 같다.
- 2-5로 미룬 것: 소리만 내는 부분이다(`city.py` 도시 소음, `korean.py` 사물놀이 합성, `sampler.py` 국악 녹음).
  - 작곡할 때 난수를 쓰는 타악기 자리(`hits`)와 필터 곡선은 이미 계산해 `NgSong`에 담아 두었다.

## 2-4 기록 (lofi · jazz · pop)

- 파일
  - `engine/Composer.kt`: `compose_genre`의 음표 쓰기 전체. 반주(피아노·패드·아르페지오·브라스), 클린·일렉 기타, 베이스, 드럼(댄스 비트·필인·드럼 카운트인), 재즈 솔로, 멜로디·리드, 간주 기타 솔로, 기타 응답 릭, 에어, 마무리 화음, 지속음, 베이스 이어치기.
  - `engine/MidiWriter.kt`: 마디별 템포 맵 + pretty_midi `write` + mido 저장(틱 변환, 같은 틱 이벤트 순서, running status).
- 기준값
  - `make_engine_golden.py`가 compose 때 만든 MIDI 파일과 악기별 음표 목록을 `golden/mid`(합성, 새 장르까지 4.6MB)와 `build/golden_local/mid`(실제)에 저장한다.
- 결과(`EngineComposerTest`)
  - 기록 4개 × 12가지 = 48곡의 음표(음·세기·시작·끝)가 파이썬과 같고, 시각 차이는 0이다. MIDI 파일도 바이트까지 같다.
  - PC에서 48곡을 만드는 데 약 1.7초가 걸린다.
- 옮기지 않은 것: 지금 장르 설정에서 쓰지 않는 갈래. pop 브레이크다운 악기 쌓기(`stack_build=False`), 분산화음 반주(`comp="arp"`), 피아노·기타 스탭 사이 채움음(이어치기는 베이스만), 32분 하이햇 롤(`fills="sections"`). 설정을 바꾸면 이 부분도 옮겨야 한다.
- 함께 고친 것: `Theory.gtrVoicing`의 목표 음을 실수로 받게 했다(파이썬은 `70 + 4·sin`을 그대로 씀).

## 2-3 기록

- 파일
  - `engine/Theory.kt`: 진행 프리셋, 시드(crc32), 진행 고르기, 로마 숫자, 화음 구성음, 반주·기타 보이싱, 장르·곡 구성 숫자.
  - `engine/Harmony.kt`: pop 화성 전체. 4536251, 마루사, 록 진행, B·C메로, 진행 변형, 시작 랜덤 진행, 이음새, 정격 종지, 단조 7th를 다룬다.
  - `engine/Skeleton.kt`: 마디 배분, 곡 구성 고르기, 4마디 격자, 마디별 단계·템포·섹션, `compose_genre` 앞부분(시작 방식·기본 템포·조·코드).
- 기준값
  - `make_engine_golden.py`가 파이썬 `compose`를 그대로 돌리고 마디 계획(`plan_bars`)을 가로채 저장한다.
  - 경우: lofi, jazz, pop 구성 4개(basic·sabi·jpop·rock), basic의 시작 방식 5개, auto. 시작 시드는 1234다.
- 결과(`EngineSkeletonTest`)
  - 기록 4개 × 12가지 = 뼈대 48개가 파이썬과 같다. 같은 것: 진행 후보, 스타일, 구성, 시작 방식, 조, 구간별 마디, 마디마다 단계·템포·섹션·転調·대표 구간, 마디별 코드, 후렴 변형, 마루사, 시작 진행.
  - 화음 구성음 232개, 반주 보이싱 300개, 기타 보이싱 300개도 같다.
- 파이썬을 그대로 흉내 낸 곳
  - 정수 집합을 도는 순서: `max(set(ks), key=ks.count)`는 같은 횟수면 CPython 집합 순서를 따르므로, `Structure.pyMaxCount`가 그 순서를 따라 한다.
  - `round()`는 동점이면 짝수 쪽으로 간다.
  - `linspace`·`arange`의 값 만드는 식도 numpy와 같게 했다.
- 옮기지 않은 것: 화면·로그용 설명 줄(`harmony_lines`, 마루사 이유 문장).

## 2-2 기록

- 파일
  - `engine/Signal.kt`: scipy `butter`·`lfilter`·`lfilter_zi`·`filtfilt`·`find_peaks`, numpy `interp`·`median`·`percentile`·`std`·`arange`, 덧셈 순서(pairwise sum), 파이썬 `round`.
  - `engine/Recording.kt`: zip·CSV 읽기, 시간 열 해석, 센서 시각 맞추기.
  - `engine/Analysis.kt`: 걸음 감지, GPS 정리, 모퉁이·멈춤·구간, 구간 표·하루 요약·성격 점수. 숫자는 `Config`이고 `config.py`와 같다.
- 기준값
  - `tools/make_engine_golden.py`가 파이썬 엔진을 그대로 돌려 만든다.
  - 합성 기록 2개는 저장소에 넣었다(golden 폴더).
  - 실제 기록 3개는 GPS가 있어 `--local`로 `app/build/golden_local`에만 둔다.
- 결과(`EngineAnalysisTest`)
  - 실제 기록 3개(10:11 / 09:56 / 15:47)와 합성 기록에서 걸음 수(1531 / 1699 / 232 / 511), 구간 경계, 구간 표, 하루 요약, 성격 점수가 파이썬과 같다.
  - 걸음 시각 차이는 최대 3×10⁻¹¹초, 필터 신호 차이는 최대 3×10⁻⁹이다.
  - PC에서 기록 5개를 분석하는 데 1초가 안 걸린다.
- 남은 차이
  - 중력 정보가 없는 기록(주성분 축 방식)은 축의 부호를 LAPACK과 똑같이 정할 수 없다. 그래서 첫 창은 '가장 큰 성분이 양수'로 정한다. 합성 기록에서는 걸음 수가 같았다.
  - 실제 기록은 모두 중력 포함 가속도(TotalAcceleration)라 이 방식을 쓰지 않는다.

## 2-1 기록

- `NpRandom.kt`는 numpy 2.5.5의 `Generator`와 같은 결과를 낸다. 시드 6개로 약 1,200만 개 값을 비교했고 다른 값이 없었다(파이썬 확인 스크립트로 먼저 검증).
- 정규분포 ziggurat 표(KI·WI·FI)는 numpy 바이너리(`_generator.*.pyd`)에 든 값을 그대로 옮겼다.
- λ ≥ 10 포아송, 2^32보다 큰 범위의 integers는 엔진이 쓰지 않아서 옮기지 않았다(부르면 오류).

## 시험 환경 메모 (2026-11-24)

- Gradle 없이도 엔진을 시험할 수 있다: kotlinc 2.0.21 + junit 4.13.2 + org.json 으로 `app/src/main/java/.../engine/*.kt` 와 `app/src/test/.../engine/*.kt` 를 같이 컴파일해 JUnitCore 로 돌린다(교차 모듈 smart cast 때문에 같이). 이 방식으로 Dsp·Period·Walk3D·VideoPlan·NpRandom·분석·뼈대·작곡 시험이 모두 통과했다.
- 앱 전체 Kotlin 도 Android 14 android-all + androidx 로 컴파일되는 것을 확인했다(R은 자리 표시 클래스). 실기 시험은 남아 있다.
- `DspGoldenTest` 는 계수 대신 필터 출력만 scipy 와 비교한다(sos 구간 순서가 달라도 같은 필터).
