"""지도(route.html)와 그래프(steps.png, route.png)

(walk_music.py를 역할별로 나눈 모듈. 다른 모듈에서 쓰는 이름은 아래 import에 모여 있다.)
"""
import math
import numpy as np

# ----------------------------------------------------------------------------
# 7. 지도와 그래프
# ----------------------------------------------------------------------------
SEG_COLORS = ["#e6194b", "#3cb44b", "#4363d8", "#f58231", "#911eb4",
              "#008080", "#9a6324", "#800000", "#808000", "#000075"]


def latlon_at(gps, t):
    return (float(np.interp(t, gps["t"], gps["lat"])), float(np.interp(t, gps["t"], gps["lon"])))


def make_map(gps, bounds, seg_df, stops, turns, out_path):
    try:
        import folium
    except ImportError:
        print("[지도] folium이 설치되지 않아 건너뜀: pip install folium")
        return False
    if gps is None or len(gps) < 2:
        print("[지도] GPS 점이 부족해 건너뜀")
        return False
    m = folium.Map(location=[gps["lat"].iloc[0], gps["lon"].iloc[0]], zoom_start=17)
    for k in range(len(bounds) - 1):
        g = gps[(gps["t"] >= bounds[k]) & (gps["t"] <= bounds[k + 1])]
        if len(g) < 2:
            continue
        info = seg_df.loc[k]
        tip = (f"구간 {k} ({info['kind']})  {info['duration']}초  걸음 {info['steps']}  "
               f"케이던스 {info['cadence']}  에너지 {info['energy']}  {info['dist_m']}m")
        folium.PolyLine(list(zip(g["lat"], g["lon"])), weight=6, opacity=0.85,
                        color=SEG_COLORS[k % len(SEG_COLORS)], tooltip=tip).add_to(m)
        folium.Marker(latlon_at(gps, bounds[k]), tooltip=f"구간 {k} 시작 ({bounds[k]:.0f}초)",
                      icon=folium.DivIcon(html=f'<div style="font:bold 12px sans-serif;'
                                               f'background:white;border:2px solid '
                                               f'{SEG_COLORS[k % len(SEG_COLORS)]};'
                                               f'border-radius:50%;width:20px;height:20px;'
                                               f'text-align:center;line-height:17px">{k}</div>')
                      ).add_to(m)
    folium.Marker([gps["lat"].iloc[0], gps["lon"].iloc[0]], tooltip="시작",
                  icon=folium.Icon(color="green")).add_to(m)
    folium.Marker([gps["lat"].iloc[-1], gps["lon"].iloc[-1]], tooltip="끝",
                  icon=folium.Icon(color="red")).add_to(m)
    for a, b in stops:                       # 멈춤 지점 (원 크기 = 멈춘 시간)
        folium.CircleMarker(latlon_at(gps, (a + b) / 2), radius=min(4 + (b - a) / 5, 15),
                            color="black", fill=True, fill_opacity=0.5,
                            tooltip=f"멈춤 {b - a:.0f}초 ({a:.0f}~{b:.0f}초)").add_to(m)
    for tr in turns:                         # 모퉁이
        folium.CircleMarker([tr["lat"], tr["lon"]], radius=6, color="orange", fill=True,
                            tooltip=f"모퉁이 {tr['angle']:.0f}도 ({tr['t']:.0f}초)").add_to(m)
    m.fit_bounds([[gps["lat"].min(), gps["lon"].min()], [gps["lat"].max(), gps["lon"].max()]])
    m.save(out_path)
    return True


def plot_steps(sig, steps, bounds, stops, gps, turns, info, out_path):
    """확인용 그래프: ① 걸음 감지(30초) ② 케이던스와 구간 경계 ③ 속도와 모퉁이."""
    try:
        import matplotlib
        matplotlib.use("Agg")
        import matplotlib.pyplot as plt
    except ImportError:
        print("[그래프] matplotlib이 없어 건너뜀")
        return
    t, smooth = sig
    fig, axes = plt.subplots(3, 1, figsize=(13, 9))

    ax = axes[0]
    t0 = float(steps["t"].iloc[0]) - 2 if len(steps) else float(t[0])
    m = (t >= t0) & (t <= t0 + 30)
    ax.plot(t[m], smooth[m], lw=1)
    s = steps[(steps["t"] >= t0) & (steps["t"] <= t0 + 30)]
    ax.plot(s["t"], s["amp"], "rv", ms=6)
    ax.set_title(f"1) step detection, 30 s from first step  (mode={info['mode']}, "
                 f"fs={info['fs']:.0f}Hz, prominence={info['prominence']})  "
                 "-> one red mark per footstep?")
    ax.set_xlabel("time (s)")

    ax = axes[1]
    ax.plot(steps["t"], steps["cadence"], ".", ms=3, alpha=0.5, label="cadence")
    ax.plot(steps["t"], steps["cadence"].rolling(9, center=True, min_periods=3).median(),
            lw=1.5, label="median")
    for a, b in stops:
        ax.axvspan(a, b, color="gray", alpha=0.3)
    for k, b in enumerate(bounds):
        ax.axvline(b, color="k", lw=1, ls="--")
        if k < len(bounds) - 1:
            ax.text((b + bounds[k + 1]) / 2, 0.97, str(k), transform=ax.get_xaxis_transform(),
                    ha="center", va="top", fontsize=10, fontweight="bold")
    ax.set_ylabel("steps/min")
    ax.set_title("2) cadence, segment boundaries (dashed), stops (gray)")
    ax.legend(loc="lower right", fontsize=8)

    ax = axes[2]
    if gps is not None:
        ax.plot(gps["t"], gps["speed"], lw=1)
        for tr in turns:
            ax.axvline(tr["t"], color="orange", lw=1.5)
        ax.set_title(f"3) speed (source={gps['speed_src'].iloc[0]}), turns (orange)")
    else:
        ax.set_title("3) no GPS data")
    for b in bounds:
        ax.axvline(b, color="k", lw=1, ls="--")
    ax.set_ylabel("m/s")
    ax.set_xlabel("time (s)")
    for a in axes[1:]:
        a.set_xlim(bounds[0], bounds[-1])
    fig.tight_layout()
    fig.savefig(out_path, dpi=110)
    plt.close(fig)


def plot_route(gps, bounds, stops, turns, out_path):
    """인터넷 없이 보는 경로 그림: 구간별 색, 구간 번호, 멈춤(검정), 모퉁이(주황)."""
    if gps is None or len(gps) < 2:
        return False
    try:
        import matplotlib
        matplotlib.use("Agg")
        import matplotlib.pyplot as plt
    except ImportError:
        return False
    lat0 = float(gps["lat"].mean())
    lon0 = float(gps["lon"].mean())

    def xy(la, lo):   # 위경도 -> 중심 기준 미터
        return ((np.asarray(lo) - lon0) * 111320.0 * math.cos(math.radians(lat0)),
                (np.asarray(la) - lat0) * 111320.0)
    fig, ax = plt.subplots(figsize=(8, 8))
    for k in range(len(bounds) - 1):
        g = gps[(gps["t"] >= bounds[k]) & (gps["t"] <= bounds[k + 1])]
        if len(g) < 2:
            continue
        x, y = xy(g["lat"], g["lon"])
        c = SEG_COLORS[k % len(SEG_COLORS)]
        ax.plot(x, y, color=c, lw=3)
        ax.annotate(str(k), (x[0], y[0]), fontsize=10, fontweight="bold", color=c,
                    bbox=dict(boxstyle="circle,pad=0.2", fc="white", ec=c))
    for a, b in stops:
        x, y = xy(*latlon_at(gps, (a + b) / 2))
        ax.plot(x, y, "o", color="black", ms=min(5 + (b - a) / 4, 16), alpha=0.6)
    for tr in turns:
        x, y = xy(tr["lat"], tr["lon"])
        ax.plot(x, y, "o", mfc="none", mec="orange", mew=2.5, ms=12)
    x, y = xy(gps["lat"].iloc[0], gps["lon"].iloc[0])
    ax.plot(x, y, "g^", ms=12, label="start")
    x, y = xy(gps["lat"].iloc[-1], gps["lon"].iloc[-1])
    ax.plot(x, y, "rs", ms=10, label="end")
    ax.set_aspect("equal")
    ax.set_xlabel("east (m)")
    ax.set_ylabel("north (m)")
    ax.set_title("route: segments (numbers), stops (black), turns (orange)")
    ax.legend(loc="best", fontsize=8)
    ax.grid(alpha=0.3)
    fig.tight_layout()
    fig.savefig(out_path, dpi=110)
    plt.close(fig)
    return True
