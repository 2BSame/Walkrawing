"""pop 곡의 '박/프레이즈 어긋남' 측정.
사용: python beat_audit.py <결과폴더> [기록...]  -> 기록 x 구성마다 MIDI만 만들고 지표를 표로."""
import sys, os, io, json, contextlib
sys.stdout.reconfigure(encoding="utf-8")
import numpy as np, pretty_midi
sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
os.chdir(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
import walk_music as wm

out_root = sys.argv[1]
GENRE = "pop"
if len(sys.argv) > 2 and sys.argv[2].startswith("--genre="):
    GENRE = sys.argv.pop(2).split("=", 1)[1]
if len(sys.argv) > 2 and sys.argv[2] == "--old":       # lofi·jazz 격자 이전 동작으로 측정
    sys.argv.pop(2)
    for g in ("lofi", "jazz"):
        wm.GENRES[g].pop("grid", None)
        wm.GENRES[g].pop("fills", None)
INTRO_OPT = "auto"
if len(sys.argv) > 2 and sys.argv[2].startswith("--intro="):
    INTRO_OPT = sys.argv.pop(2).split("=", 1)[1]
recs = sys.argv[2:] or ["548-2-2026-11-17_01-11-30", "_-2026-11-17_00-56-00", "_-2026-11-17_06-47-15"]
TOMS = {41, 43, 45, 47, 48, 50}
HARM = ("keys", "gtr", "egtr", "pad", "arp", "brass")


def audit(mid, song):
    pm = pretty_midi.PrettyMIDI(mid)
    levels = [int(c) for c in song["levels"]]
    nbar = len(levels)
    db = list(pm.get_downbeats())[int(song.get("pickup_bars") or 0):]     # 드럼 카운트인 마디는 건너뜀
    while len(db) < nbar + 3:
        db.append(db[-1] + (db[-1] - db[-2]))
    db = np.array(db)
    starts = {s["bar"] for s in song["sections"]}
    change = {b for b in range(1, nbar) if b in starts or levels[b] != levels[b - 1]}
    r = {}
    r["섹션길이"] = "/".join(str(s["bars"]) for s in song["sections"])
    r["섹션시작≠4n"] = sum(1 for s in starts if s % 4)
    r["단계변화≠4n"] = sum(1 for b in range(1, nbar) if levels[b] != levels[b - 1] and b % 4)
    tt, _ = pm.get_tempo_changes()
    tb = [int(np.searchsorted(db, t + 1e-3) - 1) for t in tt[1:]]
    r["템포변화≠4n"] = sum(1 for b in tb if b % 4)

    def where(t):
        b = int(np.searchsorted(db, t + 0.02) - 1)
        b = max(b, 0)
        return b, (t - db[b]) / ((db[b + 1] - db[b]) / 16)

    inst = {i.name: i for i in pm.instruments}
    # 마디 앞부분(16분 0~3) 화음 pc
    head = [set() for _ in range(nbar + 3)]
    late = {}
    for nm in HARM:
        for n in inst.get(nm, pretty_midi.Instrument(0)).notes:
            b, p = where(n.start)
            if b < nbar + 2:
                if p < 4:
                    head[b].add(n.pitch % 12)
                elif p >= 13:
                    late.setdefault((nm, b), set()).add(n.pitch % 12)
    antic = 0
    for (nm, b), pcs in late.items():
        if b + 1 < nbar + 2 and not pcs <= head[b] and pcs <= head[b + 1]:
            antic += 1
    r["다음코드당김"] = antic
    # 필인: 탐 또는 2·4박이 아닌 곳의 센 스네어
    fill_bars, sn = set(), {}
    for n in [n for n in inst.get("drums", pretty_midi.Instrument(0)).notes if n.start >= db[0] - 0.05]:  # 카운트인 제외
        b, p = where(n.start)
        if b >= nbar:
            continue
        if n.pitch in TOMS:
            fill_bars.add(b)
        elif n.pitch == 38 and n.velocity >= 40 and p >= 7.5:
            sn[b] = sn.get(b, 0) + 1
    fill_bars |= {b for b, c in sn.items() if c >= 4}
    r["필인마디"] = len(fill_bars)
    r["변화없는필인"] = sum(1 for b in fill_bars if b + 1 not in change and b + 1 < nbar)
    # 기타 응답 릭(단음) 마디
    lick_bars = set()
    gn = sorted([n for n in inst.get("gtr", pretty_midi.Instrument(0)).notes if n.end - n.start >= 0.05],
                key=lambda n: n.start)
    for i, n in enumerate(gn):
        near = [m for m in gn[max(0, i - 6):i + 7] if m is not n and abs(m.start - n.start) < 0.04]
        if not near:
            b, p = where(n.start)
            if b < nbar:
                lick_bars.add(b)
    r["릭마디"] = len(lick_bars)
    r["변화없는릭"] = sum(1 for b in lick_bars if b + 1 not in change and b + 1 < nbar)
    air = set()
    for n in inst.get("air", pretty_midi.Instrument(0)).notes:
        air.add(where(n.start)[0])
    r["에어켜고끔≠4n"] = sum(1 for b in range(1, nbar) if ((b in air) != (b - 1 in air)) and b % 4)
    return r


rows = []
for rec in recs:
    data = wm.load_recording(f"data/{rec}.zip")
    for form in (wm.FORMS if GENRE == "pop" else ["auto"]):
        od = os.path.join(out_root, rec)
        with contextlib.redirect_stdout(io.StringIO()):
            s = wm.run(data, od, audio=None, genre=GENRE, form=form, intro=INTRO_OPT)
        song = s["song"]
        r = {"기록": rec[-8:], "장르": GENRE, "구성": form, "마디": len(song["levels"])}
        r.update(audit(os.path.join(od, "song.mid"), song))
        rows.append(r)
        print(" | ".join(f"{k}={v}" for k, v in r.items()), flush=True)
json.dump(rows, open(os.path.join(out_root, "audit.json"), "w", encoding="utf-8"), ensure_ascii=False, indent=1)
