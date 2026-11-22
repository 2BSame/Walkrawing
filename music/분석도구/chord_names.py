"""summary.json의 마디별 코드(로마 숫자)를 실제 코드 이름(조에 맞는 철자)으로 바꿔 섹션별로 출력."""
import os
import json, re, sys
sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
import walk_music as wm

s = json.load(open(sys.argv[1], encoding="utf-8"))["song"]
tonic_pc = s["key_pitch_class"]
LET = "CDEFGAB"
NAT = {"C": 0, "D": 2, "E": 4, "F": 5, "G": 7, "A": 9, "B": 11}
# Eb처럼 플랫 조는 으뜸음 글자를 E로(Eb)
tonic_name = s["key"].split()[0]
t_letter = tonic_name[0]
DEG = {"I": 0, "II": 1, "III": 2, "IV": 3, "V": 4, "VI": 5, "VII": 6}


def spell(letter_idx, pc):
    L = LET[letter_idx % 7]
    d = (pc - NAT[L] + 6) % 12 - 6
    return L + {-2: "bb", -1: "b", 0: "", 1: "#", 2: "##"}.get(d, "?")


def name(tok, shift=0):
    base, inv = wm.split_inv(tok)
    m = re.match(r"^([b#]?)([ivIV]+)(maj7|m7b5|ø7|°|dim|m7|7)?$", base)
    acc, num, ext = m.groups()
    root_off, iv = wm.parse_roman(base)
    li = LET.index(t_letter) + DEG[num.upper()]
    tpc = (tonic_pc + shift) % 12
    root = spell(li, (tpc + root_off) % 12)
    minor = num.islower()
    q = {"maj7": "maj7", "ø7": "m7(b5)", "m7b5": "m7(b5)", "°": "dim", "dim": "dim"}.get(ext or "", None)
    if q is None:
        q = ("m7" if minor else "7") if ext in ("7", "m7") else ("m" if minor else "")
    out = root + q
    if inv:
        steps = {1: 2, 2: 4, 3: 6}[inv]
        out += "/" + spell(li + steps, (tpc + root_off + iv[inv]) % 12)
    return out


lines = s["harmony_lines"]
chords = s["bar_chords"]
print(f"조: {s['key']}, 구성: {s['form_name']}, 템포 {s['bpm']}→{s['bpm_peak']} BPM, {s['song_length_sec']}초")
for ln in lines:
    mm = re.match(r"\s*(\d+)~(\d+)\s+(.+?):\s", ln)
    if not mm:
        print(ln)
        continue
    a, b, tag = int(mm.group(1)), int(mm.group(2)), mm.group(3)
    toks = chords[a - 1:b]
    print(f"\n[{a}~{b}마디] {tag}")
    print("  로마 숫자: " + " | ".join(toks))
    print("  코드:      " + " | ".join(name(t) for t in toks))
final = "i" if s["mode"] == "minor" else "I"
print(f"\n[마무리] {final} -> {name(final)}(add9)")
