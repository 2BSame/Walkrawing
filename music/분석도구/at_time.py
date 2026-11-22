"""곡의 특정 시각에 무슨 일이 일어나는지: 마디·섹션·코드, 그 시각 앞뒤로 새로 들어오거나 바뀌는 트랙."""
import sys, json, os
sys.stdout.reconfigure(encoding="utf-8")
import numpy as np, pretty_midi
d, T = sys.argv[1], float(sys.argv[2])
pm = pretty_midi.PrettyMIDI(os.path.join(d, "song.mid"))
song = json.load(open(os.path.join(d, "summary.json"), encoding="utf-8"))["song"]
db = np.array(pm.get_downbeats())
b = int(np.searchsorted(db, T) - 1)
lv = song["levels"]; ch = song["bar_chords"]
sec = [s for s in song["sections"] if s["bar"] <= b < s["bar"] + s["bars"]]
print(f"{T:.1f}초 = {b + 1}마디 ({T - db[b]:.2f}초 지남, 마디 길이 {db[b + 1] - db[b]:.2f}초)")
print("섹션:", sec, "| 앞뒤 단계:", lv[max(0, b - 4):b], "[", lv[b], "]", lv[b + 1:b + 5])
print("앞뒤 코드:", ch[max(0, b - 2):b], "[", ch[b], "]", ch[b + 1:b + 3])
for hl in song["harmony_lines"]:
    print("  ", hl)
win0, win1 = db[max(b - 1, 0)], db[min(b + 2, len(db) - 1)]
print(f"\n트랙별: 직전 4마디 음 수 / 이 마디 음 수 / 다음 마디 음 수, 이 마디 첫 음")
for inst in pm.instruments:
    def cnt(a, z):
        return sum(1 for n in inst.notes if a <= n.start < z)
    prev4 = cnt(db[max(b - 4, 0)], db[b]); now = cnt(db[b], db[b + 1]); nxt = cnt(db[b + 1], db[min(b + 2, len(db) - 1)])
    first = [n for n in inst.notes if db[b] - 0.05 <= n.start < db[b + 1]]
    f = f"{first[0].start - db[b]:+.2f}s 음 {first[0].pitch} 세기 {first[0].velocity}" if first else "-"
    flag = "  <== 새로 들어옴" if prev4 == 0 and now > 0 else ("  <== 빠짐" if prev4 > 0 and now == 0 else "")
    print(f"  {inst.name:7s} prog {inst.program:3d} drum={inst.is_drum!s:5s} {prev4:4d} / {now:3d} / {nxt:3d}  {f}{flag}")
dr = [i for i in pm.instruments if i.is_drum]
if dr:
    ev = sorted((round((n.start - db[b]) / ((db[b + 1] - db[b]) / 16), 1), n.pitch, n.velocity)
                for n in dr[0].notes if db[b] - 0.05 <= n.start < db[b + 1] and n.pitch not in (42, 44))
    print("\n이 마디 드럼(하이햇 제외, 16분 위치, 음, 세기):", ev)
