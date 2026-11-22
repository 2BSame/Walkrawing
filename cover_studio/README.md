# 커버 스튜디오 (걸음 → 앨범표지)

걸음 기록을 열고 **디자인 · 색 · 제목 · 표지에 넣을 기록**을 고르면 앨범표지가 만들어진다.
최종 결과는 정사각형 3000×3000 PNG/JPG다. 안드로이드 앱으로 옮기기 전의 프로토타입이라 브라우저에서 돌아간다.

- 2026-11-21에 만들었고, 같은 날 사용자 요청으로 "고르기만 하는" 판으로 줄였다. 레이어·붓·세부 설정이 있던 상세 편집기는 `archive/full_editor/`에 그대로 보관했다.
- 음악 코드(`music/`)는 고치지 않았다. 걸음 감지와 구간 규칙만 JS로 옮겼다.
- 외부 라이브러리는 없다. 글꼴만 인터넷(Google Fonts)에서 받고, 인터넷이 없으면 맑은 고딕 같은 시스템 글꼴로 그린다.

## 여는 법

**`index.html`을 Chrome이나 Edge로 연다**(더블클릭). 설치할 것은 없다.

코드를 고치면서 보거나, 같은 와이파이의 폰에서 열어 보려면 개발용 서버를 쓴다(캐시를 꺼 둠):

```
cd cover_studio
..\.venv\Scripts\python.exe tools\dev_server.py          # http://127.0.0.1:5180/cover_studio/
..\.venv\Scripts\python.exe tools\dev_server.py --lan    # 폰에서 http://<PC IP>:5180/cover_studio/
```

## 넣을 수 있는 파일

화면에 끌어다 놓거나 위쪽 버튼으로 연다. 여러 개를 한꺼번에 넣어도 된다.

| 파일 | 내용 |
| --- | --- |
| Sensor Logger zip (`music/data/*.zip`) | 압축을 풀지 않고 바로 읽는다 |
| 압축 푼 기록 폴더, `walk_recorder` 앱의 `walk_…` 폴더 | "폴더 열기" 또는 폴더째 끌어다 놓기 |
| `music/output/<기록>/summary.json` | 곡 정보(조·BPM·장르)와 곡 구간. 넣으면 구간 색이 곡의 구간과 같아지고 '곡' 칸을 넣을 수 있다 |

쓰는 CSV는 `TotalAcceleration`(없으면 `Accelerometer`), `Location`, `Pedometer`, `Metadata`다. 나머지는 읽지 않는다.

## 화면

| 왼쪽: 걸음 기록 | 가운데 | 오른쪽: 고르기 |
| --- | --- | --- |
| 날짜, 시작 시각, 걸은 시간, 거리, 걸음(폰 만보기와 비교), 분당 걸음, 구간 수, 곡. 아래에 **시간에 따른 분당 걸음 그래프**(회색 띠 = 멈춘 때, 마우스를 올리면 그 시각의 값) | 앨범표지 미리보기 | ① 디자인 ② 색 ③ 제목 ④ 표지에 넣을 기록 → 저장 |

고른 것은 브라우저에 기억되어, 다시 열면 마지막 기록과 고른 것이 그대로 나온다.

### ① 디자인 5가지

| 디자인 | 그림 | 제목 / 기록 칸 자리 |
| --- | --- | --- |
| 포스터 | GPS로 걸은 길을 겹선으로. 선 굵기 = 그때의 걸음 세기 | 아래 왼쪽 |
| 레코드 | 걸음 흔들림(수직 가속도)을 레코드 홈처럼 감는다. 바깥이 처음, 안쪽이 끝. 한 바퀴 ≈ 30초 | 제목 위, 기록 칸 아래 가운데 |
| 능선 | 시간을 36줄로 잘라 쌓고, 걸음마다 봉우리. 뛴 구간이 높고 촘촘하다 | 제목 위, 기록 칸 아래 가운데 |
| 흐름 | 걸은 길 근처에서 출발한 선이 길 방향을 따라 흐른다. 바탕은 구간 색이 번진 면 | 아래 가운데 |
| 줄무늬 | 시간 순서의 세로 줄무늬, 색 = 걸음 빠르기. **둘레에 여백과 테두리 선이 있는 액자** | 액자 아래 여백 |

제목과 기록 칸을 빼면 그림이 그만큼 커진다.

### ② 색

팔레트 10개(새벽, 한낮, 노을, 밤거리, 숲길, 종이와 먹, 흑백, 바다, 사탕, 녹슨 철)와 '자동'. 자동은 기록을 시작한 시각으로 고른다(4~8시 새벽, 8~16시 한낮(힘차게 걸었으면 사탕), 16~20시 노을, 그 밖은 밤거리).

### ③ 제목

처음에는 기록 날짜로 만든 제목("11월 17일, 하루 걸음")이 들어 있다(2026-11-22 사용자 지시로 '아침 걸음' 같은 시간대 표현 대신 '하루 걸음'). 고쳐 쓸 수 있고, 비우면 제목 없이 그린다. '기본 제목'을 누르면 처음 제목으로 돌아간다.

### ④ 표지에 넣을 기록

날짜, 시작, 걸은 시간, 거리, 걸음, 분당 걸음, 곡(조·BPM) 중 고른 것이 표지 아래 칸으로 들어간다(위에 작은 이름, 아래에 큰 값). 4개까지는 한 줄, 5개부터는 두 줄로 고르게 나눈다(5개 → 3+2). 곡 정보가 장르별로 여럿이면 어느 장르 곡의 조·BPM을 넣을지 고른다.

## 폴더 구성

```
cover_studio/
  index.html            화면 틀과 <script> 순서
  css/app.css           화면 모양
  js/core/              데이터: 화면과 무관(안드로이드로 옮길 부분)
    zip.js              zip 읽기(브라우저 내장 압축 풀기)
    csv.js              CSV 읽기
    walkdata.js         파일 모으기, 센서 CSV 찾기, 시간 맞추기(data_io.py 규칙), NaN 섞인 summary.json 읽기
    dsp.js              버터워스 필터, filtfilt, 피크 찾기(scipy 대체), 시드 난수, 펄린 노이즈
    analysis.js         걸음 감지(steps.py), GPS 정리·멈춤·모퉁이·구간(segments.py), 그림용 경로·시계열, summary.json 붙이기, 예시 데이터
    format.js           날짜·거리 글자, 제목 토큰, 표지 기록 칸 값(STATS)
    palettes.js         색 팔레트 10개, '자동' 규칙, 색 계산
  js/styles/            그림 스타일(하나에 파일 하나): common.js + route, record, ridge, flow, stripes
  js/render/
    layers.js           배경·그림·제목·기록 칸 그리기, 글꼴
    effects.js          질감(필름 입자, 종이, 가장자리 어둡게 등)
    renderer.js         레이어 합치기, 미리보기 캐시
  js/app/
    designs.js          디자인 5가지 = 고른 것 → 그릴 레이어와 자리
    chart.js            왼쪽 분당 걸음 그래프
    main.js             불러오기, 고르기 화면, 저장
  tools/dev_server.py   개발용 서버(캐시 끔)
  archive/full_editor/  예전 상세 편집기(레이어·붓·세부 설정). 그대로 열린다
```

## 무엇을 고치려면 어느 파일을 여나

| 고치고 싶은 것 | 파일 |
| --- | --- |
| 디자인의 배치(제목·기록 칸 자리, 그림 크기), 디자인별 질감 | `js/app/designs.js`의 `DESIGNS` |
| 그림 자체의 모양(선 굵기, 겹선, 레코드 바퀴, 능선 줄 수 …) | `js/styles/<스타일>.js`의 `params` 기본값과 `draw` |
| 줄무늬 액자의 여백·테두리 굵기 | `js/app/designs.js`의 `stripes` (`frame`, `border`) |
| 팔레트 추가·색 바꾸기, '자동' 시간대 | `js/core/palettes.js` |
| 표지 기록 칸 항목 추가 | `js/core/format.js`의 `STATS` (화면 체크 칸은 자동으로 생긴다) |
| 기록 칸 글자 크기·칸 나누기 | `js/render/layers.js`의 `renderStats` (`designs.js`의 줄 수 계산도 같이) |
| 기본 제목 문구 | `js/app/designs.js`의 `defaultTitle` |
| 왼쪽 그래프 | `js/app/chart.js` |
| 걸음 감지 숫자 | `js/core/analysis.js`의 `CONFIG` (music `config.py`와 같은 이름) |
| 저장 크기·형식 | `index.html`의 `exportDialog`, `js/app/main.js`의 `exportImage` |

## 확인한 것 (2026-11-21)

- 실제 기록 3개를 열어 걸음 수를 music(파이썬)과 비교했다. 구간 경계도 파이썬과 같다.

  | 기록 | 이 앱 | music(파이썬) | 폰 만보기 |
  | --- | --- | --- | --- |
  | 10:11 (15분) | 1535 | 1531 | 1539 |
  | 09:56 (15분) | 1695 | 1699 | 1692 |
  | 15:47 (1.7분 달리기) | 232 | 232 | 237 |

  필터를 3차 대신 4차 biquad로 만들어서 걸음 수가 몇 개 다르다.
- 15분 기록은 zip 읽기와 분석까지 0.2초 걸린다. 3000×3000 저장 그림은 디자인마다 30ms 안에 그려진다. PNG는 질감 때문에 약 10MB, JPG는 약 2MB다.
- 디자인·색 고르기, 제목 고치기, 기록 칸 켜고 끄기, 장르 고르기, 다시 열면 이어서 나오기, 곡 정보 붙이기, 그래프 마우스 읽기, 좁은 화면(폰 폭) 배치를 Chrome 계열 브라우저에서 확인했다.

**아직 확인하지 않은 것**: `index.html`을 더블클릭(file://)으로 연 경우(개발 서버로만 시험했다), 실제 폰 브라우저, Safari·Firefox.

## 안드로이드로 옮길 때

- `js/core/`는 화면과 상관없는 계산이라 Kotlin 클래스로 그대로 옮긴다. `analysis.analyze()`의 결과(`data`)는 JSON이라 형식을 그대로 쓰면 된다.
- 앱 화면은 지금 화면과 같은 순서(기록 보기 → 디자인 → 색 → 제목 → 기록 칸 → 저장)로 만들면 된다. 고른 것은 `{ design, palette, title, keys, genre }` 다섯 개뿐이다.
- 그리기는 1000×1000 문서 좌표로 하고, 렌더러가 크기에 맞춰 늘린다. Canvas 2D 호출은 Android Canvas에 거의 일대일로 대응한다:
  `moveTo/lineTo/arc/ellipse` → `Path`, `strokeStyle/lineWidth` → `Paint`, `createLinearGradient/RadialGradient` → `LinearGradient/RadialGradient`, `globalCompositeOperation` → `BlendMode`(API 29+), 레이어 캐시 → 레이어마다 `Bitmap`.
- `walk_recorder` 앱이 같은 형식(Sensor Logger 호환)으로 저장하므로, 기록 화면 다음에 이 화면을 붙이면 된다.
