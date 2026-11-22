"""곡 구조: 구간별 마디 배분, 곡 구성 고르기, 4마디 격자(phrase_grid), 마디별 단계·템포(plan_bars)

(walk_music.py를 역할별로 나눈 모듈. 다른 모듈에서 쓰는 이름은 아래 import에 모여 있다.)
"""
import numpy as np
import pandas as pd

from .config import CONFIG
from .forms import INTRO_STAGES
from .harmony import JAZZY_PROGS
from .voicing import smoothstep

# ----------------------------------------------------------------------------
# 6. 작곡
# ----------------------------------------------------------------------------
def pick_style(variability, cfg=CONFIG):
    if variability >= cfg["style_variability_high"]:
        return "highlight"       # 변화 큼: 코드 진행 + 하이라이트 구조
    if variability < cfg["style_variability_low"]:
        return "vamp"       # 변화 작음: 원코드 밀기 + 지속음, 변화는 질감으로
    return "drone"          # 중간: 코드 진행 + 지속음


def nearest_in(pitches, target):
    return min(pitches, key=lambda p: abs(p - target))


def allocate_bars(weights, target_bars, bmin, bmax):
    """
    구간별 마디 수 배분. 가중치(걸음 수)에 비례하되 [bmin, bmax] 범위를 지키고 합이 목표가 되게.
    목표를 채울 수 없으면 상한을 자동으로 늘린다(예전 버전에서 곡이 80초로 짧아지던 문제).
    """
    w = np.maximum(np.asarray(weights, float), 0) + 1e-6
    n = len(w)
    target = max(int(target_bars), n * bmin)

    def fill(cap):
        alloc = np.zeros(n)
        fixed = np.zeros(n, bool)
        for _ in range(n + 1):
            free = ~fixed
            if not free.any():
                break
            rem = target - alloc[fixed].sum()
            alloc[free] = rem * w[free] / w[free].sum()
            lo = free & (alloc < bmin)
            hi = free & (alloc > cap)
            if not (lo.any() or hi.any()):
                break
            alloc[lo], alloc[hi] = bmin, cap
            fixed |= lo | hi
        base = np.clip(np.floor(alloc + 1e-9).astype(int), bmin, cap)
        short = target - int(base.sum())
        for i in np.argsort(-(alloc - np.floor(alloc + 1e-9))):
            if short <= 0:
                break
            if base[i] < cap:
                base[i] += 1
                short -= 1
        return base

    cap = bmax
    base = fill(cap)
    while base.sum() < target and cap < target:   # 상한에 막혀 목표를 못 채우면 상한을 늘림
        cap += 1
        base = fill(cap)
    return [int(x) for x in base]


def plan_structure(seg_df, style, bar, cfg=CONFIG):
    """구간별 마디 수(하루를 목표 길이로 압축)와 구조 역할(intro/verse/chorus/rest/outro)."""
    n_seg = len(seg_df)
    target_bars = max(8, int(round(cfg["target_song_sec"] / bar)) - 1)   # -1: 마무리 마디 몫
    bmin, bmax = cfg["bars_per_segment"]
    bars_per_seg = allocate_bars(seg_df["steps"].to_numpy(), target_bars, bmin, bmax)

    kinds = seg_df["kind"].tolist()
    roles = ["verse"] * n_seg
    if n_seg >= 1:
        roles[0] = "intro"
    if n_seg >= 2:
        roles[-1] = "outro"
    if style == "highlight" and n_seg >= 3:
        mid = [i for i in range(1, n_seg - 1) if kinds[i] == "walk"]
        if mid:
            peak = max(mid, key=lambda i: seg_df.loc[i, "energy"])
            roles[peak] = "chorus"                    # 에너지 최고 구간 = 하이라이트
            if peak - 1 >= 1 and kinds[peak - 1] == "walk":
                roles[peak - 1] = "prechorus"
    for i in range(1, n_seg - 1):
        if kinds[i] == "stop":
            roles[i] = "rest"                         # 멈춘 구간 = 쉬어 가는 부분
    return bars_per_seg, roles




def choose_form(day, prog, style):
    """걸음 데이터로 곡 구성을 고른다. 반환: (구성 키, 이유)."""
    if day["mean_cadence"] >= 150 or day["energy"] >= 0.8:
        return "rock", "뛴 기록(케이던스 150 이상 또는 에너지 0.8 이상)이라 サビ로 시작해 기타 솔로와 転調로 밀어붙임"
    if prog["name"] in JAZZY_PROGS:
        return "jpop", "재즈풍 진행이라 C메로와 転調가 있는 J-pop 정석 구성"
    if day["variability"] >= 0.6:
        return "sabi", "걸음 기복이 커서(변동성 0.6 이상) 후렴으로 터뜨리고 힘을 뺐다가 다시 쌓는 구성"
    return "basic", "기복이 크지 않아 기본 구성"


def phrase_grid(plan, head_n=4, tail_n=4):
    """
    pop 곡 구성용 4마디 격자(2026-11-21). 인트로는 0 또는 head_n마디, 아웃트로는 0 또는 tail_n마디,
    그 사이는 4의 배수 마디로 맞춘다. 모자라면 걸음 구간 순서를 지키며 고르게 한 마디씩 더 쓰고,
    남으면 고르게 덜어 낸다. 그래야 섹션 경계·단계 변화·템포 변화가 모두 4마디 프레이즈의 1박에 온다
    (예전에는 17마디 A메로처럼 4로 안 나눠지는 섹션 때문에 뒤가 전부 1~3마디씩 밀렸다).
    ej/en = 인트로·아웃트로 안에서의 순서와 길이(같은 마디를 두 번 쓰면 b가 겹치므로 따로 둠).
    """
    head = [pl for pl in plan if pl["role"] == "intro"]
    tail = [pl for pl in plan if pl["role"] == "outro"]
    mid = [pl for pl in plan if pl["role"] not in ("intro", "outro")]

    def fit(group, n, at_end):
        if not group:
            return []
        if len(group) >= n:
            return group[-n:] if at_end else group[:n]
        extra = [dict(group[-1] if at_end else group[0]) for _ in range(n - len(group))]
        return group + extra if at_end else extra + group
    head, tail = fit(head, head_n, False), fit(tail, tail_n, True)
    for grp in (head, tail):
        for j, pl in enumerate(grp):
            pl["ej"], pl["en"] = j, len(grp)
    if mid:
        m4 = max(4, int(round(len(mid) / 4)) * 4)
        if m4 != len(mid):
            idx = np.linspace(0, len(mid) - 1, m4).round().astype(int)
            mid = [dict(mid[i]) for i in idx]
    return head + mid + tail


def plan_bars(seg_df, roles, bars_per_seg, day, base_bpm, G, F=None):
    """
    마디마다 편곡 단계(0~4)와 템포를 정한다.
    단계는 노래 형식 틀을 따른다(F가 없으면 예전 형식: 인트로 - 벌스 - 코러스 - 벌스 - 코러스 - 브레이크다운 - 코러스).
      벌스(V): 앞 절반 2, 뒤 절반 3(쌓아 올리기)   코러스(C): 4   브레이크다운(B): 앞 절반 1, 뒤 절반 2
      pop은 F(FORMS의 곡 구성)를 받아 A0/P/K/D/C+ 섹션과 サビ 시작 인트로를 쓴다.
    걸음 데이터는 여기에 얹힌다: 구간 에너지가 하루 평균보다 높으면 +1, 낮으면 -1(형식 범위 안에서),
    뛴 구간(chorus 역할)은 4, 멈춘 구간(rest)은 1.
    F가 있으면(pop) 모든 변화를 4마디 프레이즈 단위로 맞춘다(phrase_grid): 섹션 길이는 4의 배수,
    섹션 안 단계 변화·걸음 에너지 ±1·뛴/멈춘 구간·템포는 4마디 묶음마다 한 번만 바뀐다.
    """
    plan = []
    for k, nb in enumerate(bars_per_seg):
        for b in range(nb):
            plan.append({"k": k, "b": b, "nb": nb, "role": roles[k]})
    # 구간이 적은 짧은 기록은 첫/마지막 구간이 통째로 인트로·아웃트로가 되어 수십 마디가 비므로,
    # 인트로는 앞 4마디, 아웃트로는 뒤 4마디만 남기고 나머지는 벌스로 돌린다.
    edge = 4
    for pl in plan:
        if pl["role"] == "intro" and pl["b"] >= edge:
            pl["role"] = "verse"
        elif pl["role"] == "outro" and pl["b"] < pl["nb"] - edge:
            pl["role"] = "verse"
    # 4마디 격자: pop(F)과 grid 장르(lofi·jazz, 2026-11-21 사용자 요청으로 확대)
    grid = bool(F) or bool(G.get("grid"))
    intro_kind = F.get("intro", "normal") if F else "normal"
    if grid:
        # 기본 인트로는 화음 4마디 -> 하이햇이 들어오는 4마디(하이햇이 3번째 마디가 아니라 새 프레이즈 1박에 들어옴)
        # 드럼 인트로는 드럼 4 -> +기타 4 -> 전원 4(12마디), サビ 시작은 4마디
        head_n = 4 * (len(INTRO_STAGES[intro_kind]) + 1) if intro_kind in INTRO_STAGES else \
            {"normal": 8, "sabi": 4}.get(intro_kind, 8)
        plan = phrase_grid(plan, head_n=head_n)
    total = len(plan)
    mean_e = float(day["energy"])
    mean_cad = float(day["mean_cadence"])
    if F and F.get("intro") == "sabi":                  # サビ 시작: 첫 4마디를 후렴 훅으로
        for pl in plan[:edge]:
            pl["role"], pl["sabi"] = "chorus", True

    # 형식 틀: 인트로/아웃트로(와 サビ 시작 마디) 사이 마디에 섹션을 배치
    mid = [i for i, pl in enumerate(plan) if pl["role"] not in ("intro", "outro") and not pl.get("sabi")]
    form = [("V", 1.2), ("C", 1.0), ("V", 1.0), ("C", 1.0), ("B", 0.8), ("C", 1.2)]
    if len(mid) < 24:
        form = [("V", 1.0), ("C", 1.0), ("B", 0.6), ("C", 1.0)]
    if F:
        form = F["sections"]
    elif not G.get("breakdown", True):
        # 중후반 브레이크다운(곡을 낮게 깔고 악기를 하나씩 다시 쌓는 구간) 없이: 벌스-후렴-벌스-긴 마지막 후렴
        form = [("V", 1.2), ("C", 1.0), ("V", 1.0), ("C", 1.4)] if len(mid) >= 24 else \
               [("V", 1.0), ("C", 1.0), ("V", 0.6), ("C", 1.0)]
    wsum = sum(w for _, w in form)
    edges = np.round(np.cumsum([0] + [w / wsum * len(mid) for _, w in form])).astype(int)
    if grid:
        # 섹션 길이를 4마디 단위로 나눔(최대 나머지 방식), 섹션마다 최소 4마디
        units = len(mid) // 4
        ideal = np.array([w / wsum * units for _, w in form])
        cnt = np.floor(ideal).astype(int)
        if units >= len(form):
            cnt = np.maximum(cnt, 1)
        while cnt.sum() > units:
            j = max((i for i in range(len(cnt)) if cnt[i] > 1), key=lambda i: cnt[i] - ideal[i])
            cnt[j] -= 1
        while cnt.sum() < units:
            cnt[int(np.argmax(ideal - cnt))] += 1
        edges = np.cumsum([0] + [4 * c for c in cnt])
    orig_role = [pl["role"] for pl in plan]
    section = {}
    for (name, _), a, c in zip(form, edges[:-1], edges[1:]):
        for j, i in enumerate(mid[a:c]):
            section[i] = (name, j, c - a)
    limits = {"V": (1, 3), "C": (3, 4), "B": (1, 2), "A0": (1, 2), "P": (2, 3), "K": (3, 3), "D": (2, 3),
              "C+": (3, 4)}

    ema = None
    for i, pl in enumerate(plan):
        p = i / max(total - 1, 1)
        e = float(seg_df.loc[pl["k"], "energy"])
        role, b, nb = pl["role"], pl["b"], pl["nb"]
        if pl.get("sabi"):
            level = 4
            pl["section"], pl["sec_j"], pl["sec_n"] = "C", i, edge
        elif role == "intro" and intro_kind in INTRO_STAGES and "ej" in pl:
            # 한 악기씩 시작하는 인트로(2026-11-21)
            #   drums : 드럼만 4마디 -> 기타(클린 스탭 + 오버드라이브 파워코드)가 들어오는 4마디
            #   guitar: 기타만 4마디(클린 스탭 + 16분 아르페지오) -> 드럼·베이스가 들어오는 4마디
            # -> 전원이 들어와 신스 리드가 훅 리프를 치는 4마디. 단계와 악기는 4마디 프레이즈 1박에서만 바뀐다.
            ej = pl["ej"]
            pl["opening"] = intro_kind
            n_st = 4 * len(INTRO_STAGES[intro_kind])
            if ej < n_st:
                level, pl["only"] = INTRO_STAGES[intro_kind][ej // 4]
                pl["section"] = "intro"
            else:
                level, pl["role"], pl["section"] = 4, "verse", "I"   # 인트로 훅: 전원 + 리드 훅(멜로디 대신)
                pl["sec_j"], pl["sec_n"] = ej - n_st, pl["en"] - n_st
        elif role == "intro":
            if grid:                                      # 화음만 -> (새 프레이즈 1박에) 하이햇 합류
                level = 0 if pl["ej"] < max(1, pl["en"] // 2) else 1
            else:
                ni = min(nb, edge)
                level = 0 if b < max(1, ni // 2) else 1
            pl["section"] = "intro"
        elif role == "outro":
            no = min(nb, edge)
            # 격자: 아웃트로 4마디는 같은 단계로 두고 음량만 줄임(마디마다 악기가 빠지면 프레이즈 중간에 변화가 생김)
            level = 2 if grid else int(round(3 * (1 - (b - (nb - no)) / max(no, 1))))
            pl["section"] = "outro"
        else:
            name, j, n = section[i]
            if grid:
                # 섹션 안 단계 변화도 4마디 경계에서만: 앞쪽 4마디 묶음들 / 뒤쪽 묶음들
                split = 4 * max(1, int(round(n / 8))) if n >= 8 else n
                base = {"V": 2 if j < split else 3, "C": 4, "A0": 1 if j < split else 2, "B": 1 if j < split else 2,
                        "P": 2 if (n >= 8 and j < 4) else 3, "K": 3, "D": 2 if j < split else 3, "C+": 4}[name]
                grp = range(i - j % 4, i - j % 4 + 4)          # 이 마디가 속한 4마디 프레이즈
                e = float(np.mean([seg_df.loc[plan[x]["k"], "energy"] for x in grp]))
            else:
                base = {"V": 2 if j < n / 2 else 3, "C": 4, "B": 1 if j < n / 2 else 2,
                        "A0": 1 if j < n / 2 else 2, "P": 2 if j < n / 3 else 3, "K": 3,
                        "D": 2 if j < n / 2 else 3, "C+": 4}[name]
            off = 1 if e > mean_e + 0.12 else (-1 if e < mean_e - 0.12 else 0)
            lo, hi = limits[name]
            level = int(np.clip(base + off, lo, hi))
            if F:
                # 곡 구성(FORMS)을 쓸 때는 구성이 흐름을 이끈다: 뛴 구간은 그 섹션 안에서 단계만 +1,
                # 멈춘 구간은 A메로에서만 쉬어 가고(후렴·B메로·간주·C메로는 끊지 않음).
                # 둘 다 4마디 프레이즈의 절반 넘게 차지할 때만, 프레이즈 전체에 적용
                g_roles = [orig_role[x] for x in grp]
                if g_roles.count("chorus") * 2 > len(g_roles):
                    level = int(np.clip(level + 1, lo, hi))
                if g_roles.count("rest") * 2 > len(g_roles) and name in ("V", "A0"):
                    level, pl["role"] = 1, "rest"
                elif role in ("chorus", "rest"):
                    pl["role"] = "verse"
            elif grid:
                # lofi·jazz 격자: 뛴 구간 = 단계 4, 멈춘 구간 = 단계 1도 4마디 프레이즈의 절반 넘게 차지할 때만,
                # 그 프레이즈 전체에 적용(프레이즈 중간에 갑자기 터지거나 멈추지 않게)
                g_roles = [orig_role[x] for x in grp]
                if g_roles.count("chorus") * 2 > len(g_roles):
                    level, pl["role"] = 4, "chorus"
                elif g_roles.count("rest") * 2 > len(g_roles):
                    level, pl["role"] = 1, "rest"
                elif role in ("chorus", "rest"):
                    pl["role"] = "verse"
            elif role == "chorus":
                level = 4
            elif role == "rest":
                level = 1
            if name == "C+":                                 # 転調 후렴: 후렴으로 취급 + 키 표시
                name, pl["mod"] = "C", True
            pl["section"], pl["sec_j"], pl["sec_n"] = name, j, n
        pl["level"] = level

        hold = bool(G.get("tempo_hold"))
        target = base_bpm * (1 + G["tempo_push"] * smoothstep(0.05, 0.75, p))
        cad = seg_df.loc[pl["k"], "cadence"]
        if G["tempo_push"] > 0 and cad is not None and not pd.isna(cad):
            f = (float(cad) / mean_cad) ** G.get("cadence_follow", 0.3)   # 빨리 걸은 구간은 조금 더 빠르게
            target *= max(f, 1.0) if hold else f              # hold면 느리게 걸은 구간도 늦추지 않음
        if role == "outro" and b >= nb - 2 and G["tempo_push"] > 0 and not hold:
            target *= 0.94                                    # 마지막 두 마디는 살짝 늦춤
        ema = target if ema is None else ema + 0.35 * (target - ema)
        bpm = float(np.clip(round(ema), G["bpm_range"][0], G["bpm_max"]))
        if hold and i > 0:
            bpm = max(bpm, plan[i - 1]["bpm"])                # 한 번 올라간 템포는 내려가지 않음
        pl["bpm"] = bpm
    if grid:
        # 템포도 4마디 프레이즈마다 한 번만 바꿈(프레이즈 평균, hold면 계속 오르기만 함).
        # pk = 프레이즈를 대표하는 걸음 구간(가장 많은 마디가 속한 구간): 세기·음역은 이 구간으로 정해
        # 프레이즈 중간에 걸음 구간이 바뀌어도 소리가 갑자기 달라지지 않게 한다.
        bpms = [pl["bpm"] for pl in plan]
        for i, pl in enumerate(plan):
            g = range(i - i % 4, min(i - i % 4 + 4, total))
            pl["bpm"] = float(round(np.mean([bpms[x] for x in g])))
            ks = [plan[x]["k"] for x in g]
            pl["pk"] = max(set(ks), key=ks.count)
    # 転調: 마지막 サビ 바로 앞 마디(새 키의 딸림화음)부터 끝까지 키를 MOD_STEP 반음 올림
    first_mod = next((i for i, pl in enumerate(plan) if pl.get("mod")), None)
    if first_mod is not None:
        for pl in plan[max(first_mod - 1, 0):]:
            pl["mod"] = True
    return plan
