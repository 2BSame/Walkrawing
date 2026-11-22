"""music/walkmusic(하루 단위 작곡 프로그램)를 불러온다. 음악 코드는 고치지 않고 import해서 쓰기만 한다."""
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))   # Walkrawing/
MUSIC_DIR = os.path.join(ROOT, "music")
if MUSIC_DIR not in sys.path:
    sys.path.insert(0, MUSIC_DIR)

import walkmusic as wm  # noqa: E402

CONFIG = wm.CONFIG
