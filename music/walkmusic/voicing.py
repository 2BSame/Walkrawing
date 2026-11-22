"""화음 구성음(chord_tones), 반주·기타 보이싱(voice_chord, gtr_voicing)

(walk_music.py를 역할별로 나눈 모듈. 다른 모듈에서 쓰는 이름은 아래 import에 모여 있다.)
"""
import re
import numpy as np

from .progressions import parse_roman


def chord_tones(rn, mode, ext):
    """로마 숫자 -> (루트 오프셋, 간격 목록). ext='9': 7th+9th, 'add9': 3화음+9th (음계에 맞는 것만)."""
    root_off, iv = parse_roman(rn)
    iv = list(iv)
    acc, numeral = re.match(r"^([b#]?)([ivIV]+)", rn).groups()
    if ext in ("7", "9") and len(iv) == 3:
        if numeral.islower():
            iv.append(10)                                   # m7
        elif numeral == "V" or (numeral == "VII" and acc == "b"):
            iv.append(10)                                   # 도미넌트 7
        else:
            iv.append(11)                                   # maj7
    if ext in ("9", "add9"):
        skip = ((numeral.upper() in ("III", "VII") and acc == "")
                or (mode == "minor" and numeral.upper() == "V" and acc == "")
                or (len(iv) >= 3 and iv[2] == 6))                 # 감·반감 화음은 9음이 음계 밖

        if not skip:
            iv.append(14)
    return root_off, iv


def voice_chord(pcs, prev, lo, hi):
    """화음 구성음(pitch class)을 lo~hi 안에서, 직전 화음과 가장 덜 움직이게 쌓는다."""
    pcs = list(dict.fromkeys(pcs))
    cands = []
    for rot in range(len(pcs)):
        order = pcs[rot:] + pcs[:rot]
        first = lo + ((order[0] - lo) % 12)
        stack = [first]
        for pc in order[1:]:
            stack.append(stack[-1] + ((pc - stack[-1]) % 12 or 12))
        while stack[-1] <= hi:
            cands.append(list(stack))
            stack = [p + 12 for p in stack]
    if not cands:
        return sorted(lo + ((pc - lo) % 12) for pc in pcs)
    if prev:
        pm = float(np.mean(prev))
        return min(cands, key=lambda c: sum(min(abs(p - q) for q in prev) for p in c) + 0.3 * abs(np.mean(c) - pm))
    mid = (lo + hi) / 2
    return min(cands, key=lambda c: abs(np.mean(c) - mid))


def gtr_voicing(pcs, target_top, prev, lo=52, hi=76):
    """
    기타 코드 보이싱: 구성음을 lo~hi 안에 쌓은 후보 중 맨 위 음이 target_top에 가깝고,
    직전 보이싱과 덜 움직이는 것. target_top을 마디마다 움직이면 맨 위 음이 선율처럼 오르내린다.
    """
    pcs = list(dict.fromkeys(pcs))[:4]
    # 음이름을 첫 음부터 원형으로 정렬해 밀집 배치로 쌓는다(정렬 안 하면 9음이 끝에 붙어 Gb3+Bb3+F4+Eb5처럼
    # 두 옥타브 가까이 벌어진 보이싱이 나오고, 그 마디만 기타가 튐 - 2026-11-21)
    pcs = sorted(pcs, key=lambda p: (p - pcs[0]) % 12)
    cands = []
    for rot in range(len(pcs)):
        order = pcs[rot:] + pcs[:rot]
        first = lo + ((order[0] - lo) % 12)
        while first <= hi:
            stack = [first]
            for pc in order[1:]:
                stack.append(stack[-1] + ((pc - stack[-1]) % 12 or 12))
            if stack[-1] <= hi:
                cands.append(stack)
            first += 12
    if not cands:
        return sorted(lo + ((pc - lo) % 12) for pc in pcs)

    def score(c):
        s = abs(c[-1] - target_top)
        if prev:
            s += 0.15 * sum(min(abs(p - q) for q in prev) for p in c)
        # 뭉친 음 피하기(2026-11-21, 1:28 '챙' 피드백): E4(64) 아래에서 온음 이내로 붙은 두 음은 탁하게 뭉치고,
        # 반음으로 붙은 두 음은 어느 음역이든 부딪친다. 다른 후보가 있으면 그쪽을 고른다.
        for a, b in zip(c, c[1:]):
            if b - a == 1:
                s += 5
            elif b - a == 2 and a < 64:
                s += 12                                  # 맨 위 음 목표에서 몇 반음 멀어지더라도 뭉침을 피함
        # 맨 아래 음이 A3(57)보다 낮으면 클린 기타 중음역이 확 두꺼워져 그 마디만 튄다(뭉침을 피하려다 생긴 1:26~1:28)
        if c[0] < 57:
            s += 1.5 * (57 - c[0])
        return s
    return min(cands, key=score)


def smoothstep(a, b, x):
    t = min(max((x - a) / max(b - a, 1e-9), 0.0), 1.0)
    return t * t * (3 - 2 * t)
