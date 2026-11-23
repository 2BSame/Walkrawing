"""장르 다섯 가지의 편곡 규칙: 앰비언트 피아노 · 밤 시티팝(도시 소음) · 보사노바 · 드럼앤베이스 · 풍악(사물놀이·국악기).

공통 규칙(사용자 취향)
  - 4마디 격자: 패턴·악기 구성은 4마디 프레이즈 첫 박에서만 바뀐다.
  - 드럼 필인 없음, 셰이커·탬버린·카바사 없음.
  - 같은 패턴을 오래 되풀이하지 않게 프레이즈마다 패턴 변형을 바꾸고, 멜로디는 그 구간의 걸음 세기 곡선으로 새로 만든다.
걸음 → 음악
  - 편곡 단계(0~4) = 그 구간의 에너지 순위(+ 곡 뒤로 갈수록 조금씩, 뛴 곳은 절정)
  - 하이햇·아르페지오 촘촘함 = 그 구간 케이던스가 하루 평균보다 빠른지
  - 멜로디 높낮이 = 그 구간 걸음 세기(진폭) 곡선
  - 템포 = 걷기 케이던스(장르마다 어울리는 범위로), 드럼앤베이스는 달린 케이던스
"""
import numpy as np

from . import theory as T

GENRE_KO = {"ambient": "앰비언트 피아노", "citypop": "밤 시티팝", "bossa": "보사노바", "dnb": "드럼앤베이스", "pungak": "풍악"}
GENRES = list(GENRE_KO)

KICK, RIM, SNARE, CLAP, CH, OH, CRASH, RIDE = 36, 37, 38, 39, 42, 46, 49, 51

PROGS = {
    "ambient": {"mode": "major", "end": ("I", "maj9"),
                "A": [[("I", "maj9"), ("IV", "maj9"), ("vi", "m9"), ("V", "7sus")],
                      [("I", "maj9"), ("iii", "m7"), ("IV", "maj9"), ("iv", "m6")],
                      [("vi", "m9"), ("IV", "maj9"), ("I", "maj9"), ("V", "sus2")]],
                "P": [[("ii", "m9"), ("iii", "m7"), ("IV", "maj9"), ("V", "7sus")],
                      [("IV", "maj9"), ("V", "sus2"), ("vi", "m9"), ("V", "7sus")]],
                "B": [[("IV", "maj9"), ("V", "sus2"), ("iii", "m7"), ("vi", "m9")],
                      [("IV", "maj9"), ("I", "maj9"), ("ii", "m9"), ("V", "7sus")],
                      [("bVI", "maj9"), ("bVII", "add9"), ("I", "maj9"), ("I", "maj9")]],
                "C": [[("IV", "maj9"), ("IV", "maj9"), ("I", "maj9"), ("I", "maj9")]]},
    "citypop": {"mode": "minor", "end": ("i", "m9"),          # 밤 시티팝(누디스코 쪽): 단조 m9·maj7로 신나지만 아련하게
                "A": [[("i", "m9"), ("bVI", "maj7"), ("bVII", "add9"), ("v", "m7")],
                      [("i", "m9"), ("iv", "m9"), ("bVII", "9"), ("bIII", "maj7")],
                      [("bVI", "maj7"), ("bVII", "add9"), ("i", "m9"), [("iv", "m9"), ("v", "m7")]]],
                "P": [[("iv", "m9"), ("v", "m7"), ("bVI", "maj7"), ("bVII", "7sus")],
                      [("bIII", "maj7"), ("bVI", "maj7"), ("iv", "m9"), ("bVII", "9")]],
                "B": [[("bVI", "maj9"), ("bVII", "add9"), ("v", "m7"), ("i", "m9")],
                      [("iv", "m9"), ("bVII", "9"), ("bIII", "maj7"), ("bVI", "maj7")],
                      [("bVI", "maj7"), ("v", "m7"), ("iv", "m9"), [("bVII", "add9"), ("bVII", "9")]]],
                "C": [[("bVI", "maj7"), ("bVI", "maj7"), ("iv", "m9"), ("iv", "m9")],
                      [("i", "m9"), ("i", "m9"), ("bVII", "7sus"), ("bVII", "9")]]},
    "pungak": {"mode": "gyemyeon", "end": ("i", "m"), "A": [[("i", "m")] * 4]},   # 화음 없음(국악은 한 가락을 함께 변주)
    "bossa": {"mode": "major", "end": ("I", "69"),
              "A": [[("I", "maj7"), ("vi", "m7"), ("ii", "m7"), ("V", "7")],
                    [("iii", "m7"), ("VI", "7"), ("ii", "m9"), ("bII", "7")],
                    [("I", "maj7"), ("IV", "maj7"), ("iii", "m7"), ("VI", "7")]],
              "P": [[("ii", "m7"), ("V", "7"), ("iii", "m7"), ("VI", "7")],
                    [("IV", "maj7"), ("iv", "m6"), ("iii", "m7"), ("VI", "7")]],
              "B": [[("IV", "maj7"), ("iv", "m6"), ("iii", "m7"), ("VI", "7")],
                    [("ii", "m9"), ("V", "13"), ("I", "69"), ("VI", "7")],
                    [("II", "7"), ("II", "7"), ("ii", "m7"), ("V", "7")]],
              "C": [[("I", "maj7"), ("I", "maj7"), ("ii", "m7"), ("V", "7")]]},
    "dnb": {"mode": "minor", "end": ("i", "m9"),
            "A": [[("i", "m9"), ("bVI", "maj7"), ("iv", "m9"), ("v", "m7")],
                  [("i", "m9"), ("bIII", "maj7"), ("bVI", "maj9"), ("bVII", "add9")],
                  [("iv", "m9"), ("i", "m9"), ("bVI", "maj7"), ("bVII", "7sus")]],
            "P": [[("bVI", "maj9"), ("bVII", "add9"), ("i", "m9"), ("v", "m7")],
                  [("iv", "m9"), ("bVI", "maj7"), ("bVII", "add9"), ("bVII", "7sus")]],
            "B": [[("bVI", "maj9"), ("bVII", "add9"), ("i", "m9"), ("i", "m9")],
                  [("iv", "m9"), ("bVII", "add9"), ("bIII", "maj9"), ("bVI", "maj7")],
                  [("bVI", "maj7"), ("v", "m7"), ("iv", "m9"), ("bVII", "add9")]],
            "C": [[("bVI", "maj9"), ("bVI", "maj9"), ("iv", "m9"), ("iv", "m9")]]},
}

MIX = {
    "ambient": dict(reverb=(0.9, 0.7), gains={"bass": 2.2, "music": 1.0}, duck=None, space=(3.8, 0.35)),
    "citypop": dict(reverb=(0.5, 0.4), gains={"drums": 1.1, "bass": 0.95, "music": 0.8, "city": 0.42}, duck=(0.15, 0.1), space=(1.2, 0.08)),
    "pungak": dict(reverb=(0.5, 0.4), gains={"drums": 0.24, "bass": 3.0, "music": 1.0}, duck=None, space=(2.2, 0.2), glue=2.0),
    "bossa": dict(reverb=(0.4, 0.35), gains={"drums": 2.2, "bass": 0.75, "music": 1.0}, duck=None, space=(1.6, 0.12)),
    "dnb": dict(reverb=(0.6, 0.5), gains={"drums": 1.0, "bass": 0.9, "music": 0.75}, duck=(0.3, 0.12), space=None),
}
JITTER_MS = {"ambient": 14, "citypop": 3, "bossa": 8, "dnb": 2, "pungak": 9}


def bpm_for(genre, walk_cad, run_cad):
    clamp = lambda v, a, b: int(round(min(b, max(a, v))))        # noqa: E731
    return {"ambient": clamp(walk_cad * 0.6, 62, 76),
            "citypop": clamp(walk_cad, 110, 120), "pungak": clamp(walk_cad * 0.85, 84, 108), "bossa": clamp(walk_cad * 1.1, 118, 134),
            "dnb": clamp(run_cad, 168, 176) if run_cad else 174}[genre]


def bar_chords(phr, genre, tonic):
    prog = PROGS[genre]
    bars = []
    for p in phr:
        pool = prog.get(p["letter"]) or prog["A"]
        for item in pool[p["var"] % len(pool)]:
            items = item if isinstance(item, list) else [item]
            span = 4.0 / len(items)
            bars.append([T.make_chord(tonic, d, q, k * span, span) for k, (d, q) in enumerate(items)])
    bars[-1] = [T.make_chord(tonic, *prog["end"])]
    return bars


# ----------------------------------------------------------------------------
def melody(S, track, p, bar0, bars, lo, hi, cells, rng, vel=85, density=0.5, ending=False, emit=True):
    """한 프레이즈(4마디) 멜로디: 높낮이는 걸음 세기 곡선, 센박은 화음 구성음, 큰 도약은 줄인다.
    반환: [(음높이, 박, 길이, 세기)]. emit=False면 담지 않고 음 목록만 돌려준다(보컬 찹 등으로 다시 쓸 때)."""
    sc = T.scale_pitches(S.tonic, S.mode, lo, hi)
    order = sorted(range(len(cells)), key=lambda i: len(cells[i]))
    prev = None
    out = []
    for b in range(4):
        bi = bar0 + b
        if b == 3 and ending:
            cell = [(0, 16)]
        elif b == 3:
            cell = [(0, 6), (8, 8)] if rng.random() < 0.5 else [(0, 4), (4, 12)]
        else:
            k = int(np.clip(round(density * (len(order) - 1) + rng.normal(0, 0.7)), 0, len(order) - 1))
            cell = cells[order[k]]
        for st, ln in cell:
            beat = st / 4
            ch = T.chord_at(bars[bi], beat)
            c = p["contour"][min(15, b * 4 + int(beat))]
            target = lo + 3 + c * (hi - lo - 6)
            if prev is not None:
                target = prev + float(np.clip(target - prev, -5, 5))
            strong = st % 8 == 0 or ln >= 6 or b == 3
            cand = [x for x in range(lo, hi + 1) if x % 12 in ch["pcs"]] if strong else sc
            pitch = min(cand, key=lambda x: abs(x - target) + 0.3 * rng.random())
            if pitch == prev and rng.random() < 0.6:
                near = sorted(cand, key=lambda x: abs(x - pitch))
                pitch = near[1] if len(near) > 1 else pitch
            nt = (pitch, bi * 4 + beat, ln / 4 * 0.92, vel + (8 if st % 8 == 0 else 0))
            out.append(nt)
            if emit:
                S.note(track, *nt)
            prev = pitch
    return out


def _bass(S, track, bars, bi, pat, lo, vel):
    nxt = bars[bi + 1][0]["root"] if bi + 1 < len(bars) else bars[bi][0]["root"]
    for st, ln, kind in pat:
        ch = T.chord_at(bars[bi], st / 4)
        r = T.bass_pitch(ch["root"], lo)
        pitch = {"R": r, "O": r + 12, "5": r + 7, "5L": r - 5 if r - 5 >= lo - 3 else r + 7,
                 "A": T.bass_pitch(nxt, lo) - 1}[kind]
        S.note(track, pitch, bi * 4 + st / 4, ln / 4 * 0.9, vel)


def _pad(S, track, bars, bi, lo, hi, prev, vel, max_n=4):
    v = prev.get(track)
    for c in bars[bi]:
        v = T.voice(c, lo, hi, v, max_n)
        for x in v:
            S.note(track, x, bi * 4 + c["beat"], c["len"] * 0.98, vel)
    prev[track] = v


def _stabs(S, track, bars, bi, pat, lo, hi, prev, vel, max_n=4, gate=0.8, drop_root=False):
    for st, ln in pat:
        c = T.chord_at(bars[bi], st / 4)
        v = T.voice(c, lo, hi, prev.get(track), max_n, drop_root)
        prev[track] = v
        for x in v:
            S.note(track, x, bi * 4 + st / 4, ln / 4 * gate, vel)


def _dens(p):
    return float(np.clip(0.25 + 0.15 * p["level"] + 0.6 * (p["cad_rel"] - 1.0), 0.05, 0.95))


# ----------------------------------------------------------------------------
def ambient(S, phr, bars, rng):
    S.track("piano", 0)
    S.track("low", 0, "bass")
    S.track("pad", 89)
    S.track("strings", 49)
    S.track("bell", 8)
    prev = {}
    for i, p in enumerate(phr):
        L, b0 = p["level"], i * 4
        n_arp = [1, 2, 4, 6, 8][L] + (2 if p["cad_rel"] > 1.05 and L >= 2 else 0)
        for b in range(4):
            bi = b0 + b
            base = bi * 4
            _pad(S, "pad", bars, bi, 48, 67, prev, 48 + 4 * L)
            if L >= 3:
                _pad(S, "strings", bars, bi, 55, 74, prev, 40 + 5 * (L - 3))
            if L >= 2:
                S.note("low", T.bass_pitch(bars[bi][0]["root"], 36), base, 3.9, 72)
            v = T.voice(bars[bi][0], 55, 79, prev.get("arp"), 5)
            prev["arp"] = v
            seq = v + v[-2:0:-1] if len(v) > 2 else v
            for k in range(min(n_arp, 8)):
                st = int(round(k * 16 / n_arp))
                ch = T.chord_at(bars[bi], st / 4)
                x = seq[(k + b) % len(seq)]
                if x % 12 not in ch["pcs"]:
                    x = min(T.voice(ch, 55, 79, v, 5), key=lambda y: abs(y - x))
                S.note("piano", x, base + st / 4, 2.5, 52 + 4 * L + (6 if k == 0 else 0))
            if L == 4:
                for k in range(2):
                    c = T.chord_at(bars[bi], 2 * k)
                    x = int(rng.choice([y for y in range(84, 97) if y % 12 in c["pcs"]]))
                    S.note("bell", x, base + 2 * k + 0.5, 1.5, 40)
        if L >= 2 or L == 0:
            melody(S, "piano", p, b0, bars, 72, 91, [[(0, 8), (8, 8)], [(0, 12), (12, 4)], [(4, 12)],
                                                    [(0, 6), (6, 6), (12, 4)], [(0, 4), (4, 4), (8, 8)]],
                   rng, vel=66, density=_dens(p) * 0.7, ending=i == len(phr) - 1)


def _chop(S, track, notes, rng):
    """보컬 찹: 목소리 음을 잘게 잘라 악기처럼. 긴 음은 16분으로 두 번 끊어 친 뒤 길게("day-day dream")."""
    for pitch, beat, dur, vel in notes:
        if dur >= 0.7 and rng.random() < 0.65:
            S.note(track, pitch, beat, 0.17, vel)
            S.note(track, pitch, beat + 0.25, 0.17, vel - 10)
            S.note(track, pitch, beat + 0.5, dur - 0.5, vel - 4)
        else:
            S.note(track, pitch, beat, min(dur, 0.42), vel)


# 밤 시티팝 구성(2026-11-22, 사용자가 준 참고곡 화면 녹화를 분석해서 다시 짬. 멜로디·보컬은 따라 하지 않음)
#   분석: 114.9 BPM, G 단조, 조용한 도입 → 저음·고음을 깎은 필터 그루브 → 필터가 열리며 본 구간(거의 i m9 한 화음,
#   2마디째 베이스가 한 음 올라가고 4마디째에 iv 또는 v) → 킥·베이스가 빠지고 화음이 움직이는 브레이크다운(하이햇이 점점)
#   하이햇은 8분 뒷박, 16분 뒷박이 약 11ms 늦음(살짝 스윙), 사이드체인 출렁임은 거의 없음.
#   (도, 화음 종류, 베이스를 근음에서 몇 반음 위로)
CP_VAMP = [[("i", "m9", 0), ("i", "m9", 2), ("i", "m9", 0), ("iv", "m9", 0)],
           [("i", "m9", 0), ("i", "m9", 2), ("i", "m9", 0), ("v", "m9", 0)]]
CP_LIFT = [[("i", "m9", 0), ("i", "m9", 2), ("bVI", "maj7", 0), ("bVII", "9", 0)]]
CP_BREAK = [[("iv", "m9", 0), ("bVII", "9", 0), ("bIII", "maj7", 0), ("bVI", "maj7", 0)],
            [("iv", "m9", 0), ("v", "m7", 0), ("bVI", "maj7", 0), ("IV", "7", 0)]]
CP_BASS = [[(0, 2, "R"), (2, 1, "O"), (3, 1, "R"), (7, 2, "R"), (10, 1, "O"), (12, 2, "R"), (14, 1, "5")],
           [(0, 2, "R"), (2, 1, "O"), (7, 2, "R"), (10, 2, "O"), (12, 3, "R")],
           [(0, 1, "R"), (2, 2, "O"), (3, 1, "R"), (7, 1, "R"), (8, 1, "O"), (10, 1, "R"), (12, 2, "R"), (15, 1, "O")]]
CP_KEYS = [[(0, 3), (3, 3), (8, 2), (11, 3)], [(2, 2), (6, 2), (10, 2), (14, 2)], [(0, 2), (3, 3), (6, 2), (10, 4)]]
CP_SWING = 0.022                                  # 16분 뒷박을 늦추는 박 비율(115 BPM에서 약 11ms)
CP_STATE_KO = {"atmos": "도입", "filtered": "필터 그루브", "drop": "본 구간", "groove": "그루브", "break": "브레이크다운"}


def _cp_states(phr):
    """프레이즈마다 구간: 도입(첫 4마디) → 필터 그루브(첫 본 구간 전) → 본 구간(단계 3 이상) ↔ 그루브(단계 2) / 브레이크다운(단계 0~1)."""
    out, dropped = [], False
    for i, p in enumerate(phr):
        L = p["level"]
        if i == 0:
            s = "atmos"
        elif L >= 3:
            s = "drop"
        elif not dropped:
            s = "filtered"
        elif L <= 1:
            s = "break"
        else:
            s = "groove"
        dropped = dropped or s == "drop"
        out.append(s)
    return out


def _cp_bass(S, bars, bi, pat, vel):
    for st, ln, kind in pat:
        ch = T.chord_at(bars[bi], st / 4)
        r = T.bass_pitch(ch.get("bass", ch["root"]), 28)
        S.note("bass", {"R": r, "O": r + 12, "5": r + 7}[kind], bi * 4 + st / 4, ln / 4 * 0.9, vel - (14 if st % 4 else 0))


def citypop(S, phr, bars, rng):
    """밤 시티팝 — 누디스코·프렌치 하우스 쪽. 포인트 = 도시 소음(city.bed, 빗소리 없음)."""
    from . import city
    S.track("drums", 0, "drums", drum=True)
    S.track("bass", 38, "bass")
    S.track("keys", 4)
    S.track("gtr", 27)
    S.track("pizz", 45)
    S.track("pad", 89)
    S.track("strings", 50)
    S.track("vox", 53)
    S.track("lead", 81)
    S.track("bari", 67)
    S.track("celesta", 8)
    S.track("fx", 98)
    S.tail = 7.0
    S.filter_band = (320, 1700)
    S.extras.append(("city", lambda n: city.bed(S, phr, n, S.seed)))
    states = _cp_states(phr)
    S.sections = [CP_STATE_KO[s] for s in states]
    for i, p in enumerate(phr):                                     # 화음을 구간에 맞게 다시 정한다
        s = states[i]
        pool = CP_BREAK if s == "break" else (CP_LIFT + CP_VAMP if p["level"] >= 4 else CP_VAMP)
        for b, (d, q, up) in enumerate(pool[i % len(pool)]):
            c = T.make_chord(S.tonic, d, q)
            if up:
                c["bass"] = (c["root"] + up) % 12
                c["name"] += "/" + T.NOTE_NAMES[c["bass"]]
            bars[i * 4 + b] = [c]
    bars[-1] = [T.make_chord(S.tonic, "i", "m9")]
    cells = [[(0, 2), (2, 2), (4, 4), (10, 2), (12, 4)], [(2, 2), (4, 2), (6, 4), (12, 2), (14, 2)],
             [(0, 3), (3, 3), (6, 2), (8, 6)], [(0, 4), (6, 2), (8, 8)], [(0, 2), (2, 2), (4, 2), (6, 2), (8, 4), (12, 4)]]
    prev, filt = {}, []
    for i, p in enumerate(phr):
        s, L, b0 = states[i], p["level"], i * 4
        nxt = states[i + 1] if i + 1 < len(phr) else None
        t0, t_last, t1 = S.sec(b0 * 4), S.sec((b0 + 3) * 4), S.sec((b0 + 4) * 4) - 0.01
        if s == "atmos":
            filt += [(t0, 0.7), (t_last, 0.7), (t1, 0.7 if nxt == "filtered" else 0.0)]
        elif s == "filtered":                                       # 깎인 소리로 가다가, 본 구간 직전 마디에 열린다
            filt += [(t0, 1.0), (t_last, 1.0), (t1, 0.0 if nxt == "drop" else 1.0)]
        else:
            filt += [(t0, 0.0), (t1, 0.0)]
        build = nxt == "drop" and s in ("break", "groove")
        first_drop = s == "drop" and (i == 0 or states[i - 1] != "drop")
        kp = CP_KEYS[(i + p["var"]) % len(CP_KEYS)]
        for b in range(4):
            bi = b0 + b
            base = bi * 4
            if first_drop and b == 0:
                S.note("drums", CRASH, base, 1, 90)
            if s in ("filtered", "drop", "groove"):
                for q in range(4):                                  # 4/4 킥 + 2·4박 클랩
                    S.note("drums", KICK, base + q, 0.25, 110)
                for q in (1, 3):
                    S.note("drums", CLAP, base + q, 0.25, 94)
                for st in range(16):                                # 하이햇: 8분 뒷박 강조, 16분 뒷박은 살짝 늦게
                    tt = base + st / 4 + (CP_SWING if st % 2 else 0.0)
                    if st % 4 == 2:
                        if s == "drop":
                            S.note("drums", OH, tt, 0.4, 82 if st in (2, 10) else 70)
                        else:
                            S.note("drums", CH, tt, 0.1, 74)
                    elif st % 2:
                        S.note("drums", CH, tt, 0.08, 34)
                    elif s != "filtered":
                        S.note("drums", CH, tt, 0.08, 46)
                _cp_bass(S, bars, bi, CP_BASS[(i + b // 2 + p["var"]) % len(CP_BASS)], 100)
            elif s == "break":                                      # 킥·베이스 없음. 다음이 본 구간이면 하이햇이 점점
                for st in range(0, 16, 1 if build and b >= 2 else 2):
                    if not build and st % 4 != 2:
                        continue
                    k = (b * 16 + st) / 64
                    S.note("drums", CH, base + st / 4 + (CP_SWING if st % 2 else 0.0), 0.08,
                           (18 + 86 * k) if build else 36)
            if s in ("atmos", "break"):
                _pad(S, "keys", bars, bi, 55, 76, prev, 60)
            else:
                _stabs(S, "keys", bars, bi, kp, 55, 76, prev, 74, gate=0.9)
            _pad(S, "pad", bars, bi, 50, 69, prev, 62 if s in ("atmos", "break") else 50)
            if s == "break" or (s == "drop" and L >= 4):
                _pad(S, "strings", bars, bi, 60, 84, prev, 46 if s == "break" else 52)
            if s in ("drop", "groove"):                             # 클린 기타 커팅(스윙)
                for st, v in ((2, 60), (3, 34), (6, 60), (10, 60), (11, 34), (14, 60)):
                    c = T.chord_at(bars[bi], st / 4)
                    for x in T.voice(c, 62, 81, prev.get("gtr"), 3, drop_root=True):
                        S.note("gtr", x, base + st / 4 + (CP_SWING if st % 2 else 0.0), 0.09, v)
            if s in ("groove", "break"):                            # 피치카토: 뒷박 분산화음
                v = T.voice(bars[bi][0], 67, 86, prev.get("pizz"), 4)
                prev["pizz"] = v
                for k, st in enumerate((2, 6, 10, 14)):
                    S.note("pizz", v[k % len(v)], base + st / 4, 0.25, 52)
            if s == "drop" and L >= 4:                              # 첼레스타 반짝임
                for k in range(2):
                    c = T.chord_at(bars[bi], 2 * k)
                    x = int(rng.choice([y for y in range(84, 97) if y % 12 in c["pcs"]]))
                    S.note("celesta", x, base + 2 * k + 1.5, 0.5, 50)
            if s == "groove" and b % 2 == 1:                       # 바리톤 색소폰: 낮게 짧은 응답
                r = T.bass_pitch(bars[bi][0]["root"], 40)
                S.note("bari", r, base + 1.5, 0.4, 80)
                S.note("bari", r + 7 if r + 7 <= 60 else r - 5, base + 3.5, 0.4, 76)
        if first_drop:
            c = bars[b0][0]
            S.note("fx", min((y for y in range(79, 92) if y % 12 in c["pcs"]), default=84), b0 * 4, 3.5, 52)
        if s in ("atmos", "drop", "break"):                         # 보컬 찹(본 구간 단계 4는 톱니파 리드가 한 옥타브 위로 겹침)
            dens = {"atmos": 0.15, "break": _dens(p) * 0.6}.get(s, _dens(p))
            mel = melody(S, None, p, b0, bars, 62, 81, cells, rng, vel=80, density=dens, emit=False,
                         ending=i == len(phr) - 1)
            _chop(S, "vox", mel, rng)
            if s == "drop" and L >= 4:
                for x, bt, d, v in mel:
                    S.note("lead", x + 12 if x + 12 <= 93 else x, bt, d, v - 12)
    S.filters = {"drums": filt, "bass": filt, "music": filt}


# ----------------------------------------------------------------------------
# 풍악: 사물놀이(꽹과리·징·장구·북, 직접 합성) + 가야금·거문고·피리·태평소(사운드폰트의 가까운 악기)
#   가야금 = Koto(107), 거문고 = Shamisen(106, 낮은 음역), 피리 = Oboe(68), 태평소 = Shanai(111)
#   화음 없이 한 가락을 악기마다 다르게 탄다(헤테로포니), 계면조.
# 장구·북 구음(2026-11-22 사용자 지시)
#   장구 평소 = 덩 끼 끼 쿵 따 쿵, 고조되면 = 쿵 따 쿵 쿵 따 쿵
#     한 박 = 작은박 3개(12/8), 구음 6개 = 2박 → 한 장단(4박)에 두 번.
#   전환(평소 ↔ 고조) 직전 한 장단: 덩(양손)을 작은박마다 작게 시작해 크게 키우다가 넘어간다.
#   북 = 쿵 따 쿵 따 만(박마다. 쿵 = 북면, 따 = 북통).
# 걸음 → 풍악: 편곡 단계 3 이상이거나 뛴 구간이면 고조. 템포는 걷기 케이던스, 고조에서 빨라지고 전환 장단에서 몰아간다.
GYE = [0, 3, 5, 7, 10]
JANGGU = {"base": ["덩", "끼", "끼", "쿵", "따", "쿵"], "high": ["쿵", "따", "쿵", "쿵", "따", "쿵"]}
# 구음 자리(작은박)와 세기: 쿵따쿵은 한 덩어리로 붙여 치고(0.8작은박 간격) 뒤에 숨을 둔다
# (2026-11-22 "쿵따 쿵이 아니라 쿵따쿵"). 덩어리 첫 소리를 세게.
JANGGU_T = {"base": [0, 1, 2, 3, 3.8, 4.6], "high": [0, 0.8, 1.6, 3, 3.8, 4.6]}
JANGGU_V = {"base": [104, 46, 46, 100, 90, 84], "high": [104, 92, 86, 100, 92, 86]}
# 구음 한 바퀴를 치는 빠르기: 평소(덩 끼끼 쿵따쿵)는 1.5배로 몰아 쳐서 한 장단에 세 번(한 바퀴 = 1⅓박),
# 고조(쿵따쿵 쿵따쿵)는 그대로 2박에 한 바퀴. 곡 템포는 바꾸지 않는다(2026-11-22 사용자 지시: 2배 → "조금만 낮춰" 1.5배).
JANGGU_SPEED = {"base": 1.5, "high": 1}
FAST_JANGGU_BPM = 96   # 몰아 치는 장구는 템포가 빠른 마디(점4분음표 96 이상)에서만. 느린 마디는 보통 빠르기(2026-11-22 사용자:
                       # "장구는 빠른데 다른 건 느려서 이상했다, 빠른 장구는 템포 빠를 때만")
BUK = ["쿵", "따", "쿵", "따"]
# 꽹과리: (작은박 0~5, 센 소리?) 약한 소리는 막음(손으로 막아 짧게). 장구 구음에 맞춰 치고, 프레이즈마다 조금씩 바꾼다
KKWAENG = {"base": [[(0, 1), (1, 0), (2, 0), (3, 1), (4, 0), (5, 1)], [(0, 1), (2, 0), (3, 1), (5, 0)],
                    [(0, 1), (1, 0), (3, 1), (4, 0), (5, 0)]],
           "high": [[(0, 1), (1, 0), (2, 1), (3, 1), (4, 0), (5, 1)], [(0, 1), (1, 1), (2, 0), (3, 1), (4, 1), (5, 0)],
                    [(k, 1) for k in range(6)]]}
SUBS = 3


def _high(p):
    return p["level"] >= 3 or p["run"] > 0.3


def _vibrato(S, track, s, e, depth, rate, delay=0.15, slide=0.0, fall=0.0):
    """농현(떠는 소리)·추성(밀어 올림)·퇴성(흘려 내림)을 피치 벤드로."""
    S.bend(track, s - 0.004, -slide)
    if slide:
        for k in range(1, 7):
            S.bend(track, s + 0.02 * k, -slide * (1 - k / 6))
    t = s + delay
    stop = e - (0.2 if fall else 0.03)
    while t < stop:
        ramp = min(1.0, (t - s - delay) / 0.3)
        S.bend(track, t, depth * ramp * np.sin(2 * np.pi * rate * (t - s - delay)))
        t += 0.025
    if fall:
        for k in range(1, 8):
            S.bend(track, stop + (e - stop) * k / 7, -fall * k / 7)


def _k_melody(p, b0, sc, rng):
    cells = [[(0, 3)], [(0, 2), (2, 1)], [(0, 1), (1, 2)], [(0, 2), (2, 1)], [(0, 1), (1, 1), (2, 1)]]
    order = sorted(range(len(cells)), key=lambda i: len(cells[i]))
    dens = float(np.clip(0.2 + 0.18 * p["level"] + 0.5 * (p["cad_rel"] - 1.0), 0.05, 0.95))
    lo, hi = sc[0], sc[-1]
    out, prev = [], None
    for b in range(4):
        for q in range(4):
            beat0 = (b0 + b) * 4 + q
            if q == 3 and b % 2 == 1:
                cell = [(0, SUBS)]                                 # 장단 끝: 숨 쉬는 긴 음
            else:
                k = int(np.clip(round(dens * (len(order) - 1) + rng.normal(0, 0.7)), 0, len(order) - 1))
                cell = cells[order[k]]
            for s, ln in cell:
                c = p["contour"][b * 4 + q]
                target = lo + 2 + c * (hi - lo - 4)
                if prev is not None:
                    target = prev + float(np.clip(target - prev, -5, 5))
                x = min(sc, key=lambda y: abs(y - target) + 0.3 * rng.random())
                if x == prev and rng.random() < 0.5:
                    x = sorted(sc, key=lambda y: abs(y - x))[1]
                out.append((beat0 + s / SUBS, ln / SUBS, x))
                prev = x
    return out

BREATH = 0.35          # 피리·태평소가 숨 쉬는 길이(박)
BREATH_EVERY = 1       # 몇 마디마다 숨 쉬나. 2026-11-22: 박마다 끊기던 것(분당 약 50번)을 "없애지 말고 빈도만 줄여" → 마디마다
                       # (2마디마다로 했더니 "다 이으라는 소리는 아니었잖아" → 1마디로)


def _breath_end(bt, b0, every=BREATH_EVERY):
    """이 박에서 시작하는 긴 음이 숨 자리(every 마디 끝)를 넘으면, 숨 자리에서 BREATH만큼 일찍 끝낸다. 아니면 None."""
    for b in range(every - 1, 4, every):
        edge = (b0 + b + 1) * 4                               # 숨 묶음이 끝나는 박
        if bt < edge:
            return edge - BREATH
    return None

PRESS_P = 0.45         # 가야금: 1~3반음 옆 음으로 갈 때 다시 뜯지 않고 눌러서 옮길 확률(2026-11-22 "치고 옆을 눌러서 길게")
PRESS_MAX = 3          # 처음 뜯은 음에서 눌러 옮길 수 있는 폭(반음)


def _press(mel, rng):
    """[(박, 길이, 음)] → [(박, 길이, 뜯은 음, [(박, 뜯은 음에서 몇 반음)])]. 눌러 옮긴 음은 따로 뜯지 않고 앞 음을 길게 끈다."""
    out, i = [], 0
    while i < len(mel):
        bt, d, x = mel[i]
        end, cur, glides, j = bt + d, x, [], i + 1
        while j < len(mel) and len(glides) < 2:
            nb, nd, nx = mel[j]
            if (1 <= abs(nx - cur) <= 3 and abs(nx - x) <= PRESS_MAX and abs(nb - end) < 1e-6
                    and rng.random() < PRESS_P):
                glides.append((nb, nx - x))
                end, cur, j = nb + nd, nx, j + 1
            else:
                break
        out.append((bt, end - bt, x, glides))
        i = j
    return out


def _press_bends(S, track, nt, glides):
    """눌러 옮기기: 다음 음 자리에서 0.08초에 걸쳐 음높이를 옮기고, 마지막에는 농현으로 길게 끈다."""
    S.bend(track, nt.start - 0.004, 0.0)
    cur = 0.0
    for gb, semis in glides:
        t0 = S.sec(gb) - 0.02
        for k in range(1, 9):
            S.bend(track, t0 + 0.01 * k, cur + (semis - cur) * (1 - np.cos(np.pi * k / 8)) / 2)
        cur = semis
    t = S.sec(glides[-1][0]) + 0.18
    while t < nt.end - 0.03:                                  # 눌러 옮긴 뒤 농현
        S.bend(track, t, cur + 0.35 * np.sin(2 * np.pi * 4.2 * (t - S.sec(glides[-1][0]) - 0.18)))
        t += 0.025

# 태평소(2026-11-22 "다른 곳에서 가이드 보고 수정해봐"): 위키백과 Taepyeongso 문서를 따름
#   - 풍물에서 태평소는 유일한 선율 악기로 타악 위에 혼자 분다(다른 선율 악기와는 거의 같이 안 함).
#   - 음 이름 ≈ 계면조 도수: 임 0 · 무 3 · 황 5 · 태 7 · 중 10 (윗옥타브 상임 12 · 상무 15)
#   - 능게(경토리): 첫 가락은 '중'에 힘을 주고, 선율은 내려온다(하행). 떠는 소리는 '임'과 '황'에만. 맺음은 '임'.
#   - 떠는 소리·흘러내림은 국립국악원 태평소 녹음(민속악 농음·퇴성)을 그대로 쓴다.
TP_DEG = [0, 3, 5, 7, 10, 12, 15]
TP_TARGET = [5, 3, 5, 0]                   # 마디마다 내려앉는 음: 황 · 무(반맺음) · 황 · 임(맺음)


def _tp_phrase(S, p, b0, rng, vel, first=True, calm=False, last_fall=False):
    """태평소 4마디(장단 4번) 가락. 반환: [(박, 길이, 음높이)] (거문고가 받쳐 줄 때 씀)."""
    base = next(x for x in range(60, 80) if x % 12 == S.tonic % 12 and x >= 64)
    hot = p["level"] >= 4 and not calm
    out = []
    for b in range(4):
        c = float(np.mean(p["contour"][b * 4:(b + 1) * 4]))
        if b == 0:
            peak = 10 if (first or calm) else (12 if hot and c > 0.55 else 10)    # 첫 가락은 '중'
        elif b == 1:
            peak = 7 if rng.random() < 0.6 else 10
        elif b == 2:
            peak = [7, 10, 12][min(2, int(c * 3))] if not calm else [7, 10][int(c > 0.5)]
            if hot and c > 0.8 and rng.random() < 0.5:
                peak = 15                                                      # 가끔 '상무'(소리치듯)
        else:
            peak = 7 if rng.random() < 0.5 else 5
        tgt = TP_TARGET[b]
        path = [d for d in TP_DEG if tgt < d < peak][::-1]                     # 내려오는 길
        if len(path) > 2 and rng.random() < 0.4:
            path.pop(int(rng.integers(len(path))))
        tlen = 6 if b == 3 else 3                                               # 맺음은 길게(작은박)
        run = 1 if hot else 2
        while 12 - tlen - run * len(path) < 3 and path:
            path.pop(len(path) // 2)
        seq = [(peak, 12 - tlen - run * len(path))] + [(d, run) for d in path] + ([(tgt, tlen)] if tgt != peak else [])
        if tgt == peak:
            seq[0] = (peak, seq[0][1] + tlen)
        st = 0
        for k, (deg, ln) in enumerate(seq):
            bt = (b0 + b) * 4 + st / SUBS
            last_in_bar = k == len(seq) - 1
            d = ln / SUBS - (BREATH if last_in_bar else -0.02)                  # 마디 끝에서만 숨, 안에서는 이어 분다
            x = base + deg
            if last_in_bar and b == 3 and last_fall:
                tr = "tp_fall"                                                  # 흘러내리며 맺음(퇴성)
            elif deg in (0, 5) and d >= 1.0:
                tr = "tp_vib"                                                   # 임·황의 긴 음(숨 빼고 1박 이상) = 떠는 소리(녹음)
            else:
                tr = "taepyeongso"                                              # 곧은 소리
            nt = S.note(tr, x, bt, d, vel - (0 if k == 0 else 8))
            if tr == "taepyeongso":
                if k == 0 and rng.random() < 0.5:                               # 첫 음은 아래에서 밀어 올려 들어가기도
                    _vibrato(S, tr, nt.start, nt.end, 0.0, 1.0, slide=1.0)
                else:
                    S.bend(tr, nt.start - 0.004, 0.0)
            out.append((bt, d, x))
            st += ln
    return out


def _fit(x, lo, hi):
    while x < lo:
        x += 12
    while x > hi:
        x -= 12
    return x


def _janggu(S, stroke, beat, vel):
    if stroke == "덩":                                              # 덩 = 양손을 한 번에(실제 녹음이 있으면 덩 녹음)
        S.hit("deong", beat, vel)
    if stroke == "쿵":
        S.hit("kung", beat, vel * 0.92)
    if stroke == "따":
        S.hit("deok", beat, vel)
    if stroke == "끼":
        S.hit("deok", beat, vel)


INTRO_KO = {"together": "다 같이 시작", "gayageum": "가야금 먼저(3초 안에 한 악기씩 더해짐)", "janggu": "장구만 먼저(첫 장단, 약 2.6초)"}
# 5초 룰(2026-11-22): 어떤 시작이든 5초 안에 모든 악기가 들어와 곡의 힘이 다 나와야 한다
WIND_FROM = 0.4       # 피리·태평소가 들어오는 자리(곡 길이 비율)
SOLOISTS = ["gayageum", "geomungo", "haegeum", "taepyeongso"]          # 고조가 풀릴 때 나오는 독주(무작위, 연달아 같은 악기 없음)
SOLO_KO = {"gayageum": "가야금", "geomungo": "거문고", "haegeum": "해금", "taepyeongso": "태평소"}
SOLO_RANGE = {"gayageum": (57, 86), "geomungo": (43, 67), "haegeum": (62, 86), "taepyeongso": (67, 88)}
SOLO_VEL = {"gayageum": 90, "geomungo": 104, "haegeum": 86, "taepyeongso": 104}
# 농현(깊이 반음, 빠르기 Hz, 밀어 올림 반음, 흘려 내림 확률)
SOLO_VIB = {"gayageum": (0.5, 4.0, 0.0, 0.3), "geomungo": (0.4, 3.0, 0.0, 0.2), "haegeum": (0.35, 5.5, 1.2, 0.3),
            "taepyeongso": (0.4, 6.5, 0.6, 0.1)}


def pungak(S, phr, bars, rng):
    from . import korean
    S.track("gayageum", 107)
    S.track("geomungo", 106, "bass")
    S.track("piri", 68)
    S.track("taepyeongso", 111)
    S.track("tp_vib", 111)                                           # 태평소 떠는 소리(임·황)
    S.track("tp_fall", 111)                                          # 태평소 흘러내리는 맺음
    S.track("haegeum", 110)                                          # 해금: 사운드폰트에 없어 Fiddle(110) + 미끄러지는 음
    S.extras.append(("drums", lambda n: korean.render_hits(S.hits, n, S.seed)))
    from . import sampler
    if sampler.available("melodic") and not S.opts.get("no_samples"):   # 국립국악원 실제 녹음으로 선율 악기 연주
        S.sampled = {"gayageum", "geomungo", "haegeum", "taepyeongso", "piri", "tp_vib", "tp_fall"}
        from .song import eq
        # 악기마다 자리(대역)를 나눠 어우러지게: 저역은 북·거문고, 가야금은 140Hz 위, 피리·태평소·해금은 저역을 비키고
        # 귀를 찌르는 고역을 낮춘다. 태평소는 6dB 줄임(2026-11-22 "태평소를 줄이자").
        mel_eq = {"gayageum": dict(hp=140), "haegeum": dict(hp=200, hs=(5000, 0.6)),
                  "taepyeongso": dict(hp=300, hs=(4000, 0.5)), "piri": dict(hp=220, hs=(4500, 0.45))}
        mel_eq["tp_vib"] = mel_eq["tp_fall"] = mel_eq["taepyeongso"]
        S.extras.append(("music", lambda n: sum(eq(sampler.render_track(S, tr, nm, n, pan, g), **mel_eq[tr]) for tr, nm, pan, g in (
            ("gayageum", "gayageum", -0.3, 0.43), ("haegeum", "haegeum", 0.35, 0.34), ("taepyeongso", "taepyeongso", 0.2, 0.42),
            ("piri", "piri", -0.1, 0.3), ("tp_vib", "taepyeongso_vib", 0.2, 0.42), ("tp_fall", "taepyeongso_fall", 0.2, 0.42)))))
        S.extras.append(("bass", lambda n: eq(sampler.render_track(S, "geomungo", "geomungo", n, 0.1, 0.17), hp=55)))
        S.sound_note = sampler.CREDIT
    S.tail = 5.0
    clamp = lambda v, a, b: float(min(b, max(a, v)))                 # noqa: E731
    n = len(phr)
    # 시작 방식: 다 같이 / 가야금 먼저(3초 안에 쌓임) / 장구만 먼저. 기본은 걸음 데이터 시드로 무작위
    intro = S.opts.get("pungak_intro", "random")
    if intro not in INTRO_KO:
        intro = ["together", "gayageum", "janggu"][int(rng.integers(3))]
    enter = {"together": {},
             "gayageum": {"gayageum": 0, "geomungo": 1, "janggu": 2, "piri": 3, "jing": 4, "buk": 4, "kkwaeng": 4},
             "janggu": {k: 4 for k in ("gayageum", "geomungo", "piri", "jing", "buk", "kkwaeng", "taepyeongso", "haegeum")}}[intro]

    def ok(inst, beat):
        return beat >= enter.get(inst, 0) - 1e-6

    high = [_high(p) for p in phr]
    for i in range(1, n - 1):                                        # 4마디만 튀는 곳은 앞뒤를 따른다(전환이 너무 잦지 않게)
        if high[i - 1] == high[i + 1] != high[i]:
            high[i] = high[i - 1]
    trans = [i + 1 < n and high[i] != high[i + 1] for i in range(n)]  # 이 프레이즈 마지막 장단에서 전환
    release = [i > 0 and high[i - 1] and not high[i] for i in range(n)]       # 고조가 풀린 첫 4마디: 독주
    after = [i > 1 and release[i - 1] and not high[i] for i in range(n)]      # 그다음 4마디: 독주 + 장단이 돌아옴
    solo_of, partner_of, k, last = {}, {}, 0, None                   # 독주 악기: 지정이 없으면 무작위(바로 앞과 겹치지 않게)
    order = S.opts.get("pungak_solos")
    for i in range(n):
        if release[i]:
            last = order[k % len(order)] if order else str(rng.choice([x for x in SOLOISTS if x != last]))
            solo_of[i] = last
            if last == "gayageum":                                   # 가야금 독주에는 해금이나 태평소가 함께(긴 음으로 받쳐 줌)
                partner_of[i] = S.opts.get("pungak_partner") or "haegeum"    # 태평소는 다른 선율 악기와 같이 안 분다
            k += 1
        elif after[i]:
            solo_of[i] = solo_of[i - 1]
            if i - 1 in partner_of:
                partner_of[i] = partner_of[i - 1]
    tp = []
    for i, (p, h) in enumerate(zip(phr, high)):
        cad = p["cadence"] or 110
        t = clamp(cad * 0.85 * 1.1, 96, 118) if h else clamp(cad * 0.85, 84, 104) * (0.93 if p["level"] <= 1 else 1.0)
        tp.append(t * (0.85 if release[i] else 0.93 if after[i] else 1.0))    # 풀이에서는 늦춰서 풀어 준다
    tempos = []
    for i, t in enumerate(tp):
        for b in range(4):
            if b == 0 and i and t > tp[i - 1]:
                tempos.append((t + tp[i - 1]) / 2)                   # 빨라질 때는 첫 장단에서 반쯤
            elif b == 3 and trans[i] and tp[i + 1] > t:
                tempos.append((t + tp[i + 1]) / 2)                   # 고조로 넘어가는 전환 장단은 몰아간다
            else:
                tempos.append(t)
    S.set_bar_tempos(tempos)
    # 피리·태평소는 초반에 넣지 않고 중반쯤(곡 길이 40%에 가장 가까운 구간 경계)부터(2026-11-22 사용자 지시)
    song_len = S.sec(n * 16)
    mid_i = min(range(1, n), key=lambda k: abs(S.sec(k * 16) - WIND_FROM * song_len)) if n > 1 else 0
    for k in range(min(mid_i, n)):                                   # 중반 전 풀이에는 태평소 독주를 내지 않는다
        if solo_of.get(k) == "taepyeongso":
            alt = [x for x in SOLOISTS if x != "taepyeongso" and x != solo_of.get(k - 1)]
            solo_of[k] = str(rng.choice(alt))
            if k + 1 in solo_of and after[k + 1]:
                solo_of[k + 1] = solo_of[k]
            if solo_of[k] == "gayageum":
                partner_of[k] = "haegeum"
                if k + 1 < n and after[k + 1]:
                    partner_of[k + 1] = "haegeum"
    S.wind_from = round(S.sec(mid_i * 16), 1)
    bt_ = [t for t, h in zip(tp, high) if not h]
    ht_ = [t for t, h in zip(tp, high) if h]
    S.tempo_note = " → ".join(f"{name} {min(v):.0f}" + (f"–{max(v):.0f}" if max(v) - min(v) >= 1 else "")
                              for name, v in (("평소", bt_), ("고조", ht_)) if v) + " (점4분음표 박)"
    S.intro_note = INTRO_KO[intro]
    S.solo_note = " · ".join(f"{i * 4 + 1}마디 {SOLO_KO[s]}" + (f"+{SOLO_KO[partner_of[i]]}" if i in partner_of else "")
                             for i, s in solo_of.items() if release[i]) or "없음"
    peaks = [i for i, p in enumerate(phr) if high[i] and p["level"] >= 4 and i >= mid_i]
    tp_turn = {i: k % 2 == 0 for k, i in enumerate(peaks)}
    tonic_pitches = lambda sc: [y for y in sc if (y - S.tonic) % 12 == 0]   # noqa: E731
    scale = lambda lo, hi: [x for x in range(lo, hi + 1) if (x - S.tonic) % 12 in GYE]   # noqa: E731
    sc = scale(57, 85)
    for i, p in enumerate(phr):
        L, b0 = p["level"], i * 4
        rel, aft = release[i], after[i]
        mode = "high" if high[i] else "base"
        # 편성(2026-11-22 "온 악기가 안 어우러진다 → 공식 문서 참고"): 한국민족문화대백과사전의 전통 편성을 따른다.
        #   풍물(고조) = 꽹과리·징·장구·북 + 태평소 / 시나위(평소) = 장구·징 + 가야금·거문고·해금·피리 / 산조(풀이) = 독주 + 장구
        #   큰 소리 바깥 악기(꽹과리·북·태평소)와 작은 소리 안 악기(가야금·거문고·해금)를 한꺼번에 울리지 않는다.
        ens = "sanjo" if rel else ("pung" if high[i] and not aft else "sinawi")
        kpool = KKWAENG[mode]
        kp = kpool[(i + p["var"]) % len(kpool)]
        for b in range(4):
            base = (b0 + b) * 4
            bpm_now = tempos[b0 + b]
            kf = 1.0 if bpm_now <= 100 else max(0.4, 1 - (bpm_now - 100) / 30)   # 빠를수록 꽹과리를 줄인다
            if b == 3 and trans[i]:
                # 전환: 덩을 작은박마다 작게 시작해 크게(꽹과리도 함께 몰아감) → 다음 장단 첫 박에서 넘어간다
                for k in range(4 * SUBS):
                    v = 30 + 94 * (k / (4 * SUBS - 1)) ** 1.3
                    if ok("janggu", base + k / SUBS):
                        _janggu(S, "덩", base + k / SUBS, v)
                    if (ens == "pung" or (i + 1 < n and high[i + 1])) and ok("kkwaeng", base):   # 풍물로 드나들 때만
                        S.hit("kkwaeng" if k >= 4 * SUBS - 3 else "kkwaeng_m", base + k / SUBS, (40 + 0.7 * v) * kf)
            elif rel:                                                # 풀이: 장구는 숨만 쉬듯(장단 첫 박 덩, 셋째 박 쿵)
                _janggu(S, "덩", base, 58)
                _janggu(S, "쿵", base + 2, 44)
            else:
                sp = JANGGU_SPEED[mode] if bpm_now >= FAST_JANGGU_BPM else 1
                for half in range(int(round(2 * sp))):               # 장구: 구음 6개를 한 장단에 2·3번
                    for j, stroke in enumerate(JANGGU[mode]):
                        at = base + (2 * half + JANGGU_T[mode][j] / SUBS) / sp
                        if (L == 0 and (half or j)) or not ok("janggu", at):
                            continue
                        _janggu(S, stroke, at, JANGGU_V[mode][j] * (0.8 if L <= 1 else 1.0) * (0.65 if aft else 1.0)
                                * (0.72 if ens == "sinawi" else 1.0))          # 시나위에서는 장구가 반주(선율이 앞에)
                if ens == "pung" and L >= 2 and ok("kkwaeng", base):  # 꽹과리: 풍물에서만
                    for half in (0, 2):
                        for sub, acc in kp:
                            if L == 2 and sub % SUBS:
                                continue
                            S.hit("kkwaeng" if acc else "kkwaeng_m", base + half + sub / SUBS, (100 if acc else 76) * kf)
            if ens == "pung" and ok("buk", base):                    # 북: 풍물에서만, 쿵 따 쿵 따 만
                for q, stroke in enumerate(BUK):
                    S.hit("buk" if stroke == "쿵" else "buk_rim", base + q, (100 if q == 0 else 86) if stroke == "쿵" else 80)
            if intro == "gayageum" and base == 0:                  # 가야금 시작: 마지막으로 징이 들어오며 다 모인다
                S.hit("jing", 4, 84)
            if intro == "janggu" and base == 4:                    # 장구 시작: 둘째 장단 첫 박에 징과 함께 모두
                S.hit("jing", 4, 112)
            if not ok("jing", base):
                pass
            elif rel:                                                # 산조(풀이): 징 없이 독주 + 장구
                pass
            elif high[i] or (b == 0 and i and trans[i - 1]):         # 징: 고조는 장단마다, 전환 뒤 첫 박은 크게
                S.hit("jing", base, 112 if (b == 0 and i and trans[i - 1]) else (96 if b == 0 else 80))
            elif L >= 1 and b % 2 == 0:
                if not (intro == "janggu" and base == 4):
                    S.hit("jing", base, 70 if L == 1 else 84)
        mel = _k_melody(p, b0, sc, rng)
        if i == n - 1:                                               # 마지막은 으뜸음으로
            bt, d, x = mel[-1]
            mel[-1] = (bt, d, min(tonic_pitches(sc), key=lambda y: abs(y - x)))
        solo = solo_of.get(i)
        tpl = None
        tp_now = (L >= 1 and not rel and not aft and high[i] and L >= 4 and bool(tp_turn.get(i))
                  and i >= mid_i)                                    # 태평소가 부는 절정 구간(중반부터)
        if solo == "taepyeongso":                                    # 태평소 독주: 차분한 하행 가락, 끝은 흘러내림
            tpl = _tp_phrase(S, p, b0, rng, SOLO_VEL[solo] - (6 if aft else 0), first=True, calm=True,
                             last_fall=not aft)
        elif solo:                                                   # 독주: 성긴 가락을 길게, 농현을 깊게
            ssc = scale(*SOLO_RANGE[solo])
            smel = _k_melody(dict(p, level=1), b0, ssc, rng)
            depth, rate, slide, fall = SOLO_VIB[solo]
            wind = solo == "taepyeongso"                             # 태평소 독주는 이어 불고 마디마다 숨(해금은 원래대로)
            if solo == "gayageum":                                   # 가야금 독주: 뜯고 눌러 옮기며 길게
                for bt, d, x, gl in _press(smel, rng):
                    nt = S.note(solo, x, bt, d * 0.96, SOLO_VEL[solo] - (6 if aft else 0))
                    if gl:
                        _press_bends(S, solo, nt, gl)
                    elif d >= 0.6:
                        _vibrato(S, solo, nt.start, nt.end, depth, rate, delay=0.1, fall=0.8 if rng.random() < fall else 0.0)
                    else:
                        S.bend(solo, nt.start - 0.003, 0.0)
                smel_iter = []
            else:
                smel_iter = smel
            for k_, (bt, d, x) in enumerate(smel_iter):
                if wind:
                    nxt = smel_iter[k_ + 1][0] if k_ + 1 < len(smel_iter) else bt + d
                    be = _breath_end(bt, b0)
                    d = (min(nxt, be) if be is not None and nxt > be else nxt + 0.02) - bt
                else:
                    d = d * 0.96
                nt = S.note(solo, x, bt, d, SOLO_VEL[solo] - (6 if aft else 0))
                if d >= 0.6 or solo in ("haegeum", "taepyeongso"):
                    _vibrato(S, solo, nt.start, nt.end, depth, rate, delay=0.1,
                             slide=slide if rng.random() < 0.6 else 0.0, fall=0.8 if rng.random() < fall else 0.0)
                else:
                    S.bend(solo, nt.start - 0.003, 0.0)
            pt = partner_of.get(i)
            if pt:                                                   # 함께 타는 해금·태평소: 박마다 긴 음, 독주보다 작게
                plo, phi = SOLO_RANGE[pt]
                longs = []
                for bt, d, x in smel:
                    if abs(bt - round(bt)) < 1e-6 and (not longs or longs[-1][1] != x):
                        longs.append([bt, x])
                longs.append([(b0 + 4) * 4, None])
                pdepth, prate, pslide, _ = SOLO_VIB[pt]
                for kk in range(len(longs) - 1):
                    bt, x = longs[kk]
                    nxt = longs[kk + 1][0]
                    if pt == "taepyeongso":                           # 태평소는 이어 불고 마디마다 숨, 해금은 원래대로
                        be = _breath_end(bt, b0)
                        end = min(nxt, be) if be is not None and nxt > be else nxt + 0.02
                        nt = S.note(pt, _fit(x + 12, plo, phi), bt + 0.05, end - bt - 0.05, 80 - (6 if aft else 0))
                    else:
                        nt = S.note(pt, _fit(x + 12, plo, phi), bt + 0.05, (nxt - bt) * 0.95, 74 - (6 if aft else 0))
                    _vibrato(S, pt, nt.start, nt.end, pdepth, prate, delay=0.12, slide=pslide if rng.random() < 0.5 else 0.0)
        play_gay = (not solo or (aft and solo != "gayageum")) and ens != "pung" and solo != "taepyeongso"
        for bt, d, x, glides in (_press(mel, rng) if play_gay else []):   # 가야금: 가락 전부
            if not ok("gayageum", bt):
                continue
            nt = S.note("gayageum", x, bt, d * 0.95, (80 + (6 if L >= 3 else 0)) * (0.8 if aft else 1.0))
            if glides:                                               # 누름: 다시 뜯지 않고 왼손으로 눌러(풀어) 다음 음으로
                _press_bends(S, "gayageum", nt, glides)
            elif d >= 0.99:
                _vibrato(S, "gayageum", nt.start, nt.end, 0.45, 4.2, fall=0.8 if rng.random() < 0.25 else 0.0)
            else:
                S.bend("gayageum", nt.start - 0.003, 0.0)
        if tp_now:                                                   # 태평소 혼자 타악 위에서(가야금·피리는 쉰다)
            prev_tp = i > 0 and high[i - 1] and phr[i - 1]["level"] >= 4 and bool(tp_turn.get(i - 1))
            tpl = _tp_phrase(S, p, b0, rng, 108, first=not prev_tp, last_fall=not (i + 1 < n and high[i + 1]))
        elif ens == "sinawi" and L >= 1 and not (aft and solo in ("taepyeongso",)) and i >= mid_i:   # 피리: 시나위, 중반부터
            tr = "piri"
            lo, hi = (69, 88) if tr == "taepyeongso" else (62, 81)
            longs = []
            for bt, d, x in mel:
                if abs(bt - round(bt)) < 1e-6 and (not longs or longs[-1][1] != x):
                    longs.append([bt, x])
            longs.append([(b0 + 4) * 4, None])
            for k in range(len(longs) - 1):
                bt, x = longs[k]
                if not ok("piri", bt):
                    continue
                nxt = longs[k + 1][0]
                be = _breath_end(bt, b0)                              # 2마디 끝에서만 숨, 나머지는 이어 분다
                end = min(nxt, be) if be is not None and nxt > be else nxt + 0.02
                nt = S.note(tr, _fit(x + (12 if tr == "taepyeongso" else 0), lo, hi), bt, end - bt,
                            (108 if tr == "taepyeongso" else 90) * (0.8 if aft else 1.0))
                _vibrato(S, tr, nt.start, nt.end, 0.35 if tr == "taepyeongso" else 0.25, 6.2 if tr == "taepyeongso" else 5.2,
                         delay=0.12, slide=0.6 if rng.random() < 0.4 else 0.0)
        hae_busy = solo == "haegeum" or partner_of.get(i) == "haegeum"
        if ens == "sinawi" and L >= 1 and not hae_busy and ok("haegeum", b0 * 4):   # 해금: 시나위의 줄 소리(2박마다 새 활)
            for b in range(4):
                for q in (0, 2):
                    bt = (b0 + b) * 4 + q
                    x = min(mel, key=lambda m: abs(m[0] - bt))[2]
                    nt = S.note("haegeum", _fit(x, 62, 81), bt + 0.12, 1.75, 76 * (0.85 if aft else 1.0))
                    _vibrato(S, "haegeum", nt.start, nt.end, 0.3, 5.0, delay=0.2, slide=0.8 if rng.random() < 0.3 else 0.0)
        if solo != "geomungo" and ens == "sinawi":                   # 거문고: 시나위에서 장단 첫 박·셋째 박에 낮은 뼈대 음
            for b in range(4):
                for q in ((0,) if rel else (0, 2)):
                    bt = (b0 + b) * 4 + q
                    if not ok("geomungo", bt):
                        continue
                    x = min(tpl or mel, key=lambda m: abs(m[0] - bt))[2]           # 태평소가 불면 그 가락을 낮게 받친다
                    vq = 62 if rel else (96 if q == 0 else 82)
                    nt = S.note("geomungo", _fit(x - 24 if tpl else x - 12, 40, 57), bt, 3.4 if rel else 1.7,
                                vq * (0.7 if tpl else 1.0))
                    _vibrato(S, "geomungo", nt.start, nt.end, 0.3, 3.0, delay=0.3)
    end = n * 16                                                     # 끝: 모두 함께 한 번(덩 + 징)
    for kind, v in (("jing", 118), ("kung", 112), ("deok", 112), ("buk", 112), ("kkwaeng", 110)):
        S.hit(kind, end, v)
    S.note("gayageum", min(tonic_pitches(sc), key=lambda y: abs(y - 69)), end, 3, 90)
    S.bend("gayageum", S.sec(end) - 0.003, 0.0)
    S.note("geomungo", _fit(S.tonic + 36, 40, 57), end, 3, 100)
    S.bend("geomungo", S.sec(end) - 0.003, 0.0)


def bossa(S, phr, bars, rng):
    S.track("drums", 0, "drums", drum=True)
    S.track("bass", 32, "bass")
    S.track("guitar", 24)
    S.track("strings", 48)
    S.track("flute", 73)
    comps = [([0, 3, 6, 10, 13], [2, 6, 10, 13]), ([0, 3, 6, 10, 12], [3, 6, 10, 14]), ([0, 4, 6, 10, 13], [0, 3, 6, 10])]
    clave = ([0, 3, 6, 10, 13], [2, 6, 10])
    prev = {}
    for i, p in enumerate(phr):
        L, b0 = p["level"], i * 4
        comp = comps[(i + p["var"]) % len(comps)]
        for b in range(4):
            bi = b0 + b
            base = bi * 4
            c0 = bars[bi][0]
            r = T.bass_pitch(c0["root"], 40)
            S.note("guitar", r, base, 1.4, 62)                       # 엄지 베이스: 1박 근음, 3박 5도
            S.note("guitar", r + 7 if r + 7 <= 52 else r - 5, base + 2, 1.4, 58)
            for st in comp[b % 2]:
                c = T.chord_at(bars[bi], st / 4)
                v = T.voice(c, 52, 69, prev.get("gtr"), 4, drop_root=True)
                prev["gtr"] = v
                for x in v:
                    S.note("guitar", x, base + st / 4, 0.45, 64)
            if L >= 1:
                _bass(S, "bass", bars, bi, [(0, 6, "R"), (6, 2, "R"), (8, 6, "5L"), (14, 2, "5L")], 28, 92)
            if L >= 2:
                for st in clave[b % 2]:
                    S.note("drums", RIM, base + st / 4, 0.2, 72)
                for st, v in ((0, 62), (6, 44), (8, 58), (14, 44)):
                    S.note("drums", KICK, base + st / 4, 0.25, v)
            if L == 3:
                for st in range(0, 16, 2):
                    S.note("drums", CH, base + st / 4, 0.1, 52 if st % 4 == 0 else 38)
            if L >= 4:
                for st in range(0, 16, 2):
                    S.note("drums", RIDE, base + st / 4, 0.3, 54 if st % 4 == 0 else 40)
            if L >= 3:
                _pad(S, "strings", bars, bi, 55, 79, prev, 42 + 8 * (L - 3))
        if L >= 2 or L == 0:
            melody(S, "flute", p, b0, bars, 67, 88, [[(0, 4), (4, 2), (6, 4), (12, 4)], [(2, 4), (6, 2), (8, 8)],
                                                    [(0, 2), (2, 2), (4, 4), (10, 6)], [(0, 6), (6, 2), (8, 4), (12, 4)],
                                                    [(0, 2), (2, 2), (4, 2), (6, 2), (8, 4), (12, 4)]],
                   rng, vel=78, density=_dens(p), ending=i == len(phr) - 1)


def dnb(S, phr, bars, rng):
    S.track("drums", 0, "drums", drum=True)
    S.track("bass", 38, "bass")
    S.track("ep", 4)
    S.track("keys", 4)
    S.track("pad", 89)
    S.track("choir", 52)
    kicks_full = [[0, 10], [0, 10, 11], [0, 6, 10]]
    ghosts = [[7, 15], [9, 15], [7, 9]]
    prev, last_lv = {}, 0
    for i, p in enumerate(phr):
        L, b0 = p["level"], i * 4
        full = p["run"] > 0.3 or L >= 4
        half = not full and L >= 2
        kp, gp = kicks_full[(i + p["var"]) % 3], ghosts[(2 * i + p["var"]) % 3]
        for b in range(4):
            bi = b0 + b
            base = bi * 4
            if full and last_lv < 4 and b == 0:
                S.note("drums", CRASH, base, 1, 92)
            if full:
                for st in kp:
                    S.note("drums", KICK, base + st / 4, 0.25, 112)
                for st in (4, 12):
                    S.note("drums", SNARE, base + st / 4, 0.25, 112)
                for st in gp:
                    S.note("drums", SNARE, base + st / 4, 0.2, 38)
            elif half:
                for st in ((0, 11) if (i + b) % 2 else (0, 6)):
                    S.note("drums", KICK, base + st / 4, 0.25, 108)
                S.note("drums", SNARE, base + 2, 0.25, 108)
            if L >= 1:
                step = 1 if (full and p["cad_rel"] > 1.03) else 2
                for st in range(0, 16, step):
                    S.note("drums", CH, base + st / 4, 0.1, (70 if st % 4 == 2 else 50) if st % 2 == 0 else 34)
            if L >= 4:
                for q in range(4):
                    S.note("drums", RIDE, base + q, 0.4, 46)
            r = T.bass_pitch(bars[bi][0]["root"], 28)
            if full:
                for st, ln in ((0, 6), (6, 4), (10, 6)):
                    S.note("bass", r, base + st / 4, ln / 4 * 0.95, 104)
            elif L >= 1:
                S.note("bass", r, base, 3.8, 92)
            _pad(S, "pad", bars, bi, 50, 72, prev, 58 if L <= 1 else 50)
            if full:
                _stabs(S, "ep", bars, bi, [(0, 3), (6, 3), (10, 6)], 57, 77, prev, 74)
            elif L >= 1:
                _pad(S, "ep", bars, bi, 57, 77, prev, 62)
            if L == 0 or L == 4:
                _pad(S, "choir", bars, bi, 60, 79, prev, 52, max_n=3)
        if L == 0 or L >= 3:
            melody(S, "keys", p, b0, bars, 67, 88, [[(0, 6), (6, 2), (8, 8)], [(0, 4), (6, 4), (12, 4)],
                                                   [(2, 2), (4, 6), (10, 6)], [(0, 2), (2, 2), (4, 4), (8, 2), (10, 6)]],
                   rng, vel=76, density=_dens(p), ending=i == len(phr) - 1)
        last_lv = 4 if full else L


BUILDERS = {"ambient": ambient, "citypop": citypop, "bossa": bossa, "dnb": dnb, "pungak": pungak}
