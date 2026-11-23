"""걸음 데이터 작곡 프로그램 패키지.

walk_music.py  -  걸음 데이터(가속도계 + GPS)로 곡(MIDI)과 경로 지도(HTML)를 만드는 통합 스크립트

[사용법]
  pip install -r requirements.txt

  1) 합성 데이터로 전체 흐름 확인 (폰 데이터 없이)
       python walk_music.py --synthetic
  2) Sensor Logger 내보내기(zip 파일 또는 압축 푼 폴더)를 그대로 사용  <- 권장
       python walk_music.py --dir data/2026-11-17_10-30-00.zip
       python walk_music.py --dir data/2026-11-17_10-30-00
  3) CSV 파일을 직접 지정
       python walk_music.py --acc Accelerometer.csv --loc Location.csv
  4) 데이터 점검만 (곡/지도 생성 없이 CSV 상태만 확인)
       python walk_music.py --dir data/기록 --check
  5) 100m 보정 걸음 (실제로 센 걸음 수와 비교)
       python walk_music.py --dir data/기록 --true-steps 140 --true-dist 100
  6) data 폴더 안의 모든 기록을 한 번에 처리하고 곡끼리 비교
       python walk_music.py --batch data
  7) Sensor Logger 형식의 가짜 CSV 만들기 (불러오기 경로 시험용)
       python walk_music.py --make-sample data/sample
  8) 장르 고르기 (기본 lofi) / 전부 만들어 비교
       python walk_music.py --dir data/기록.zip --genre jazz
       python walk_music.py --dir data/기록.zip --genre all

  옵션: --out 결과폴더   --seed 정수(곡 선택 고정)   --genre lofi|jazz|pop|ambient|citypop|bossa|dnb|pungak|all
        --form fixed (새 장르: 파트 하나 = 8마디 = 걸음 400개)
        --audio mp3|wav|none   --render 파일.mid (MIDI를 소리 파일로 변환만)

[결과물 (기본: output/<기록 이름>/)]
  song.mid        MIDI 곡 (Windows 미디어 플레이어, GarageBand, LMMS, VLC+사운드폰트 등)
  route.html      경로 지도 (구간별 색상, 멈춤/모퉁이 표시)
  summary.json    데이터 점검 결과, 하루 요약값, 선택된 진행, 구간표
  steps.png       걸음 감지/케이던스/속도 확인 그래프

[코드 구성]
  0. 설정(CONFIG)            1. 데이터 불러오기/점검/합성   2. 걸음 감지
  3. GPS 정리와 구간 분할     4. 요약값과 성격 점수          5. 코드 진행 프리셋
  6. 작곡                     7. 지도와 그래프               8. 실행(파이프라인/메인)
"""
from . import config, data_io, steps, segments, summary, progressions, genres, forms, harmony, voicing, structure, composer, synth, render, daw, plots, cli

# 모든 모듈의 이름을 패키지 이름 하나로 쓸 수 있게 모은다(예: walkmusic.GENRES, walkmusic.run)
for _m in (config, data_io, steps, segments, summary, progressions, genres, forms, harmony, voicing, structure, composer, synth, render, daw, plots, cli):
    globals().update({_k: _v for _k, _v in vars(_m).items() if not _k.startswith("__")})
del _m
from .newgenres.engine import NEW_GENRES, is_new as is_new_genre  # noqa: E402  새 장르(앰비언트·밤 시티팝·보사노바·DnB·풍악)
