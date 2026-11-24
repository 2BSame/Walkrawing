"""Dsp.kt 비교용 기준값(scipy): butter sos, sosfilt, fftconvolve → app/src/test/resources/golden/dsp.json"""
import json, os
import numpy as np
from scipy import signal
rng = np.random.default_rng(7)
x = rng.normal(0, 1, 2000)
h = rng.normal(0, 1, 300)
cases = []
for order, kind, f in [(2, "low", 4200.0), (1, "high", 60.0), (4, "low", 420.0), (3, "band", (200.0, 3000.0)), (2, "band", (400.0, 3500.0))]:
    sos = signal.butter(order, f, kind, fs=44100, output="sos")
    cases.append({"order": order, "kind": kind, "f": list(np.atleast_1d(f)), "sos": sos.tolist(), "y": signal.sosfilt(sos, x).tolist()})
out = {"x": x.tolist(), "h": h.tolist(), "conv": signal.fftconvolve(x, h).tolist(), "filters": cases}
p = os.path.join(os.path.dirname(__file__), "..", "app", "src", "test", "resources", "golden", "dsp.json")
json.dump(out, open(p, "w"))
print("ok", p)
