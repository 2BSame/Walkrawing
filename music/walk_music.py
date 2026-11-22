"""걸음 데이터 작곡 프로그램 실행 파일.

실제 코드는 walkmusic/ 폴더에 역할별 모듈로 나뉘어 있다. 무엇을 고치려면 어느 파일을 열지는 README.md 참고.
예전처럼 `import walk_music as wm` 후 wm.run, wm.GENRES 등을 그대로 쓸 수 있다.
"""
import walkmusic as _wm

globals().update({_k: _v for _k, _v in vars(_wm).items() if not _k.startswith("__")})

if __name__ == "__main__":
    _wm.main()
