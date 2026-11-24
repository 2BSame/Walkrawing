# music: 걸음 데이터 작곡 프로그램

Sensor Logger로 기록한 걸음 데이터(가속도·위치·만보기)를 읽어서 곡을 만든다. 장르는 lofi·jazz·pop과 새 장르 다섯 가지(앰비언트 피아노·밤 시티팝·보사노바·드럼앤베이스·풍악)이고, 결과는 MIDI·MP3·DAW용 파일이다.
이 폴더에 지금까지 한 작업이 모두 들어 있다. 코드, 데이터, 결과 곡, 사운드폰트·FluidSynth, 분석 도구, 문서다.
자세한 음악 규칙과 변경 기록은 [걸음 데이터 작곡 프로젝트 가이드라인.md](걸음%20데이터%20작곡%20프로젝트%20가이드라인.md)에 있다.

## 폴더 구성

| 경로 | 내용 |
| --- | --- |
| `walk_music.py` | 실행 파일이다. `python walk_music.py --dir data/기록.zip ...`처럼 예전과 똑같이 쓴다. 실제 코드는 `walkmusic/`에 있다. |
| `walkmusic/` | 프로그램 코드다. 역할별 모듈 17개로 나뉘어 있다(아래 표). |
| `data/` | Sensor Logger 기록(zip)이다. 기록 이름은 아래 [기록](#기록)을 본다. |
| `output/` | 결과 곡이다. `최종_2026-11-21/`이 최종본, `중간점검_2026-11-21/`이 중간점검과 테스트 곡이다. 나머지는 작업 중에 만든 곡이다. |
| `songs/` | 예전에 듣기용으로 모은 MP3다. |
| `tools/` | FluidSynth(`fluidsynth/bin`)와 사운드폰트(`soundfonts/MuseScore_General.sf2`, `GeneralUser-GS.sf2`)다. |
| `분석도구/` | 곡을 숫자로 점검한 스크립트다(아래 표). |
| `보관/` | 모듈로 나누기 전의 한 파일짜리 코드 원본이다. 지금은 쓰지 않는다. 비교용이다. |
| `requirements.txt` | 필요한 파이썬 패키지 목록이다. |

파이썬 가상환경 `.venv`와 VS Code 실행 메뉴 `.vscode/launch.json`은 한 단계 위(`Walkrawing/`)에 있다. 가상환경은 옮기면 경로가 깨져서 그대로 뒀다.

이 폴더의 처음 이름은 `음악기능`이었고, 2026-11-21 저녁에 `music`으로 바꿨다. 걸음을 기록하는 안드로이드 앱은 옆 폴더 [`../walk_recorder/`](../walk_recorder/README.md)에 따로 있다. 그 앱이 저장한 zip은 Sensor Logger 기록과 같은 방법으로 `data/`에 넣어 쓴다.

## 실행

- **VS Code**: `Walkrawing` 폴더를 열고 F5를 누르면 메뉴가 나온다. 모든 항목이 이 폴더에서 실행된다.
  1. 합성 데이터로 시험
  2. 기록 하나
  3. 데이터 점검
  4. 100m 보정
  5. 일괄 처리
  6. 세 장르 모두
  7. pop 구성 4가지
  8. DAW 내보내기
  9. pop 드럼 인트로
- **터미널**: 이 폴더(`music`)에서 실행한다.

```powershell
..\.venv\Scripts\python.exe walk_music.py --dir data/548-2-2026-11-17_01-11-30.zip --genre all
```

자주 쓰는 옵션:

| 옵션 | 뜻 |
| --- | --- |
| `--genre lofi\|jazz\|pop\|ambient\|citypop\|bossa\|dnb\|pungak\|all` | 장르(새 장르 5개는 아래 '새 장르') |
| `--form fixed` | 새 장르: 파트 고정 구성(파트 하나 = 8마디 = 걸음 400개). 빼면 시간 흐름 구성 |
| `--form auto\|basic\|sabi\|jpop\|rock\|all` | pop 곡 구성 |
| `--intro auto\|normal\|sabi\|drums\|guitar\|piano\|bass\|synth` | pop 시작 방식. auto는 처음부터 달린 기록이면 전원이 한 번에, 아니면 드럼·기타·피아노·베이스·신스 패드 중 랜덤이다. |
| `--intro-seed N` | pop 시작(시작 방식과 시작 진행)을 같은 것으로 다시 만든다. 실행할 때 `[시작:pop] ... 시드 N` 줄로 나온다. 반주 방식·후렴·B메로 진행도 이 시드로 정해진다. |
| `--comp stab\|arp\|sustain\|pulse8` | pop 반주 방식을 직접 정한다(빼면 곡마다 시드로 고름). 아래 'pop 반주·진행 고르기' |
| `--chorus 이름\|번호` | pop 후렴 진행: `4536251`·`1564`·`6451`·`4563`·Just the Two of Us(번호 0~4). 빼면 시드로 고름 |
| `--pre 이름\|번호` | pop B메로 진행: 장조 `6543-2345`·`2345`·`4536-25`·`6415`, 단조 `4-5-b6-b7`·`b6-b7-1`·`4-b6-b7-b3`(번호도 됨). 빼면 시드로 고름 |
| `--daw` | DAW용 파일(트랙별 MIDI·WAV 스템·섹션 마커·README)을 함께 만든다. |
| `--audio mp3\|wav\|none` | 소리 파일 형식. none이면 MIDI만 만든다. |


## pop 반주·진행 고르기 (2026-11-24)

pop이 늘 "단 단단"처럼 비슷하게 들리던 것을 바꿨다. 원인은 둘이었다. 반주(피아노 16분 당김음 스탭 + 기타 스탭)가 모든 곡에 똑같이 쓰였고, 후렴은 늘 4536251 계열, B메로는 늘 같은 진행이었다. 이제 곡마다 아래에서 하나씩 고른다. `intro_seed`로 고르므로 같은 시드면 같은 곡이 나온다.

| 무엇 | 후보 | 정하는 곳 |
| --- | --- | --- |
| 반주 방식 | 스탭(원래) · 분산화음(1박 화음 + 단음이 위아래로) · 길게 깔기(반 마디·한 마디 화음, 기타 1·3박) · 8분 펄스(8분마다 같은 화음, 기타 뒷박) | `composer.COMP_STYLES`, `pick_comp`, `genres.GENRES["pop"]["comp"] = "auto"` |
| 후렴 | 4536251(왕도 진행, 원래) · 1564 · 6451 · 4563 · 4361(Just the Two of Us) | `harmony.CHORUS_POOL`, `chorus_block` |
| B메로 | 장조 4가지(6543-2345 원래 · 2345 · 4536-25 · 6415), 단조 3가지(4-5-b6-b7 원래 · b6-b7-1 · 4-b6-b7-b3) | `harmony.PRE_POOL`, `PRE_POOL_MINOR`, `pick_pop_harmony` |

- 시작 악기도 늘렸다(2026-11-24). 드럼·기타·피아노에 더해 **베이스 먼저**(베이스 4마디 → 드럼·기타 4마디 → 전원)와 **신스 패드 먼저**(패드 4마디 → 드럼·베이스·기타 아르페지오 4마디 → 전원). `forms.INTRO_STAGES`·`SOLO_STARTS`
- 록 구성(`--form rock`)은 원래대로 록 진행을 쓴다.
- **앨범**(주간·월간 작품, 곡 만들기 앱)은 `period_music/periodmusic/works.assign_pop`이 pop 곡마다 반주·후렴·B메로·시작 악기(`cfg["pop_intro"]`)를 돌아가며 나눠 준다. 처음부터 달린 기록의 サビ 시작은 그대로 둔다. 그래서 바로 옆 곡끼리 겹치지 않는다. 주간·월간은 곡들이 같은 주 시드를 써서, 이것이 없으면 모두 같은 반주가 된다.
- 반주를 직접 정하려면 `cfg["pop_comp"]`, 후렴·B메로는 `cfg["pop_chorus"]`·`cfg["pop_pre"]`(이름 또는 번호)를 쓴다.
- 곡 정보(`summary.json`의 `song`)에 `comp`·`comp_name`·`chorus_prog`·`pre_prog`가 남는다. 진행은 `harmony_lines`의 `[진행]` 줄에도 나온다.
- 폰 엔진(`walk_recorder`의 `Composer.kt`·`Harmony.kt`)에도 같은 규칙을 옮겼다. 정답 파일(`tools/make_engine_golden.py`)에 반주 4가지 경우가 있다.

## 새 장르 (2026-11-22, `walkmusic/newgenres/`)

`genre_lab/`에서 들어 보며 만든 장르를 엔진에 넣었다. `compose()`와 `render_audio()`가 장르 이름을 보고 `newgenres/engine.py`로 넘기므로 `walk_music.py`·`period_music`·곡 만들기 앱에서 똑같이 쓴다.

| 장르 | 이름 | 특징 |
| --- | --- | --- |
| `ambient` | 앰비언트 피아노 | 드럼 없이 피아노·패드. 걸음 빠르기 = 아르페지오 촘촘함 |
| `citypop` | 밤 시티팝 | 누디스코·프렌치 하우스 그루브(필터 그루브 → 본 구간 ↔ 브레이크다운) + 걸음 데이터로 만든 도시 소음(발소리·구핸드폰 버튼음으로 걸음 수·시각 누르기·수다·횡단보도·경적) |
| `bossa` | 보사노바 | 나일론 기타·플루트, 림샷 |
| `dnb` | 드럼앤베이스 | 뛴 구간 = 풀 브레이크비트, 걸은 구간 = 하프타임 |
| `pungak` | 풍악 | 평소 = 시나위(가야금·거문고·해금·피리 + 장구·징), 고조 = 풍물(꽹과리·징·장구·북 + 태평소), 풀이 = 산조(독주 + 장구). 국립국악원 녹음으로 연주 |

```powershell
..\.venv\Scripts\python.exe walk_music.py --dir data/548-2-2026-11-17_01-11-30.zip --genre pungak
..\.venv\Scripts\python.exe walk_music.py --dir data/548-2-2026-11-17_01-11-30.zip --genre citypop --form fixed
```

- **풍악 음원**: 국립국악원 '국악 디지털 음원'(공공누리 제1유형). 곡을 공개할 때는 **"음원 출처: 국립국악원 국악 디지털 음원"**을 밝힌다.
  - 음원은 저장소에 없다(약 1.8GB). `..\.venv\Scripts\python.exe tools\fetch_gugak.py`로 `tools/gugak/`에 받는다. 받을 목록은 `tools/gugak_manifest.json`이다.
  - 음원이 없으면 사운드폰트와 합성음으로 대신 연주한다.
- 장르별 규칙, 사용자가 정한 것(장구 구음, 5초 룰, 피리·태평소 중반부터, 태평소 가이드 등)과 근거는 [genre_lab/README.md](../genre_lab/README.md)에 있다.
- 파일: `newgenres/walk.py`(구간 → 4마디 프레이즈·편곡 단계), `styles.py`(장르 규칙), `theory.py`, `song.py`(MIDI·소리 섞기), `city.py`(도시 소음), `korean.py`(사물놀이), `sampler.py`(국악 녹음 샘플러), `engine.py`(엔진 입구)

## 무엇을 고치려면 어느 파일을 여나

| 고치고 싶은 것 | 파일 | 찾을 이름 |
| --- | --- | --- |
| 걸음 감지 민감도, 구간 나누기 기준, 곡 목표 길이 | `walkmusic/config.py` | `CONFIG`의 `prominence_ratio`, `stop_*`, `target_song_sec`, `bars_per_segment` |
| 걸음을 찾는 방법 자체 | `walkmusic/steps.py` | `detect_steps` |
| GPS·멈춤·모퉁이로 구간 나누기 | `walkmusic/segments.py` | `segment`, `find_stops`, `detect_turns` |
| 구간 에너지·보폭·성격 점수 계산 | `walkmusic/summary.py` | `build_summaries` |
| 데이터로 고르는 코드 진행 목록 | `walkmusic/progressions.py` | `PROGRESSIONS`, `choose_progression` |
| 장르별 템포 범위, 악기(GM 번호), 켜고 끄는 옵션 | `walkmusic/genres.py` | `GENRES["pop"]`의 `tempo_ratio`, `bpm_range`, `programs`, `dance`, `connect`, `comp`, `gap_fill`, `bass_duck`, `fills` |
| pop 곡 구성(섹션 순서·비율), 시작 방식 | `walkmusic/forms.py` | `FORMS`, `INTRO_KINDS`, `INTRO_STAGES`, `DRUM_SOLO_MAX_SEC`, `RUN_START_CADENCE` |
| 4마디 격자, 섹션별 편곡 단계, 템포 곡선 | `walkmusic/structure.py` | `phrase_grid`, `plan_bars`, `choose_form` |
| pop 코드 진행 | `walkmusic/harmony.py` | 아래 목록 |
| 화음 구성음, 피아노·기타 보이싱 | `walkmusic/voicing.py` | `chord_tones`, `voice_chord`, `gtr_voicing` |
| 악기 연주(마디마다 무엇을 치나) | `walkmusic/composer.py` | 아래 목록 |
| 신스 음색(pad·lead·air·gapfill), 딜레이·리버브 | `walkmusic/synth.py` | `SYNTH_PATCHES`, `SYNTH_DELAY`, `SYNTH_REVERB`, `ECHO_FILL` |
| 사운드폰트 선택, MP3 만들기, 베이스 덕킹·에코 | `walkmusic/render.py` | `SOUNDFONT_PREFERENCE`, `render_audio` |
| DAW 내보내기(마커·README·트랙 설명) | `walkmusic/daw.py` | `export_daw`, `SECTION_NAMES`, `TRACK_GUIDE` |
| 지도·그래프 | `walkmusic/plots.py` | `make_map`, `plot_steps`, `plot_route` |
| 명령줄 옵션, 한 기록 전체 실행 순서 | `walkmusic/cli.py` | `main`, `run` |

`harmony.py`에서 찾을 이름:
- 후렴 4536251: `ROYAL_ROAD`
- 마루사: `MARUSA`
- 록 진행: `ROCK`
- 시작 랜덤 진행 후보: `INTRO_POOL`
- 반복 변형: `VARY_MAJOR` / `VARY_MINOR`
- B·C메로: `PRECHORUS*`, `CMELO*`
- 섹션 이음새·종지: `plan_pop_harmony`

`composer.py`의 `compose_genre` 안에서 찾을 구역 주석:
- `# ===== 화음 반주`
- `# ===== 베이스`
- `# ===== 드럼`
- `# ===== 멜로디`
- `# ===== 기타 응답 릭`
- `# ===== 에어`

모듈은 이 순서로 서로를 가져다 쓴다(왼쪽이 오른쪽에 쓰임). 고칠 때 거꾸로 import하면 순환이 생기니 피한다.
`config → data_io → steps → segments → summary → progressions → genres → forms → harmony → voicing → structure → composer → synth → render → daw → plots → cli`

모든 이름은 패키지 하나로도 쓸 수 있다. `import walk_music as wm` 후 `wm.run`, `wm.GENRES["pop"]["gap_fill"] = "echo"`처럼 쓰면 된다. `wm.GENRES`는 모듈들이 같이 쓰는 같은 사전이라, 여기서 바꾸면 바로 반영된다.

## 기록

이름은 실제 시작 시각(한국 시간)으로 부른다. 파일 이름의 시각은 UTC다.

| 부르는 이름 | 파일 | 내용 |
| --- | --- | --- |
| 10:11 (베스트) | `data/548-2-2026-11-17_01-11-30.zip` | 15분 걷기, 1531걸음, 케이던스 112 |
| 09:56 | `data/_-2026-11-17_00-56-00.zip` | 15분 걷기, 1699걸음, 케이던스 118 |
| 15:47 | `data/_-2026-11-17_06-47-15.zip` | 1.7분 달리기, 232걸음, 케이던스 172 |

## 분석도구

`music` 폴더에서 `..\.venv\Scripts\python.exe 분석도구\<파일>`로 실행한다. 소리 문제를 귀 대신 숫자로 확인할 때 쓴 것들이다.

| 파일 | 하는 일 |
| --- | --- |
| `final_render.py` | 최종 곡 출력. 3기록 × (lofi, jazz, pop 4구성) + 10:11 시작 방식 5가지 = 23곡과 베스트 곡 DAW 파일을 `output/최종_<날짜>/`에 만든다. |
| `midcheck.py` | 같은 23곡을 `output/중간점검_<날짜>/`에 만든다. |
| `beat_audit.py` | 4마디 격자 점검. 4마디 경계가 아닌 섹션·단계·템포 변화, 다음 코드 당김, 변화 없는 필인·릭을 센다. `--genre=pop --intro=drums`처럼 쓴다. |
| `prog_stats.py` | 진행 반복 점검. 가장 흔한 4마디 진행의 비율, 최장 연속, 상위 4코드 비율을 본다. |
| `gtr_bars.py` | 기타만 렌더해 마디별로 주변보다 튀는 마디와 뭉친 보이싱을 센다. |
| `at_time.py` | 특정 시각(예: 1:28)에 무슨 일이 일어나는지 본다. 마디·섹션·코드, 새로 들어오는 트랙, 드럼. |
| `beep_check.py` | 신스 트랙별 고음역 에너지('삐' 소리 원인 찾기)를 잰다. |
| `gtr_repeat.py` | 기타가 같은 화음을 몇 번 연속 치는지 센다. |
| `chord_names.py` | 마디별 코드를 실제 코드 이름(Ebm7 등)으로 바꿔 보여 준다. |
| `analyze_ref.py`, `ref_chords.py`, `ref_roman.py` | 참고곡 MP3 분석. 템포, 다운비트, 조성, 마디별 코드, 음량 변화를 본다. |
| `sfread.py` | `tools/fluidsynth/bin/sndfile.dll`로 MP3를 numpy 배열로 읽는다(위 분석 스크립트들이 사용). |
| `ref_snap.py` | 코드를 고치기 전후 결과가 같은지 비교하는 지문(MIDI·곡 정보 해시)이다. 모듈로 나눌 때 9가지 설정이 원본과 똑같은지 이것으로 확인했다. |

## 2026-11-21 정리 기록

- 한 파일(`walk_music.py`, 4072줄)을 역할별 모듈 17개로 나눴다. 코드 내용은 한 줄도 바꾸지 않고 옮겼다.
  - 바꾼 것은 `tools/` 위치를 패키지 한 단계 위로 찾게 한 한 줄뿐이다.
  - 순환 import를 피하려고 구성 상수를 `forms.py`로 뺐다.
  - 모듈과 함수 이름이 겹치지 않게 작곡 본체 모듈 이름을 `composer.py`로 했다.
- 나눈 뒤와 폴더를 옮긴 뒤 두 번, lofi·jazz·pop 구성·시작 방식 9가지 설정으로 원본과 비교했다. MIDI(모든 음·컨트롤·템포)와 곡 정보가 똑같았다.
- 가장 큰 `composer.py`(약 1000줄)는 아직 함수 하나(`compose_genre`)다. 악기별 구역 주석으로 나눠 두었다. 악기별 함수로 더 쪼개는 일은 다음 단계로 남겼다.
