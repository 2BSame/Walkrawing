"""작곡 본체: 마디마다 반주·기타·베이스·드럼·멜로디·리드를 쓰는 compose_genre

(walk_music.py를 역할별로 나눈 모듈. 다른 모듈에서 쓰는 이름은 아래 import에 모여 있다.)
"""
import numpy as np
import pandas as pd

from .config import CONFIG
from .progressions import parse_roman
from .genres import CELLS, GENRES, MAJOR_SCALE, MINOR_SCALE

COMP_STYLES = ("stab", "arp", "sustain", "pulse8")          # pop 반주 방식(곡마다 하나)
COMP_KO = {"stab": "스탭", "arp": "분산화음", "sustain": "길게 깔기", "pulse8": "8분 펄스"}


def pick_comp(G, cfg):
    """pop 반주 방식: 장르 설정이 'auto'면 cfg['pop_comp'] 또는 intro_seed로 고른다."""
    c = G.get("comp")
    if c != "auto":
        return c or "stab"
    if cfg.get("pop_comp") in COMP_STYLES:
        return cfg["pop_comp"]
    seed = cfg.get("intro_seed")
    rr = np.random.default_rng(int(seed) + 31337 if seed is not None else None)
    return COMP_STYLES[int(rr.integers(len(COMP_STYLES)))]
from .forms import DRUM_SOLO_MAX_SEC, FORMS, INTRO_KINDS, MOD_STEP, RUN_START_CADENCE, SOLO_STARTS
from .harmony import interlude_bars, plan_pop_harmony, section_blocks, split_inv
from .voicing import chord_tones, gtr_voicing, voice_chord
from .structure import choose_form, nearest_in, plan_bars, plan_structure


def compose_genre(seg_df, steps, day, prog, style, seed, out_path, genre, cfg=CONFIG, form="auto"):
    import pretty_midi
    G = GENRES[genre]
    P = G["programs"]
    rng = np.random.default_rng(seed + 1)

    # ---- 곡 구성(pop만): 지정이 없으면 걸음 데이터로 고름. 구성마다 곡 길이가 다름 ----
    form_key = form_why = None
    F, intro_why = None, None
    if G.get("forms"):
        form_key, form_why = (form, "직접 지정") if form in FORMS else choose_form(day, prog, style)
        cfg = dict(cfg, target_song_sec=FORMS[form_key]["sec"])
        F = dict(FORMS[form_key])
        # 시작 시드: 시작 방식(드럼/기타)과 시작 진행을 함께 정한다. 없으면 새로 뽑고 출력해 --intro-seed로 재현
        iseed = cfg.get("intro_seed")
        if iseed is None:
            iseed = int(np.random.SeedSequence().entropy % 1_000_000)
        cfg = dict(cfg, intro_seed=iseed)
        if cfg.get("intro_mode") in INTRO_KINDS:              # --intro: 구성의 시작 방식만 바꿈
            F["intro"], intro_why = cfg["intro_mode"], "직접 지정"
        else:
            # 2026-11-21 사용자 지시: 처음부터 달리는 기록만 전원이 한 번에(サビ 시작), 나머지는 드럼이나 기타가 먼저
            c0 = seg_df.loc[0]
            cad0 = float(c0["cadence"]) if pd.notna(c0["cadence"]) else 0.0
            if c0["kind"] == "walk" and cad0 >= RUN_START_CADENCE:
                F["intro"] = "sabi"
                intro_why = f"처음부터 달린 기록(첫 구간 케이던스 {cad0:.0f})이라 전원이 한 번에 들어감"
            else:
                F["intro"] = SOLO_STARTS[int(np.random.default_rng(iseed + 1).integers(len(SOLO_STARTS)))]
                if cfg.get("pop_intro") in SOLO_STARTS:         # 앨범: 곡끼리 시작 악기가 겹치지 않게 나눠 줌
                    F["intro"] = cfg["pop_intro"]
                first = "멈춤(케이던스 {:.0f})이라".format(cad0) if c0["kind"] == "stop" else \
                    "걷기(케이던스 {:.0f})라".format(cad0)
                who = {"drums": "드럼이", "guitar": "기타가", "piano": "피아노가", "bass": "베이스가",
                       "synth": "신스 패드가"}[F["intro"]]
                intro_why = f"첫 구간이 {first} 한 악기씩 들어감 - {who} 먼저(드럼/기타/피아노/베이스/신스 패드는 시작 시드로 랜덤)"

    # ---- 뼈대: 템포, 조, 음계, 구조 ----
    lo_bpm, hi_bpm = G["bpm_range"]
    base_bpm = float(np.clip(round(day["mean_cadence"] * G["tempo_ratio"]), lo_bpm, hi_bpm))
    est_bpm = base_bpm * (1 + 0.6 * G["tempo_push"])
    bars_per_seg, roles = plan_structure(seg_df, style, 240.0 / est_bpm, cfg)
    plan = plan_bars(seg_df, roles, bars_per_seg, day, base_bpm, G, F)

    tonic = int(np.random.default_rng(seed + 7).integers(12))
    mode = prog["mode"]
    scale_mode = prog.get("scale", mode)
    scale_steps = MAJOR_SCALE if scale_mode == "major" else MINOR_SCALE

    def tonic_at(gb):
        """마디의 으뜸음. 転調(mod) 마디부터는 MOD_STEP 반음 위. 마지막 마디 뒤(마무리 화음)는 마지막 마디를 따름."""
        pl_ = plan[min(max(gb, 0), len(plan) - 1)]
        return (tonic + (MOD_STEP if pl_.get("mod") else 0)) % 12

    scale_pcs = {(tonic + x) % 12 for x in scale_steps}
    chords = prog["chords"]
    final_rn = prog.get("final", "i" if mode == "minor" else "I")

    # 마디별 코드: 기본은 데이터로 고른 진행을 순환(vamp는 첫 코드 유지), pop 코러스는 4536251 계열
    bar_chords = [chords[0] if style == "vamp" else chords[gb % len(chords)] for gb in range(len(plan))]
    chorus_used, harmony_lines, marusa, intro_random = [], None, None, None
    if G.get("harmony") == "functional":
        bar_chords, harmony_lines, chorus_used, marusa, intro_random = plan_pop_harmony(
            plan, prog, style, scale_mode, seg_df, day, form_key, cfg.get("intro_seed"),
            cfg.get("pop_chorus"), cfg.get("pop_pre"))
    comp = pick_comp(G, cfg) if genre == "pop" else G.get("comp")
    lead_breaks = interlude_bars(plan) if "lead" in G["programs"] else set()   # 신스 리드 간주 마디
    if "lead" in G["programs"]:                               # 드럼 인트로의 전원 4마디: 리드가 훅 리프
        lead_breaks |= {i for i, pl in enumerate(plan) if pl.get("section") == "I"}

    insts = {}

    def get(name, program, drum=False):
        if name not in insts:
            insts[name] = pretty_midi.Instrument(program=program, is_drum=drum, name=name)
        return insts[name]

    bar_ctx = {"only": None}                                  # 이 마디에 울릴 수 있는 트랙(드럼 인트로)

    def add(name, program, pitch, start, dur, vel, drum=False, jitter=0.008, vmax=127):
        if bar_ctx["only"] is not None and name not in bar_ctx["only"]:
            return
        st = max(0.0, start + (rng.normal(0, jitter) if jitter else 0.0))
        v = int(np.clip(vel + rng.normal(0, 4), 1, vmax))          # vmax: 사람 흔들림을 더한 뒤의 상한
        get(name, program, drum).notes.append(pretty_midi.Note(velocity=v, pitch=int(pitch), start=float(st),
                                                               end=float(st + max(dur, 0.03))))

    def cc(name, program, num, val, t, drum=False):
        get(name, program, drum).control_changes.append(
            pretty_midi.ControlChange(num, int(np.clip(val, 0, 127)), float(t)))

    def pos(t0, p, s16):
        """16분 칸 p의 실제 시각(스윙 적용)."""
        s, unit = G["swing"], G["swing_unit"]
        if unit == 16 and p % 2 == 1:
            p = p - 1 + 2 * s
        elif unit == 8 and p % 4 == 2:
            p = p - 2 + 4 * s
        return t0 + p * s16

    amps = np.abs(steps["amp"].to_numpy())
    amp_lo, amp_hi = np.percentile(amps, 10), np.percentile(amps, 90)

    def amp01(a):
        return float(np.clip((abs(a) - amp_lo) / max(amp_hi - amp_lo, 1e-6), 0, 1))

    def chord_at(gb):
        rn = bar_chords[gb] if 0 <= gb < len(bar_chords) else final_rn   # 마지막 마디 다음 = 마무리 화음
        root_off, iv = chord_tones(split_inv(rn)[0], mode, G["ext"])
        root_pc = (tonic_at(gb) + root_off) % 12
        return rn, root_pc, [(root_pc + i) % 12 for i in iv], iv

    def bass_at(gb):
        """베이스 음(pitch class): 기본형은 근음, 전위형(/1 /2 /3)은 3음·5음·7음."""
        rn = bar_chords[gb] if 0 <= gb < len(bar_chords) else final_rn
        base, inv = split_inv(rn)
        root_off, iv = parse_roman(base)
        return (tonic_at(gb) + root_off + (iv[inv] if 0 < inv < len(iv) else 0)) % 12

    def in_range(pc, lo, hi, near):
        cands = [p for p in range(lo, hi + 1) if p % 12 == pc]
        return min(cands, key=lambda p: abs(p - near)) if cands else lo + ((pc - lo) % 12)

    def upper_of(cpcs, root_pc):
        return [pc for pc in cpcs if pc != root_pc] if len(cpcs) >= 4 else cpcs

    # ---- 모티프: 벌스용 2개 + 훅(코러스)용 2개 ----
    mrng = np.random.default_rng(seed + 11)
    cells = CELLS[genre]

    def pick(kind):
        lst = cells[kind]
        return lst[int(mrng.integers(len(lst)))]
    verse = {"sparse": [pick("sparse"), pick("sparse")], "dense": [pick("dense"), pick("dense")]}
    hook = [pick("hook"), pick("hook")]
    contour_v = [0] + [int(x) for x in mrng.choice([-2, -1, 1, 2], size=7, p=[0.2, 0.3, 0.3, 0.2])]
    contour_h = [0] + [int(x) for x in mrng.choice([-2, -1, 1, 2, 3], size=7, p=[0.15, 0.25, 0.25, 0.2, 0.15])]

    mlo, mhi = G["melody_range"]
    klo, khi = G["keys_range"]
    blo, bhi = G["bass_range"]
    leg = G["legato"]

    # ---- 믹스: 리버브(91), 팬(10), 볼륨(7) ----
    mix = {"keys": (P["keys"], 65, 54, 96), "melody": (P["melody"], 60, 74, 96),
           "bass": (P["bass"], 25, 64, 104)}
    if "lead" in P:
        mix["melody"] = (P["melody"], 55, 70, 92)
        mix["lead"] = (P["lead"], 70, 58, 80)
    for extra, pan in (("pad", 40), ("arp", 88), ("brass", 80), ("mute", 30), ("solo", 72), ("air", 64)):
        if extra in P:
            mix[extra] = (P[extra], 75, pan, 84)
    if "gtr" in P:
        mix["gtr"] = (P["gtr"], 45, 28, 102)                  # 리듬 기타: 왼쪽, 리버브 적게, 잘 들리게
    if comp in ("arp", "pulse8"):                             # 분산화음·8분 펄스: 피아노·기타 음량을 낮춤(2026-11-21)
        mix["keys"] = (mix["keys"][0], mix["keys"][1], mix["keys"][2], 84)    # 96 -> 84 (약 -2.3dB)
        if "gtr" in mix:
            mix["gtr"] = (mix["gtr"][0], mix["gtr"][1], mix["gtr"][2], 88)    # 102 -> 88 (약 -2.6dB)
    if "egtr" in P:
        mix["egtr"] = (P["egtr"], 40, 100, 94)                # 일렉(오버드라이브): 오른쪽
    if "gsolo" in P:
        mix["gsolo"] = (P["gsolo"], 60, 64, 104)              # 간주 기타 솔로: 가운데, 앞으로
    for name, (pg, rev, pan, vol) in mix.items():
        cc(name, pg, 91, rev, 0.0)
        cc(name, pg, 10, pan, 0.0)
        cc(name, pg, 7, vol, 0.0)
    cc("drums", 0, 91, 30, 0.0, drum=True)
    cc("drums", 0, 7, 92 if genre == "lofi" else 104, 0.0, drum=True)

    solo_state = {"pitch": None, "dir": 1}

    def jazz_solo(t0, s16, cpcs, nroot_pc, energy, step_at, fade):
        """
        빠른 비밥풍 솔로(알토 색소폰). 박마다 리듬을 고른다:
        16분 4개 / 셋잇단 / 스윙 8분 / 숨 고르기 (에너지가 높을수록 16분·셋잇단이 많아짐).
        음은 음계를 따라 오르내리고, 박 첫 음은 화음 구성음, 마디 마지막 음은 다음 코드 근음에 반음으로 접근.
        """
        slo, shi = G["solo_range"]
        sp = [p for p in range(slo, shi + 1) if p % 12 in (set(cpcs) | scale_pcs)]
        ct = [p for p in sp if p % 12 in cpcs]
        cur = solo_state["pitch"] or nearest_in(ct, (slo + shi) // 2)
        events = []
        for q in range(4):
            b0 = q * 4
            r_ = rng.random()
            if r_ < 0.15 + 0.25 * energy:
                events += [(b0 + i, 1.0) for i in range(4)]
            elif r_ < 0.30 + 0.35 * energy:
                events += [(b0 + i * 4 / 3, 4 / 3) for i in range(3)]
            elif r_ < 0.92:
                events += [(b0, 2.0), (b0 + 2, 2.0)]
            else:
                events += [(b0, 3.0)]
        for e_i, (p, d) in enumerate(events):
            if e_i == len(events) - 1:
                tgt = in_range(nroot_pc, slo + 1, shi, cur)
                cur = tgt - 1
            else:
                i0 = sp.index(nearest_in(sp, cur))
                if rng.random() < 0.15:
                    solo_state["dir"] *= -1
                i1 = i0 + solo_state["dir"] * (1 if rng.random() < 0.7 else 2)
                if not 0 <= i1 < len(sp):
                    solo_state["dir"] *= -1
                    i1 = i0 + solo_state["dir"]
                cur = sp[int(np.clip(i1, 0, len(sp) - 1))]
                if abs(p % 4) < 1e-6 and ct:
                    cur = nearest_in(ct, cur)
            swung = abs(p - round(p)) < 1e-6 and int(round(p)) % 4 == 2 and d == 2.0
            t = pos(t0, int(round(p)), s16) if swung else t0 + p * s16
            st = step_at(int(p))
            vel = (72 + 22 * amp01(st["amp"]) if st is not None else 80) * (1.08 if p % 4 == 0 else 0.92)
            add("solo", P["solo"], cur, t, d * s16 * 0.92, vel * fade, jitter=0.004)
        solo_state["pitch"] = cur

    clock = 0.0
    prev_voicing = None
    # 기타 상태: 직전 보이싱, 마지막 응답 릭 마디·끝음, 릭 방향(번갈아 위/아래)
    gtr_state = {"v": None, "lick": -9, "lick_p": None, "dir": 1}
    # 섹션 경계(필인 위치): 각 섹션의 마지막 마디, 그중 다음이 후렴인 마디
    _blocks = section_blocks(plan)
    sec_end = {s + n - 1 for _, s, n in _blocks[:-1]}
    into_chorus = {s - 1 for kind, s, n in _blocks if kind == "chorus" and s > 0}
    # 다음 마디에서 단계가 바뀌는 마디. pop은 섹션 경계·단계 변화 바로 앞 마디에서만 3·4박에 무언가(필인·응답 릭)를
    # 넣는다: 3·4박에 일이 생기면 다음 1박에 반드시 코드 흐름이나 세기가 바뀐다(2026-11-21 피드백)
    lvl_end = {i for i in range(len(plan) - 1) if plan[i + 1]["level"] != plan[i]["level"]}
    lick_bars = set()
    if G.get("fills") == "sections" and "gtr" in P:
        cands = sorted(b for b in (sec_end | lvl_end)
                       if b not in into_chorus and b not in lead_breaks and plan[b]["level"] >= 2
                       and plan[b]["role"] not in ("intro", "outro", "rest") and plan[b].get("section") != "K")
        lick_bars = set(cands[1::2])                          # 변화 자리를 드럼 필인과 기타 응답 릭이 번갈아 맡음
    # 에어 레이어도 4마디 프레이즈 단위로 켜고 끈다(pop): 프레이즈 네 마디 모두 메인 멜로디가 울리는
    # A메로·B메로·C메로(단계 2 이상, 신스 리드 없음)일 때만. 마디마다 켜졌다 꺼지면 프레이즈 중간에 소리가 바뀐다.
    seg_has_steps = set(steps["seg"].unique())

    def _air_bar(x):
        q = plan[x]
        return (q["level"] >= 2 and q.get("section") in ("V", "A0", "P", "D") and x not in lead_breaks
                and q["role"] not in ("intro", "outro", "rest") and q["k"] in seg_has_steps)
    air_phrase = None
    if "air" in P and any("pk" in q for q in plan):
        air_phrase = set()
        for g0 in range(0, len(plan), 4):
            grp = range(g0, min(g0 + 4, len(plan)))
            if all(_air_bar(x) for x in grp):
                air_phrase.update(grp)
    prev_bass = (blo + bhi) // 2
    prev_mel = None
    day_energy = float(day["energy"])
    bar_starts = []

    mod_clock = None                                          # 転調이 시작되는 시각(초)
    open_t = None                                             # 모든 트랙이 처음 울릴 수 있는 시각(드럼 인트로 뒤)
    # 이어치기(2026-11-21 사용자 테스트 요청: "단 단단 끊어치는 건 드럼으로 충분하니 사이사이에 음을 넣어 이어지게"):
    # 피아노·기타 스탭 사이 빈 곳을 코드 구성음 단음으로 8분마다 채우고(위아래로 걸어 다녀 같은 음 반복 없음),
    # 끝에서 피아노·기타·베이스 음을 다음 음 직전까지 늘린다(레가토). GENRES["pop"]["connect"]로 끄고 켬
    _cv = G.get("connect")
    conn = set(_cv) if isinstance(_cv, (tuple, list, set)) else ({"bass", "keys", "gtr"} if _cv else set())
    connect = bool(conn)
    arp_comp = comp == "arp"                              # 분산화음 반주: 피아노·기타는 1박 화음 + 단음
    sus_comp = comp == "sustain"                          # 길게 깔기: 피아노는 반 마디·한 마디 화음, 기타는 1·3박에 길게
    pulse_comp = comp == "pulse8"                         # 8분 펄스: 피아노는 8분마다 같은 화음(박만 세게), 기타는 뒷박에 짧게
    gap_pad = G.get("gap_fill") == "pad"                  # 스탭 사이를 채우는 패드(테스트)
    walk = {}

    def arp_walk(name, program, tones, positions, vel):
        """정해진 16분 칸마다 화음 구성음 단음을 하나씩, 위아래로 걸어 다니며(같은 음 반복 없이) 다음 칸까지 이어 침."""
        tones = sorted(set(tones))
        if len(tones) < 2:
            return
        i, d = walk.get(name + "_arp", (0, 1))
        i = min(i, len(tones) - 1)
        for k, q in enumerate(positions):
            i += d
            if not 0 <= i < len(tones):
                d = -d
                i = min(max(i + 2 * d, 0), len(tones) - 1)
            end = positions[k + 1] if k + 1 < len(positions) else 16
            add(name, program, tones[i], pos(t0, q, s16), (end - q) * s16 * 0.95, vel * fade, jitter=0.004)
        walk[name + "_arp"] = (i, d)

    def fill_gaps(name, program, hits, tones, vel, min_gap):
        tones = sorted(set(tones))
        if len(tones) < 2:
            return
        i, d = walk.get(name, (len(tones) - 1, -1))
        i = min(i, len(tones) - 1)
        hs = sorted(set(hits)) + [16]
        for a, b in zip(hs, hs[1:]):
            if b - a < min_gap:
                continue
            for q in range(a + 2, b, 2):
                i += d
                if not 0 <= i < len(tones):
                    d = -d
                    i += 2 * d
                    i = min(max(i, 0), len(tones) - 1)
                add(name, program, tones[i], pos(t0, q, s16), (min(q + 2, b) - q) * s16 * 0.95, vel * fade, jitter=0.004)
        walk[name] = (i, d)

    # ---- 드럼 카운트인(드럼 인트로): 드럼 혼자는 DRUM_SOLO_MAX_SEC(5초) 안. 4마디 격자 밖의 예비 마디라
    #      곡의 1마디(기타가 들어오는 1박)부터 4마디 프레이즈가 그대로 맞는다. 마지막 예비 마디 3·4박은 필인 ----
    pickup_bars = 0
    if F and F.get("intro") == "drums":
        bpm0 = float(plan[0]["bpm"])
        bar0 = 240.0 / bpm0
        pickup_bars = 2 if 2 * bar0 <= DRUM_SOLO_MAX_SEC else 1
        s16p = bar0 / 16
        toms = [50, 48, 47, 45, 43, 41]
        for pb in range(pickup_bars):
            t0p = clock
            bar_starts.append((t0p, bpm0))
            groove_to = 8 if pb == pickup_bars - 1 else 16      # 마지막 마디는 3박부터 필인

            def Pd(pitch, p16, vel, t0p=t0p):
                add("drums", 0, pitch, pos(t0p, p16, s16p), 0.1, vel, True, 0.004)
            for p in (0, 3, 6, 10):
                if p < groove_to:
                    Pd(36, p, 92 if p == 0 else 76)
            for p in (4, 12):
                if p < groove_to:
                    Pd(38, p, 76)
                    Pd(39, p, 50)
            for p in range(groove_to):
                Pd(42, p, 44 if p % 4 == 0 else (32 if p % 2 == 0 else 22))
            if groove_to < 16:
                for j, p in enumerate(list(range(8, 14)) + [14, 14.5, 15, 15.5]):
                    Pd(38 if j % 2 == 0 else toms[min(j, len(toms) - 1)], p, 52 + 5 * j)
            clock += 16 * s16p

    for gb, pl in enumerate(plan):
        k, b, nb, role, L = pl["k"], pl["b"], pl["nb"], pl["role"], pl["level"]
        bpm_i = pl["bpm"]
        beat = 60.0 / bpm_i
        s16 = beat / 4
        t0 = clock
        bar_ctx["only"] = pl.get("only")
        if open_t is None and not pl.get("only"):
            open_t = t0
        bar_starts.append((t0, bpm_i))
        scale_pcs = {(tonic_at(gb) + x) % 12 for x in scale_steps}   # 転調 뒤에는 새 키의 음계
        if pl.get("mod") and mod_clock is None:
            mod_clock = t0
        pk = pl.get("pk", k)                                  # pop: 4마디 프레이즈를 대표하는 걸음 구간
        seg_energy = float(seg_df.loc[pk, "energy"])
        seg_steps = steps[steps["seg"] == k]
        nst = len(seg_steps)
        reg = float(np.clip((float(seg_df.loc[pk, "stride"]) - 0.5) / 0.4, 0, 1))
        variant = (gb // 8) % 2
        nxt = plan[gb + 1] if gb + 1 < len(plan) else None
        prv = plan[gb - 1] if gb > 0 else None
        phrase_end = gb % 4 == 3
        big_end = gb % 8 == 7
        build = nxt is not None and nxt["level"] >= 3 and nxt["level"] > L
        level_up = prv is not None and L > prv["level"] and L >= 2
        no = min(nb, 4)                                       # 아웃트로는 구간의 마지막 4마디(plan_bars)
        oj, on_ = (pl["ej"], pl["en"]) if "ej" in pl else (b - (nb - no), no)
        fade = 1.0 - 0.5 * (oj / max(on_ - 1, 1)) if role == "outro" else 1.0
        # 격자 장르: 코드는 마디 1박에서만 바뀐다. 다음 코드를 4박 뒷박(16분 14번째)에 당겨 치지 않음(2026-11-21).
        # 베이스의 반음 접근음(다음 근음 바로 앞 음)은 1박을 가리키는 음이라 남긴다.
        antic = not (G.get("grid") or G.get("forms"))
        # 2마디마다 같은 패턴 -> 반복감. pop은 프레이즈 안에서 A-B-A-B(2마디 패턴 반복)로 두고 새 패턴 쌍은
        # 다음 4마디 프레이즈 1박에서 시작(예전 A-A-B-B는 프레이즈 3번째 마디에서 패턴이 바뀜)
        pkey = (gb // 4) * 2 + gb % 2 if (G.get("grid") or G.get("forms")) else gb // 2
        prng = np.random.default_rng(seed * 7919 + pkey * 31 + L)
        solo_bar = ("solo" in P and L >= 4 and (gb // 4) % 2 == 0
                    and role not in ("intro", "outro", "rest"))
        # 댄스 그루브(2026-11-21, r-906·사카낙션식 댄스 록 참고): 후렴·サビ 시작·인트로 훅(전원)의 단계 3~4 마디는
        # (걸음 에너지가 낮아 단계 3이 된 후렴도 같은 비트로, 후렴 안에서 비트 성격이 바뀌지 않게)
        # 4분 킥 하우스 비트 + 뒷박 베이스. 섹션 단위라 비트는 섹션 첫 1박에서만 바뀐다.
        dance_bar = (bool(G.get("dance")) and L >= 3 and role not in ("intro", "outro", "rest")
                     and (pl.get("section") in ("C", "I") or bool(pl.get("sabi"))))

        # pop 브레이크다운: 악기가 하나씩 들어와 화음을 쌓는 구간(그동안 화음 고정)
        stack = (bool(G.get("stack_build")) and pl.get("section") == "B"
                 and role not in ("chorus", "intro", "outro"))
        if stack:
            sj, sn = pl["sec_j"], pl["sec_n"]
            # 화음은 고정, 단 화성 규칙을 쓰면 마지막 마디는 자기 코드(후렴 앞 세컨더리 도미넌트)
            own_last = G.get("harmony") == "functional"
            cur_i = gb if (own_last and sj == sn - 1) else gb - sj
            nxt_i = gb + 1 if sj >= (sn - 2 if own_last else sn - 1) else gb - sj
        else:
            cur_i, nxt_i = gb, gb + 1
        rn, root_pc, cpcs, iv = chord_at(cur_i)
        _, nroot_pc, ncpcs, _ = chord_at(nxt_i)
        bass_pc, nbass_pc = bass_at(cur_i), bass_at(nxt_i)
        # 전위 화음이면 베이스 음은 반주 윗성부에서 빼서 겹치지 않게(특히 이끎음 중복 방지)
        vc = voice_chord(upper_of(cpcs, bass_pc), prev_voicing, klo, khi)
        prev_voicing = vc

        def nxt_vc():
            return voice_chord(upper_of(ncpcs, nbass_pc), vc, klo, khi)

        def step_at(p16):
            if not nst:
                return None
            f = (b * 16 + p16) / (nb * 16)
            return seg_steps.iloc[min(int(f * nst), nst - 1)]

        def hit(notes, p16, d16, vel, name="keys", program=None, roll=0.012):
            st = pos(t0, p16, s16)
            for j, pitch in enumerate(notes):
                add(name, program if program is not None else P["keys"], pitch, st + j * roll,
                    d16 * s16 * leg, (vel - 2 * j) * fade)

        # ================= 악기 쌓기 (pop 브레이크다운) =================
        # 피아노 근음 -> 뮤트 기타 3음 -> 패드 5음 -> 기타 9음 -> 베이스·하이햇, 마지막 마디는 스네어 롤
        if stack:
            stage = min(4, int(sj * 5 / max(sn, 1)))
            rm = in_range(root_pc, 48, 59, 52)
            tones = [rm, in_range(cpcs[1], rm + 1, rm + 12, rm + 4), in_range(cpcs[2], rm + 5, rm + 16, rm + 7),
                     in_range(cpcs[3] if len(cpcs) > 3 else root_pc, rm + 10, rm + 26, rm + 14)]
            sv = 58 + 4 * stage
            for p16, d16 in ((0, 3), (3, 3), (6, 2), (10, 3), (13, 3)):
                add("keys", P["keys"], tones[0], pos(t0, p16, s16), d16 * s16 * 0.9, sv)
            add("keys", P["keys"], tones[0] - 12, t0, 6 * s16, sv - 10)
            if stage >= 1:
                mask = [1, 0, 1, 1, 0, 1, 1, 0, 1, 0, 1, 1, 0, 1, 1, 0]
                for p in range(16):
                    if mask[p]:
                        add("mute", P["mute"], tones[1], pos(t0, p, s16), s16 * 0.5,
                            50 if p % 4 == 0 else 38, jitter=0.003)
            if stage >= 2:
                add("pad", P["pad"], tones[2], t0, 16 * s16 * 0.99, 46 + 4 * stage, jitter=0)
            if stage >= 3:
                for p16, d16 in ((0, 3), (3, 3), (6, 3), (9, 3), (12, 4)):
                    add("arp", P["arp"], tones[3], pos(t0, p16, s16), d16 * s16 * 0.85, 58)
                for p in range(0, 16, 2):
                    add("drums", 0, 42, pos(t0, p, s16), 0.05, 26 + 4 * stage, True, 0.004)
            if stage >= 4:
                r = in_range(bass_pc, blo, bhi, prev_bass)
                for p16, d16 in ((0, 6), (10, 6)):
                    add("bass", P["bass"], r, pos(t0, p16, s16), d16 * s16 * leg, 72)
                prev_bass = r
            if sj == sn - 1:
                for p in range(8, 16):
                    add("drums", 0, 38, pos(t0, p, s16), 0.1, 40 + 7 * (p - 8), True, 0.003)
                for p in (14.5, 15.5):
                    add("drums", 0, 38, t0 + p * s16, 0.1, 90, True, 0.003)
            clock += 16 * s16
            continue

        # ================= 화음 반주 =================
        kv = 44 + 5 * L + 8 * seg_energy
        if genre == "lofi":
            if L == 0:
                pat = [(0, 16)]
            elif L == 1:
                pat = [[(0, 8), (8, 8)], [(0, 16)]][variant]
            elif L == 2:
                pats = [[(0, 6), (10, 6)], [(0, 4), (6, 10)], [(0, 10), (14, 2)], [(0, 14)]]
                pat = pats[int(prng.integers(len(pats)))]
            else:
                pats = [[(0, 3), (3, 3), (6, 4), (10, 2), (14, 2)], [(0, 2), (4, 4), (10, 4), (14, 2)],
                        [(2, 4), (6, 2), (8, 6), (14, 2)]]
                pat = pats[int(prng.integers(len(pats)))]
            for p16, d16 in pat:
                hit(nxt_vc() if (p16 == 14 and antic) else vc, p16, d16, kv)
            if L >= 4:
                for pitch in vc:
                    add("pad", P["pad"], pitch, t0, 16 * s16 * 0.99, 36 * fade, jitter=0)
                tones = vc + [vc[0] + 12]
                order = [0, 1, 2, 3, 2, 1, 0, 1] if variant == 0 else [3, 2, 1, 0, 1, 2, 3, 2]
                for q in range(8):
                    add("arp", P["arp"], tones[order[q] % len(tones)] + 12, pos(t0, 2 * q, s16),
                        2 * s16 * 0.8, 30 * fade)
        elif genre == "jazz":
            if L == 0:
                pat = [(0, 16)]
            elif L == 1:
                pat = [(0, 6), (8, 6)]
            elif L == 2:
                pats = [[(0, 3), (6, 2)], [(2, 2), (10, 2)], [(0, 2), (6, 2), (12, 2)], [(6, 2), (14, 2)]]
                pat = pats[int(prng.integers(len(pats)))]
            else:
                pats = [[(0, 2), (6, 2), (10, 2), (14, 2)], [(2, 2), (6, 2), (12, 2), (14, 2)],
                        [(0, 3), (4, 2), (10, 2), (14, 2)], [(0, 2), (2, 2), (8, 2), (14, 2)]]
                pat = pats[int(prng.integers(len(pats)))]
            for p16, d16 in pat:
                hit(nxt_vc() if (p16 == 14 and L >= 3 and antic) else vc, p16, d16, kv + 6)
            if L >= 4 and not solo_bar:                    # 클라이맥스: 브라스 스탭(솔로와 번갈아)
                for p16 in ((6, 14) if variant == 0 else (2, 10)):
                    hit([p + 12 for p in (nxt_vc() if (p16 == 14 and antic) else vc)], p16, 2, 76, name="brass",
                        program=P["brass"], roll=0.004)
        else:  # pop: 일정한 펄스 대신 16분 당김음 피아노 + 뮤트 기타 커팅
            lh = in_range(bass_pc, 40, 51, 45)              # 피아노 왼손 = 베이스 음(전위면 3·5·7음)
            if arp_comp:
                # 분산화음 반주(2026-11-21 테스트): 화음은 1박에 한 번 쳐서 마디 내내 울리고, 2·3·4박은 화음 구성음
                # 단음이 위아래로 걸어 다님(같은 화음을 다시 치는 '단 단단'은 드럼에 맡김). 기타는 그 사이 뒷박에 피킹
                pat = [(0, 16)]
            elif sus_comp:                                  # 길게 깔기: 단계 2부터 반 마디마다 다시 짚음
                pat = [(0, 16)] if L < 2 else [(0, 8), (8, 8)]
            elif pulse_comp and L >= 1:                     # 8분 펄스: 단계 1은 4분, 2부터 8분
                pat = [(k, 2) for k in range(0, 16, 2)] if L >= 2 else [(0, 4), (4, 4), (8, 4), (12, 4)]
            elif L == 0:
                pat = [(0, 16)]
            elif L == 1:
                pat = [[(0, 6), (10, 6)], [(0, 3), (6, 10)]][variant]
            else:
                # 모든 패턴이 1박(16분 0)에서 시작해 코드가 바뀌는 순간을 분명히 친다
                pats = [[(0, 3), (3, 3), (6, 2), (10, 3), (13, 3)], [(0, 2), (3, 2), (6, 4), (11, 2), (14, 2)],
                        [(0, 2), (4, 3), (7, 3), (12, 4)], [(0, 3), (3, 3), (8, 2), (11, 3), (14, 2)]]
                pat = pats[int(prng.integers(len(pats)))]
            for p16, d16 in pat:
                notes = nxt_vc() if (p16 == 14 and antic and not sus_comp) else vc
                if sus_comp:
                    hit(notes, p16, d16 * 0.98, kv - 6, roll=0.012)
                elif pulse_comp:
                    hit(notes, p16, d16 * 0.7, kv + (6 if p16 % 4 == 0 else -8), roll=0.003)
                else:
                    hit(notes, p16, d16 * (0.8 if L >= 2 else 1.0), kv + (8 if p16 % 4 == 0 else 0), roll=0.004)
                if L >= 4:
                    hit([notes[-1] + 12], p16, d16 * 0.8, kv - 6)
            if arp_comp and L >= 2:                         # 2·3·4박: 화음 구성음 단음(분산화음)
                arp_walk("keys", P["keys"], sorted(vc) + [sorted(vc)[0] + 12], (4, 8, 12), kv - 10)
            elif "keys" in conn and 2 <= L <= 3 and not (sus_comp or pulse_comp):   # 스탭 사이를 코드 구성음으로 이어 줌
                fill_gaps("keys", P["keys"], [p for p, _ in pat], vc, kv - 16, 3)
            if gap_pad and L >= 2 and not (arp_comp or sus_comp):
                # 스탭 사이 패드: 같은 화음을 마디 내내 깔고, 신스 엔진이 피아노·기타 화음이 칠 때마다 눌렀다가 틈에서 올림
                for pitch in vc:
                    add("gapfill", 89, pitch, t0, 16 * s16 * 0.99, (46 + 3 * L) * fade, jitter=0)
            for p16, d16 in (((0, 16),) if (arp_comp or sus_comp or L < 1) else ((0, 6), (10, 6))):
                add("keys", P["keys"], lh, pos(t0, p16, s16), d16 * s16 * leg, (kv - 4) * fade)
            # ---- 클린 기타 코드 스탭: 한 마디에 2~3번만, 맨 위 음이 선율처럼 움직이게 (2026-11-19 개편) ----
            # 예전처럼 같은 보이싱을 8·16분으로 계속 긁으면 같은 음만 '챙챙챙챙' 반복된다. 그래서
            #   - 보이싱은 맨 위 음이 8마디에 걸쳐 오르내리는 목표 음에 가깝게 고른다(gtr_voicing).
            #   - 두 번째 스탭은 위 음을 음계에서 한 칸 올린 겹음(서스·이웃음), 세 번째에 원래 화음으로 돌아온다.
            #   - 리듬은 2마디마다 바뀌고, 후렴은 마디 끝에서 다음 코드를 당겨 친다.
            # 멜로디가 쉬는 틈의 '응답 릭'은 멜로디를 만든 뒤(아래 기타 응답 릭)에 넣는다.
            if "gtr" in P and L >= 1:
                target_top = 70 + 4 * np.sin(gb * np.pi / 4)
                gv = gtr_voicing(upper_of(cpcs, bass_pc), target_top, gtr_state["v"])
                gtr_state["v"] = gv
                gvel = 62 + 8 * seg_energy

                def stab(notes, p16, d16, vel):
                    # 세기 상한 74: 첫 스탭 액센트 + 사람 흔들림이 겹쳐 한 번씩 튀던 것(1:28, 세기 79)을 막음
                    st = pos(t0, p16, s16)
                    for j, pitch in enumerate(notes):
                        add("gtr", P["gtr"], pitch, st + j * 0.007, max(d16 * s16 * 0.85 - j * 0.007, 0.05),
                            (vel - 3 * j) * fade, jitter=0.002, vmax=74)

                # 시작 부분(드럼·기타만 울리는 인트로): 피아노가 아직 없으니 기타가 반주 방식을 확실히 들려준다(2026-11-24)
                in_open = bool(pl.get("only"))
                if L == 1 and not in_open:
                    stab(gv, 0, 14, gvel - 8)                  # 한 번 울리게 둠
                elif sus_comp:                                 # 길게 깔기: 1·3박에 길게 긁어 울리게 둠
                    stab(gv, 0, 8, gvel - 2)
                    stab(gv, 8, 7, gvel - 10)
                elif pulse_comp:                               # 8분 펄스: 8분 뒷박에 짧게(시작 부분은 8분마다, 박에서 세게)
                    for p16 in (range(0, 16, 2) if in_open else (2, 6, 10, 14)):
                        stab(gv, p16, 1, gvel - (2 if p16 % 4 == 0 else 8))
                elif arp_comp and in_open:                     # 분산화음 시작 부분: 1박에 긁고 8분마다 한 음씩 짚음
                    stab(gv, 0, 2, gvel)
                    top = gv[-1]
                    up = next((p for p in range(top + 1, top + 4) if p % 12 in scale_pcs), top)
                    arp_walk("gtr", P["gtr"], sorted(set(gv + [up])), (2, 4, 6, 8, 10, 12, 14), gvel - 6)
                elif arp_comp:
                    # 분산화음 반주: 1박에 한 번 긁어 마디 내내 울리고, 단계 2~3은 8분 뒷박(2·6·10·14)에 단음 피킹.
                    # 피아노(4·8·12)와 번갈아 8분 흐름을 만든다. 후렴(단계 4)은 16분 아르페지오 기타가 있어 긁기만.
                    stab(gv, 0, 15, gvel)
                    if L <= 3:
                        picks = (2, 6, 10, 14) if gb not in lick_bars else (2, 6)   # 응답 릭 자리(3·4박)는 비움
                        top = gv[-1]
                        up = next((p for p in range(top + 1, top + 4) if p % 12 in scale_pcs), top)
                        arp_walk("gtr", P["gtr"], sorted(set(gv + [up])), picks, gvel - 12)
                else:
                    # 첫 스탭은 늘 1박(코드가 바뀌는 자리), 마지막 스탭은 4박 앞까지(4박 뒷박 당김 없음)
                    rhythms = [[(0, 3), (8, 1), (11, 3)], [(0, 3), (6, 2), (12, 2)],
                               [(0, 2), (6, 3), (10, 2)], [(0, 2), (7, 1), (10, 4)]]
                    rh = rhythms[pkey % len(rhythms)]
                    top = gv[-1]
                    up = next((p for p in range(top + 1, top + 4) if p % 12 in scale_pcs), top)
                    sus = [gv[-2], up] if len(gv) >= 2 else [up]
                    for i, (p16, d16) in enumerate(rh):
                        stab(sus if i == 1 else gv, p16, d16, gvel + (2 if i == 0 else 0))   # 첫 스탭 액센트 +6 -> +2
                    if "gtr" in conn and L <= 3 and gb not in lick_bars and not arp_comp:   # 기타도 스탭 사이를 단음으로
                        fill_gaps("gtr", P["gtr"], [p for p, _ in rh], gv, gvel - 14, 4)
            # ---- 일렉 기타(오버드라이브): 후렴에서만. 파워코드를 1박에 쳐서 한 마디 내내 울림 ----
            # (예전 팜뮤트 8분 칩·당김 연타는 같은 음 반복이라 뺐고, 4박 뒷박에 다음 코드를 당겨 치던 것도
            #  '3·4박에 뭔가 일어난다'는 피드백으로 뺐다 - 2026-11-21)
            if "egtr" in P and L >= 4 and (comp == "stab" or not pl.get("only")):   # 시작 부분 파워코드는 스탭일 때만
                r0 = in_range(root_pc, 40, 52, 46)
                power = [r0, r0 + (iv[2] if len(iv) > 2 else 7), r0 + 12]
                for j, pitch in enumerate(power):
                    add("egtr", P["egtr"], pitch, t0 + j * 0.006, 16 * s16 * 0.97, (74 - 3 * j) * fade, jitter=0.002)
            if L >= 3 or (sus_comp and L >= 2):
                # 신스 패드로 시작하는 인트로(2026-11-24): 패드가 주인공이라 조금 크게
                for pitch in vc:
                    add("pad", P["pad"], pitch + 12, t0, 16 * s16 * 0.99, (30 + 5 * L + (16 if pl.get("only") and "pad" in pl["only"] else 0)) * fade, jitter=0)
            if L >= 4:                                      # 기타 16분 아르페지오(3개씩 묶음)
                tones = sorted(vc + [vc[0] + 12])
                order = [0, 2, 4, 1, 3, 4, 0, 2, 4, 1, 3, 4, 2, 4, 3, 1]
                for q in range(16):
                    add("arp", P["arp"], tones[order[q] % len(tones)] + 12, pos(t0, q, s16), s16 * 0.9,
                        (44 if q % 3 == 0 else 34) * fade)

        # ================= 베이스 =================
        r = in_range(bass_pc, blo, bhi, prev_bass)
        nr = in_range(nbass_pc, blo, bhi, r)
        bv = (64 + 4 * L) * fade
        B = lambda pitch, p16, d16, v=bv: add("bass", P["bass"], pitch, pos(t0, p16, s16), d16 * s16 * leg, v)
        if L >= 1:
            if genre == "lofi":
                if L == 1:
                    B(r, 0, 12)
                else:
                    B(r, 0, 6)
                    B(r + 7 if (r + 7 <= bhi and prng.random() < 0.4) else r, 10, 3, bv - 8)
                    if L >= 3:
                        B(r + 12, 7, 1, bv - 14)
                    if prng.random() < 0.6 or L >= 4:
                        B(nr + (-1 if prng.random() < 0.6 else 2), 14, 2, bv - 10)
            elif genre == "jazz":
                if L == 1:                                   # 투 필(2분음표)
                    B(r, 0, 7)
                    B(in_range(cpcs[2], blo, bhi, r + 7), 8, 7)
                else:                                        # 워킹 베이스
                    tones = [r, in_range(cpcs[1], blo, bhi, r + 4), in_range(cpcs[2], blo, bhi, r + 7)]
                    line = [tones[0], tones[int(prng.integers(1, 3))], tones[int(prng.integers(1, 3))],
                            nr + (1 if prng.random() < 0.5 else -1)]
                    for q, pitch in enumerate(line):
                        skip = L >= 4 and q == 3 and prng.random() < 0.5
                        B(pitch, q * 4, 2 if skip else 3.6, bv + (8 if q == 0 else 0))
                        if skip:                             # 8분 '스킵' 음
                            B(pitch + (2 if nr > pitch else -2), q * 4 + 2, 2, bv - 10)
            else:  # pop: 16분 싱코페이션 베이스
                fifth = in_range((root_pc + 7) % 12, blo, bhi, r + 7)
                appr = nr - 1 if nr > r else nr + 1
                if L == 1:
                    for p16, d16 in ((0, 6), (10, 6)):
                        B(r, p16, d16)
                elif L == 2:
                    for p16, d16, pitch in ((0, 3, r), (3, 1, r + 12), (6, 2, r), (8, 3, r), (11, 1, r + 12),
                                            (14, 2, r)):
                        B(pitch, p16, d16, bv - (10 if pitch != r else 0))
                elif dance_bar:
                    # 댄스 그루브: 1박에 근음을 짧게(코드가 바뀌는 자리) 찍고 나머지는 8분 뒷박에.
                    # 4분 킥과 엇갈려 저음이 겹치지 않고, 근음·옥타브·5음을 오가 같은 음만 반복하지 않는다.
                    line = [(0, 1, r), (2, 2, r), (6, 2, r + 12), (10, 2, fifth),
                            (14, 1, r + 12 if variant else fifth), (15, 1, appr)]
                    for p16, d16, pitch in line:
                        B(pitch, p16, d16 * 0.9, bv + (4 if p16 in (0, 2) else -4))
                else:
                    line = [(0, 2, r), (3, 1, r + 12), (4, 2, r), (6, 2, fifth), (8, 2, r), (10, 1, r + 12),
                            (11, 2, r), (14, 1, fifth if variant else r), (15, 1, appr)]
                    for p16, d16, pitch in line:
                        B(pitch, p16, d16 * 0.9, bv + (6 if p16 % 4 == 0 else -6))
        prev_bass = r

        # ================= 드럼 =================
        ds = 0.78 + 0.07 * L

        def D(pitch, p16, vel, lag=0.0):
            add("drums", 0, pitch, pos(t0, p16, s16) + lag, 0.1, vel * fade * ds, True, 0.004)

        def hat_vel(p16, base):
            st = step_at(p16)
            return base * (0.75 + 0.5 * amp01(st["amp"])) if st is not None else base

        fill_from = 16
        if G.get("fills") == "sections":
            # pop: 필인은 다음 마디에서 무언가 바뀔 때만 - 섹션 경계는 3·4박, 섹션 안 단계 변화는 4박만,
            # 후렴 진입은 스네어 롤. 기타 응답 릭이 맡은 마디(lick_bars)는 드럼이 비켜 줌.
            # (예전의 '16마디마다 필인'은 다음 1박에 아무 변화가 없어 프레이즈 중간에 뭔가 터지는 느낌이라 뺐다)
            build = gb in into_chorus and L < 4
            if not build and L >= 2 and gb not in lick_bars:
                if gb in sec_end:
                    fill_from = 8
                elif gb in lvl_end:
                    fill_from = 12
        else:
            if phrase_end and L >= 2 and not build:
                fill_from = 8 if big_end else 12
        if build:
            fill_from = 8
        entry = ((prv is not None and prv.get("only") and pl.get("only") != prv.get("only"))
                 or (gb == 0 and pickup_bars > 0))                  # 카운트인 뒤 곡 1마디(기타 합류)
        if level_up or entry:
            D(49, 0, 84)                                     # 단계가 오르거나 드럼 인트로에서 악기가 들어오면 크래시

        if genre == "lofi" and L >= 1:
            kicks = [0] if L == 1 else [0, 10] + ([7] if (L >= 3 or prng.random() < 0.35) else [])
            for p in kicks:
                if p < fill_from:
                    D(36, p, 78 if p == 0 else 64)
            back = 37 if L == 1 else 38                      # 단계 1은 림샷
            for p in (4, 12):
                if p < fill_from:
                    D(back, p, 62 if L > 1 else 50, lag=0.018)
                    if L >= 4:
                        D(39, p, 42, lag=0.022)              # 클랩 겹치기
            for p in range(0, min(16, fill_from), 2):
                pitch = 46 if (L >= 3 and p == 14 and variant == 1) else 42
                D(pitch, p, hat_vel(p, 44 if p % 4 == 0 else 30))
            if L >= 2:
                for p in range(1, min(16, fill_from), 2):
                    if prng.random() < (0.22 + 0.08 * L):
                        D(42, p, 18)
            if L >= 3:
                for p in range(0, min(16, fill_from)):
                    D(82, p, 20 + (8 if p % 4 == 2 else 0))   # 셰이커
        elif genre == "jazz" and L >= 1:
            if L == 1:
                for p in (0, 4, 8, 12):
                    D(51, p, 50)
                for p in (4, 12):
                    D(44, p, 44)
            else:
                ride = [(0, 66), (4, 56), (6, 40), (8, 64), (12, 56), (14, 40)]
                if L >= 4 and variant == 1:
                    ride += [(10, 34)]
                for p, v in ride:
                    if p < fill_from:
                        D(51, p, v + 3 * L)
                for p in (4, 12):
                    D(44, p, 46)
                for p in (0, 8):
                    if p < fill_from:
                        D(36, p, 22)
                comp_p = 0.25 + 0.12 * (L - 2)
                for p in (2, 6, 10, 14):
                    if p < fill_from and prng.random() < comp_p:
                        D(38, p, 26 + 10 * prng.random() + 4 * L)
                bomb_ok = (gb in sec_end or gb in lvl_end) if G.get("grid") else prng.random() < 0.4
                if L >= 3 and bomb_ok and fill_from > 14:
                    D(36, 14, 60)                            # '폭탄' 킥(격자: 다음 1박에 변화가 있을 때만)
        elif genre == "pop" and dance_bar:
            # 하우스(four-on-the-floor): 매 박 킥, 2·4박 스네어 + 클랩, 8분 뒷박 오픈 하이햇('츠'),
            # 그 사이 16분 클로즈 하이햇은 작게. 킥이 매 박이라 패드·베이스 덕킹이 박마다 펌핑한다.
            for p in (0, 4, 8, 12):
                if p < fill_from:
                    D(36, p, 96 if p == 0 else 90)
            for p in (4, 12):
                if p < fill_from:
                    D(38, p, 80)
                    D(39, p, 60)
            for p in (2, 6, 10, 14):
                if p < fill_from:
                    D(46, p, hat_vel(p, 50))
            for p in range(1, min(16, fill_from), 2):
                D(42, p, hat_vel(p, 24))
        elif genre == "pop" and L >= 1:
            # 박자 쪼개기: 당김 킥, 16분 하이햇, 고스트 스네어, 32분 하이햇 롤, 16분 뒷박 탬버린
            if L == 1:
                kicks, snares = [0, 10], []                  # 스네어 대신 2·4박 림샷(아래)
            elif L == 2:
                kicks, snares = ([0, 6, 10] if variant else [0, 3, 8, 10]), [4, 12]
            elif L == 3:
                kicks, snares = ([0, 3, 6, 10] if variant == 0 else [0, 6, 8, 11, 14]), [4, 12]
            else:
                kicks, snares = ([0, 3, 6, 8, 10, 14] if variant == 0 else [0, 6, 8, 11, 13]), [4, 12]
            for p in kicks:                                  # 킥은 베이스에 덮이지 않게 조금 세게(84/70 -> 94/78, 2026-11-21)
                if p < fill_from:
                    D(36, p, 94 if p % 4 == 0 else 78)
            for p in snares:
                if p < fill_from:
                    D(38, p, 78)
                    if L >= 3:
                        D(39, p, 56)
            if L == 1:                                       # 단계 1: 2·4박 림샷(사이드스틱)으로 박이 느껴지게
                for p in (4, 12):
                    if p < fill_from:
                        D(37, p, 62, lag=0.006)
            if L >= 2:
                for p in ((7, 9, 15) if L >= 3 else (7, 15)):
                    if p < fill_from and prng.random() < 0.6:
                        D(38, p, 22)
            hstep = 2 if L == 1 else 1
            opens = (14,) if variant == 0 else (6, 14)
            for p in range(0, min(16, fill_from), hstep):
                base = 48 if p % 4 == 0 else (36 if p % 2 == 0 else 26)
                D(46 if (L >= 3 and p in opens) else 42, p, hat_vel(p, base))
            # 셰이커(마라카스 같은 소리)와 16분 뒷박 탬버린은 뺐다(2026-11-19 사용자 요청)
            if L >= 3 and gb % 2 == 1 and fill_from >= 16 and G.get("fills") != "sections":
                for p in (12.5, 13.5, 14.5, 15.5):           # 32분 하이햇 롤(fills="sections"면 안 씀)
                    D(42, p, 22 + 6 * (p - 12))

        # ---- 필인 / 빌드업 ----
        if build and L >= 1:
            for p in range(8, 16):                           # 스네어 롤 크레셴도
                D(38, p, 40 + 6 * (p - 8))
        elif fill_from < 16:
            toms = [50, 48, 47, 45, 43, 41]
            if genre == "jazz":
                fpos = list(range(fill_from, 16, 2))
            elif genre == "pop":
                fpos = list(range(fill_from, 14)) + [14, 14.5, 15, 15.5]   # 마지막 박은 32분
            else:
                fpos = list(range(fill_from, 16))
            for j, p in enumerate(fpos):
                pitch = 38 if (j % 2 == 0 and not big_end) else toms[min(j, len(toms) - 1)]
                D(pitch, p, 50 + 5 * j)

        # ================= 재즈 솔로 (최고 단계, 4마디씩 기타와 주고받기) =================
        if solo_bar:
            jazz_solo(t0, s16, cpcs, nroot_pc, seg_energy, step_at, fade)

        # ================= 멜로디 =================
        mel_cover, lead_on = 0.0, False                       # 이 마디에서 메인 멜로디가 울린 시간(초), 리드 유무
        mel_spans = []                                        # 메인 멜로디가 차지한 16분 칸 (시작, 끝)
        gtr_solo_bar = pl.get("section") == "K" and "gsolo" in P   # 간주: 멜로디 대신 기타 솔로
        if L >= 1 and role not in ("rest", "intro") and nst and not solo_bar and not gtr_solo_bar:
            ph = gb % 4
            is_break = gb in lead_breaks                      # 간주: 신스 리드 혼자 훅 리프
            use_hook = L >= 4 or role == "chorus" or is_break
            if use_hook:
                cellset, cont0, reg_shift = hook, contour_h, 5
            else:
                cellset, cont0, reg_shift = verse["dense" if L >= 3 else "sparse"], contour_v, 0
            if is_break:
                cell, shift, cont = cellset[gb % 2], 0, cont0
            elif L == 1 and ph in (1, 3):
                cell, shift, cont = [], 0, cont0
            elif ph == 0:
                cell, shift, cont = cellset[0], 0, cont0
            elif ph == 1:
                cell, shift, cont = cellset[0], (2 if seg_energy >= day_energy else -2), cont0
            elif ph == 2:
                cell, shift, cont = cellset[1], 1, [-c for c in cont0]
            elif gb in lick_bars:                             # 프레이즈 끝: 3박에서 멈추고 기타가 3·4박에 대답
                cell, shift, cont = [(0, 4), (4, 4)], 0, [0, -1]
            else:
                cell = [(0, 4), (6, 10)] if L >= 2 and role != "outro" else []
                shift, cont = 0, [0, -1]
            allowed_pcs = set(cpcs) | {s for s in scale_pcs
                                       if all(min((s - c) % 12, (c - s) % 12) >= 2 for c in cpcs)}
            allowed = [p for p in range(mlo, mhi + 1) if p % 12 in allowed_pcs]
            # 전위 화음의 베이스 음(예: E7/G#의 G#)은 멜로디 강박에서 겹치지 않게 뺌
            ctones = [p for p in allowed if p % 12 in cpcs and (p % 12 != bass_pc or bass_pc == root_pc)]
            target = mlo + reg * (mhi - mlo - 9) + shift * 2 + reg_shift
            if prev_mel is not None:
                target = 0.5 * target + 0.5 * prev_mel
            idx = allowed.index(nearest_in(ctones, target)) if ctones else len(allowed) // 2
            for j, (p16, d16) in enumerate(cell):
                if j > 0:
                    idx = int(np.clip(idx + cont[j % len(cont)], 0, len(allowed) - 1))
                pitch = allowed[idx]
                if (p16 % 8 == 0 or d16 >= 6 or j == len(cell) - 1) and ctones:
                    pitch = nearest_in(ctones, pitch)
                    idx = allowed.index(pitch)
                prev_mel = pitch
                st = step_at(p16)
                vel = (58 + 30 * amp01(st["amp"]) if st is not None else 66) * (0.8 + 0.06 * L)
                t_n, d_n = pos(t0, p16, s16), d16 * s16 * leg
                if is_break:
                    lead_on = True
                    add("lead", P["lead"], pitch if pitch <= 81 else pitch - 12, t_n, d_n, vel * fade)
                    continue
                mel_cover += d_n
                mel_spans.append((p16, p16 + d16))
                add("melody", P["melody"], pitch, t_n, d_n, vel * fade)
                if use_hook and "lead" in P:                   # 후렴: 신스 리드가 옥타브 위로 겹쳐 강조
                    lead_on = True                             # 단, A5(81)를 넘으면 '삐' 소리가 나서 같은 옥타브로
                    add("lead", P["lead"], pitch + 12 if pitch + 12 <= 81 else pitch, t_n, d_n, vel * 0.7 * fade)

        # ================= 간주 기타 솔로 (J-pop 구성의 K 섹션) =================
        # 오버드라이브 기타가 한 마디를 채우는 프레이즈. 4마디 단위로 오르는 아치(앞 두 마디 위로, 뒤 두 마디 아래로),
        # 박 첫 음은 코드 구성음, 마디 마지막 음은 다음 코드 구성음, 프레이즈 첫 음은 반음 아래에서 미끄러짐.
        if gtr_solo_bar:
            srng = np.random.default_rng(seed * 977 + gb)
            pent = {(tonic_at(gb) + x) % 12
                    for x in ((0, 2, 4, 7, 9) if scale_mode == "major" else (0, 3, 5, 7, 10))}
            pool = [p for p in range(62, 91) if p % 12 in pent | set(cpcs)]
            ct = [p for p in pool if p % 12 in cpcs]
            nct = [p for p in pool if p % 12 in ncpcs] or ct
            rhythms = [[2, 1, 1, 2, 2, 1, 1, 2, 4], [1, 1, 2, 1, 1, 2, 4, 2, 2], [3, 1, 2, 2, 1, 1, 2, 4],
                       [2, 2, 1, 1, 1, 1, 2, 2, 4], [1, 1, 1, 1, 2, 2, 2, 6]]
            durs = rhythms[int(srng.integers(len(rhythms)))]
            ph4 = pl.get("sec_j", 0) % 4
            direction = 1 if ph4 < 2 else -1
            cur = gtr_state.get("solo_p") or nearest_in(ct, 72)
            i = pool.index(nearest_in(pool, cur))
            t16 = 0
            for k_, d in enumerate(durs):
                if k_ > 0:
                    i = int(np.clip(i + direction * (1 if srng.random() < 0.65 else 2), 0, len(pool) - 1))
                    if i in (0, len(pool) - 1):
                        direction = -direction
                pitch = pool[i]
                if t16 % 4 == 0 and ct:
                    pitch = nearest_in(ct, pitch)
                if k_ == len(durs) - 1:
                    pitch = nearest_in(nct, pitch)
                i = pool.index(nearest_in(pool, pitch))
                st = pos(t0, t16, s16)
                if k_ == 0 and ph4 == 0:
                    add("gsolo", P["gsolo"], pitch - 1, st - 0.04, 0.04, 70, jitter=0)
                add("gsolo", P["gsolo"], pitch, st, d * s16 * 0.95, (84 if t16 % 4 == 0 else 74) * fade, jitter=0.003)
                t16 += d
            gtr_state["solo_p"] = pitch

        # ================= 기타 응답 릭: 멜로디가 쉬는 틈에 짧게 대답 =================
        # 멜로디가 비는 가장 긴 틈(16분 5칸 이상)에 4~6음 프레이즈. 리듬·방향·음은 매번 다르게
        # (펜타토닉 + 코드 구성음, 위/아래 번갈아), 마지막 음은 코드 구성음, 첫 음은 반쯤은 반음 아래에서 미끄러짐.
        # 두 마디에 한 번까지만, 리드 간주·인트로·아웃트로·멈춤에는 넣지 않는다.
        # pop(fills="sections"): 다음 마디에 변화가 있는 프레이즈 끝 마디(lick_bars)에서만 - 3·4박의 릭이
        # 다음 1박의 변화로 이어지게(프레이즈 중간에 불쑥 나오지 않게)
        lick_ok = (gb in lick_bars) if G.get("fills") == "sections" else (gb - gtr_state["lick"] >= 2)
        if ("gtr" in P and L >= 2 and role not in ("intro", "outro", "rest") and gb not in lead_breaks
                and lick_ok and not gtr_solo_bar):
            busy = np.zeros(16, bool)
            for a, b_ in mel_spans:
                busy[int(a):min(16, int(np.ceil(b_)))] = True
            g0, glen, run = 0, 0, None
            for p in range(17):
                if p < 16 and not busy[p]:
                    run = p if run is None else run
                elif run is not None:
                    if p - run > glen:
                        g0, glen = run, p - run
                    run = None
            if glen >= 5:
                lrng = np.random.default_rng(seed * 131 + gb)
                length = min(glen - 1, 8)
                tmpl = [t for t in ([1, 1, 2, 2], [2, 1, 1, 3], [1, 1, 1, 1, 2], [1, 2, 1, 3], [2, 2, 3],
                                    [1, 1, 3, 2], [1, 1, 2]) if sum(t) <= length]
                durs = tmpl[int(lrng.integers(len(tmpl)))]
                pent = {(tonic_at(gb) + x) % 12
                        for x in ((0, 2, 4, 7, 9) if scale_mode == "major" else (0, 3, 5, 7, 10))}
                pool = [p for p in range(60, 85) if p % 12 in pent | set(cpcs)]
                ct = [p for p in pool if p % 12 in cpcs]
                gtr_state["dir"] = direction = -gtr_state["dir"]
                i = pool.index(nearest_in(pool, (gtr_state["lick_p"] or 70) - direction * 3))
                t16 = g0 + 1
                pitch = pool[i]
                for k, d in enumerate(durs):
                    if k > 0:
                        i = int(np.clip(i + direction * (1 if lrng.random() < 0.7 else 2), 0, len(pool) - 1))
                    pitch = pool[i]
                    if k == len(durs) - 1 and ct:
                        pitch = nearest_in(ct, pitch)
                    st = pos(t0, t16, s16)
                    if k == 0 and lrng.random() < 0.5:
                        add("gtr", P["gtr"], pitch - 1, st - 0.035, 0.035, 50 * fade, jitter=0)
                    add("gtr", P["gtr"], pitch, st, d * s16 * 0.9, (78 if k == 0 else 70) * fade, jitter=0.003)
                    t16 += d
                gtr_state["lick"], gtr_state["lick_p"] = gb, pitch

        # ================= 에어: 메인 멜로디 위 빈 공간 채우기 =================
        # 메인 멜로디가 마디의 35% 이상 울리고, 그 위 고음역이 비어 있을 때(신스 리드가 없을 때)만
        # 반주 화음 위쪽 두 음을 길게 깐다. 신스 엔진에서 2옥타브 위 오실레이터 + 포먼트를 올린 얇은 소리로
        # 연주되어 멜로디·반주와 같이 울리며 위쪽을 채운다(SYNTH_PATCHES["air"]).
        # 멜로디가 없는 마디(인트로·멈춤·쉼)에 혼자 남으면 곡이 죽어서 넣지 않는다.
        air_here = (gb in air_phrase and mel_cover > 0) if air_phrase is not None else \
            (mel_cover >= 0.35 * 16 * s16 and role not in ("intro", "outro", "rest"))
        if "air" in P and air_here and not lead_on:
            for pitch in sorted(vc)[-2:]:
                add("air", P["air"], pitch, t0, 16 * s16 * 0.98, (40 + 4 * L) * fade, jitter=0)

        clock += 16 * s16
    bar_ctx["only"] = None

    # ---- 마무리 화음 (2마디) ----
    last_bpm = plan[-1]["bpm"]
    beat = 60.0 / last_bpm
    final = prog.get("final", "i" if mode == "minor" else "I")
    root_off, iv = chord_tones(final, mode, G["ext"])
    root_pc = (tonic_at(len(plan)) + root_off) % 12          # 転調했으면 새 키의 으뜸화음
    fpcs = [(root_pc + i) % 12 for i in iv]
    end_len = beat * 8
    vc = voice_chord(upper_of(fpcs, root_pc), prev_voicing, klo, khi)
    for j, pitch in enumerate(vc):
        add("keys", P["keys"], pitch, clock + j * 0.03, end_len, 58, jitter=0)
    add("bass", P["bass"], in_range(root_pc, blo, bhi, prev_bass), clock, end_len, 72, jitter=0)
    if "egtr" in P:                                           # 마지막 화음: 일렉 파워코드를 길게 울림
        er = in_range(root_pc, 40, 52, 46)
        for j, pitch in enumerate((er, er + 7, er + 12)):
            add("egtr", P["egtr"], pitch, clock + j * 0.012, end_len * 0.9, 70, jitter=0)
    add("melody", P["melody"], in_range(root_pc, mlo, mhi, prev_mel or (mlo + mhi) // 2),
        clock + beat * 0.5, end_len - beat * 0.5, 62, jitter=0)
    add("drums", 0, 49, clock, 2.0, 70, True, 0)
    add("drums", 0, 36, clock, 0.1, 70, True, 0)
    bar_starts.append((clock, last_bpm))
    clock += end_len

    # ---- 지속음(drone·vamp 스타일) ----
    if style in ("drone", "vamp"):
        spans = [(tonic, open_t or 0.0, mod_clock or clock)]  # 転調하면 지속음도 새 키로 바꿈(드럼 인트로 동안은 쉼)
        if mod_clock is not None:
            spans.append(((tonic + MOD_STEP) % 12, mod_clock, clock))
        for t_pc, a_, b_ in spans:
            d = 36 + ((t_pc - 36) % 12) + 12
            add("drone", P["drone"], d, a_, b_ - a_, 28, jitter=0)
            add("drone", P["drone"], d + 7, a_, b_ - a_, 20, jitter=0)

    # ---- 이어치기: 피아노·기타·베이스 음을 다음 음(다음 화음) 직전까지 늘림. 쉼이 긴 곳(max_gap 초과)은 그대로 ----
    if connect:
        import bisect
        for nm, max_gap in (("bass", 0.30), ("keys", 0.25), ("gtr", 0.25)):
            if nm not in insts or nm not in conn:
                continue
            ns = insts[nm].notes
            onsets = sorted({round(nt.start, 3) for nt in ns})
            for nt in ns:
                k = bisect.bisect_right(onsets, round(nt.start, 3) + 0.03)   # 같은 화음(롤 0.03초 안)은 건너뜀
                if k < len(onsets) and 0 < onsets[k] - nt.end <= max_gap:
                    nt.end = onsets[k] - 0.012

    # ---- MIDI 저장 (마디마다 템포가 바뀌는 템포 맵 포함) ----
    pm = pretty_midi.PrettyMIDI(initial_tempo=plan[0]["bpm"])
    res = pm.resolution
    scales, tick, last = [], 0, None
    for _, bpm_i in bar_starts:
        if bpm_i != last:
            scales.append((tick, 60.0 / (bpm_i * res)))
            last = bpm_i
        tick += 4 * res
    try:
        pm._tick_scales = scales
        pm._update_tick_to_time(tick + 16 * res)
    except Exception:
        pm = pretty_midi.PrettyMIDI(initial_tempo=plan[0]["bpm"])
    for name in ("keys", "pad", "gapfill", "arp", "mute", "gtr", "egtr", "gsolo", "brass", "bass", "melody", "lead",
                 "air", "solo", "drone", "drums"):
        if name in insts and insts[name].notes:
            pm.instruments.append(insts[name])
    pm.write(out_path)

    names = ["C", "C#", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B"]
    bpms = [pl["bpm"] for pl in plan]
    return {
        "genre": genre, "bpm": int(bpms[0]), "bpm_peak": int(max(bpms)), "bpm_end": int(bpms[-1]),
        "key": names[tonic] + (" minor" if mode == "minor" else " major")
               + (f" → {names[(tonic + MOD_STEP) % 12]} (転調)" if mod_clock is not None else ""),
        "key_pitch_class": int(tonic), "mode": mode, "style": style,
        "form": form_key, "form_name": FORMS[form_key]["name"] if form_key else None, "form_why": form_why,
        "intro": F["intro"] if F else None, "intro_why": intro_why,
        "pickup_bars": pickup_bars,                               # 곡 1마디 앞의 드럼 카운트인 마디 수(MIDI 마디 = 곡 마디 + 이것)
        "progression": prog["name"], "chords": chords, "roles": roles,
        "bars_per_segment": bars_per_seg, "song_length_sec": round(clock, 1),
        "levels": "".join(str(pl["level"]) for pl in plan),
        "bar_chords": bar_chords, "chorus_royal_road": chorus_used or None,
        "harmony_lines": harmony_lines, "marusa": marusa, "intro_random": intro_random,
        "comp": comp, "comp_name": COMP_KO.get(comp, comp),
        "chorus_prog": (intro_random or {}).get("chorus"), "pre_prog": (intro_random or {}).get("prechorus"),
        "sections": [{"bar": s, "bars": n, "kind": kind, "sabi": bool(plan[s].get("sabi")),
                      "mod": bool(plan[s].get("mod"))} for kind, s, n in _blocks],
    }


def compose(seg_df, steps, day, prog, style, seed, out_path, cfg=CONFIG, genre="lofi", form="auto"):
    try:
        import pretty_midi  # noqa: F401
    except ImportError:
        raise SystemExit("pretty_midi가 없습니다: pip install -r requirements.txt")
    from .newgenres import engine as _ng                       # 새 장르(앰비언트·밤 시티팝·보사노바·DnB·풍악)
    if _ng.is_new(genre):
        return _ng.compose_new(seg_df, steps, day, seed, out_path, genre, cfg, form)
    return compose_genre(seg_df, steps, day, prog, style, seed, out_path, genre, cfg, form)
