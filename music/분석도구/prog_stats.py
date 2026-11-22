"""중간점검 pop 17곡과 같은 설정·시드로 MIDI만 다시 만들어 진행 반복 지표를 전/후 비교."""
import sys, json, glob, os, io, contextlib, collections
sys.stdout.reconfigure(encoding="utf-8")
sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__)))); os.chdir(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
import walk_music as wm
SP = sys.argv[1]
W = r"output\중간점검_2026-11-21\_작업"
RECS = {"548-2-2026-11-17_01-11-30": "1011", "_-2026-11-17_00-56-00": "0956", "_-2026-11-17_06-47-15": "1547"}

def stats(s):
    ch = [c.split("/")[0] for c in s["bar_chords"]]
    n4 = len(ch) // 4
    wins = [tuple(ch[4 * k:4 * k + 4]) for k in range(n4)]
    cnt = collections.Counter(wins); top, tn = cnt.most_common(1)[0]
    best = run = 1
    for a, b in zip(wins, wins[1:]):
        run = run + 1 if a == b else 1; best = max(best, run)
    cc = collections.Counter(ch)
    top4 = sum(v for _, v in cc.most_common(4)) / len(ch)
    return dict(n=n4, distinct=len(cnt), top=tn, share=tn / n4, run=best, top4=top4, kinds=len(cc))

data = {}
rows = []
for d in sorted(glob.glob(os.path.join(W, "[0-9][0-9]"))):
    no = int(os.path.basename(d))
    sj = json.load(open(os.path.join(d, "summary.json"), encoding="utf-8"))
    s0 = sj["song"]
    if s0["genre"] != "pop":
        continue
    rec = next(k for k in RECS if k in sj["label"]) if any(k in sj["label"] for k in RECS) else sj["label"]
    if rec not in data:
        data[rec] = wm.load_recording(f"data/{rec}.zip")
    form = s0["form"]; intro = s0["intro"]; seed = (s0.get("intro_random") or {}).get("seed")
    od = os.path.join(SP, "ps", f"{no:02d}")
    with contextlib.redirect_stdout(io.StringIO()):
        s1 = wm.run(data[rec], od, audio=None, genre="pop", form=form, intro=intro, intro_seed=seed)["song"]
    a, b = stats(s0), stats(s1)
    rows.append((no, form, a, b))
    print(f"{no:02d} {form:5s} | 최다 4마디 x{a['top']}({a['share']:.0%}) -> x{b['top']}({b['share']:.0%}) | 최장 연속 {a['run']} -> {b['run']} "
          f"| 서로 다른 4마디 {a['distinct']}/{a['n']} -> {b['distinct']}/{b['n']} | 상위 4코드 {a['top4']:.0%} -> {b['top4']:.0%} | 코드 종류 {a['kinds']} -> {b['kinds']}", flush=True)
avg = lambda k, i: sum(r[i][k] for r in rows) / len(rows)
print(f"\n평균: 최다 4마디 비율 {avg('share', 2):.0%} -> {avg('share', 3):.0%}, 최장 연속 {avg('run', 2):.1f} -> {avg('run', 3):.1f}, "
      f"상위 4코드 {avg('top4', 2):.0%} -> {avg('top4', 3):.0%}, 코드 종류 {avg('kinds', 2):.1f} -> {avg('kinds', 3):.1f}")
