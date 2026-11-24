"""주간·월간 작품 만들기.

주간 작품(week)
  00 주간 테마곡: 월~일 7일이 곡의 흐름. 하루 = 구간 하나(걷지 않은 날은 쉬어 가는 부분)
  01~07 요일 트랙: 걸은 날마다 한 곡(그날 기록들의 구간을 이어 붙여서)
  -> 테마곡과 요일 트랙이 모두 같은 주간 시드를 써서 같은 조·같은 모티프(한 장의 앨범처럼 이어짐).
     요일마다 진행·구성·에너지·템포는 그날 걸음으로 달라진다.
월간 작품(month)
  00 월간 테마곡: 1주차~5주차가 곡의 흐름. 주차 = 구간 하나
  01~05 주차 테마곡: 주차마다 한 곡(그 주차의 날짜 = 구간). 주차마다 자기 시드(주차마다 다른 조)
"""
import contextlib
import io
import json
import os
from concurrent.futures import ProcessPoolExecutor

import numpy as np

from .music_link import CONFIG, wm
from . import periods as P

THEME_SEC = {"week": 210.0, "month": 300.0, "chunk": 180.0, "day": 120.0}   # lofi·jazz 목표 길이(pop은 곡 구성이 정함)


def assign_pop(jobs, seed=0):
    """앨범 안의 pop 곡마다 반주 방식·후렴·B메로 진행을 돌아가며 나눠 준다(같은 앨범에서 겹치지 않게, 2026-11-24).
    주간·월간은 테마곡과 요일·주차 곡이 같은 시드를 써서 그대로 두면 모두 같은 반주·진행이 된다."""
    import random
    rr = random.Random(int(seed))
    comps = list(wm.COMP_STYLES)
    rr.shuffle(comps)
    off_c, off_p = rr.randrange(len(wm.CHORUS_POOL)), rr.randrange(4)
    starts = list(wm.SOLO_STARTS)                       # 시작 악기도 곡마다 돌림(2026-11-24, 같은 주 시드라 모두 같던 것)
    rr.shuffle(starts)
    pops = [j for j in sorted(jobs, key=lambda j: (j.get("order", j["no"]), j["no"])) if j["genre"] == "pop"]
    for k, j in enumerate(pops):
        j["pop"] = {"pop_comp": comps[k % len(comps)], "pop_chorus": off_c + k, "pop_pre": off_p + k,
                    "pop_intro": starts[k % len(starts)]}
    return jobs


def plan_jobs(kind, unit, genres, out_dir, with_tracks=True):
    jobs = []
    seed = P.unit_seed(unit)
    for g in genres:
        if kind == "week":
            jobs.append(dict(no=0, name=f"00_주간테마_{unit['id'][5:]}_{g}", unit=unit, seed=seed, genre=g,
                             sec=THEME_SEC["week"], what="주간 테마곡(월~일 = 곡의 흐름)"))
            if with_tracks:
                for i, c in enumerate(unit["children"]):
                    if c["walked"]:
                        jobs.append(dict(no=i + 1, name=f"{i + 1:02d}_{P.WEEKDAYS[i]}_{c['date'][5:]}_{g}", unit=c,
                                         seed=seed, genre=g, sec=THEME_SEC["day"],
                                         what=f"{c['title']} 하루(주간 시드: 같은 조·모티프)"))
        else:
            jobs.append(dict(no=0, name=f"00_월간테마_{unit['id'][6:]}_{g}", unit=unit, seed=seed, genre=g,
                             sec=THEME_SEC["month"], what="월간 테마곡(1주차~ = 곡의 흐름)"))
            if with_tracks:
                for i, c in enumerate(unit["children"]):
                    if c["walked"]:
                        d0, d1 = c["dates"][0][5:], c["dates"][-1][5:]
                        jobs.append(dict(no=i + 1, name=f"{i + 1:02d}_{i + 1}주차_{d0}~{d1}_{g}", unit=c,
                                         seed=P.unit_seed(c), genre=g, sec=THEME_SEC["chunk"],
                                         what=f"{c['title']} 주차 테마곡(그 주차 날짜 = 곡의 흐름)"))
    for j in jobs:
        j["mid"] = os.path.join(out_dir, j["name"] + ".mid")
    return jobs


def run_job(job, audio=True):
    """작곡(music의 compose) + 소리 만들기(render_audio). 다른 프로세스에서 돌 수 있게 모듈 함수로."""
    seg_df, steps, day = P.composer_input(job["unit"])
    seed = int(job["seed"])
    prog, top3 = wm.choose_progression(day["mood"], seed)
    style = wm.pick_style(day["variability"], CONFIG)
    cfg = dict(CONFIG, target_song_sec=job["sec"], intro_seed=seed % 1_000_000, intro_mode=None, **(job.get("pop") or {}))
    log = io.StringIO()
    with contextlib.redirect_stdout(log):
        song = wm.compose(seg_df, steps, day, prog, style, seed, job["mid"], cfg, genre=job["genre"], form="auto")
        made = wm.render_audio(job["mid"], mp3=True, genre=job["genre"]) if audio else []
    keep = ("genre", "bpm", "bpm_peak", "key", "form", "form_name", "intro", "progression", "chords", "roles",
            "bars_per_segment", "song_length_sec", "levels", "pickup_bars", "comp", "comp_name", "chorus_prog", "pre_prog")
    return {"no": job["no"], "name": job["name"], "what": job["what"], "genre": job["genre"], "seed": seed,
            "style": style, "candidates": top3, "song": {k: song.get(k) for k in keep},
            "mp3": next((m for m in made if m.endswith(".mp3")), None), "mid": job["mid"],
            "segments": [r.get("title") for r in (job["unit"].get("children") or [])] or None}


def run_jobs(jobs, audio=True, workers=4, say=print):
    out = []
    if workers <= 1 or len(jobs) <= 1:
        for j in jobs:
            out.append(run_job(j, audio))
            say(f"[작곡] {j['name']} OK")
        return out
    with ProcessPoolExecutor(max_workers=workers) as ex:
        futs = [(j, ex.submit(run_job, j, audio)) for j in jobs]
        for j, f in futs:
            out.append(f.result())
            say(f"[작곡] {j['name']} OK")
    return out


# ---------------------------------------------------------------------------
# 그래프와 목록
# ---------------------------------------------------------------------------
def chart(kind, unit, path):
    """날짜별 걸음 수(막대, 색 = 에너지)와 분당 걸음(선). 월간은 주차 경계를 띠로 표시."""
    import matplotlib
    matplotlib.use("Agg")
    import matplotlib.pyplot as plt
    from matplotlib import font_manager
    have = {f.name for f in font_manager.fontManager.ttflist}
    plt.rcParams["font.family"] = next((f for f in ("Malgun Gothic", "AppleGothic", "NanumGothic") if f in have),
                                       "sans-serif")
    plt.rcParams["axes.unicode_minus"] = False
    days = unit["children"] if kind == "week" else [d for c in unit["children"] for d in c["children"]]
    x = np.arange(len(days))
    steps = [d["day"]["steps"] for d in days]
    energy = [d["day"]["energy"] if d["walked"] else 0.0 for d in days]
    cad = [d["day"]["mean_cadence"] if d["walked"] else np.nan for d in days]
    fig, ax = plt.subplots(figsize=(11 if kind == "month" else 8, 4.2), dpi=130)
    cmap = plt.get_cmap("viridis")
    ax.bar(x, steps, color=[cmap(e) if s else "#dddddd" for e, s in zip(energy, steps)], width=0.75)
    ax.set_ylabel("걸음 수")
    labels = [f"{d['title']}" for d in days] if kind == "week" else [f"{int(d['date'][8:])}" for d in days]
    ax.set_xticks(x)
    ax.set_xticklabels(labels, fontsize=8)
    if kind == "month":
        pos = 0
        for n, c in enumerate(unit["children"]):
            k = len(c["children"])
            if n % 2 == 0:
                ax.axvspan(pos - 0.5, pos + k - 0.5, color="#f2f2f2", zorder=0)
            ax.text(pos + k / 2 - 0.5, max(steps or [1]) * 1.02, f"{n + 1}주차", ha="center", fontsize=9)
            pos += k
    ax2 = ax.twinx()
    ax2.plot(x, cad, "o-", color="#d9534f", ms=4, lw=1.4)
    ax2.set_ylabel("분당 걸음", color="#d9534f")
    ax.set_title(f"{unit['title']} 걸음 (막대 색 = 에너지, 회색 = 걷지 않은 날)", fontsize=11)
    fig.tight_layout()
    fig.savefig(path)
    plt.close(fig)


def _mmss(sec):
    return f"{int(sec // 60)}:{int(sec % 60):02d}"


def write_docs(kind, unit, results, out_dir, source):
    """작품 설명(작품.md), 재생목록(.m3u), 요약(summary.json)."""
    d = unit["day"]
    days = unit["children"] if kind == "week" else [x for c in unit["children"] for x in c["children"]]
    walked = [x for x in days if x["walked"]]
    L = [f"# {'주간' if kind == 'week' else '월간'} 걸음 작품: {unit['title']}", ""]
    L.append(f"데이터: {source}")
    L.append("")
    L.append("## 기간 요약")
    L.append("")
    L.append("| 걸은 날 | 기록 | 걸음 | 걸은 시간 | 평균 분당 걸음 | 거리 | 에너지(평균) | 변동성 |")
    L.append("| --- | --- | --- | --- | --- | --- | --- | --- |")
    L.append(f"| {len(walked)}/{len(days)}일 | {sum(len(x['recordings']) for x in days)}개 | {d['steps']:,} | "
             f"{d['duration_sec'] / 60:.0f}분 | {d['mean_cadence']} | {d['total_dist_m'] / 1000:.1f}km | "
             f"{d['energy']} | {d['variability']} |")
    L.append("")
    L.append("성격 점수(진행 고르기에 쓰임): " + ", ".join(f"{k} {v}" for k, v in d["mood"].items()))
    L.append("")
    L.append("![걸음 그래프](걸음그래프.png)")
    L.append("")
    L.append("## 날짜별 기록")
    L.append("")
    L.append("| 날짜 | 기록(시작) | 걸음 | 걸은 시간 | 분당 걸음 | 거리 | 에너지 |" + (" 주차 |" if kind == "month" else ""))
    L.append("| --- | --- | --- | --- | --- | --- | --- |" + (" --- |" if kind == "month" else ""))
    for x in days:
        dd = x["day"]
        wk = ""
        if kind == "month":
            wk = next(f" {n + 1}주차 |" for n, c in enumerate(unit["children"]) if x in c["children"])
        if x["walked"]:
            L.append(f"| {x['title']} | {len(x['recordings'])}개({', '.join(x['starts'])}) | {dd['steps']:,} | "
                     f"{dd['duration_sec'] / 60:.0f}분 | {dd['mean_cadence']} | {dd['total_dist_m'] / 1000:.2f}km | "
                     f"{dd['energy']} |{wk}")
        else:
            L.append(f"| {x['title']} | - | 0 | - | - | - | 쉼 |{wk}")
    L.append("")
    L.append("## 트랙")
    L.append("")
    L.append("| 번호 | 파일 | 무엇 | 장르·구성 | 조 | 템포 | 길이 | 진행 |")
    L.append("| --- | --- | --- | --- | --- | --- | --- | --- |")
    for r in sorted(results, key=lambda r: (r["genre"], r["no"])):
        s = r["song"]
        form = s.get("form_name") or s.get("form") or r["style"]
        L.append(f"| {r['no']:02d} | {os.path.basename(r['mp3'] or r['mid'])} | {r['what']} | {r['genre']} {form} | "
                 f"{s['key']} | {s['bpm']}→{s['bpm_peak']} | {_mmss(s['song_length_sec'])} | {s['progression']} |")
    themes = [r for r in results if r["no"] == 0]
    for r in themes:
        segs, bars = r["segments"], r["song"]["bars_per_segment"]
        if segs and bars and len(segs) == len(bars):
            L.append("")
            L.append(f"**{r['name']}의 마디 배분**(구간 = {'하루' if kind == 'week' else '주차'}, 걸음이 많을수록 마디가 많음): "
                     + " · ".join(f"{t} {b}마디" for t, b in zip(segs, bars)))
    L.append("")
    L.append("## 만드는 방식")
    L.append("")
    if kind == "week":
        L.append("- 주간 테마곡은 월요일부터 일요일까지 하루 하나를 구간 하나로 놓고 하루 작곡 엔진(music)으로 만든다. "
                 "걸음이 많은 날일수록 마디가 많고, 그날 에너지와 분당 걸음이 편곡 단계와 템포를 정한다. 걷지 않은 날은 쉬어 가는 부분이 된다.")
        L.append("- 요일 트랙은 그날 기록들의 구간을 시간 순으로 이어 붙여 한 곡으로 만든다. "
                 "모든 트랙이 같은 주간 시드를 써서 조와 모티프가 같고, 진행·구성·템포는 그날 걸음으로 달라진다.")
    else:
        L.append("- 월간 테마곡은 1~7일, 8~14일 ... 7일씩 나눈 주차 하나를 구간 하나로 놓고 만든다.")
        L.append("- 주차 테마곡은 그 주차의 날짜 하나를 구간 하나로 놓고 만든다. 주차마다 자기 시드를 써서 조가 다르다.")
    open(os.path.join(out_dir, "작품.md"), "w", encoding="utf-8").write("\n".join(L) + "\n")
    m3u = ["#EXTM3U"] + [os.path.abspath(r["mp3"]) for r in sorted(results, key=lambda r: (r["genre"], r["no"]))
                         if r["mp3"]]
    open(os.path.join(out_dir, "재생목록.m3u"), "w", encoding="utf-8-sig").write("\r\n".join(m3u) + "\r\n")

    def strip(u):
        return {k: (v if k != "children" else [strip(c) for c in v]) for k, v in u.items() if k not in ("amps",)}
    json.dump({"kind": kind, "unit": strip(unit), "tracks": results}, open(os.path.join(out_dir, "summary.json"), "w",
              encoding="utf-8"), ensure_ascii=False, indent=1, default=str)
