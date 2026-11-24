"""Walkrawing을 앱처럼 연다: 서버가 꺼져 있으면 창 없이 뒤에서 켜고, 주소창 없는 앱 창(Edge/Chrome --app)으로 연다.

  ..\\.venv\\Scripts\\pythonw.exe launch.py              앱 열기(바탕화면 바로가기가 이것을 부른다)
  ..\\.venv\\Scripts\\python.exe  launch.py --shortcut   바탕화면·시작 메뉴에 'Walkrawing' 바로가기 만들기
  옵션: --port 5190, --lan(같은 와이파이 폰에서도 열리게), --no-window(서버만 켜기)

서버는 앱 창을 닫아도 뒤에서 계속 돈다(곡 만들기가 끝나야 하므로). 끄려면 앱의 설정 > 앱 끄기.
서버 출력은 library/server.log에 남는다.
"""
import argparse
import os
import subprocess
import sys
import time
import urllib.request
import webbrowser

HERE = os.path.dirname(os.path.abspath(__file__))
ICON = os.path.join(HERE, "web", "icons", "walkrawing.ico")
LOG = os.path.join(HERE, "library", "server.log")
BROWSERS = [
    r"%ProgramFiles(x86)%\Microsoft\Edge\Application\msedge.exe",
    r"%ProgramFiles%\Microsoft\Edge\Application\msedge.exe",
    r"%ProgramFiles%\Google\Chrome\Application\chrome.exe",
    r"%ProgramFiles(x86)%\Google\Chrome\Application\chrome.exe",
    r"%LocalAppData%\Google\Chrome\Application\chrome.exe",
]


def _python(windowless):
    """venv의 python.exe / pythonw.exe(창 없음)."""
    d = os.path.dirname(sys.executable)
    exe = os.path.join(d, "pythonw.exe" if windowless else "python.exe")
    return exe if os.path.isfile(exe) else sys.executable


def server_up(port):
    try:
        with urllib.request.urlopen(f"http://127.0.0.1:{port}/api/ping", timeout=1.5) as r:
            return b"walkrawing" in r.read()
    except OSError:
        return False


def start_server(port, lan=False):
    os.makedirs(os.path.dirname(LOG), exist_ok=True)
    log = open(LOG, "a", encoding="utf-8")
    cmd = [_python(False), os.path.join(HERE, "server.py"), "--port", str(port)] + (["--lan"] if lan else [])
    flags = getattr(subprocess, "CREATE_NO_WINDOW", 0) | getattr(subprocess, "CREATE_NEW_PROCESS_GROUP", 0)
    subprocess.Popen(cmd, cwd=HERE, stdout=log, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL,
                     env=dict(os.environ, PYTHONIOENCODING="utf-8"), creationflags=flags, close_fds=True)
    for _ in range(80):                                   # 최대 20초(처음엔 기록 분석으로 늦을 수 있다)
        if server_up(port):
            return True
        time.sleep(0.25)
    return False


def open_window(url):
    for p in BROWSERS:
        exe = os.path.expandvars(p)
        if os.path.isfile(exe):
            subprocess.Popen([exe, f"--app={url}", "--window-size=1320,880"], close_fds=True)
            return exe
    webbrowser.open(url)
    return "기본 브라우저"


def _shortcut(path, target, args, icon):
    ps = ("$s=(New-Object -ComObject WScript.Shell).CreateShortcut($env:LNK);"
          "$s.TargetPath=$env:TGT;$s.Arguments=$env:ARG;$s.WorkingDirectory=$env:WD;"
          "$s.IconLocation=$env:ICO;$s.Description='Walkrawing - 걸음으로 곡 만들기';$s.Save()")
    env = dict(os.environ, LNK=path, TGT=target, ARG=args, WD=HERE, ICO=icon)
    subprocess.run(["powershell", "-NoProfile", "-NonInteractive", "-Command", ps], env=env, check=True,
                   capture_output=True, creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))


def make_shortcuts():
    """바탕화면과 시작 메뉴에 'Walkrawing' 바로가기를 만든다(누르면 launch.py가 창 없이 돈다)."""
    desktop = subprocess.run(["powershell", "-NoProfile", "-Command", "[Environment]::GetFolderPath('Desktop')"],
                             capture_output=True, text=True,
                             creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0)).stdout.strip()
    start_menu = os.path.join(os.environ.get("APPDATA", ""), r"Microsoft\Windows\Start Menu\Programs")
    made = []
    for folder in (desktop, start_menu):
        if folder and os.path.isdir(folder):
            p = os.path.join(folder, "Walkrawing.lnk")
            _shortcut(p, _python(True), f'"{os.path.join(HERE, "launch.py")}"', ICON)
            made.append(p)
    return {"made": made}


def main():
    ap = argparse.ArgumentParser(description="Walkrawing 앱 열기")
    ap.add_argument("--port", type=int, default=5190)
    ap.add_argument("--lan", action="store_true")
    ap.add_argument("--no-window", action="store_true")
    ap.add_argument("--shortcut", action="store_true")
    a = ap.parse_args()
    if a.shortcut:
        for p in make_shortcuts()["made"]:
            print("바로가기:", p)
        return
    url = f"http://localhost:{a.port}/"
    if not server_up(a.port) and not start_server(a.port, a.lan):
        webbrowser.open(url)                              # 서버가 안 뜨면 브라우저에서라도(오류 확인용: library/server.log)
        return
    if not a.no_window:
        open_window(url)


if __name__ == "__main__":
    main()
