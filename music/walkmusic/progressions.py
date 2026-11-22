"""데이터로 고르는 코드 진행 프리셋(PROGRESSIONS), 진행 고르기, 로마 숫자 해석(parse_roman)

(walk_music.py를 역할별로 나눈 모듈. 다른 모듈에서 쓰는 이름은 아래 import에 모여 있다.)
"""
import re
import zlib
import numpy as np

from .config import MOODS

# ----------------------------------------------------------------------------
# 5. 코드 진행 프리셋 (로마 숫자로 저장 -> 어떤 조로도 변환 가능)
# ----------------------------------------------------------------------------
# 표기: 대문자=장3화음, 소문자=단3화음, b=반음 내림, 끝의 7 / maj7 / m7 은 7th
# mode가 minor면 멜로디에 마이너 펜타토닉을 사용.
PROGRESSIONS = [
    {"name": "팝 기본",       "chords": ["I", "V", "vi", "IV"],   "mode": "major",
     "tags": {"bright": 0.8, "calm": 0.3, "sad": 0.1, "dreamy": 0.1, "tense": 0.2}},
    {"name": "따뜻한 향수",   "chords": ["I", "vi", "IV", "V"],   "mode": "major",
     "tags": {"bright": 0.6, "calm": 0.6, "sad": 0.2, "dreamy": 0.2, "tense": 0.1}},
    {"name": "기본 해결형",   "chords": ["I", "IV", "V", "I"],    "mode": "major",
     "tags": {"bright": 0.7, "calm": 0.4, "sad": 0.1, "dreamy": 0.0, "tense": 0.2}},
    {"name": "재즈 종지",     "chords": ["ii7", "V7", "Imaj7", "Imaj7"], "mode": "major",
     "tags": {"bright": 0.4, "calm": 0.5, "sad": 0.2, "dreamy": 0.5, "tense": 0.4}},
    # 장조 코드(vi-IV-I-V)로 만드는 단조 느낌이라, 새 엔진에서는 음계를 장음계로 쓰고 vi로 끝낸다
    {"name": "쓸쓸한 시작",   "chords": ["vi", "IV", "I", "V"],   "mode": "minor",
     "scale": "major", "final": "vi",
     "tags": {"bright": 0.3, "calm": 0.4, "sad": 0.8, "dreamy": 0.2, "tense": 0.2}},
    {"name": "단조 하행",     "chords": ["i", "bVII", "bVI", "V"], "mode": "minor",
     "tags": {"bright": 0.2, "calm": 0.1, "sad": 0.4, "dreamy": 0.2, "tense": 0.9}},
    {"name": "단조 서정",     "chords": ["i", "bVI", "bIII", "bVII"], "mode": "minor",
     "tags": {"bright": 0.3, "calm": 0.4, "sad": 0.7, "dreamy": 0.4, "tense": 0.3}},
    {"name": "몽환 maj7",     "chords": ["Imaj7", "IVmaj7", "Imaj7", "IVmaj7"], "mode": "major",
     "tags": {"bright": 0.4, "calm": 0.6, "sad": 0.2, "dreamy": 0.9, "tense": 0.0}},
    {"name": "차분 순환",     "chords": ["I", "iii", "IV", "V"],  "mode": "major",
     "tags": {"bright": 0.5, "calm": 0.7, "sad": 0.2, "dreamy": 0.3, "tense": 0.1}},
    {"name": "긴장 상승",     "chords": ["vi", "V", "IV", "V"],   "mode": "major",
     "tags": {"bright": 0.2, "calm": 0.1, "sad": 0.4, "dreamy": 0.2, "tense": 0.9}},
]

DEGREES = {"I": 0, "II": 2, "III": 4, "IV": 5, "V": 7, "VI": 9, "VII": 11}


def seed_from_day(day):
    """같은 데이터 -> 같은 시드 (hash()는 실행마다 달라지므로 crc32 사용)."""
    key = f"{day['duration_sec']}|{day['steps']}|{day['mean_cadence']}|{day['total_dist_m']}"
    return zlib.crc32(key.encode("utf-8"))


def choose_progression(mood, seed, k=3):
    """하루 성격과 태그의 거리가 가까운 상위 k개 중 시드로 하나 선택."""
    scored = []
    for p in PROGRESSIONS:
        dist = sum((mood[m] - p["tags"].get(m, 0.0)) ** 2 for m in MOODS)
        scored.append((dist, p))
    scored.sort(key=lambda x: x[0])
    top = [p for _, p in scored[:k]]
    rng = np.random.default_rng(seed)
    return top[int(rng.integers(len(top)))], [p["name"] for p in top]


def parse_roman(rn):
    """
    'bVII', 'ii7', 'Imaj7', 'iiø7' -> (루트 반음 오프셋, 구성음 간격 리스트).
    ø7(=m7b5)은 반감7화음(IIm7(b5)), °는 감3화음.
    """
    m = re.match(r"^([b#]?)([ivIV]+)(maj7|m7b5|ø7|°|dim|m7|7)?$", rn)
    if not m:
        raise ValueError(f"알 수 없는 코드 표기: {rn}")
    acc, numeral, ext = m.groups()
    is_minor = numeral.islower()
    root = DEGREES[numeral.upper()] + (-1 if acc == "b" else 1 if acc == "#" else 0)
    if ext in ("m7b5", "ø7"):
        return root % 12, [0, 3, 6, 10]
    if ext in ("°", "dim"):
        return root % 12, [0, 3, 6]
    intervals = [0, 3, 7] if is_minor else [0, 4, 7]
    if ext == "7":
        intervals.append(10)
    elif ext == "maj7":
        intervals.append(11)
    elif ext == "m7":
        intervals.append(10)
    return root % 12, intervals
