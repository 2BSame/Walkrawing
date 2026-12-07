"""앱 아이콘(걸음이 모여 하나의 작품이 되는 모습): 어두운 바탕 + 금색·크림·흰 점의 나선.
점의 자리·크기·색은 앱 안 SpiralMark(Kotlin)와 같은 식이다: 해바라기 배열(황금각), 바깥으로 갈수록 크게.
출력: app/src/main/res/drawable/ic_launcher_fg.xml (적응형 아이콘 앞그림, 108dp 중 가운데 66dp가 안전 영역)"""
import math, os
HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "..", "app", "src", "main", "res", "drawable", "ic_launcher_fg.xml")
COLORS = ["#FFE09A3A", "#FFEBC277", "#FFE9E6DF"]          # 금색 · 연한 금색 · 흰 점
PATTERN = [0, 2, 1, 0, 1, 2, 0, 1]

def dots(n=24, R=30.0):
    golden = math.pi * (3 - math.sqrt(5))
    out = []
    for i in range(n):
        t = (i + 0.6) / n
        r = R * math.sqrt(t) * 0.86
        a = i * golden + 0.4
        size = 1.0 + 3.2 * t
        out.append((54 + r * math.cos(a), 54 + r * math.sin(a), size, COLORS[PATTERN[i % len(PATTERN)]]))
    return out

def circle(x, y, r):
    return f"M{x - r:.2f},{y:.2f}a{r:.2f},{r:.2f} 0,1 0,{2 * r:.2f},0a{r:.2f},{r:.2f} 0,1 0,{-2 * r:.2f},0Z"

paths = "\n".join(f'    <path android:fillColor="{c}" android:pathData="{circle(x, y, s)}" />' for x, y, s, c in dots())
open(OUT, "w", encoding="utf-8").write(f'''<?xml version="1.0" encoding="utf-8"?>
<!-- 앱 아이콘 앞그림: 걸음(점)이 나선으로 모여 하나의 작품이 되는 모습. tools/make_icon.py가 만든다 -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">
{paths}
</vector>
''')
print(OUT)

# 알림 작은 아이콘(흰 점만, 24dp): 같은 나선을 크게
OUT2 = os.path.join(HERE, "..", "app", "src", "main", "res", "drawable", "ic_walk.xml")
k = 24 / 66.0
small = "\n".join(f'    <path android:fillColor="#FFFFFFFF" android:pathData="{circle(12 + (x - 54) * k, 12 + (y - 54) * k, max(0.55, s * k * 1.15))}" />'
                  for x, y, s, c in dots())
open(OUT2, "w", encoding="utf-8").write(f'''<?xml version="1.0" encoding="utf-8"?>
<!-- 알림 아이콘: 앱 아이콘의 점 나선(흰색). tools/make_icon.py가 만든다 -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp" android:height="24dp" android:viewportWidth="24" android:viewportHeight="24">
{small}
</vector>
''')
print(OUT2)
