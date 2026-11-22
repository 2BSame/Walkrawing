"""FluidSynth에 들어 있는 sndfile.dll로 MP3를 읽어 numpy 배열로 돌려준다."""
import ctypes, os, sys
import numpy as np
DLL = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "tools", "fluidsynth", "bin", "sndfile.dll")

class SF_INFO(ctypes.Structure):
    _fields_ = [("frames", ctypes.c_int64), ("samplerate", ctypes.c_int), ("channels", ctypes.c_int),
                ("format", ctypes.c_int), ("sections", ctypes.c_int), ("seekable", ctypes.c_int)]

def load(path):
    os.add_dll_directory(os.path.dirname(DLL))
    lib = ctypes.CDLL(DLL)
    lib.sf_version_string.restype = ctypes.c_char_p
    lib.sf_open.restype = ctypes.c_void_p
    lib.sf_open.argtypes = [ctypes.c_char_p, ctypes.c_int, ctypes.POINTER(SF_INFO)]
    lib.sf_readf_float.restype = ctypes.c_int64
    lib.sf_readf_float.argtypes = [ctypes.c_void_p, ctypes.c_void_p, ctypes.c_int64]
    lib.sf_strerror.restype = ctypes.c_char_p
    lib.sf_strerror.argtypes = [ctypes.c_void_p]
    info = SF_INFO()
    h = lib.sf_open(path.encode("mbcs"), 0x10, ctypes.byref(info))
    if not h:
        raise RuntimeError(f"{lib.sf_version_string().decode()}: {lib.sf_strerror(None).decode()}")
    buf = np.zeros((info.frames, info.channels), np.float32)
    got = lib.sf_readf_float(h, buf.ctypes.data, info.frames)
    lib.sf_close.argtypes = [ctypes.c_void_p]; lib.sf_close(h)
    return buf[:got], info.samplerate, lib.sf_version_string().decode()

if __name__ == "__main__":
    a, sr, ver = load(sys.argv[1])
    print(ver, a.shape, sr, f"{len(a)/sr:.1f}s", "peak", float(np.abs(a).max()))
