r"""앱 아이콘 만들기(PIL): web/icons/ 에 192·512 PNG, 가장자리 여백이 있는 maskable PNG, 바로가기용 .ico.

  ..\..\.venv\Scripts\python.exe tools\make_icons.py
모양: 어두운 바탕 + 분홍 점(앱 표시) + 흰 걸음 길(굽은 선과 발자국 점).
"""
import math
import os

from PIL import Image, ImageDraw

OUT = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "web", "icons")
BG, ACCENT, INK = (15, 15, 15, 255), (255, 61, 110, 255), (241, 241, 241, 255)


def draw(size, pad=0.0, rounded=True):
    S = size * 4                                          # 크게 그려서 줄이면 테두리가 매끄럽다
    im = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    g = ImageDraw.Draw(im)
    if rounded:
        g.rounded_rectangle([0, 0, S - 1, S - 1], radius=int(S * 0.22), fill=BG)
    else:
        g.rectangle([0, 0, S, S], fill=BG)
    inner = S * (1 - 2 * pad)
    o = S * pad
    P = lambda x, y: (o + x * inner, o + y * inner)
    # 걸음 길: 아래 왼쪽에서 위 오른쪽으로 굽는 선
    pts = [P(0.2 + 0.6 * t, 0.78 - 0.5 * t - 0.12 * math.sin(t * math.pi * 1.6)) for t in [i / 60 for i in range(61)]]
    w = inner * 0.035                                     # 선 반지름: 점을 촘촘히 찍어 매끄러운 굵은 선
    for i in range(len(pts) - 1):
        (x0, y0), (x1, y1) = pts[i], pts[i + 1]
        for k in range(8):
            x, y = x0 + (x1 - x0) * k / 8, y0 + (y1 - y0) * k / 8
            g.ellipse([x - w, y - w, x + w, y + w], fill=INK)
    for x, y in (pts[0], pts[-1]):
        r = inner * 0.06
        g.ellipse([x - r, y - r, x + r, y + r], fill=INK)
    cx, cy = P(0.3, 0.3)
    r = inner * 0.11
    g.ellipse([cx - r, cy - r, cx + r, cy + r], fill=ACCENT)
    return im.resize((size, size), Image.LANCZOS)


def main():
    os.makedirs(OUT, exist_ok=True)
    for s in (192, 512):
        draw(s).save(os.path.join(OUT, f"icon-{s}.png"))
    draw(512, pad=0.1, rounded=False).save(os.path.join(OUT, "icon-maskable-512.png"))
    draw(256).save(os.path.join(OUT, "walkrawing.ico"), sizes=[(16, 16), (24, 24), (32, 32), (48, 48), (64, 64), (128, 128), (256, 256)])
    draw(64).save(os.path.join(OUT, "favicon.png"))
    print("아이콘:", OUT)


if __name__ == "__main__":
    main()
