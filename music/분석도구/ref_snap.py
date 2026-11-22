"""코드 정리 전/후 결과 비교용 스냅샷.
사용: python ref_snap.py <walk_music.py가 있는 폴더> <data 폴더> <저장 폴더> -> 9가지 설정의 MIDI·곡 정보 저장 + 지문(json)."""
import sys, os, io, json, contextlib, hashlib
sys.stdout.reconfigure(encoding="utf-8")
code_dir, data_dir, out_dir = sys.argv[1], sys.argv[2], sys.argv[3]
sys.path.insert(0, code_dir)
os.chdir(code_dir)
import pretty_midi
import walk_music as wm

CASES = [("1011_lofi", "548-2-2026-11-17_01-11-30", "lofi", "auto", "auto", None),
         ("1011_jazz", "548-2-2026-11-17_01-11-30", "jazz", "auto", "auto", None),
         ("1547_jazz", "_-2026-11-17_06-47-15", "jazz", "auto", "auto", None),
         ("1011_pop_sabi", "548-2-2026-11-17_01-11-30", "pop", "sabi", "auto", 117602),
         ("0956_pop_jpop", "_-2026-11-17_00-56-00", "pop", "jpop", "auto", 884163),
         ("1547_pop_rock", "_-2026-11-17_06-47-15", "pop", "rock", "auto", 15745),
         ("1011_pop_basic_guitar", "548-2-2026-11-17_01-11-30", "pop", "basic", "guitar", 466422),
         ("0956_pop_sabi_piano", "_-2026-11-17_00-56-00", "pop", "sabi", "piano", 169635),
         ("1011_pop_rock_normal", "548-2-2026-11-17_01-11-30", "pop", "rock", "normal", 466422)]
finger = {}
for tag, rec, genre, form, intro, seed in CASES:
    od = os.path.join(out_dir, tag)
    with contextlib.redirect_stdout(io.StringIO()):
        s = wm.run(wm.load_recording(os.path.join(data_dir, rec + ".zip")), od, audio=None, genre=genre,
                   form=form, intro=intro, intro_seed=seed)
    pm = pretty_midi.PrettyMIDI(os.path.join(od, "song.mid"))
    rows = []
    for inst in pm.instruments:
        rows.append(f"#{inst.name}|{inst.program}|{inst.is_drum}")
        rows += [f"{n.pitch},{n.start:.6f},{n.end:.6f},{n.velocity}" for n in inst.notes]
        rows += [f"cc{c.number},{c.value},{c.time:.6f}" for c in inst.control_changes]
    t, b = pm.get_tempo_changes()
    rows += [f"tempo,{x:.6f},{y:.6f}" for x, y in zip(t, b)]
    song = {k: v for k, v in s["song"].items() if k not in ("intro_why",)}
    finger[tag] = {"midi": hashlib.sha1("\n".join(rows).encode()).hexdigest(),
                   "song": hashlib.sha1(json.dumps(song, sort_keys=True, ensure_ascii=False, default=str).encode()).hexdigest(),
                   "notes": sum(len(i.notes) for i in pm.instruments), "tracks": len(pm.instruments)}
    print(tag, finger[tag], flush=True)
json.dump(finger, open(os.path.join(out_dir, "fingerprint.json"), "w", encoding="utf-8"), indent=1)
