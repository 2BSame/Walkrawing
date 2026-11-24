"""pop 화성: 4536251·마루사·록 진행·시작 랜덤 진행·진행 변형·섹션 이음새 규칙(plan_pop_harmony)

(walk_music.py를 역할별로 나눈 모듈. 다른 모듈에서 쓰는 이름은 아래 import에 모여 있다.)
"""
import numpy as np

from .progressions import parse_roman
from .forms import MOD_STEP

# ----------------------------------------------------------------------------
# pop 화성 설계 (기능 화성 기반, GENRES["pop"]["harmony"] = "functional")
#   - 섹션(인트로·벌스·후렴·브레이크다운·멈춤·아웃트로) 단위로 코드를 짠다. 벌스는 데이터로 고른 진행을
#     섹션 첫 마디부터 시작한다(프레이즈 맞춤).
#   - 후렴은 4536251 계열(ROYAL_ROAD). 곡 흐름이 맞으면 후렴 앞 벌스 끝에 마루사 진행(MARUSA, 전위형).
#   - 이음새 규칙: 후렴 앞 마디 = 후렴 첫 코드로 가는 세컨더리 도미넌트(1전위, 이끎음이 베이스),
#     섹션 경계의 딸림→버금딸림(역행)과 해결되지 않는 딸림7은 다음 코드의 딸림7로 바꿈,
#     곡 끝 = 버금딸림 - 딸림7 - 으뜸화음 정격 종지.
# 코드 표기: 대문자=장3화음, 소문자=단3화음, 7=단7도 추가(V7=딸림7, vi7=m7), maj7=장7도,
#            '/1' '/2' '/3' = 1·2·3전위(3음·5음·7음이 베이스). 예: III7/1 = 장조 E7/G#(C조)
# ----------------------------------------------------------------------------
# 4536251 진행(IV-V-iii-vi-ii-V-I)과 변형. 한 패턴 = 8마디, 마디당 코드 하나.
# 같은 진행만 반복하면 지루하므로 후렴마다 변형을 바꾼다.
ROYAL_ROAD = {
    "A": ["IV", "V", "iii", "vi", "ii", "V", "I", "I"],      # 기본 4-5-3-6-2-5-1, 1에서 확실히 끝
    "B": ["IV", "V", "III7", "vi", "ii", "V", "iii", "vi"],  # 3을 III7(6으로 끌어당기는 세컨더리 도미넌트)로,
                                                             # 끝은 1 대신 3-6으로 비켜 가서 다음으로 이어짐
    "C": ["IV", "V", "III7", "vi", "iv", "V", "I", "I"],     # 2 자리에 단조에서 빌려온 iv(애틋함), 1로 마무리
}
# 8마디보다 짧은 후렴: 패턴에서 쓸 자리(종지는 남기고 가운데를 줄임)
ROYAL_SHORT = {
    "A": {1: [6], 2: [5, 6], 3: [0, 5, 6], 4: [0, 1, 2, 3], 5: [0, 1, 3, 5, 6], 6: [0, 1, 3, 4, 5, 6],
          7: [0, 1, 2, 3, 4, 5, 6]},
    "B": {1: [7], 2: [5, 7], 3: [0, 5, 7], 4: [0, 1, 2, 3], 5: [0, 2, 3, 5, 7], 6: [0, 2, 3, 4, 5, 7],
          7: [0, 1, 2, 3, 4, 5, 7]},
    "C": {1: [6], 2: [5, 6], 3: [4, 5, 6], 4: [0, 4, 5, 6], 5: [0, 2, 3, 4, 6], 6: [0, 2, 3, 4, 5, 6],
          7: [0, 1, 2, 3, 4, 5, 6]},
}
# 마루사 진행(丸サ進行) IVmaj7 - III7 - vim7 - Vm7 - I7 과 전위형.
# 마지막 I7은 IV로 가는 세컨더리 도미넌트라, IV로 시작하는 4536251 후렴 바로 앞에 두면 그대로 해결된다.
MARUSA = {
    # 8마디: 화성 리듬 2-2-2-1-1(종지로 갈수록 빨라짐), 같은 코드가 이어지는 마디는 전위로 베이스를 움직임.
    # 베이스(C조): F - A - E - G# - A - G - G - E -> (후렴 F). G#->A, E->F는 이끎음처럼 반음 위로 해결
    8: ["IVmaj7", "IVmaj7/1", "III7", "III7/1", "vi7", "vi7/3", "v7", "I7/1"],
    # 4마디: 베이스 F - G# - A - E -> (후렴 F)
    4: ["IVmaj7", "III7/1", "vi7", "I7/1"],
}
JAZZY_PROGS = {"재즈 종지", "몽환 maj7"}     # 마루사 진행과 색이 맞는 데이터 진행
# 록·애니송형(rock 구성) 진행(2026-11-21 사용자 요청). 4마디 단위, 마디당 코드 하나, 4마디마다 진행이 바뀜.
#   4536 = IV-V-iii-vi(왕도 진행)   4516 = IV-V-I-vi   6451 = vi-IV-V-I   251 = ii-V-I(투파이브원)
# 단조 곡은 나란한조 숫자로 바뀐다(REL_IN_MINOR): 6451 -> i-bVI-bVII-bIII 같은 단조 록 진행.
ROCK = {
    "V": [["vi", "IV", "V", "I"], ["vi", "IV", "ii", "V"]],    # A메로: 6451, 두 번째는 6-4-2-5로 다음을 엶
    "P": [["ii7", "V", "I", "vi"], ["ii7", "V", "I", "I"]],    # B메로: 2-5-1(-6), 끝 마디는 이음새 규칙이
                                                               # 후렴 첫 IV로 가는 세컨더리 도미넌트(I7/3음 베이스)로 바꿈
    "C": [["IV", "V", "iii", "vi"], ["IV", "V", "I", "vi"],    # サビ: 4536 -> 4516 -> 4536(III7) 돌아가며
          ["IV", "V", "III7", "vi"]],                          # III7 = vi로 끌어당기는 세컨더리 도미넌트(진행 보강)
    "C_end": ["ii", "V", "I", "I"],                            # 마지막 サビ의 끝 4마디: 2-5-1로 확실히 끝맺음
    "K": [["vi", "IV", "V", "I"], ["IV", "V", "I", "vi"]],     # 기타 솔로 간주: 6451 -> 4516
    "outro": [["I", "vi", "IV", "V"]],                         # 아웃트로: 1-6-4-5(끝 V는 끝맺음 규칙이 V7로) -> 마무리 I
}
ROCK_NAMES = {("vi", "IV", "V", "I"): "6451", ("vi", "IV", "ii", "V"): "6425", ("ii7", "V", "I", "vi"): "2516",
              ("ii7", "V", "I", "I"): "251", ("IV", "V", "iii", "vi"): "4536", ("IV", "V", "I", "vi"): "4516",
              ("ii", "V", "I", "I"): "251", ("I", "vi", "IV", "V"): "1645", ("IV", "V", "III7", "vi"): "4536(III7)"}


# pop 시작 섹션(인트로 8마디 또는 サビ 시작 4마디)의 랜덤 진행 후보(2026-11-21 사용자 요청:
# "pop의 시작 부분만 진행 코드를 랜덤한 값으로"). 장조 기준, 마디당 코드 하나, 4마디(캐논만 8마디).
# 단조 곡은 나란한조 숫자로 바뀐다(REL_IN_MINOR). 나머지 섹션은 원래 규칙을 따른다.
INTRO_POOL = {
    "1564": ["I", "V", "vi", "IV"],                            # 팝 기본
    "1645": ["I", "vi", "IV", "V"],                            # 50년대 진행
    "6415": ["vi", "IV", "I", "V"],
    "6451": ["vi", "IV", "V", "I"],
    "4536": ["IV", "V", "iii", "vi"],                          # 왕도 진행
    "4516": ["IV", "V", "I", "vi"],
    "2516": ["ii7", "V", "I", "vi"],                           # 투파이브원 + 6
    "1345": ["I", "iii", "IV", "V"],                           # 한 칸씩 올라감
    "4321": ["IV", "iii", "ii7", "I"],                         # 한 칸씩 내려옴
    "1451": ["I", "IV", "V", "I"],
    "캐논": ["I", "V", "vi", "iii", "IV", "I", "IV", "V"],    # 캐논 진행(8마디, 4마디 시작이면 앞 4마디)
}


def pick_intro_progression(n, next_chord, to_key, seed=None):
    """
    시작 섹션(n마디) 진행을 INTRO_POOL에서 랜덤으로 고른다. seed가 없으면 매번 새로 뽑고, 쓴 시드를 돌려준다
    (--intro-seed로 같은 진행을 다시 만들 수 있게). 시작 섹션의 마지막 코드가 다음 섹션 첫 코드와 같으면
    1박에서 코드가 안 바뀌므로 다른 진행을 고른다. 반환: {"name", "chords", "seed", "bars"}
    """
    rs = int(seed) if seed is not None else int(np.random.SeedSequence().entropy % 1_000_000)
    rr = np.random.default_rng(rs)
    names = list(INTRO_POOL)
    first = None
    for o in rr.permutation(len(names)):
        pat = INTRO_POOL[names[o]]
        cand = [to_key(pat[j % len(pat)]) for j in range(n)]
        first = first or (names[o], cand)
        if next_chord is None or split_inv(cand[-1])[0] != split_inv(next_chord)[0]:
            return {"name": names[o], "chords": cand, "seed": rs, "bars": n}
    return {"name": first[0], "chords": first[1], "seed": rs, "bars": n}


# ---- 진행 변형(2026-11-21 "팝이 진행 하나로만 가는 느낌" 피드백) ----
# 측정해 보니 A메로가 데이터 진행 4코드를 변형 없이 4~8번 반복했고(곡의 평균 25%, 최대 38%),
# 많이 쓴 코드 4개가 마디의 49~79%, 코드는 82~96%의 마디에서 마디마다 같은 속도로 바뀌었다.
# 그래서 반복할 때마다 같은 기능의 대리화음·빌려온 화음으로 2번째 코드를 바꾸고, 4번째 마디는 다음 4마디 첫 코드로
# 끌어당기는 (세컨더리) 도미넌트로 바꾼다. 반 마디(3박) 코드 변화는 쓰지 않는다(3·4박 피드백).
VARY_MAJOR = {"I": "vi7", "Imaj7": "vi7", "vi": "iii7", "vi7": "iii7", "iii": "Imaj7", "iii7": "Imaj7",
              "IV": "ii7", "IVmaj7": "ii7", "ii": "IVmaj7", "ii7": "IVmaj7",
              "V": "bVII", "V7": "bVII"}                  # V -> bVII: 같은 조 단조에서 빌려온 '록 딸림'
VARY_MINOR = {"i": "bIIImaj7", "i7": "bIIImaj7", "bIII": "i7", "bIIImaj7": "i7", "iv": "iiø7", "iv7": "iiø7",
              "bVI": "iv7", "bVImaj7": "iv7", "bVII": "V7", "bVII7": "V7",   # bVII -> V7: 화성단음계 딸림(이끎음)
              "v": "V7", "v7": "V7", "V": "bVII7", "V7": "bVII7"}


def vary_cycle(cyc, next_first, scale_mode):
    """4마디 진행 하나의 변형: 2번째 코드를 대리·빌려온 화음으로, 4번째를 next_first로 가는 도미넌트로."""
    v = list(cyc)
    sub = (VARY_MINOR if scale_mode == "minor" else VARY_MAJOR).get(split_inv(v[1])[0])
    if sub and sub not in (split_inv(v[0])[0], split_inv(v[2])[0]):
        v[1] = sub
    if next_first is not None:
        dom = dominant_of(next_first)
        if dom not in (split_inv(v[2])[0],) and chord_root(next_first) != chord_root(v[2]):
            v[3] = dom
    return v


def cycle_with_variants(base, n, scale_mode, stretch=False):
    """
    4코드 진행으로 n마디: (stretch면 앞 8마디는 코드 하나를 2마디씩 = 느린 화성 리듬) 그 뒤로는
    원래 진행과 변형을 번갈아. 변형 끝 마디는 다음 4마디 첫 코드(= 원래 진행 첫 코드)로 가는 도미넌트.
    """
    base = list(base)[:4] if len(base) >= 4 else (list(base) * 4)[:4]
    out = [c for c in base for _ in range(2)] if (stretch and n >= 12) else []
    k = 0
    while len(out) < n:
        out += vary_cycle(base, base[0], scale_mode) if k % 2 == 1 else list(base)
        k += 1
    out = out[:n]
    # 같은 코드가 3마디 넘게 이어지면(예: ii7 V7 Imaj7 Imaj7을 2마디씩 늘리면 Imaj7 4마디) 3번째 마디를 대리화음으로
    subs = VARY_MINOR if scale_mode == "minor" else VARY_MAJOR
    for i in range(2, n):
        if out[i] == out[i - 1] == out[i - 2]:
            alt = subs.get(split_inv(out[i])[0])
            if alt and (i + 1 >= n or alt != out[i + 1]):
                out[i] = alt
    return out


def rock_cycle(kind, n, last=False):
    """rock 구성 섹션 하나(n마디)의 코드와 쓰인 진행 이름. 4마디마다 ROCK[kind]의 진행을 번갈아 씀."""
    pats = [list(p) for p in ROCK[kind]]
    seq = [pats[(j // 4) % len(pats)][j % 4] for j in range(n)]
    if kind == "C" and last and n >= 8:
        seq[-4:] = ROCK["C_end"]
    names = [ROCK_NAMES.get(tuple(seq[j:j + 4]), "-".join(seq[j:j + 4])) for j in range(0, n - n % 4, 4)]
    return seq, names
# B메로(프리코러스): 6-5-4로 내려왔다가 3-2-3-4로 다시 올라 후렴을 민다(마지막 마디는 이음새 규칙이
# 후렴 첫 코드로 가는 세컨더리 도미넌트로 바꿈)
PRECHORUS = ["vi7", "V", "IVmaj7", "iii7", "ii7", "iii7", "IVmaj7", "V"]
# 단조 B메로: iv-v-bVI-bVII로 한 칸씩 올라가 후렴을 밀어 올리는 애니송 단골 상승(A메로와 색이 겹치지 않게)
# 뒤 4마디는 bVI-bVII 다음 화성단음계 V7(빌려온 이끎음)로 긴장을 더 올림(2026-11-21 진행 보강, 끝 마디는 이음새 규칙이 바꿈)
PRECHORUS_MINOR = ["iv7", "v7", "bVImaj7", "bVII7", "bVImaj7", "bVII7", "V7", "V7"]
# C메로(브리지): 같은 으뜸음의 단조에서 빌려온 bVI-bVII-I(애니송·J-pop 단골 '빌려온 화음' 상승)로 색을 바꿈
CMELO = ["bVImaj7", "bVII7", "Imaj7", "Imaj7", "bVImaj7", "bVII7", "IVmaj7", "V"]

# ---- 후렴·B메로 진행 후보(2026-11-24 "pop이 늘 비슷하게 들린다" → 후렴 4536251 하나, B메로 하나뿐이던 것을 늘림) ----
# 곡마다 하나를 고른다(intro_seed에서 뽑아 같은 시드면 같은 곡). 장조 기준 숫자, 단조 곡은 REL_IN_MINOR로 바뀐다.
# 후렴 한 패턴 = 8마디, A = 첫 후렴(1로 맺음), B = 중간 후렴(열어 두고 다음으로), C = 마지막 후렴(확실히 맺음).
CHORUS_POOL = {
    "4536251": None,                                           # 왕도 진행 계열(ROYAL_ROAD, royal_block)
    "1564": {"A": ["I", "V", "vi", "IV", "I", "V", "IV", "I"],
             "B": ["I", "V", "vi", "IV", "ii", "V", "vi", "IV"],
             "C": ["I", "V", "vi", "IV", "ii", "V", "I", "I"]},
    "6451": {"A": ["vi", "IV", "V", "I", "vi", "IV", "V", "I"],
             "B": ["vi", "IV", "V", "I", "vi", "IV", "ii", "V"],
             "C": ["vi", "IV", "V", "I", "IV", "V", "I", "I"]},
    "4563": {"A": ["IV", "V", "vi", "iii", "IV", "V", "I", "I"],
             "B": ["IV", "V", "vi", "iii", "IV", "V", "iii", "vi"],
             "C": ["IV", "V", "vi", "iii", "ii", "V", "I", "I"]},
    "4361(Just the Two of Us)": {"A": ["IVmaj7", "III7", "vi7", "v7", "IVmaj7", "III7", "vi7", "vi7"],
                                 "B": ["IVmaj7", "III7", "vi7", "v7", "IVmaj7", "III7", "vi7", "I7"],
                                 "C": ["IVmaj7", "III7", "vi7", "v7", "ii7", "V", "I", "I"]},
}
# B메로 후보: 장조 4가지, 단조 3가지(끝 마디는 이음새 규칙이 후렴 첫 코드로 가는 세컨더리 도미넌트로 바꿈)
PRE_POOL = {"6543-2345": None,                                  # 원래 PRECHORUS(6-5-4-3으로 내려왔다 2-3-4-5로)
            "2345": ["ii7", "iii7", "IVmaj7", "V", "ii7", "iii7", "IVmaj7", "V"],
            "4536-25": ["IVmaj7", "V", "iii7", "vi7", "ii7", "V", "IVmaj7", "V"],
            "6415": ["vi7", "IVmaj7", "I", "V", "vi7", "IVmaj7", "ii7", "V"]}
PRE_POOL_MINOR = {"4-5-b6-b7": None,                            # 원래 PRECHORUS_MINOR
                  "b6-b7-1": ["bVImaj7", "bVII7", "i7", "i7", "iv7", "v7", "bVImaj7", "V7"],
                  "4-b6-b7-b3": ["iv7", "bVImaj7", "bVII7", "bIIImaj7", "iv7", "v7", "bVImaj7", "V7"]}


def pick_pop_harmony(seed, scale_mode, chorus=None, pre=None):
    """곡마다 후렴·B메로 진행 이름을 고른다. chorus·pre = 이름 또는 번호(앨범에서 곡끼리 겹치지 않게 나눠 줄 때)."""
    rr = np.random.default_rng(int(seed) + 104729 if seed is not None else None)
    names = list(CHORUS_POOL)
    pool = list(PRE_POOL_MINOR if scale_mode == "minor" else PRE_POOL)
    r1, r2 = int(rr.integers(len(names))), int(rr.integers(len(pool)))
    ch = chorus if chorus in CHORUS_POOL else (names[chorus % len(names)] if isinstance(chorus, int) else names[r1])
    pr = pre if pre in pool else (pool[pre % len(pool)] if isinstance(pre, int) else pool[r2])
    return ch, pr


def chorus_block(name, n, bi, nblocks):
    """후렴 하나(n마디)의 코드. 4536251은 royal_block, 나머지는 CHORUS_POOL의 A·B·C."""
    if CHORUS_POOL.get(name) is None:
        return royal_block(n, bi, nblocks)
    last = bi == nblocks - 1 and nblocks > 1
    end_v = "C" if last else ("A" if bi == 0 else "B")
    P = CHORUS_POOL[name]
    if n < 8:
        pat = P[end_v]
        seq = pat[6:8][-n:] if n <= 2 else pat[:n - 2] + pat[6:8]
        return seq, [end_v + "(짧게)"]
    cycles, r = divmod(n, 8)
    pre = {"A": "B", "B": "A", "C": "B"}[end_v]
    names = [end_v if (cycles - 1 - c) % 2 == 0 else pre for c in range(cycles)]
    seq = []
    for c, v in enumerate(names):
        pat = list(P[v])
        if c == 0 and r:
            pat = [x for k, x in enumerate(pat) for _ in range(2 if k < r else 1)]
        seq += pat
    return seq, names
CMELO_MINOR = ["bVImaj7", "bVII7", "i7", "i7", "bVImaj7", "bVII7", "iv7", "V7"]

# 단조 곡에서는 나란한조(장조)의 진행을 쓴다: 장조 기준 숫자 -> 단조 으뜸음 기준 숫자
REL_IN_MINOR = {"I": "bIII", "ii": "iv", "iii": "v", "III7": "V7", "IV": "bVI", "iv": "bvi", "V": "bVII",
                "vi": "i", "IVmaj7": "bVImaj7", "vi7": "i7", "v7": "bvii7", "I7": "bIII7",
                "iii7": "v7", "ii7": "iv7"}
# 내추럴 마이너 다이아토닉 7th 코드: Im7 - IIm7(b5) - bIIIM7 - IVm7 - Vm7 - bVIM7 - bVII7
# 단조 pop은 3화음을 이 7th 코드로 바꿔 쓴다. 단, 장3화음 V(화성단음계 딸림)는 이끎음이 있는 V7로 둔다.
MINOR_DIATONIC_7 = {"i": "i7", "ii": "iiø7", "ii°": "iiø7", "bIII": "bIIImaj7", "iv": "iv7", "v": "v7",
                    "bVI": "bVImaj7", "bVII": "bVII7", "V": "V7"}
NUM = {0: "I", 1: "bII", 2: "II", 3: "bIII", 4: "III", 5: "IV", 6: "#IV", 7: "V", 8: "bVI", 9: "VI",
       10: "bVII", 11: "VII"}


def split_inv(rn):
    """'III7/1' -> ('III7', 1). 전위 표기가 없으면 0(기본형)."""
    if "/" in rn:
        base, k = rn.split("/", 1)
        return base, int(k)
    return rn, 0


def roman_of(off, minor=False, ext=""):
    """으뜸음에서의 반음 거리 -> 로마 숫자(minor면 소문자)."""
    tok = NUM[off % 12]
    if minor:
        acc = tok.rstrip("IV")
        tok = acc + tok[len(acc):].lower()
    return tok + ext


def chord_root(rn):
    return parse_roman(split_inv(rn)[0])[0]


def is_dom7(rn):
    _, iv = parse_roman(split_inv(rn)[0])
    return len(iv) >= 4 and iv[1] == 4 and iv[3] == 10


def dominant_of(rn, inv=0):
    """rn으로 해결되는 딸림7화음(세컨더리 도미넌트 포함). inv=1이면 3음(이끎음)이 베이스."""
    return roman_of(chord_root(rn) + 7, ext="7") + (f"/{inv}" if inv else "")


def harm_func(rn, scale_mode):
    """화성 기능: T(으뜸), S(버금딸림), D(딸림). 으뜸음에서 근음까지의 거리로 판단."""
    off = chord_root(rn)
    if off in (7, 11):
        return "D"
    return "S" if off in ((2, 5, 8) if scale_mode == "minor" else (2, 5)) else "T"


def is_chorus_bar(pl):
    """후렴 마디: 형식의 C 섹션이거나 뛴 구간(chorus 역할). 인트로·아웃트로·멈춤은 제외."""
    return (pl.get("section") == "C" or pl["role"] == "chorus") and pl["role"] not in ("intro", "outro", "rest")


def interlude_bars(plan, n=4):
    """
    간주 마디: 후렴이 끝난 직후 n마디(아웃트로·멈춤·후렴이면 제외).
    4마디 한 프레이즈를 통째로 쓰고, 그 뒤에 멜로디가 들어올 마디가 4마디 이상 남을 때만 둔다
    (예전 2마디 간주는 멜로디가 프레이즈 3번째 마디에 들어와 박이 어긋나게 들렸다 - 2026-11-21).
    """
    out = set()
    for c in range(len(plan) - 1):
        if is_chorus_bar(plan[c]) and not is_chorus_bar(plan[c + 1]):
            sec = plan[c + 1].get("section")
            run = 0
            for q in range(c + 1, len(plan)):
                if plan[q].get("section") != sec or plan[q]["role"] in ("outro", "rest", "intro"):
                    break
                run += 1
            if run < n + 4:
                continue
            for q in range(c + 1, c + 1 + n):
                if (plan[q]["role"] in ("outro", "rest", "intro") or is_chorus_bar(plan[q])
                        or plan[q].get("section") in ("K", "A0")):    # 기타 솔로 간주·힘 뺀 A메로에는 리드 리프 없음
                    break
                out.add(q)
    return out


def section_blocks(plan):
    """연속한 같은 종류의 마디 묶음 [(종류, 시작 마디, 길이)]. 종류 = intro/V/chorus/B/rest/outro."""
    def kind(pl):
        if is_chorus_bar(pl):
            return "chorus"
        if pl["role"] in ("intro", "outro", "rest"):
            return pl["role"]
        return pl.get("section", "V")
    blocks = []
    for i, pl in enumerate(plan):
        k = kind(pl)
        if blocks and blocks[-1][0] == k:
            blocks[-1][2] += 1
        else:
            blocks.append([k, i, 1])
    return [tuple(b) for b in blocks]


def royal_block(n, bi, nblocks):
    """
    후렴 하나(n마디)의 4536251 코드. 첫 후렴은 A로, 중간 후렴은 B로(다음 벌스로 이어짐), 마지막 후렴은 C로 끝난다.
    8마디보다 길면 끝에서부터 다른 변형을 번갈아 쓰고, 남는 마디는 첫 패턴 앞쪽 코드를 2마디씩 늘린다
    (화성 리듬이 느리게 시작해 종지로 갈수록 빨라짐). 8마디보다 짧으면 ROYAL_SHORT.
    """
    last = bi == nblocks - 1 and nblocks > 1
    end_v = "C" if last else ("A" if bi == 0 else "B")
    if n < 8:
        pat = ROYAL_ROAD[end_v]
        return [pat[k] for k in ROYAL_SHORT[end_v][n]], [end_v + "(짧게)"]
    cycles, r = divmod(n, 8)
    pre = {"A": "B", "B": "A", "C": "B"}[end_v]
    names = [end_v if (cycles - 1 - c) % 2 == 0 else pre for c in range(cycles)]
    seq = []
    for c, v in enumerate(names):
        pat = list(ROYAL_ROAD[v])
        if c == 0 and r:
            pat = [x for k, x in enumerate(pat) for _ in range(2 if k < r else 1)]
        seq += pat
    return seq, names


def plan_pop_harmony(plan, prog, style, scale_mode, seg_df, day, form_key=None, intro_seed=None,
                     chorus=None, pre=None):
    """
    pop의 마디별 코드를 화성 규칙으로 짠다.
    form_key="rock"이면 A메로·B메로·サビ·간주에 록 진행(ROCK: 4536·4516·6451·251)을 쓴다.
    시작 섹션(첫 섹션)의 진행만 INTRO_POOL에서 랜덤으로 고른다(intro_seed로 재현).
    반환: (마디별 코드, 출력용 설명 줄, 후렴 정보, 마루사 결정, 시작 섹션 랜덤 진행 정보)
    """
    rock = form_key == "rock"
    chords = prog["chords"]
    chorus_name, pre_name = pick_pop_harmony(intro_seed, scale_mode, chorus, pre)
    final_rn = prog.get("final", "i" if prog["mode"] == "minor" else "I")

    def to_key(tok):                                   # 장조 기준 진행 -> 이 곡의 으뜸음 기준
        if scale_mode != "minor":
            return tok
        base, k = split_inv(tok)
        return REL_IN_MINOR.get(base, base) + (f"/{k}" if k else "")

    blocks = section_blocks(plan)
    seq = [None] * len(plan)
    chorus_used, fixes = [], []

    # 1) 섹션별 기본 코드: 데이터 진행은 섹션 첫 마디부터, 후렴은 4536251
    n_ch = sum(1 for b in blocks if b[0] == "chorus")
    ci = 0
    verse_occ, verse_info = 0, {}                       # A메로 몇 번째인지, 블록별 (느린 화성, 반 바퀴 돌림)
    for kind, s, n in blocks:
        if rock and kind in ("chorus", "V", "A0", "P", "K", "outro"):
            rk = {"chorus": "C", "A0": "V"}.get(kind, kind)
            pat, names = rock_cycle(rk, n, last=(kind == "chorus" and ci == n_ch - 1 and n_ch > 1))
            if rk == "V" and n >= 12:                    # 록 A메로도 앞 8마디는 코드 하나를 2마디씩(느린 화성 리듬)
                pat = [c for c in ROCK["V"][0] for _ in range(2)] + rock_cycle("V", n - 8)[0]
                verse_info[s] = (True, False)
            seq[s:s + n] = [to_key(x) for x in pat]
            if kind == "chorus":
                chorus_used.append({"bar": s, "bars": n, "variants": names})
                ci += 1
        elif kind == "chorus":
            pat, names = chorus_block(chorus_name, n, ci, n_ch)
            seq[s:s + n] = [to_key(x) for x in pat]
            chorus_used.append({"bar": s, "bars": n, "variants": names})
            ci += 1
        elif kind == "P":                                # B메로(곡마다 고른 진행)
            if scale_mode == "minor":
                pp = PRE_POOL_MINOR[pre_name] or PRECHORUS_MINOR
            else:
                pp = PRE_POOL[pre_name] or PRECHORUS
            seq[s:s + n] = [pp[j % len(pp)] for j in range(n)]
        elif kind == "D":                                # C메로
            pat = CMELO_MINOR if scale_mode == "minor" else CMELO
            seq[s:s + n] = [pat[j % len(pat)] for j in range(n)]
        elif kind == "K":                                # 간주 기타 솔로: 후렴 앞 4코드(4-5-3-6) 위에서
            seq[s:s + n] = [to_key(ROYAL_ROAD["A"][j % 4]) for j in range(n)]
        elif kind in ("V", "A0") and style != "vamp" and len(chords) >= 4:
            # A메로: 앞 8마디는 느린 화성 리듬(코드 하나 2마디), 그 뒤 원래 진행과 변형을 번갈아.
            # 두 번째 A메로부터는 진행을 반 바퀴 돌려(I V vi IV -> vi IV I V) 첫 A메로와 다른 자리에서 시작
            rot = verse_occ % 2 == 1
            base = list(chords[2:4]) + list(chords[0:2]) if rot else list(chords[:4])
            seq[s:s + n] = cycle_with_variants(base, n, scale_mode, stretch=True)
            verse_info[s] = (n >= 12, rot)
            verse_occ += 1
        else:
            seq[s:s + n] = [chords[0] if style == "vamp" else chords[j % len(chords)] for j in range(n)]

    # 1-1) 시작 섹션만 랜덤 진행(아래 이음새 규칙이 다음 섹션으로 넘어가는 마지막 마디를 다듬는다)
    intro_info = None
    if blocks:
        kind0, s0, n0 = blocks[0]
        n_open = sum(1 for pl in plan if pl.get("opening"))   # 드럼 인트로는 드럼·기타·전원 12마디 전체가 시작 섹션
        if n_open:
            n0 = n_open
        nxt0 = seq[s0 + n0] if s0 + n0 < len(seq) else None
        intro_info = pick_intro_progression(n0, nxt0, to_key, intro_seed)
        pat0 = intro_info["chords"]
        if n0 >= 8 and len(INTRO_POOL[intro_info["name"]]) == 4:
            # 시작 섹션도 두 번째 4마디는 변형(진행 보강). 마지막 4마디가 변형이면 끝 마디는 다음 섹션 첫 코드의 도미넌트
            pat0 = cycle_with_variants(pat0[:4], n0, scale_mode)
            if (n0 // 4) % 2 == 0 and nxt0 is not None and chord_root(nxt0) != chord_root(pat0[-2]):
                pat0[-1] = dominant_of(nxt0)
            if nxt0 is not None and split_inv(pat0[-1])[0] == split_inv(nxt0)[0]:
                pat0[-1] = intro_info["chords"][n0 - 1]          # 1박에서 코드가 안 바뀌면 원래 코드로
            intro_info["chords"] = pat0
        seq[s0:s0 + n0] = pat0
        if kind0 == "chorus" and chorus_used and chorus_used[0]["bar"] == s0:
            chorus_used[0]["variants"] = [f"랜덤 {intro_info['name']}"]

    # 2) 마루사 진행: IV로 시작하는 후렴 바로 앞 벌스의 끝에, 곡 흐름이 맞을 때만 넣는다
    marusa, why = {"used": False}, []
    day_e = float(day["energy"])
    jazzy = prog["name"] in JAZZY_PROGS
    seen_chorus = False
    if style == "vamp":
        why.append("vamp 스타일(화음 변화를 최소로 두는 곡)")
    elif rock:
        why.append("록 구성은 록 진행(4536·4516·6451·251)으로 곧게 밀고 감")
    else:
        for t, (kind, s, n) in enumerate(blocks):
            if kind == "chorus":
                seen_chorus = True
                continue
            if kind not in ("V", "A0", "P") or t + 1 >= len(blocks) or blocks[t + 1][0] != "chorus":
                continue
            label = f"{s + 1}~{s + n}마디 " + ("B메로" if kind == "P" else "벌스")
            e = float(np.mean([seg_df.loc[plan[i]["k"], "energy"] for i in range(s, s + n)]))
            if seq[blocks[t + 1][1]] != to_key("IV"):
                why.append(f"{label}: 뒤 후렴이 IV로 시작하지 않음")
            elif n < 4:
                why.append(f"{label}: {n}마디라 짧음")
            elif not (seen_chorus or jazzy):
                why.append(f"{label}: 첫 벌스는 곡 고유의 진행을 들려주는 자리")
            elif e > day_e + 0.05:
                why.append(f"{label}: 걸음 에너지가 높은 구간({e:.2f}, 평균 {day_e:.2f})이라 곧게 밀고 감")
            else:
                m = 8 if n >= 8 else 4
                seq[s + n - m:s + n] = [to_key(x) for x in MARUSA[m]]
                marusa = {"used": True, "bar": s + n - m, "bars": m, "reason":
                          f"{label}의 끝 {m}마디. " + ("두 번째 이후 벌스라 색을 바꿀 자리이고, " if seen_chorus
                                                      else "재즈풍 진행과 색이 맞고, ")
                          + f"걸음 에너지 {e:.2f}가 평균 {day_e:.2f}보다 크게 높지 않아 느긋한 그루브가 어울림. "
                            f"마지막 I7이 후렴 첫 IV로 해결됨"}
                break
    if not marusa["used"]:
        marusa["reason"] = "넣지 않음 - " + ("; ".join(why) if why else "후렴 바로 앞 벌스가 없음")

    # 3) 섹션 이음새
    for t in range(1, len(blocks)):
        kind, s, n = blocks[t]
        a, b = seq[s - 1], seq[s]
        if kind == "chorus":
            want = dominant_of(b, inv=1)
            if split_inv(a)[0] != split_inv(want)[0]:
                seq[s - 1] = want
                fixes.append(f"{s}마디 {a}→{want}: 후렴 첫 {b}로 가는 세컨더리 도미넌트(이끎음이 베이스)")
        elif is_dom7(a) and (chord_root(b) - chord_root(a)) % 12 != 5:
            seq[s - 1] = dominant_of(b)
            fixes.append(f"{s}마디 {a}→{seq[s - 1]}: 해결되지 않는 딸림7을 다음 {b}의 딸림7로")
        elif harm_func(a, scale_mode) == "D" and harm_func(b, scale_mode) == "S":
            seq[s - 1] = dominant_of(b)
            fixes.append(f"{s}마디 {a}→{seq[s - 1]}: 딸림→버금딸림 역행을 피함")

    # 4) 곡 끝: (버금딸림) - 딸림7 - 으뜸화음 정격 종지. 단조 끝맺음은 IIm7(b5) - V7 - i (단조 2-5-1)
    f_root, f_iv = parse_roman(final_rn)
    f_minor = f_iv[1] == 3
    end = [dominant_of(final_rn)]
    if blocks[-1][0] == "outro" and blocks[-1][2] >= 3:
        pd = roman_of(f_root + 2, minor=True, ext="ø7") if f_minor else roman_of(f_root + 5)
        end = [pd] + end
    seq[len(seq) - len(end):] = end
    fixes.append(f"끝맺음 {' - '.join(end)} - {final_rn}: 정격 종지")

    # 5) 단조 곡은 내추럴 마이너 다이아토닉 7th 코드로(전위 표기는 유지)
    if scale_mode == "minor":
        for i, tok in enumerate(seq):
            base, k = split_inv(tok)
            seq[i] = MINOR_DIATONIC_7.get(base, base) + (f"/{k}" if k else "")

    if intro_info:                                     # 출력·summary에는 이음새·7th 변환까지 끝난 실제 코드를 남김
        intro_info["chords"] = seq[blocks[0][1]:blocks[0][1] + intro_info["bars"]]
    names = {"intro": "인트로", "V": "A메로", "A0": "A메로(힘 뺌)", "P": "B메로", "chorus": "サビ",
             "I": "인트로 훅(전원 + 리드 리프)",
             "K": "간주(기타 솔로)", "D": "C메로", "B": "브레이크다운", "rest": "멈춤", "outro": "아웃트로"}
    lines, ci = [], 0
    for kind, s, n in blocks:
        tag = "サビ 시작" if plan[s].get("sabi") else names[kind]
        if plan[s].get("only"):
            tag = {"drums": "인트로(드럼 카운트인 뒤 기타 합류 4마디)",
                   "guitar": "인트로(기타 4마디 → 드럼·베이스 합류 4마디)",
                   "piano": "인트로(피아노 4마디 → 드럼·베이스 합류 4마디)",
                   "bass": "인트로(베이스 4마디 → 드럼·기타 합류 4마디)",
                   "synth": "인트로(신스 패드 4마디 → 드럼·베이스·기타 아르페지오 합류 4마디)"}.get(plan[s].get("opening"), "인트로")
        if intro_info and s == 0:
            tag += f"(랜덤 진행 {intro_info['name']}, 시드 {intro_info['seed']})"
            if kind == "chorus":
                ci += 1
        elif kind == "chorus":
            tag += (f"(록 진행 {'+'.join(chorus_used[ci]['variants'])})" if rock
                    else f"({chorus_name}-{'+'.join(chorus_used[ci]['variants'])})")
            ci += 1
        elif kind == "P" and not rock:
            tag += f"(B메로 진행 {pre_name})"
        elif rock and kind in ("V", "A0", "P", "K"):
            rk = {"A0": "V"}.get(kind, kind)
            tag += f"(록 진행 {'+'.join(rock_cycle(rk, n)[1])}" + (", 앞 8마디 느린 화성" if s in verse_info else "") + ")"
        elif s in verse_info:
            st_, rot_ = verse_info[s]
            tag += "(" + ", ".join(x for x in ("앞 8마디 느린 화성" if st_ else "", "진행 반 바퀴 돌림" if rot_ else "",
                                               "반복마다 변형") if x) + ")"
        if plan[s].get("mod"):
            tag += f"(転調 +{MOD_STEP})"
        elif plan[s + n - 1].get("mod"):
            tag += "(마지막 마디부터 転調)"
        if marusa["used"] and s <= marusa["bar"] < s + n:
            tag += f"(끝 {marusa['bars']}마디 마루사)"
        lines.append(f"{s + 1:>3}~{s + n:<3} {tag}: {' '.join(seq[s:s + n])}")
    lines.append("[이음새] " + " / ".join(fixes))
    lines.append("[마루사] " + ("사용 - " if marusa["used"] else "") + marusa["reason"])
    lines.append(f"[진행] 후렴 {'록 진행' if rock else chorus_name}, B메로 {'록 진행' if rock else pre_name}")
    if intro_info is not None:
        intro_info["chorus"], intro_info["prechorus"] = ("rock", "rock") if rock else (chorus_name, pre_name)
    return seq, lines, chorus_used, marusa, intro_info
