# Walkrawing

유저의 걸음 데이터를 통하여서 음악, 그림을 만들어내서 사용자에게 제공함

폰으로 걸음을 기록하고 → 그 걸음으로 곡을 만들고 → 걸음을 그림으로 바꿔 앨범표지를 만든다.

## 폴더

| 폴더 | 하는 일 | 사용법 |
| --- | --- | --- |
| [`walk_recorder/`](walk_recorder/) | 걸음 기록 안드로이드 앱(Kotlin). 화면을 꺼도 기록하고, Sensor Logger와 같은 형식으로 저장한다 | [walk_recorder/README.md](walk_recorder/README.md) |
| [`music/`](music/) | 걸음 기록 → 곡(MIDI·MP3). lofi·jazz·pop 장르, 걸음 빠르기와 구간으로 진행·템포를 정한다 | [music/README.md](music/README.md), [가이드라인](music/걸음%20데이터%20작곡%20프로젝트%20가이드라인.md) |
| [`period_music/`](period_music/) | 여러 날의 걸음 기록 → 주간·월간 작품(주간 테마곡 + 요일 트랙, 월간 테마곡 + 주차 테마곡). music 엔진을 그대로 씀 | [period_music/README.md](period_music/README.md) |
| [`cover_studio/`](cover_studio/) | 걸음 기록 → 앨범표지(3000×3000). 디자인 5가지 × 색 팔레트, 기록 데이터 표시. 브라우저에서 `index.html`을 연다 | [cover_studio/README.md](cover_studio/README.md) |
| [`walkrawing_app/`](walkrawing_app/) | 하나로 합친 앱(브라우저). 하루·주간·월간을 골라 곡을 만들고, 그동안 cover_studio로 표지를 고르고, 보관함에서 표지와 함께 듣는다. 표지를 누르면 걸음 데이터 | [walkrawing_app/README.md](walkrawing_app/README.md) |

## 저장소에 없는 것

- `music/data/*.zip`: 실제 걸음 기록(위치 정보 포함). 직접 기록한 zip을 `music/data/`에 넣는다. 시험용 가짜 데이터는 `music/data/sample/`에 있다.
- `music/output/`, `music/songs/`, `period_music/output/`, `walkrawing_app/library/`: 만들어진 곡·앨범과 결과물. 다시 만들 수 있다.
- `period_music/cache/`, `period_music/demo_data/`: 분석 캐시와 시험용 가짜 기록. `period.py --make-demo`로 다시 만든다.
- `music/tools/*.sf2`: 사운드폰트(파일이 커서 GitHub에 올릴 수 없음). 받는 곳은 가이드라인의 '사운드폰트' 항목에 있다(MuseScore_General.sf2를 `music/tools/soundfonts/`에, 또는 GeneralUser-GS.sf2를 `music/tools/`에).
- `.venv/`: 파이썬 가상환경. `python -m venv .venv` 후 `pip install -r music/requirements.txt`로 다시 만든다.
