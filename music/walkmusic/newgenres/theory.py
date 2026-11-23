"""화음·음계·보이싱(이 시험실 전용, music 엔진과 따로)."""
import numpy as np

NOTE_NAMES = "C Db D Eb E F Gb G Ab A Bb B".split()
QUAL = {
    "maj": [0, 4, 7], "m": [0, 3, 7], "6": [0, 4, 7, 9], "m6": [0, 3, 7, 9], "69": [0, 4, 7, 9, 14],
    "maj7": [0, 4, 7, 11], "maj9": [0, 4, 7, 11, 14], "add9": [0, 4, 7, 14], "sus2": [0, 2, 7],
    "m7": [0, 3, 7, 10], "m9": [0, 3, 7, 10, 14], "7": [0, 4, 7, 10], "9": [0, 4, 7, 10, 14],
    "13": [0, 4, 10, 14, 21], "7sus": [0, 5, 7, 10], "m7b5": [0, 3, 6, 10],
}
SUFFIX = {"maj": "", "m": "m", "6": "6", "m6": "m6", "69": "6/9", "maj7": "maj7", "maj9": "maj9", "add9": "add9",
          "sus2": "sus2", "m7": "m7", "m9": "m9", "7": "7", "9": "9", "13": "13", "7sus": "7sus4", "m7b5": "m7b5"}
ROMAN = {"I": 0, "II": 2, "III": 4, "IV": 5, "V": 7, "VI": 9, "VII": 11}
SCALES = {"major": [0, 2, 4, 5, 7, 9, 11], "minor": [0, 2, 3, 5, 7, 8, 10],
          "gyemyeon": [0, 3, 5, 7, 10]}          # 계면조(국악 5음)


def root_of(deg):
    acc = 0
    while deg[0] in "b#":
        acc += -1 if deg[0] == "b" else 1
        deg = deg[1:]
    return (ROMAN[deg.upper()] + acc) % 12


def make_chord(tonic, deg, q, beat=0.0, length=4.0):
    r = (tonic + root_of(deg)) % 12
    return dict(beat=beat, len=length, deg=deg, q=q, root=r, pcs=[(r + i) % 12 for i in QUAL[q]],
                name=NOTE_NAMES[r] + SUFFIX[q])


def key_name(tonic, mode):
    return f"{NOTE_NAMES[tonic]} {dict(major='장조', minor='단조', gyemyeon='계면조')[mode]}"


def scale_pitches(tonic, mode, lo, hi):
    sc = SCALES[mode]
    return [p for p in range(lo, hi + 1) if (p - tonic) % 12 in sc]


def chord_at(bar, beat):
    for c in bar:
        if c["beat"] <= beat < c["beat"] + c["len"]:
            return c
    return bar[-1]


def voice(ch, lo, hi, prev=None, max_n=4, drop_root=False):
    """화음 구성음을 [lo, hi] 안에서 앞 화음과 가깝게 쌓는다(가까운 자리 보이싱)."""
    pcs = list(dict.fromkeys(ch["pcs"]))
    tones = pcs[1:] if drop_root and len(pcs) > 3 else list(pcs)
    r, fifth = pcs[0], (pcs[0] + 7) % 12
    while len(tones) > max_n:
        if fifth in tones:
            tones.remove(fifth)
        elif r in tones:
            tones.remove(r)
        else:
            tones.pop()
    center = float(np.mean(prev)) if prev else (lo + hi) / 2
    out = set()
    for pc in tones:
        cands = [p for p in range(lo, hi + 1) if p % 12 == pc]
        if cands:
            out.add(min(cands, key=lambda p: abs(p - center)))
    return sorted(out)


def bass_pitch(pc, lo):
    return lo + ((pc - lo) % 12)
