"""실행: 한 기록 전체 실행(run), 일괄 처리, 명령줄 옵션(main)

(walk_music.py를 역할별로 나눈 모듈. 다른 모듈에서 쓰는 이름은 아래 import에 모여 있다.)
"""
import argparse
import json
import os
import sys
import numpy as np
import pandas as pd
from datetime import datetime, timedelta, timezone

from .config import CONFIG
from .data_io import (
    align_times, data_report, load_files, load_location, load_recording, load_xyz, make_synthetic,
    start_hour_from, write_sample)
from .steps import detect_steps
from .segments import clean_gps, segment
from .summary import build_summaries
from .progressions import choose_progression, seed_from_day
from .genres import GENRES
from .forms import FORMS, INTRO_KINDS
from .newgenres.engine import NEW_GENRES
from .structure import pick_style
from .composer import compose
from .render import render_audio
from .daw import export_daw
from .plots import make_map, plot_route, plot_steps

# ----------------------------------------------------------------------------
# 8. 실행
# ----------------------------------------------------------------------------
def to_jsonable(o):
    if isinstance(o, np.bool_):
        return bool(o)
    if isinstance(o, np.integer):
        return int(o)
    if isinstance(o, np.floating):
        return None if np.isnan(o) else float(o)
    if isinstance(o, np.ndarray):
        return o.tolist()
    raise TypeError(type(o))


def run(data, out_dir, seed=None, check_only=False, true_steps=None, true_dist=None,
        audio="mp3", genre="lofi", cfg=CONFIG, form="auto", daw=False, intro_seed=None, intro="auto", comp=None,
        chorus=None, pre=None):
    """불러온 데이터 한 건으로 전체 단계를 실행. 반환: summary dict.
    intro_seed: pop 시작 섹션 랜덤 진행의 시드(없으면 실행할 때마다 새로 뽑음).
    intro: pop 시작 방식(auto = 곡 구성의 기본값, normal / sabi / drums)."""
    cfg = dict(cfg, intro_seed=intro_seed, intro_mode=intro if intro in INTRO_KINDS else None)
    if comp:
        cfg["pop_comp"] = comp
    for key, v in (("pop_chorus", chorus), ("pop_pre", pre)):    # 이름 또는 번호(0부터)
        if v is not None:
            cfg[key] = int(v) if str(v).lstrip("-").isdigit() else v
    present = [k for k in ("acc", "loc", "grav", "ped") if data.get(k) is not None and len(data[k])]
    aligned, basis, origin = align_times([data[k] for k in present])
    frames = dict(zip(present, aligned))
    acc, loc, grav = frames["acc"], frames.get("loc"), frames.get("grav")
    ped = frames.get("ped")
    start_hour = start_hour_from(origin, cfg)
    print(f"\n===== {data['label']} =====")
    if data.get("files"):
        print(f"[파일] 사용: {data['files']}" +
              (f"  (전체 CSV: {data['all_files']})" if data.get("all_files") else ""))
    info_lines, warns = data_report(acc, loc, grav, basis, cfg)
    for line in info_lines:
        print("[점검]", line)
    for w in warns:
        print("[경고]", w)
    if origin is not None:
        tz = timezone(timedelta(hours=cfg["utc_offset_hours"]))
        print(f"[점검] 기록 시작 시각: {datetime.fromtimestamp(origin, tz):%Y-%m-%d %H:%M:%S}")
    if check_only:
        return {"label": data["label"], "check": info_lines, "warnings": warns}

    os.makedirs(out_dir, exist_ok=True)

    # 2) 걸음 감지
    steps, sig, sinfo = detect_steps(acc, grav, cfg)
    print(f"[걸음] {sinfo['mode_desc']}, 샘플링 {sinfo['fs_raw']}Hz, "
          f"감지된 걸음 {len(steps)}개 (외딴 피크 {sinfo['isolated_removed']}개 제거)")
    t_start, t_end = float(sig[0][0]), float(sig[0][-1])

    calib = None
    if ped is not None and ped["steps"].notna().sum() >= 2:
        p = ped[(ped["t"] >= t_start) & (ped["t"] <= t_end)]["steps"].dropna()
        if len(p) >= 2:
            phone = int(p.iloc[-1] - p.iloc[0])
            err = (len(steps) - phone) / max(phone, 1) * 100
            calib = {"phone_pedometer_steps": phone, "detected_steps": len(steps),
                     "error_vs_phone_pct": round(err, 1)}
            print(f"[검증] 폰 만보기 {phone}걸음 / 감지 {len(steps)}걸음 -> 차이 {err:+.1f}% "
                  "(폰 만보기도 오차가 있으니 참고값)")
    if true_steps:
        calib = calib or {}
        err = (len(steps) - true_steps) / true_steps * 100
        calib.update({"true_steps": true_steps, "detected_steps": len(steps),
                      "error_pct": round(err, 1)})
        print(f"[보정] 실제 {true_steps}걸음 / 감지 {len(steps)}걸음 -> 오차 {err:+.1f}%"
              + ("  (±5% 안이면 양호)" if abs(err) <= 5 else "  -> prominence_ratio 등 조정 필요"))

    if len(steps) < 10:
        plot_steps(sig, steps, [t_start, t_end], [], None, [], sinfo,
                   os.path.join(out_dir, "steps.png"))
        raise SystemExit("걸음이 너무 적게 감지됨: steps.png를 보고 CONFIG의 prominence_ratio, "
                         "min_prominence 등을 조정하세요.")

    # 3) GPS 정리 + 구간 분할
    gps = clean_gps(loc, steps, cfg)
    bounds, stops, turns = segment(steps, gps, t_start, t_end, cfg)
    print(f"[구간] GPS 점 {0 if gps is None else len(gps)}개, 멈춤 {len(stops)}번, "
          f"모퉁이 {len(turns)}개 -> 구간 {len(bounds) - 1}개")
    print(f"       경계 시각 {[round(b, 1) for b in bounds]}")

    # 4) 요약
    seg_df, steps, day = build_summaries(steps, gps, bounds, stops, start_hour, cfg)
    print("[요약]\n" + seg_df.to_string(index=False))
    print("[하루]", {k: v for k, v in day.items() if k != "mood"})
    print("[성격]", day["mood"])

    if true_steps and true_dist:
        calib["true_dist_m"] = true_dist
        calib["true_stride_m"] = round(true_dist / true_steps, 3)
        calib["gps_dist_m"] = day["total_dist_m"]
        print(f"[보정] 실제 보폭 {true_dist / true_steps:.2f}m, GPS 거리 {day['total_dist_m']}m "
              f"(실제 {true_dist}m) -> 기본 보폭(default_stride_m)을 이 값으로 바꿔도 됨")

    # 5) 진행 선택 + 스타일
    seed = seed if seed is not None else seed_from_day(day)
    prog, top3 = choose_progression(day["mood"], seed)
    style = pick_style(day["variability"], cfg)
    print(f"[선택] 스타일={style}, 후보={top3}, 선택={prog['name']} {prog['chords']}")

    # 6) 작곡
    genres = list(GENRES) + list(NEW_GENRES) if genre == "all" else [genre]
    saved = ["summary.json", "steps.png"]
    songs = {}
    jobs = []                                                  # (장르, 곡 구성) 조합
    for g in genres:
        forms = list(FORMS) if (form == "all" and GENRES.get(g, {}).get("forms")) else [form]
        if g in NEW_GENRES:                                    # 새 장르의 구성: 시간 흐름 / 파트 고정(fixed)만
            forms = ["fixed" if form == "fixed" else "auto"]
        elif form == "fixed":
            forms = ["auto"]
        jobs += [(g, f) for f in forms]
    for g, f in jobs:
        multi_g, multi_f = len(genres) > 1, sum(1 for x, _ in jobs if x == g) > 1
        name = "song" + (f"_{g}" if multi_g else "") + (f"_{f}" if multi_f else "")
        key = g + (f"_{f}" if multi_f else "")
        mid_path = os.path.join(out_dir, name + ".mid")
        songs[key] = compose(seg_df, steps, day, prog, style, seed, mid_path, cfg, genre=g, form=f)
        s_ = songs[key]
        print(f"[곡:{key}] 템포 {s_['bpm']}→{s_['bpm_peak']} BPM, {s_['key']}, {s_['song_length_sec']}초, 편곡 단계 {s_['levels']}")
        if s_.get("form"):
            print(f"[구성:{key}] {s_['form_name']} - {s_['form_why']}")
            print(f"[시작 방식:{key}] {INTRO_KINDS.get(s_.get('intro'), '-')} - {s_.get('intro_why')}")
        if s_.get("intro_random"):
            ir = s_["intro_random"]
            print(f"[시작:{key}] 시작 {ir['bars']}마디 랜덤 진행 {ir['name']}: {' '.join(ir['chords'][:8])} "
                  f"(시드 {ir['seed']} - 같은 진행으로 다시 만들려면 --intro-seed {ir['seed']})")
        if s_.get("harmony_lines"):
            print(f"[화성:{key}] 마디별 코드 (섹션 단위)")
            for line in s_["harmony_lines"]:
                print("       " + line)
        saved.append(name + ".mid")
        if audio:
            for p in render_audio(mid_path, mp3=(audio != "wav"), keep_wav=(audio == "wav"), genre=g):
                saved.append(os.path.basename(p))
        if daw and g not in NEW_GENRES:
            d_dir = os.path.join(out_dir, "daw" + ("" if name == "song" else "_" + name[len("song_"):]))
            export_daw(mid_path, s_, d_dir, g)
            saved.append(os.path.basename(d_dir) + "/")
    song = next(iter(songs.values()))
    print(f"[구조] {song['roles']}, 마디 {song['bars_per_segment']}")

    # 7) 지도, 그래프
    if make_map(gps, bounds, seg_df, stops, turns, os.path.join(out_dir, "route.html")):
        saved.insert(1, "route.html")
    plot_steps(sig, steps, bounds, stops, gps, turns, sinfo, os.path.join(out_dir, "steps.png"))
    if plot_route(gps, bounds, stops, turns, os.path.join(out_dir, "route.png")):
        saved.append("route.png")

    summary = {
        "label": data["label"], "files": data.get("files"),
        "check": info_lines, "warnings": warns, "step_detection": sinfo,
        "calibration": calib, "day": day, "song": song, "seed": int(seed),
        "songs_by_genre": songs if len(songs) > 1 else None,
        "segments": seg_df.to_dict("records"),
        "stops": [{"start": round(a, 1), "end": round(b, 1)} for a, b in stops],
        "turns": turns, "config": cfg,
    }
    with open(os.path.join(out_dir, "summary.json"), "w", encoding="utf-8") as f:
        json.dump(summary, f, ensure_ascii=False, indent=2, default=to_jsonable)
    print(f"완료: {out_dir} 에 {', '.join(saved)} 저장")
    return summary


def find_recordings(folder):
    """batch용: 폴더 안의 zip 파일과, CSV가 들어 있는 하위 폴더를 기록으로 본다."""
    recs = []
    for name in sorted(os.listdir(folder)):
        p = os.path.join(folder, name)
        if os.path.isfile(p) and name.lower().endswith(".zip"):
            recs.append(p)
        elif os.path.isdir(p) and any(f.lower().endswith(".csv") for _, _, fs in os.walk(p) for f in fs):
            recs.append(p)
    return recs


def main():
    for s in (sys.stdout, sys.stderr):
        try:
            s.reconfigure(encoding="utf-8")
        except Exception:
            pass

    ap = argparse.ArgumentParser(description="걸음 데이터 -> MIDI 곡 + 경로 지도")
    ap.add_argument("--dir", help="Sensor Logger 내보내기 zip 파일 또는 압축 푼 폴더")
    ap.add_argument("--acc", help="가속도 CSV 경로 (Accelerometer.csv 또는 TotalAcceleration.csv)")
    ap.add_argument("--loc", help="Location.csv 경로")
    ap.add_argument("--grav", help="Gravity.csv 경로(선택)")
    ap.add_argument("--synthetic", action="store_true", help="합성 데이터로 실행")
    ap.add_argument("--batch", help="이 폴더 안의 모든 기록(zip/폴더)을 차례로 처리")
    ap.add_argument("--make-sample", metavar="DIR", help="Sensor Logger 형식 가짜 CSV를 DIR에 저장")
    ap.add_argument("--check", action="store_true", help="데이터 점검만 하고 끝냄")
    ap.add_argument("--true-steps", type=int, help="보정용: 실제로 센 걸음 수")
    ap.add_argument("--true-dist", type=float, help="보정용: 실제 거리(m), 예: 100")
    ap.add_argument("--out", default=None, help="결과 폴더 (기본: output/<기록 이름>)")
    ap.add_argument("--seed", type=int, default=None, help="곡 선택 시드 고정(생략 시 데이터에서 자동)")
    ap.add_argument("--audio", choices=["mp3", "wav", "none"], default="mp3",
                    help="곡을 소리 파일로도 저장 (기본 mp3, tools/에 FluidSynth와 .sf2 필요)")
    ap.add_argument("--render", nargs="+", metavar="MID", help="이미 있는 .mid 파일을 MP3/WAV로 변환만 함")
    ap.add_argument("--genre", choices=list(GENRES) + list(NEW_GENRES) + ["all"], default="lofi",
                    help="곡 장르: lofi(기본), jazz, pop, ambient(앰비언트 피아노), citypop(밤 시티팝), bossa(보사노바), dnb(드럼앤베이스), pungak(풍악), all(모두 만들어 비교)")
    ap.add_argument("--form", choices=["auto"] + list(FORMS) + ["all", "fixed"], default="auto",
                    help="pop 곡 구성: auto(걸음 데이터로 고름), basic(기본), sabi(サビ 시작), "
                         "jpop(J-pop 정석: C메로·転調), rock(록·애니송형: 기타 솔로·転調), all(전부 만들어 비교), "
                         "fixed(새 장르: 파트 하나 = 8마디 = 걸음 400개)")
    ap.add_argument("--intro", choices=["auto"] + list(INTRO_KINDS), default="auto",
                    help="pop 시작 방식: auto(처음부터 달린 기록만 sabi, 나머지는 drums/guitar/piano 랜덤), "
                         "normal(화음 -> 하이햇), sabi(サビ 시작, 전원이 한 번에), drums(드럼 -> 기타 -> 전원), "
                         "guitar(기타 -> 드럼·베이스 -> 전원), piano(피아노 -> 드럼·베이스 -> 전원)")
    ap.add_argument("--comp", choices=["stab", "arp", "sustain", "pulse8"], default=None,
                    help="pop 반주 방식(생략하면 곡마다 시드로 고름): stab 스탭, arp 분산화음, sustain 길게 깔기, pulse8 8분 펄스")
    ap.add_argument("--chorus", default=None,
                    help="pop 후렴 진행: 4536251, 1564, 6451, 4563, '4361(Just the Two of Us)' 또는 번호 0~4(생략하면 시드로)")
    ap.add_argument("--pre", default=None,
                    help="pop B메로 진행: 장조 6543-2345·2345·4536-25·6415, 단조 4-5-b6-b7·b6-b7-1·4-b6-b7-b3 또는 번호(생략하면 시드로)")
    ap.add_argument("--intro-seed", type=int, default=None,
                    help="pop 시작 섹션 랜덤 진행의 시드(생략하면 실행할 때마다 새로 뽑음, 출력된 시드로 재현)")
    ap.add_argument("--daw", action="store_true",
                    help="DAW용 파일도 저장: 결과 폴더/daw/ 에 트랙별 MIDI·WAV 스템, 섹션 마커 MIDI, README")
    args = ap.parse_args()
    audio = None if args.audio == "none" else args.audio

    if args.render:
        g = args.genre if args.genre != "all" else None
        for mid in args.render:
            made = render_audio(mid, mp3=(args.audio != "wav"), keep_wav=(args.audio == "wav"), genre=g)
            print(f"[소리] {mid} -> {', '.join(made) if made else '실패'}")
        return

    if args.make_sample:
        write_sample(args.make_sample)
        return

    if args.batch:
        recs = find_recordings(args.batch)
        if not recs:
            raise SystemExit(f"{args.batch} 안에 zip 파일이나 CSV 폴더가 없습니다.")
        base = args.out or "output"
        rows = []
        for p in recs:
            try:
                data = load_recording(p)
                s = run(data, os.path.join(base, data["label"]), args.seed, args.check,
                        audio=audio, genre=args.genre, form=args.form, daw=args.daw, intro_seed=args.intro_seed,
                        intro=args.intro, comp=args.comp, chorus=args.chorus, pre=args.pre)
                if args.check:
                    rows.append({"기록": data["label"], "경고": len(s["warnings"])})
                else:
                    rows.append({"기록": data["label"], "분": round(s["day"]["duration_sec"] / 60, 1),
                                 "걸음": s["day"]["steps"], "케이던스": s["day"]["mean_cadence"],
                                 "변동성": s["day"]["variability"], "굴곡도": s["day"]["curviness"],
                                 "스타일": s["song"]["style"], "진행": s["song"]["progression"],
                                 "조": s["song"]["key"], "BPM": s["song"]["bpm"]})
            except (Exception, SystemExit) as e:
                print(f"[실패] {p}: {e}")
                rows.append({"기록": os.path.basename(p), "오류": str(e)[:80]})
        table = pd.DataFrame(rows)
        print("\n===== 기록 비교 =====\n" + table.to_string(index=False))
        os.makedirs(base, exist_ok=True)
        table.to_csv(os.path.join(base, "batch_summary.csv"), index=False, encoding="utf-8-sig")
        print(f"비교표 저장: {base}/batch_summary.csv")
        return

    if args.dir:
        data = load_recording(args.dir)
    elif args.acc:
        data = load_files(args.acc, args.loc, args.grav)
    else:
        if not args.synthetic:
            print("[안내] 입력이 없어 합성 데이터로 실행합니다. (--dir 또는 --acc/--loc 지정)")
        tot, _, loc = make_synthetic()
        data = {"acc": load_xyz(tot), "grav": None, "loc": load_location(loc),
                "label": "synthetic", "files": None}
    out = args.out or os.path.join("output", data["label"])
    run(data, out, args.seed, args.check, args.true_steps, args.true_dist, audio, args.genre, form=args.form,
        daw=args.daw, intro_seed=args.intro_seed, intro=args.intro, comp=args.comp, chorus=args.chorus, pre=args.pre)
