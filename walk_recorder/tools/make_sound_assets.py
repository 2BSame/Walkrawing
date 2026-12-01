"""폰 앱에 넣을 소리 재료 만들기(2-5): 지금 쓰는 사운드폰트·국악 녹음에서 엔진이 실제로 쓰는 것만 추린다.

  ..\\.venv\\Scripts\\python.exe walk_recorder\\tools\\make_sound_assets.py            사운드폰트 + 국악 녹음 추리기
  ..\\.venv\\Scripts\\python.exe walk_recorder\\tools\\make_sound_assets.py --check    + PC FluidSynth로 원본과 같은 소리인지 확인

사운드폰트(music/tools/soundfonts/MuseScore_General.sf2, MIT 라이선스)
  - 엔진이 쓰는 악기(뱅크 0의 프로그램 번호 목록 + 드럼 뱅크 128의 0번)만 남긴 .sf2를 만든다.
  - 악기·생성자·모듈레이터는 그대로 복사하고 번호만 다시 매긴다(압축 없이 sf2로 쓰면 원본과 WAV가 비트까지 같다).
  - 앱 크기 때문에 샘플은 Ogg Vorbis(SF3)로 압축한다(2026-11-24 사용자 결정). 품질 0.8에서 곡 SNR 약 35dB,
    어차피 MP3(192kbps)로 저장하므로 귀로는 차이가 없다.
국악 녹음(music/tools/gugak, 국립국악원 공공누리 제1유형 — 곡을 내보낼 때 출처 표시)
  - sampler.py가 실제로 고르는 음만 잘라 Ogg로 저장하고 gugak.json에 음높이·세기 층·배율을 적는다.
  - 쓰는 악기 목록은 genres.py의 GENRES와 newgenres/styles.py의 S.track에서 읽는다(장르를 바꾸면 이 도구를 다시 돌린다).
출력: walk_recorder/app/src/main/assets/sound/ (저장소에 넣지 않음, .gitignore)
"""
import argparse
import os
import re
import struct
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
MUSIC = os.path.join(ROOT, "music")
SRC_SF2 = os.path.join(MUSIC, "tools", "soundfonts", "MuseScore_General.sf2")
OUT = os.path.join(ROOT, "walk_recorder", "app", "src", "main", "assets", "sound")
sys.path.insert(0, MUSIC)


def used_programs():
    """엔진이 쓰는 (뱅크, 프로그램): 장르 설정의 악기 + 새 장르 트랙 + 드럼(뱅크 128, 0번)."""
    from walkmusic.genres import GENRES
    progs = {89}                                             # pop 스탭 사이 패드(gapfill)
    for G in GENRES.values():
        progs |= set(G["programs"].values())
    src = open(os.path.join(MUSIC, "walkmusic", "newgenres", "styles.py"), encoding="utf-8").read()
    for m in re.finditer(r'S\.track\("\w+", (\d+)(?:, "\w+")?(, drum=True)?\)', src):
        if not m.group(2):
            progs.add(int(m.group(1)))
    return sorted({(0, p) for p in progs} | {(128, 0)})


# ---------------------------------------------------------------------------- Ogg Vorbis(PC FluidSynth의 libsndfile)
FS_BIN = os.path.join(MUSIC, "tools", "fluidsynth", "bin")
_sf = None


def _sndfile():
    global _sf
    if _sf is None:
        import ctypes
        os.add_dll_directory(FS_BIN)
        _sf = ctypes.CDLL(os.path.join(FS_BIN, "sndfile.dll"))
        _sf.sf_open.restype = ctypes.c_void_p
        _sf.sf_open.argtypes = [ctypes.c_char_p, ctypes.c_int, ctypes.c_void_p]
        _sf.sf_writef_short.argtypes = [ctypes.c_void_p, ctypes.c_void_p, ctypes.c_int64]
        _sf.sf_writef_short.restype = ctypes.c_int64
        _sf.sf_command.argtypes = [ctypes.c_void_p, ctypes.c_int, ctypes.c_void_p, ctypes.c_int]
        _sf.sf_close.argtypes = [ctypes.c_void_p]
    return _sf


def ogg_vorbis(pcm16, rate, channels=1, quality=0.6):
    """16비트 PCM(bytes, 채널 섞어 담음) → Ogg Vorbis bytes."""
    import ctypes
    import tempfile

    class Info(ctypes.Structure):
        _fields_ = [("frames", ctypes.c_int64), ("samplerate", ctypes.c_int), ("channels", ctypes.c_int),
                    ("format", ctypes.c_int), ("sections", ctypes.c_int), ("seekable", ctypes.c_int)]
    sf = _sndfile()
    fd, path = tempfile.mkstemp(suffix=".ogg")
    os.close(fd)
    try:
        info = Info(0, int(rate), channels, 0x200000 | 0x0060, 0, 0)
        h = sf.sf_open(path.encode("mbcs"), 0x20, ctypes.byref(info))
        if not h:
            raise RuntimeError("Ogg Vorbis 파일을 열 수 없음")
        q = ctypes.c_double(quality)
        sf.sf_command(h, 0x1300, ctypes.byref(q), ctypes.sizeof(q))       # SFC_SET_VBR_ENCODING_QUALITY
        buf = ctypes.create_string_buffer(bytes(pcm16), len(pcm16))
        frames, step = len(pcm16) // (2 * channels), 4096           # 한 번에 많이 쓰면 Vorbis 인코더가 스택을 넘친다
        for f0 in range(0, frames, step):
            sf.sf_writef_short(h, ctypes.byref(buf, f0 * 2 * channels), min(step, frames - f0))
        sf.sf_close(h)
        return open(path, "rb").read()
    finally:
        try:
            os.remove(path)
        except OSError:
            pass


# ---------------------------------------------------------------------------- SF2 읽기·쓰기
REC = {"phdr": 38, "pbag": 4, "pmod": 10, "pgen": 4, "inst": 22, "ibag": 4, "imod": 10, "igen": 4, "shdr": 46}
GEN_INSTRUMENT, GEN_SAMPLE = 41, 53


def chunks(data, off, end):
    while off < end:
        cid, size = data[off:off + 4].decode("latin1"), struct.unpack_from("<I", data, off + 4)[0]
        yield cid, off + 8, size
        off += 8 + size + (size & 1)


def read_sf2(path):
    d = open(path, "rb").read()
    assert d[:4] == b"RIFF" and d[8:12] == b"sfbk", "sf2 파일이 아님"
    out = {}
    for cid, o, n in chunks(d, 12, len(d)):
        assert cid == "LIST"
        kind = d[o:o + 4].decode("latin1")
        for sid, so, sn in chunks(d, o + 4, o + n):
            out[(kind, sid)] = d[so:so + sn]
    pd = {k: [out[("pdta", k)][i:i + REC[k]] for i in range(0, len(out[("pdta", k)]), REC[k])] for k in REC}
    return out, pd


def chunk(cid, body):
    return cid.encode("latin1") + struct.pack("<I", len(body)) + body + (b"\0" if len(body) & 1 else b"")


def lst(kind, body):
    return chunk("LIST", kind.encode("latin1") + body)


def subset(src, dst, keep, sf3=False, quality=0.6):
    raw, pd = read_sf2(src)
    phdr, pbag, pmod, pgen = pd["phdr"], pd["pbag"], pd["pmod"], pd["pgen"]
    inst, ibag, imod, igen, shdr = pd["inst"], pd["ibag"], pd["imod"], pd["igen"], pd["shdr"]
    u16 = lambda b, o: struct.unpack_from("<H", b, o)[0]          # noqa: E731

    presets = [i for i in range(len(phdr) - 1) if (u16(phdr[i], 22), u16(phdr[i], 20)) in keep]
    found = {(u16(phdr[i], 22), u16(phdr[i], 20)) for i in presets}
    missing = set(keep) - found
    if missing:
        print(f"[사운드폰트] 원본에 없는 악기(FluidSynth는 비슷한 것으로 대신함): {sorted(missing)}")

    # 쓰는 악기 → 쓰는 샘플(스테레오 짝 샘플까지)
    inst_used, samp_used = [], []
    for pi in presets:
        for b in range(u16(phdr[pi], 24), u16(phdr[pi + 1], 24)):
            for g in range(u16(pbag[b], 0), u16(pbag[b + 1], 0)):
                if u16(pgen[g], 0) == GEN_INSTRUMENT and u16(pgen[g], 2) not in inst_used:
                    inst_used.append(u16(pgen[g], 2))
    for ii in inst_used:
        for b in range(u16(inst[ii], 20), u16(inst[ii + 1], 20)):
            for g in range(u16(ibag[b], 0), u16(ibag[b + 1], 0)):
                if u16(igen[g], 0) == GEN_SAMPLE and u16(igen[g], 2) not in samp_used:
                    samp_used.append(u16(igen[g], 2))
    k = 0
    while k < len(samp_used):                                  # 스테레오 짝
        link, typ = u16(shdr[samp_used[k]], 42), u16(shdr[samp_used[k]], 44)
        if typ & 0x0E and link not in samp_used and link < len(shdr) - 1:
            samp_used.append(link)
        k += 1
    samp_used.sort()
    inst_used.sort()
    imap = {o: n for n, o in enumerate(inst_used)}
    smap = {o: n for n, o in enumerate(samp_used)}

    # 샘플 데이터: 샘플마다 [start, end) + 뒤에 0 46개(SF2 규칙)
    smpl, sm24 = raw[("sdta", "smpl")], raw.get(("sdta", "sm24"))
    new_smpl, new_sm24, new_shdr = bytearray(), bytearray(), []
    for o in samp_used:
        h = bytearray(shdr[o])
        st, en, ls, le = struct.unpack_from("<IIII", h, 20)
        if sf3:                                                # SF3: 샘플마다 Ogg Vorbis, 시작·끝은 바이트, 반복 구간은 샘플 시작 기준
            ogg = ogg_vorbis(smpl[2 * st:2 * en], struct.unpack_from("<I", h, 36)[0], 1, quality)
            pos = len(new_smpl)
            new_smpl += ogg
            struct.pack_into("<IIII", h, 20, pos, pos + len(ogg), ls - st, le - st)   # 끝은 다음 바이트(FluidSynth: end - 1이 마지막)
            struct.pack_into("<H", h, 44, u16(h, 44) | 0x10)
        else:
            pos = len(new_smpl) // 2
            new_smpl += smpl[2 * st:2 * en] + b"\0" * 92
            if sm24 is not None:
                new_sm24 += sm24[st:en] + b"\0" * 46
            struct.pack_into("<IIII", h, 20, pos, pos + (en - st), pos + (ls - st), pos + (le - st))
        link = u16(h, 42)
        struct.pack_into("<H", h, 42, smap.get(link, 0) if u16(h, 44) & 0x0E else link)
        new_shdr.append(bytes(h))
    new_shdr.append(shdr[-1])

    # 악기: 가방·생성자·모듈레이터 복사, 샘플 번호 다시 매기기
    n_inst, n_ibag, n_imod, n_igen = [], [], [], []
    for ii in inst_used:
        h = bytearray(inst[ii]); struct.pack_into("<H", h, 20, len(n_ibag)); n_inst.append(bytes(h))
        for b in range(u16(inst[ii], 20), u16(inst[ii + 1], 20)):
            n_ibag.append(struct.pack("<HH", len(n_igen), len(n_imod)))
            for g in range(u16(ibag[b], 0), u16(ibag[b + 1], 0)):
                gg = bytearray(igen[g])
                if u16(gg, 0) == GEN_SAMPLE:
                    struct.pack_into("<H", gg, 2, smap[u16(gg, 2)])
                n_igen.append(bytes(gg))
            n_imod += imod[u16(ibag[b], 2):u16(ibag[b + 1], 2)]
    n_inst.append(inst[-1][:20] + struct.pack("<H", len(n_ibag)))
    n_ibag.append(struct.pack("<HH", len(n_igen), len(n_imod)))
    n_igen.append(igen[-1]); n_imod.append(imod[-1])

    # 프리셋
    n_phdr, n_pbag, n_pmod, n_pgen = [], [], [], []
    for pi in presets:
        h = bytearray(phdr[pi]); struct.pack_into("<H", h, 24, len(n_pbag)); n_phdr.append(bytes(h))
        for b in range(u16(phdr[pi], 24), u16(phdr[pi + 1], 24)):
            n_pbag.append(struct.pack("<HH", len(n_pgen), len(n_pmod)))
            for g in range(u16(pbag[b], 0), u16(pbag[b + 1], 0)):
                gg = bytearray(pgen[g])
                if u16(gg, 0) == GEN_INSTRUMENT:
                    struct.pack_into("<H", gg, 2, imap[u16(gg, 2)])
                n_pgen.append(bytes(gg))
            n_pmod += pmod[u16(pbag[b], 2):u16(pbag[b + 1], 2)]
    n_phdr.append(phdr[-1][:24] + struct.pack("<H", len(n_pbag)) + phdr[-1][26:])
    n_pbag.append(struct.pack("<HH", len(n_pgen), len(n_pmod)))
    n_pgen.append(pgen[-1]); n_pmod.append(pmod[-1])

    info = b"".join(chunk(sid, struct.pack("<HH", 3, 1) if (sf3 and sid == "ifil") else body)
                    for (kind, sid), body in raw.items() if kind == "INFO")
    sdta = chunk("smpl", bytes(new_smpl)) + (chunk("sm24", bytes(new_sm24)) if (sm24 is not None and not sf3) else b"")
    pdta = b"".join(chunk(k, b"".join(v)) for k, v in (
        ("phdr", n_phdr), ("pbag", n_pbag), ("pmod", n_pmod), ("pgen", n_pgen), ("inst", n_inst),
        ("ibag", n_ibag), ("imod", n_imod), ("igen", n_igen), ("shdr", new_shdr)))
    body = b"sfbk" + lst("INFO", info) + lst("sdta", sdta) + lst("pdta", pdta)
    os.makedirs(os.path.dirname(dst), exist_ok=True)
    open(dst, "wb").write(b"RIFF" + struct.pack("<I", len(body)) + body)
    return len(presets), len(inst_used), len(samp_used)


def render_pc(sf, mid, wav):
    import subprocess
    import wave
    import numpy as np
    subprocess.run([os.path.join(FS_BIN, "fluidsynth.exe"), "-ni", "-q", "-g", "0.6", "-r", "44100", "-O", "s16", "-T", "wav",
                    "-F", wav, sf, mid], capture_output=True)
    with wave.open(wav) as f:
        return np.frombuffer(f.readframes(f.getnframes()), np.int16).astype(float)


def check_sound(full, small, mids):
    """같은 MIDI를 원본·추린 사운드폰트로 연주해 비교(PC FluidSynth). 반환: [(이름, SNR dB)]."""
    import tempfile
    import numpy as np
    out = []
    with tempfile.TemporaryDirectory() as td:
        for m in mids:
            a = render_pc(full, m, os.path.join(td, "a.wav"))
            b = render_pc(small, m, os.path.join(td, "b.wav"))
            n = min(len(a), len(b))
            d = a[:n] - b[:n]
            snr = 10 * np.log10((a[:n] ** 2).sum() / max((d ** 2).sum(), 1e-9))
            out.append((os.path.basename(m), len(a) == len(b), snr))
            print(f"  {os.path.basename(m):45s} 길이 {'같음' if len(a) == len(b) else '다름'}  SNR {snr:5.1f}dB")
    return out


# ---------------------------------------------------------------------------- 국악 녹음
def gugak_assets(dst_dir, quality=0.8):
    """sampler가 실제로 고르는 음만(선율 악기: 층마다 반음 하나씩 가장 긴 녹음, 타악: 한 타격씩) Ogg로.
    같은 녹음을 여러 층이 쓰면 한 번만 저장한다. 목록은 gugak.json."""
    import json
    import numpy as np
    from walkmusic.newgenres import sampler as S
    os.makedirs(dst_dir, exist_ok=True)
    saved, total = {}, 0

    def put(key, x):
        nonlocal total
        if key in saved:
            return saved[key]
        x = np.asarray(x, np.float32)
        peak = float(np.abs(x).max()) or 1.0
        pcm = np.clip(np.round(x / peak * 32767), -32768, 32767).astype("<i2")
        ogg = ogg_vorbis(pcm.tobytes(), S.SR, 2, quality)
        name = f"g{len(saved):03d}.ogg"
        open(os.path.join(dst_dir, name), "wb").write(ogg)
        total += len(ogg)
        saved[key] = (name, peak)
        return saved[key]

    index = {"credit": S.CREDIT, "sr": S.SR, "melodic": {}, "kit": {}}
    for name, (layers_files, pluck) in S.MELODIC.items():
        layers, _ = S._load_inst(name)
        out_layers = []
        for files, lay in zip(layers_files, layers):
            notes = []
            for m, x in lay:
                key = ("mel", tuple(files), round(float(m), 6), len(x))
                f, g = put(key, x)
                notes.append({"m": float(m), "file": f, "gain": g, "frames": int(len(x))})
            out_layers.append(notes)
        index["melodic"][name] = {"pluck": bool(pluck), "range": list(S.RANGE[name]), "layers": out_layers}
    for kind, files in S.KIT.items():
        row = []
        for rel in files:
            f, g = put(("kit", rel), S._oneshot(rel))
            row.append({"file": f, "gain": g, "frames": int(len(S._oneshot(rel)))})
        index["kit"][kind] = row
    json.dump(index, open(os.path.join(dst_dir, "gugak.json"), "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    return len(saved), total


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--check", action="store_true", help="PC FluidSynth로 원본 사운드폰트와 비교")
    ap.add_argument("--quality", type=float, default=0.8, help="Ogg Vorbis 품질(0~1). 0.8 = 샘플 SNR 약 35dB")
    a = ap.parse_args()
    keep = used_programs()
    dst = os.path.join(OUT, "walkrawing.sf3")
    np_, ni, ns = subset(SRC_SF2, dst, set(keep), sf3=True, quality=a.quality)
    print(f"[사운드폰트] 악기 {np_}개(요청 {len(keep)}), 악기 층 {ni}개, 샘플 {ns}개: "
          f"{os.path.getsize(SRC_SF2) / 1e6:.0f}MB → {os.path.getsize(dst) / 1e6:.1f}MB (SF3, Vorbis {a.quality})")
    # 국악 녹음은 만들지 않는다: 풍악을 앱에서 뺐다(2026-12-01 사용자 지시). 다시 넣으려면 아래 두 줄을 살린다
    # n, size = gugak_assets(os.path.join(OUT, "gugak"), a.quality)
    # print(f"[국악 녹음] 쓰는 음 {n}개 → {size / 1e6:.1f}MB (Ogg Vorbis {a.quality})")
    if a.check:
        import glob
        mids = sorted(glob.glob(os.path.join(ROOT, "walk_recorder", "app", "src", "test", "resources", "golden", "mid",
                                             "synthetic_total__*.mid")))
        r = check_sound(SRC_SF2, dst, mids)
        print(f"[확인] {len(r)}곡, 길이 같음 {sum(x[1] for x in r)}곡, SNR 최소 {min(x[2] for x in r):.1f}dB")


if __name__ == "__main__":
    main()
