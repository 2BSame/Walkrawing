"""DAW 내보내기(--daw): 트랙별 MIDI·WAV 스템·섹션 마커·README

(walk_music.py를 역할별로 나눈 모듈. 다른 모듈에서 쓰는 이름은 아래 import에 모여 있다.)
"""
import os
import numpy as np

from .genres import GENRES
from .forms import MOD_STEP
from .synth import SYNTH_PATCHES, _active_rms, _render_synth_track
from .render import find_renderer


# ----------------------------------------------------------------------------
# 6-4. DAW 내보내기 (--daw): 어느 DAW에서나 열 수 있게 트랙별 MIDI·WAV 스템·섹션 마커·안내문
# ----------------------------------------------------------------------------
SECTION_NAMES = {"intro": "Intro", "I": "Intro hook (full band)", "V": "A-melo", "A0": "A-melo (soft)",
                 "P": "B-melo", "chorus": "Sabi",
                 "K": "Interlude (guitar solo)", "D": "C-melo", "B": "Breakdown", "rest": "Rest", "outro": "Outro"}
SECTION_NAMES_KO = {"intro": "인트로", "I": "인트로 훅(전원)", "V": "A메로", "A0": "A메로(힘 뺌)", "P": "B메로",
                    "chorus": "サビ(후렴)",
                    "K": "간주(기타 솔로)", "D": "C메로", "B": "브레이크다운", "rest": "멈춤", "outro": "아웃트로"}
# 트랙 -> (설명, DAW에서 바꿔 끼울 만한 음원 예시)
TRACK_GUIDE = {
    "keys": ("피아노 반주(16분 당김음)", "어쿠스틱/업라이트 피아노 음원"),
    "melody": ("메인 멜로디(GM 전자 피아노)", "로즈·월리처 같은 일렉 피아노, 또는 보컬 가이드로 사용"),
    "lead": ("신스 리드: 후렴 옥타브 겹침·간주 리프", "톱니파 리드(Serum, Vital 등)"),
    "pad": ("패드(사인+디튠 톱니)", "따뜻한 신스 패드"),
    "air": ("에어: 멜로디 위 2옥타브 얇은 레이어", "패드 음원 + 포먼트 시프트/하이패스"),
    "gapfill": ("스탭 사이 패드: 피아노·기타 화음이 칠 때 눌리고 틈에서 올라옴(스템은 드라이라 덕킹 없음)",
                "부드러운 신스 패드 + 피아노·기타를 키로 한 사이드체인 컴프"),
    "gtr": ("클린 기타 코드 스탭 + 멜로디 틈 응답 릭", "클린 일렉 기타 음원"),
    "egtr": ("오버드라이브 파워코드(후렴)", "디스토션 기타 음원 또는 앰프 시뮬"),
    "gsolo": ("간주 기타 솔로", "리드 기타 음원(드라이브)"),
    "arp": ("후렴 16분 기타 아르페지오", "클린 기타/플럭"),
    "mute": ("뮤트 기타", "뮤트 기타"),
    "bass": ("베이스(16분 싱코페이션, 전위 화음은 전위 베이스)", "신스 베이스 또는 일렉 베이스"),
    "drums": ("드럼(GM 드럼 맵: 36 킥, 38 스네어, 42 닫힌 햇, 46 열린 햇, 49 크래시, 41~50 탐)",
              "GM 맵을 따르는 드럼 음원(EZdrummer, Addictive Drums, FL FPC, Logic Drum Kit 등)"),
    "drone": ("지속음", "패드"), "brass": ("브라스 스탭", "브라스"), "solo": ("솔로", "색소폰"),
}


def _write_wav(path, a, sr):
    import wave
    a = np.clip(a, -1.0, 1.0)
    with wave.open(path, "wb") as w:
        w.setnchannels(a.shape[1])
        w.setsampwidth(2)
        w.setframerate(sr)
        w.writeframes((a * 32767).astype(np.int16).tobytes())


def export_daw(midi_path, song, out_dir, genre):
    """
    out_dir에 DAW용 파일을 만든다.
      song_full.mid   : 전체 트랙 + 템포 맵 + 섹션 마커 + 조표(대부분의 DAW에 끌어다 놓으면 트랙이 나뉘어 열림)
      midi/NN_트랙.mid: 트랙별 MIDI(템포 맵 포함)
      stems/NN_트랙.wav: 트랙별 오디오(리버브·딜레이 없이 드라이, 모두 0초부터 같은 길이, 같은 게인)
      README.txt      : 조·템포 맵·섹션(마디·시각·코드)·트랙 설명·DAW 불러오기 방법
    """
    import subprocess
    import wave
    import mido
    import pretty_midi
    os.makedirs(os.path.join(out_dir, "midi"), exist_ok=True)
    os.makedirs(os.path.join(out_dir, "stems"), exist_ok=True)
    pm = pretty_midi.PrettyMIDI(midi_path)
    downbeats = list(pm.get_downbeats())
    times, tempi = pm.get_tempo_changes()

    pickup = int(song.get("pickup_bars") or 0)                # 드럼 카운트인 마디: 곡 마디 번호는 그 뒤부터

    def bar_time(b):
        b += pickup
        return downbeats[b] if b < len(downbeats) else pm.get_end_time()

    # 1) 전체 MIDI + 섹션 마커 + 조표
    full = os.path.join(out_dir, "song_full.mid")
    mf = mido.MidiFile(midi_path)
    events = []
    if pickup:
        events.append((0, mido.MetaMessage("marker", text=f"Drum count-in ({pickup} bars)")))
    for sec in song.get("sections") or []:
        label = "Sabi start" if sec["sabi"] else SECTION_NAMES.get(sec["kind"], sec["kind"])
        if sec["mod"]:
            label += f" (key +{MOD_STEP})"
        events.append((pm.time_to_tick(bar_time(sec["bar"])), mido.MetaMessage("marker", text=label)))
    key = song.get("key", "").split(" →")[0].split()
    if key:
        ks = key[0] + ("m" if len(key) > 1 and key[1] == "minor" else "")
        try:
            events.append((0, mido.MetaMessage("key_signature", key=ks)))
        except (ValueError, KeyError):
            pass
    t0 = mf.tracks[0]
    absolute, acc = [], 0
    for msg in t0:
        acc += msg.time
        absolute.append((acc, msg))
    merged = sorted(absolute + events, key=lambda x: x[0])
    t0.clear()
    last = 0
    for tick, msg in merged:
        t0.append(msg.copy(time=tick - last))
        last = tick
    mf.save(full)

    # 2) 트랙별 MIDI
    order = [i for i in pm.instruments if i.notes]
    names = []
    for idx, inst in enumerate(order, 1):
        nm = f"{idx:02d}_{inst.name}"
        names.append((nm, inst))
        one = pretty_midi.PrettyMIDI(midi_path)
        one.instruments = [i for i in one.instruments if i.name == inst.name]
        one.write(os.path.join(out_dir, "midi", nm + ".mid"))

    # 3) 트랙별 스템: 사운드폰트 트랙은 FluidSynth(리버브·코러스 끔), 신스 트랙은 신스 엔진(이펙트 없이)
    exe, sf2 = find_renderer()
    sr = 44100
    n = int((pm.get_end_time() + 3.0) * sr)
    stems = {}
    tmp_mid = os.path.join(out_dir, "_one.mid")
    tmp_wav = os.path.join(out_dir, "_one.wav")
    G = GENRES.get(genre) or {}
    for nm, inst in names:
        if G.get("synth") and inst.name in SYNTH_PATCHES:
            continue
        if not exe or not sf2:
            break
        one = pretty_midi.PrettyMIDI(midi_path)
        one.instruments = [i for i in one.instruments if i.name == inst.name]
        one.write(tmp_mid)
        if os.path.isfile(tmp_wav):
            os.remove(tmp_wav)                                 # 앞 트랙 결과를 잘못 쓰지 않게
        r = subprocess.run([exe, "-ni", "-q", "-g", "0.6", "-r", str(sr), "-O", "s16", "-T", "wav",
                            "-o", "synth.reverb.active=0", "-o", "synth.chorus.active=0",
                            "-F", tmp_wav, sf2, tmp_mid], capture_output=True, text=True)
        if not os.path.isfile(tmp_wav):
            print(f"[DAW] {nm} 스템 실패(FluidSynth): {(r.stderr or r.stdout).strip()[:160]}")
        else:
            with wave.open(tmp_wav, "rb") as w:
                a = np.frombuffer(w.readframes(w.getnframes()), np.int16).astype(np.float32)
                a = a.reshape(-1, w.getnchannels()) / 32768.0
            buf = np.zeros((n, 2), np.float32)
            buf[:min(n, len(a))] = a[:n]
            stems[nm] = buf
    for p_ in (tmp_mid, tmp_wav):
        if os.path.isfile(p_):
            os.remove(p_)
    if G.get("synth"):
        ref = _active_rms(sum(stems.values())) if stems else 0.1
        rng = np.random.default_rng(7)
        for nm, inst in names:
            p = SYNTH_PATCHES.get(inst.name)
            if p is None:
                continue
            bus = _render_synth_track(inst, p, sr, n, rng)
            rms = _active_rms(bus)
            if rms > 0:
                stems[nm] = bus * np.float32(ref * 10 ** (p["mix_db"] / 20) / rms)
    peak = max((float(np.abs(a).max()) for a in stems.values()), default=1.0)
    gain = 0.89 / max(peak * 1.0, 1e-9) if peak > 0.89 else 1.0      # 모든 스템에 같은 게인(균형 유지)
    for nm, a in stems.items():
        _write_wav(os.path.join(out_dir, "stems", nm + ".wav"), a * gain, sr)

    # 4) 안내문
    L = []
    L.append(f"걸음 데이터 작곡 - DAW용 파일 ({os.path.basename(midi_path)})")
    L.append("")
    L.append(f"조: {song.get('key')}   장르: {genre}   구성: {song.get('form_name') or '-'}")
    L.append(f"템포: {song.get('bpm')} -> 최고 {song.get('bpm_peak')} BPM (마디마다 조금씩 바뀌는 템포 맵), "
             f"4/4박, 길이 {song.get('song_length_sec')}초")
    L.append("")
    L.append("[템포 맵] 시각(초) -> BPM")
    L.append("  " + ", ".join(f"{t:.1f}s={b:.0f}" for t, b in zip(times, tempi)))
    L.append("")
    L.append("[섹션] 마디(DAW 마디 번호, 1부터) / 시작 시각 / 코드")
    chords = song.get("bar_chords") or []
    if pickup:
        L.append(f"  {1:>3}~{pickup:<3} {0.0:6.1f}s  드럼 카운트인(드럼 혼자, 코드 없음)")
    for sec in song.get("sections") or []:
        a_, b_ = sec["bar"], sec["bar"] + sec["bars"]
        nm_ = "サビ 시작" if sec["sabi"] else SECTION_NAMES_KO.get(sec["kind"], sec["kind"])
        mod = f" (転調 +{MOD_STEP})" if sec["mod"] else ""
        L.append(f"  {a_ + 1 + pickup:>3}~{b_ + pickup:<3} {bar_time(a_):6.1f}s  {nm_}{mod}: {' '.join(chords[a_:b_])}")
    L.append("")
    L.append("[트랙] 파일 이름 / 설명 / 바꿔 끼울 만한 음원")
    for nm, inst in names:
        desc, vst = TRACK_GUIDE.get(inst.name, (inst.name, "-"))
        src = "신스 엔진(직접 합성)" if (G.get("synth") and inst.name in SYNTH_PATCHES) else \
            ("드럼" if inst.is_drum else f"GM {inst.program}번")
        L.append(f"  {nm:<10} {desc}  [{src}]  -> {vst}")
    L.append("")
    L.append("[불러오기]")
    L.append("  - MIDI: song_full.mid를 DAW에 끌어다 놓으면 트랙이 나뉘어 열린다. Logic, Cubase, Studio One, Reaper,")
    L.append("    FL Studio는 템포 맵과 섹션 마커도 같이 읽는다. Ableton은 MIDI의 템포를 읽지 않으니 템포를")
    L.append("    시작 BPM으로 맞추고 필요하면 템포 오토메이션을 위 템포 맵대로 그린다.")
    L.append("  - 오디오: stems/의 WAV는 모두 0초에서 시작하고 길이가 같다. 프로젝트 맨 앞(1마디 1박)에 놓고")
    L.append("    워프/타임스트레치는 끈다. 리버브·딜레이·사이드체인은 빠진 드라이 소리라 DAW에서 다시 건다.")
    L.append(f"  - 사운드폰트: {os.path.basename(sf2) if sf2 else '-'}  (참고용 완성 믹스는 같은 폴더 위의 MP3)")
    with open(os.path.join(out_dir, "README.txt"), "w", encoding="utf-8-sig") as f:
        f.write("\n".join(L) + "\n")
    print(f"[DAW] {out_dir} 에 song_full.mid, 트랙별 MIDI {len(names)}개, 스템 {len(stems)}개, README.txt 저장")
    return out_dir
