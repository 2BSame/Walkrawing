"""기타 트랙의 '같은 음 반복' 정도: 타격(동시에 친 음 묶음) 수, 같은 화음이 연속된 최장 횟수, 맨 위 음 종류."""
import sys
import pretty_midi

pm = pretty_midi.PrettyMIDI(sys.argv[1])
for inst in pm.instruments:
    if inst.name not in ("gtr", "egtr", "arp"):
        continue
    notes = sorted(inst.notes, key=lambda n: n.start)
    hits, cur, t = [], [], None
    for n in notes:
        if t is None or n.start - t > 0.03:
            if cur:
                hits.append(tuple(sorted(cur)))
            cur, t = [n.pitch], n.start
        else:
            cur.append(n.pitch)
    if cur:
        hits.append(tuple(sorted(cur)))
    run = best = 1
    for a, b in zip(hits, hits[1:]):
        run = run + 1 if a == b else 1
        best = max(best, run)
    tops = {h[-1] for h in hits}
    print(f"  {inst.name:5s} 타격 {len(hits):4d}번, 같은 화음 최장 연속 {best:3d}번, 맨 위 음 {len(tops):2d}종류, 음 {len(notes)}개")
