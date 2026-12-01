"""걸음 3D 뷰어(walk3d.html)의 변환 로직 + 영상 한 장면 그리기를 파이썬으로 옮긴 기준 구현.

두 가지 일을 한다.
  1) 앱의 Kotlin(engine/Walk3D.kt)이 같은 값을 내는지 비교할 기준값을 만든다(make_golden.py).
  2) 같은 방식으로 장면을 그려 mp4로 묶어 본다(preview.py) — 영상이 제대로 나오는지 눈으로 확인.
원본 JS(CORE)와도 같은지는 check_against_js.mjs(node + three.js 0.174)로 따로 확인한다.
"""
import math
import numpy as np

CFG = dict(size=100.0, heightRatio=0.6, smoothWindow=7, resampleN=300, tubeSamples=900, radiusRatio=0.012)
FOV_DEG = 60.0
NEAR, FAR = 0.1, 2000.0
BG = (0x0b, 0x0d, 0x14)
FOG_NEAR, FOG_FAR = 120.0, 420.0
LIGHT_DIR = np.array([60.0, 120.0, 40.0]); LIGHT_DIR /= np.linalg.norm(LIGHT_DIR)
LIGHT_I = 1.6
SKY = np.array([0xbf, 0xd4, 0xff]) / 255.0
GROUND = np.array([0x20, 0x20, 0x2a]) / 255.0


# ------------------------------------------------------------------ CORE (walk3d.html 과 같은 순서)
def to_local_meters(pts):
    """pts: [(lat, lon, t_ms)] → [(x, y, t)] 동·북 미터, 시간순(안정 정렬)"""
    if len(pts) < 2:
        raise ValueError("좌표가 2개 이상 필요해요")
    lat0, lon0 = pts[0][0], pts[0][1]
    k = math.cos(lat0 * math.pi / 180)
    out = [((p[1] - lon0) * 111320 * k, (p[0] - lat0) * 110540, p[2]) for p in pts]
    return sorted(out, key=lambda p: p[2])


def smooth(pts, w):
    h = w >> 1
    out = []
    for i, p in enumerate(pts):
        lo, hi = max(0, i - h), min(len(pts) - 1, i + h)
        n = hi - lo + 1
        out.append((sum(pts[j][0] for j in range(lo, hi + 1)) / n, sum(pts[j][1] for j in range(lo, hi + 1)) / n, p[2]))
    return out


def resample_by_time(pts, n):
    s = [p for i, p in enumerate(pts) if i == 0 or p[2] > pts[i - 1][2]]
    if len(s) < 2:
        raise ValueError("시간 값이 서로 다른 좌표가 2개 이상 필요해요")
    t0, t1 = s[0][2], s[-1][2]
    out, j = [], 0
    for k in range(n):
        t = t0 + (t1 - t0) * k / (n - 1)
        while j < len(s) - 2 and s[j + 1][2] < t:
            j += 1
        a, b = s[j], s[j + 1]
        f = min(1.0, max(0.0, (t - a[2]) / (b[2] - a[2])))
        out.append((a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f, k / (n - 1)))
    return out, (t1 - t0) / 1000


def to_scene(r, size, height_ratio):
    xs = [p[0] for p in r]; ys = [p[1] for p in r]
    m = max(max(xs) - min(xs), max(ys) - min(ys))
    s = size / m if m > 1e-6 else 1.0
    cx, cy = (min(xs) + max(xs)) / 2, (min(ys) + max(ys)) / 2
    return np.array([[(p[0] - cx) * s, p[2] * size * height_ratio, -(p[1] - cy) * s] for p in r])


class CatmullRom:
    """three.js CatmullRomCurve3(centripetal, 열린 곡선)의 getPoint"""
    def __init__(self, pts):
        self.p = np.asarray(pts, float)

    @staticmethod
    def _calc(x0, x1, x2, x3, dt0, dt1, dt2, w):
        t1 = (x1 - x0) / dt0 - (x2 - x0) / (dt0 + dt1) + (x2 - x1) / dt1
        t2 = (x2 - x1) / dt1 - (x3 - x1) / (dt1 + dt2) + (x3 - x2) / dt2
        t1 *= dt1; t2 *= dt1
        c0, c1 = x1, t1
        c2 = -3 * x1 + 3 * x2 - 2 * t1 - t2
        c3 = 2 * x1 - 2 * x2 + t1 + t2
        return c0 + c1 * w + c2 * w * w + c3 * w * w * w

    def get_point(self, t):
        pts = self.p; l = len(pts)
        p = (l - 1) * t
        ip = math.floor(p); w = p - ip
        if w == 0 and ip == l - 1:
            ip = l - 2; w = 1.0
        p0 = pts[ip - 1] if ip > 0 else pts[0] - pts[1] + pts[0]
        p1 = pts[ip]; p2 = pts[ip + 1]
        p3 = pts[ip + 2] if ip + 2 < l else pts[l - 1] - pts[l - 2] + pts[l - 1]
        d = lambda a, b: float(np.sum((a - b) ** 2))
        dt0 = d(p0, p1) ** 0.25; dt1 = d(p1, p2) ** 0.25; dt2 = d(p2, p3) ** 0.25
        if dt1 < 1e-4: dt1 = 1.0
        if dt0 < 1e-4: dt0 = dt1
        if dt2 < 1e-4: dt2 = dt1
        return np.array([self._calc(p0[i], p1[i], p2[i], p3[i], dt0, dt1, dt2, w) for i in range(3)])

    def get_points(self, m):
        return np.array([self.get_point(d / m) for d in range(m + 1)])


def path_to_3d(raw, cfg=CFG, height_ratio=None):
    local = to_local_meters(raw)
    sm = smooth(local, cfg["smoothWindow"])
    dist = sum(math.hypot(sm[i][0] - sm[i - 1][0], sm[i][1] - sm[i - 1][1]) for i in range(1, len(sm)))
    pts, dur = resample_by_time(sm, cfg["resampleN"])
    vecs = to_scene(pts, cfg["size"], cfg["heightRatio"] if height_ratio is None else height_ratio)
    return CatmullRom(vecs), dist, dur, vecs


def parallel_frames(T):
    ref = np.array([0, 1.0, 0]) if abs(T[0][1]) < 0.9 else np.array([1.0, 0, 0])
    n = np.cross(T[0], ref); n /= np.linalg.norm(n)
    N, B = [n.copy()], [np.cross(T[0], n) / np.linalg.norm(np.cross(T[0], n))]
    for i in range(1, len(T)):
        a, b = T[i - 1], T[i]
        axis = np.cross(a, b); ln = np.linalg.norm(axis)
        if ln > 1e-6:
            axis = axis / ln
            ang = math.acos(max(-1.0, min(1.0, float(a @ b))))
            n = n * math.cos(ang) + np.cross(axis, n) * math.sin(ang) + axis * (axis @ n) * (1 - math.cos(ang))
        n = n - b * (n @ b); n /= np.linalg.norm(n)
        N.append(n.copy())
        bb = np.cross(b, n); B.append(bb / np.linalg.norm(bb))
    return np.array(N), np.array(B)


def hsl_to_rgb(h, s, l):
    """three.js Color.setHSL (sRGB 값 0~1)"""
    def hue(p, q, t):
        if t < 0: t += 1
        if t > 1: t -= 1
        if t < 1 / 6: return p + (q - p) * 6 * t
        if t < 1 / 2: return q
        if t < 2 / 3: return p + (q - p) * 6 * (2 / 3 - t)
        return p
    p = l * (1 + s) if l > 0.5 else None
    q = l * (1 + s) if l <= 0.5 else l + s - l * s
    p = 2 * l - q
    return np.array([hue(p, q, h + 1 / 3), hue(p, q, h), hue(p, q, h - 1 / 3)])


def build_tube(curve, shape, radius, m):
    """튜브 메시: (정점 위치, 정점 색 sRGB, 삼각형 인덱스(n,3), 정점 법선)"""
    P = curve.get_points(m)
    T = []
    for i in range(m + 1):
        a = P[max(0, i - 1)]; b = P[min(m, i + 1)]
        v = b - a; T.append(v / np.linalg.norm(v))
    T = np.array(T)
    N, B = parallel_frames(T)
    if shape == "circle":
        k = 14
        prof = [(math.cos(j / k * 2 * math.pi) * radius, math.sin(j / k * 2 * math.pi) * radius) for j in range(k)]
        flat = False
    else:
        s = radius * 0.9
        prof = [(-s, -s), (s, -s), (s, s), (-s, s)]
        flat = True
    k = len(prof)
    ring = [q for j in range(k) for q in (prof[j], prof[(j + 1) % k])] if flat else prof
    rs = len(ring)
    pos = np.zeros(((m + 1) * rs, 3)); col = np.zeros(((m + 1) * rs, 3))
    for i in range(m + 1):
        c = hsl_to_rgb(0.58 + (0.0 - 0.58) * i / m, 0.8, 0.55)
        for q, (u, v) in enumerate(ring):
            pos[i * rs + q] = P[i] + N[i] * u + B[i] * v
            col[i * rs + q] = c
    idx = []
    for i in range(m):
        for j in range(k):
            a = 2 * j if flat else j
            b = 2 * j + 1 if flat else (j + 1) % k
            v00, v01, v10, v11 = i * rs + a, i * rs + b, (i + 1) * rs + a, (i + 1) * rs + b
            idx += [(v00, v10, v01), (v01, v10, v11)]
    idx = np.array(idx)
    # computeVertexNormals(색인 있는 메시): 면 법선(넓이 가중)을 정점에 더해 정규화
    A, Bv, C = pos[idx[:, 0]], pos[idx[:, 1]], pos[idx[:, 2]]
    fn = np.cross(C - Bv, A - Bv)
    nrm = np.zeros_like(pos)
    for c in range(3):
        np.add.at(nrm, idx[:, c], fn)
    ln = np.linalg.norm(nrm, axis=1, keepdims=True); ln[ln == 0] = 1
    nrm = nrm / ln
    # 영상용: 바깥쪽을 향하게 뒤집은 법선(원본은 DoubleSide 로 화면에서 뒤집는다). 안쪽 면은 그리지 않는다(닫힌 튜브)
    centre = P[np.arange(len(pos)) // rs]
    out = pos - centre
    nrm_out = np.where(np.sum(nrm * out, axis=1, keepdims=True) < 0, -nrm, nrm)
    fcen = pos[idx].mean(axis=1) - centre[idx[:, 0]]
    fn_out = np.where(np.sum(fn * fcen, axis=1, keepdims=True) < 0, -fn, fn)
    fn_out = fn_out / np.maximum(np.linalg.norm(fn_out, axis=1, keepdims=True), 1e-12)
    return pos, col, idx, nrm, nrm_out, fn_out


# ------------------------------------------------------------------ 카메라(updateFly)와 장면 그리기
class FlyCamera:
    def __init__(self, curve, size=CFG["size"]):
        self.c, self.size = curve, size
        self.snap = True
        self.pos = np.zeros(3); self.target = np.zeros(3)

    def update(self, u, dt):
        c = self.c; size = self.size
        cur = c.get_point(u)
        tan = c.get_point(min(1, u + 0.002)) - c.get_point(max(0, u - 0.002)); tan /= np.linalg.norm(tan)
        ahead = c.get_point(min(1, u + 0.03))
        desired = cur - tan * size * 0.08 + np.array([0, size * 0.04, 0])
        if self.snap:
            self.pos = desired.copy(); self.target = ahead.copy(); self.snap = False
        else:
            self.pos = self.pos + (desired - self.pos) * (1 - math.exp(-dt * 4))
            self.target = self.target + (ahead - self.target) * (1 - math.exp(-dt * 6))
        return self.pos.copy(), self.target.copy()


def look_at_basis(eye, target):
    """three.js camera.lookAt: 카메라는 -Z를 본다. 돌려주는 값: (오른쪽 x, 위 y, 뒤 z) 단위벡터"""
    z = eye - target; z /= np.linalg.norm(z)
    x = np.cross(np.array([0, 1.0, 0]), z)
    if np.linalg.norm(x) < 1e-9:
        x = np.cross(np.array([0, 0, 1.0]), z)
    x /= np.linalg.norm(x)
    y = np.cross(z, x)
    return x, y, z


def srgb_to_lin(c):
    c = np.asarray(c, float)
    return np.where(c <= 0.04045, c / 12.92, ((c + 0.055) / 1.055) ** 2.4)


def lin_to_srgb(c):
    c = np.clip(np.asarray(c, float), 0, 1)
    return np.where(c <= 0.0031308, c * 12.92, 1.055 * c ** (1 / 2.4) - 0.055)


def shade(normals, base_srgb, dist):
    """MeshStandardMaterial 비슷하게: 확산 = 색/π × (반구광 + 1.6×직사광), 뒤에 안개"""
    diffuse = srgb_to_lin(base_srgb) * (1 - 0.25)
    hemi = GROUND + (SKY - GROUND) * (0.5 + 0.5 * normals[:, 1:2])
    hemi = srgb_to_lin(hemi) if False else hemi
    ndl = np.clip(normals @ LIGHT_DIR, 0, None)[:, None]
    lin = diffuse / math.pi * (hemi + LIGHT_I * ndl)
    rgb = lin_to_srgb(lin)
    f = np.clip((dist - FOG_NEAR) / (FOG_FAR - FOG_NEAR), 0, 1)[:, None]
    return rgb * (1 - f) + (np.array(BG) / 255.0) * f


def frame_triangles(tube, eye, target, w, h):
    """한 장면에서 그릴 삼각형만(카메라를 등진 면·가까운 면 제외). 돌려주는 값:
    (화면좌표 (n,3,2), 1/깊이 (n,3), 색 8비트 (n,3), 삼각형 번호 (n,))"""
    pos, col, idx, _nrm, nrm, fn_out = tube
    x, y, z = look_at_basis(eye, target)
    rel = pos - eye
    cam = np.stack([rel @ x, rel @ y, rel @ z], axis=1)           # 카메라 좌표(앞쪽은 z<0)
    f = 1 / math.tan(math.radians(FOV_DEG) / 2)
    tri = cam[idx]                                                # (n,3,3)
    depth = -tri[:, :, 2]
    centre = pos[idx].mean(axis=1)
    toward = eye - centre
    ok = np.all(depth > NEAR, axis=1) & (np.sum(fn_out * toward, axis=1) > 0)
    sel = np.nonzero(ok)[0]
    tri, depth, centre, toward = tri[sel], depth[sel], centre[sel], toward[sel]
    sx = tri[:, :, 0] * f / depth * (h / 2) + w / 2
    sy = h / 2 - tri[:, :, 1] * f / depth * (h / 2)
    scr = np.stack([sx, sy], axis=2)
    n = nrm[idx[sel]].mean(axis=1)                                # 면 법선 = 정점 법선 평균
    n /= np.maximum(np.linalg.norm(n, axis=1, keepdims=True), 1e-12)
    rgb = shade(n, col[idx[sel]].mean(axis=1), np.linalg.norm(toward, axis=1))
    rgb8 = np.clip(np.rint(rgb * 255), 0, 255).astype(int)
    return scr, 1.0 / depth, rgb8, sel


def rasterize(scr, invz, rgb8, w, h, marker=None):
    """깊이 버퍼(1/깊이가 클수록 앞) 방식. 화소 중심(+0.5)이 삼각형 안에 있으면 칠한다. marker = (mx, my, 화면 반지름, 깊이, 세계 반지름)"""
    img = np.zeros((h, w, 3), np.uint8); img[:] = BG
    zb = np.zeros((h, w))
    for t in range(len(scr)):
        (x0, y0), (x1, y1), (x2, y2) = scr[t]
        area = (x1 - x0) * (y2 - y0) - (x2 - x0) * (y1 - y0)
        if abs(area) < 1e-12:
            continue
        xa = max(0, int(math.floor(min(x0, x1, x2) - 0.5))); xb = min(w - 1, int(math.ceil(max(x0, x1, x2) - 0.5)))
        ya = max(0, int(math.floor(min(y0, y1, y2) - 0.5))); yb = min(h - 1, int(math.ceil(max(y0, y1, y2) - 0.5)))
        if xa > xb or ya > yb:
            continue
        px = np.arange(xa, xb + 1) + 0.5
        py = (np.arange(ya, yb + 1) + 0.5)[:, None]
        w0 = ((x1 - px) * (y2 - py) - (x2 - px) * (y1 - py)) / area
        w1 = ((x2 - px) * (y0 - py) - (x0 - px) * (y2 - py)) / area
        w2 = 1.0 - w0 - w1
        inside = (w0 >= 0) & (w1 >= 0) & (w2 >= 0)
        z = w0 * invz[t, 0] + w1 * invz[t, 1] + w2 * invz[t, 2]
        reg = zb[ya:yb + 1, xa:xb + 1]
        m = inside & (z > reg)
        reg[m] = z[m]
        img[ya:yb + 1, xa:xb + 1][m] = rgb8[t]
    if marker is not None:
        mx, my, mr, dm, big_r = marker
        if dm > NEAR and mr > 0:
            xa = max(0, int(math.floor(mx - mr))); xb = min(w - 1, int(math.ceil(mx + mr)))
            ya = max(0, int(math.floor(my - mr))); yb = min(h - 1, int(math.ceil(my + mr)))
            for yy in range(ya, yb + 1):
                for xx in range(xa, xb + 1):
                    dx, dy = xx + 0.5 - mx, yy + 0.5 - my
                    q = dx * dx + dy * dy
                    if q > mr * mr:
                        continue
                    nz = math.sqrt(1 - q / (mr * mr))
                    zz = 1.0 / (dm - big_r * nz)
                    if zz > zb[yy, xx]:
                        zb[yy, xx] = zz
                        v = int(np.rint(255 * (0.6 + 0.4 * nz)))
                        img[yy, xx] = (v, v, v)
    return img


def marker_params(p, eye, target, w, h, radius):
    x, y, z = look_at_basis(eye, target)
    rel = p - eye
    depth = -(rel @ z)
    f = 1 / math.tan(math.radians(FOV_DEG) / 2)
    return (rel @ x * f / depth * (h / 2) + w / 2, h / 2 - rel @ y * f / depth * (h / 2), radius * f / depth * (h / 2), depth, radius)


def render_scene(curve, tube, cam, u, dt, w, h):
    eye, target = cam.update(u, dt)
    scr, invz, rgb8, _ = frame_triangles(tube, eye, target, w, h)
    mk = marker_params(curve.get_point(u), eye, target, w, h, CFG["size"] * CFG["radiusRatio"] * 2.2)
    return rasterize(scr, invz, rgb8, w, h, mk), (eye, target)


def demo_path():
    """walk3d.html 의 demoData 와 같은 모양(좌표는 같은 규칙, 난수는 같은 선형합동식)"""
    way = [[0, 0], [100, 0], [100, 60], [40, 60], [40, 140], [160, 140]]
    lat0, lon0 = 36.5684, 128.7294
    pts = []; t = 0; seed = [7]

    def rnd():
        seed[0] = (seed[0] * 16807) % 2147483647
        return seed[0] / 2147483647 - 0.5

    def push(x, y):
        nonlocal t
        pts.append((lat0 + (y + rnd() * 3) / 110540, lon0 + (x + rnd() * 3) / (111320 * math.cos(lat0 * math.pi / 180)), t))
        t += 1000
    for i in range(len(way) - 1):
        x0, y0 = way[i]; x1, y1 = way[i + 1]
        steps = round(math.hypot(x1 - x0, y1 - y0) / 1.3)
        for s in range(steps):
            push(x0 + (x1 - x0) * s / steps, y0 + (y1 - y0) * s / steps)
        if i == 1:
            for s in range(25):
                push(x1, y1)
    push(*way[-1])
    return pts
