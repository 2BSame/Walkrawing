"""새 장르(2026-11-22, genre_lab에서 들어 보며 만든 것): 앰비언트 피아노 · 밤 시티팝 · 보사노바 · 드럼앤베이스 · 풍악.

기존 장르(lofi·jazz·pop, composer.py)와 따로 작곡한다. walkmusic.compose / render_audio가 장르 이름을 보고 여기로 넘긴다(engine.py).
  walk.py     걸음 구간 → 4마디 프레이즈(시간 흐름 / 파트 고정 = 파트 하나 8마디 = 걸음 400개), 편곡 단계
  styles.py   장르별 편곡 규칙
  theory.py   화음·음계·보이싱
  song.py     곡 담기(마디별 템포·피치 벤드·직접 합성 소리) → MIDI → FluidSynth·샘플러·합성음 섞기 → MP3
  city.py     밤 시티팝 도시 소음 합성
  korean.py   사물놀이 소리(국립국악원 녹음, 없으면 합성)
  sampler.py  국립국악원 녹음 샘플러(music/tools/gugak/, 공공누리 제1유형 — 곡을 내보낼 때 출처 표시)
  engine.py   walkmusic 쪽 입구(compose_new, render_new)
"""
