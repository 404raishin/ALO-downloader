#!/usr/bin/env python3
"""The real installer on a real Windows: installs ALO, downloads with it from a server on this
computer, updates it while it downloads, checks that its data stays, and uninstalls it. Needs Pillow.
Usage: test-installer.py old.msi new.msi portable.zip   (versions 0.1.0-beta.1 and 0.1.0-beta.2)
       test-installer.py release.msi                    (only: install, download, uninstall)
"""
import base64
import ctypes
import ctypes.wintypes as w
import io
import json
import os
import re
import sqlite3
import subprocess
import sys
import threading
import time
import zipfile
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

from PIL import ImageGrab

sys.stdout.reconfigure(encoding="utf-8")
OLD, NEW = (str(Path(p).resolve()) for p in (sys.argv[1:3] * 2)[:2])
PORTABLE = sys.argv[3] if len(sys.argv) > 3 else None
LOCAL = Path(os.environ["LOCALAPPDATA"])
APP = LOCAL / "ALO Downloader"
DATA = LOCAL / "ALO"
KEPT = DATA / "kept-by-test.txt"
SAVED = Path.home() / "Downloads/ALO"
CLIP = (Path(__file__).resolve().parent.parent / "testdata/alo-test-clip.mp4").read_bytes()
SLOW_BYTES = 6_000_000
BEGAN = time.time()
user32 = ctypes.windll.user32
failures = []
ranges = []


class Site(BaseHTTPRequestHandler):
    """Any .mp4 is the test clip; one called slow… takes 12 seconds."""

    def do_GET(self):
        slow = "/slow" in self.path
        # An empty MP4 box makes the clip bigger and still playable.
        rest = SLOW_BYTES - len(CLIP)
        body = CLIP + rest.to_bytes(4, "big") + b"free" + bytes(rest - 8) if slow else CLIP
        begin = re.match(r"bytes=(\d+)-", self.headers.get("Range", ""))
        first = int(begin[1]) if begin else 0
        ranges.append((self.path, first))
        self.send_response(206 if begin else 200)
        self.send_header("Content-Type", "video/mp4")
        self.send_header("Accept-Ranges", "bytes")
        if begin:
            self.send_header("Content-Range", f"bytes {first}-{len(body) - 1}/{len(body)}")
        self.send_header("Content-Length", str(len(body) - first))
        self.end_headers()
        if self.command == "HEAD":
            return
        try:
            step = SLOW_BYTES // 120 if slow else len(body)
            for at in range(first, len(body), step):
                self.wfile.write(body[at:at + step])
                if slow:
                    time.sleep(0.1)
        except OSError:
            pass  # ALO was killed.

    do_HEAD = do_GET

    def log_message(self, *_):
        pass


site = ThreadingHTTPServer(("127.0.0.1", 0), Site)
threading.Thread(target=site.serve_forever, daemon=True).start()


def link(name):
    return f"http://127.0.0.1:{site.server_port}/{name}.mp4"


def tasks():
    """ALO's own list of downloads: link to state."""
    try:
        with sqlite3.connect(f"file:{(DATA / 'alo.db').as_posix()}?mode=ro", uri=True) as db:
            return dict(db.execute("SELECT url, status FROM tasks"))
    except sqlite3.Error as error:
        return {"error": str(error)}


def saved(name):
    return [f for f in SAVED.rglob("*") if f.is_file() and f.name.startswith(name)]


def give(name):
    """What another program does that opens ALO with a link."""
    subprocess.run([str(APP / "ALO.exe"), link(name)], timeout=60)


def downloaded(name, seconds=90):
    done = wait(f"the download of {name}", lambda: tasks().get(link(name)) in ("COMPLETED", "FAILED"), seconds)
    size = SLOW_BYTES if name.startswith("slow") else len(CLIP)
    files = [(f.name, f.stat().st_size) for f in saved(name)]
    expect(f"{name} is saved in Downloads: {files}, {tasks()}", done and len(files) == 1 and files[0][1] > min(size, len(CLIP)) * 0.8)


def running(name):
    wait(f"{name} running", lambda: any(path == f"/{name}.mp4" for path, _ in ranges) and tasks().get(link(name)) == "RUNNING")
    time.sleep(4)


def went_on(name):
    began = [first for path, first in ranges if path == f"/{name}.mp4"]
    expect(f"{name} went on where it was: {began}", began and began[-1] > 0)


def helpers():
    """Python, ffmpeg and ALO's own Edge."""
    text = powershell("Get-CimInstance Win32_Process | Where-Object { ($_.CommandLine -like '*\\ALO\\browser\\*' -and $_.Name -ne 'powershell.exe') -or $_.ExecutablePath -like '%s\\*' } | "
                      "ForEach-Object { \"$($_.ProcessId) $($_.Name)\" }" % APP)
    return text.splitlines()


def close_window():
    WM_CLOSE = 0x10
    user32.PostMessageW(user32.FindWindowW(None, "ALO"), WM_CLOSE, 0, 0)


def written_elsewhere():
    """New files of this user outside ALO's own folders and Downloads that ALO can have made."""
    places = [LOCAL / "Temp", Path(os.environ["APPDATA"]), Path.home()]
    names = re.compile(r"jna|windows-x64|skiko|sqlite|coil|tdjni|tdl|libs-|hsperf|yt-dlp|gallery-dl|aria2|imageio|\balo\b", re.I)
    found = set()
    for place in places:
        for file in (place.iterdir() if place == Path.home() else place.rglob("*")):
            try:
                if names.search(file.name) and max(file.stat().st_mtime, file.stat().st_ctime) > BEGAN:
                    found.add(str(file))
            except OSError:
                pass
    return sorted(f for f in found if "Start Menu" not in f and "msi" not in f.lower())


def shot(name):
    image = ImageGrab.grab()
    image.thumbnail((1000, 1000))
    out = io.BytesIO()
    image.convert("RGB").save(out, "JPEG", quality=60)
    print("SHOT", name, base64.b64encode(out.getvalue()).decode(), flush=True)


def powershell(script):
    return subprocess.run(["powershell", "-NoProfile", "-Command", script], capture_output=True, text=True).stdout.strip()


def processes():
    """Everything that runs from the install folder, as pid to command line."""
    text = powershell("Get-CimInstance Win32_Process | Where-Object ExecutablePath -like '%s\\*' | "
                      "Select-Object ProcessId, CommandLine | ConvertTo-Json" % APP)
    found = json.loads(text) if text else []
    return {p["ProcessId"]: p["CommandLine"] for p in (found if isinstance(found, list) else [found])}


def windows(title):
    found = []

    @ctypes.WINFUNCTYPE(ctypes.c_bool, w.HWND, w.LPARAM)
    def each(window, _):
        text = ctypes.create_unicode_buffer(200)
        user32.GetWindowTextW(window, text, 200)
        pid = w.DWORD()
        user32.GetWindowThreadProcessId(window, ctypes.byref(pid))
        if user32.IsWindowVisible(window) and text.value.startswith(title):
            found.append((pid.value, text.value))
        return True

    user32.EnumWindows(each, 0)
    return found


def wait(what, condition, seconds=60):
    end = time.time() + seconds
    while time.time() < end:
        value = condition()
        if value:
            return value
        time.sleep(1)
    expect(f"{what} within {seconds} s", False)


def expect(what, ok):
    print("OK  " if ok else "FAIL", what, flush=True)
    if not ok:
        failures.append(what)
        shot(f"failure-{len(failures)}")
        print("  processes:", processes(), "windows:", [w for w in windows("") if w[1]], flush=True)


def msiexec(name, *args):
    start = time.time()
    code = subprocess.run(["msiexec", *args, "/qn", "/norestart", "/l*v", f"msi-{name}.log"]).returncode
    print(f"msiexec {name}: {code} in {time.time() - start:.0f} s", flush=True)
    for line in Path(f"msi-{name}.log").read_text("utf-16", "replace").splitlines():
        if re.search("SUCCESS|return value 3|Must reboot.*exe", line) and "policy" not in line:
            print("  ", line[:300])
    return code


def installed():
    """Versions in Windows' list of apps. Under an elevated user, as here, Windows keeps it in HKLM."""
    return powershell("foreach ($hive in 'HKCU', 'HKLM') { "
                      "Get-ChildItem ${hive}:\\Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall | "
                      "ForEach-Object { if ($_.GetValue('DisplayName') -eq 'ALO') { $_.GetValue('DisplayVersion') } } }").splitlines()


def start_alo(name="start"):
    began = time.time()
    subprocess.Popen([str(APP / "ALO.exe")])
    while time.time() - began < 60 and not windows("ALO"):
        time.sleep(0.05)
    print(f"INFO {name}: window after {time.time() - began:.1f} s")
    pid, _ = (wait("ALO's window", lambda: windows("ALO")) or [(0, "")])[0]
    time.sleep(5)
    expect("the window belongs to the installed ALO", pid in processes())
    return pid


expect("the installer has ALO's own actions", b"CloseAlo" in Path(OLD).read_bytes())
expect("installs without a question", msiexec("install", "/i", OLD) == 0)
expect("it is in the user's own folder", (APP / "ALO.exe").exists())
expect(f"Windows lists it: {installed()}", installed() == ["0.1.1"] if PORTABLE else len(installed()) == 1)
menu = list((Path(os.environ["APPDATA"]) / "Microsoft/Windows/Start Menu/Programs").rglob("ALO.lnk"))
desktop = Path(powershell("[Environment]::GetFolderPath('Desktop')")) / "ALO.lnk"
expect(f"start menu {menu} and desktop shortcut", len(menu) == 1 and desktop.exists())
size = sum(f.stat().st_size for f in APP.rglob("*") if f.is_file())
sizes = sorted(((f.stat().st_size >> 20, f.name) for f in APP.rglob("*") if f.is_file()), reverse=True)
print("INFO biggest files (MB):", sizes[:14])
print(f"INFO msi {os.path.getsize(OLD) >> 20} MB, installed {size >> 20} MB")

OLD_LIBRARY = Path(os.environ["TEMP"]) / "windows-x64123/tdjsonjava.dll"
OLD_LIBRARY.parent.mkdir()
OLD_LIBRARY.write_text("left by an earlier ALO")
first = start_alo("first start")
shot("installed")
print("INFO processes", processes())
KEPT.write_text("logins")
began = time.time()
second = subprocess.Popen([str(APP / "ALO.exe"), link("first")])
wait("the end of a second start", lambda: second.poll() is not None)
expect("a second start hands over", second.returncode == 0 and [p for p, _ in windows("ALO")] == [first])
downloaded("first")
print(f"INFO link to saved file: {time.time() - began:.1f} s")
shot("downloaded")

give("slow-hidden")
running("slow-hidden")
close_window()
wait("the window to go", lambda: not windows("ALO"), 10)
expect("closing the window keeps the download", first in processes())
downloaded("slow-hidden")
subprocess.run([str(APP / "ALO.exe")], timeout=60)
wait("the window again", lambda: windows("ALO"), 20)
expect("starting ALO brings the same one back", [p for p, _ in windows("ALO")] == [first])

give("slow-crash")
running("slow-crash")
subprocess.run(["taskkill", "/f", "/im", "ALO.exe"], capture_output=True)
wait("the end of everything ALO started", lambda: not helpers(), 20)
print("INFO after the crash", tasks())
start_alo("start after a crash")
downloaded("slow-crash")
went_on("slow-crash")

close_window()
wait("ALO to end when its window is closed", lambda: not processes(), 30)
expect(f"nothing of it is left running: {helpers()}", not helpers())
log = (DATA / "logs/alo.log").read_text("utf-8", "replace")
bad = [line for line in log.splitlines() if re.match(r"\S+ \S+ E ", line)]
expect(f"no errors in the log: {bad[:5]}", not bad)
warnings = [line for line in log.splitlines() if re.match(r"\S+ \S+ W ", line) and "Network cost failed" not in line]  # Windows Server knows no costs.
expect(f"no warnings in the log: {warnings[:5]}", not warnings)
print("\n".join("  log " + line[:220] for line in log.splitlines()[-40:]))
print("INFO new in the user's folders", [str(f) for place in (LOCAL, Path(os.environ["APPDATA"]), Path.home()) for f in place.iterdir() if f.stat().st_ctime > BEGAN])
once = written_elsewhere()
start_alo("later start")
close_window()
wait("ALO to end again", lambda: not processes(), 30)
twice = written_elsewhere()
# JNA and SQLite cannot delete the library they run from; the next start does.
known = [f for f in twice if re.search(r"\\jna-|androidx_sqliteJni", f)]
expect(f"only unpacked libraries are elsewhere, and not more each time: {once} {twice}", known == twice and len(twice) <= len(once) and not OLD_LIBRARY.exists())
start_alo("another start")

if not PORTABLE:
    expect("uninstalls", msiexec("uninstall", "/x", OLD) == 0)
    sys.exit("FAILED: " + "; ".join(failures) if failures else 0)

give("slow-update")
running("slow-update")
known = set(tasks())
expect("updates while ALO downloads", msiexec("update", "/i", NEW) == 0)
expect(f"only the new version is left: {installed()}", installed() == ["0.1.2"])
print("INFO after the update", processes())
time.sleep(3)
expect("the old ALO was closed", not windows("ALO"))
expect("the data is still there", KEPT.read_text() == "logins")
start_alo("start after the update")
shot("updated")
downloaded("slow-update")
went_on("slow-update")
expect(f"the library is still there: {tasks()}", set(tasks()) == known and set(tasks().values()) == {"COMPLETED"})

# The update as ALO itself does it: ends, installs, opens again.
subprocess.run(["taskkill", "/f", "/im", "ALO.exe"], capture_output=True)
expect("removes the new version", msiexec("remove", "/x", NEW) == 0 and msiexec("install-again", "/i", OLD) == 0)
time.sleep(2)
subprocess.Popen([str(APP / "ALO.exe"), f"--test-update={NEW}"])
wait("ALO's window", lambda: windows("ALO"))
time.sleep(12)
shot("updating")
wait("the update", lambda: installed() == ["0.1.2"], 90)
wait("ALO's window after its own update", lambda: windows("ALO") and processes(), 60)
time.sleep(5)
shot("updated-by-itself")
expect("the data is still there after its own update", KEPT.read_text() == "logins")

expect(f"the library survived ALO's own update: {tasks()}", set(tasks()) == known)
expect("uninstalls while ALO runs", msiexec("uninstall", "/x", NEW) == 0)
wait("the end of ALO's processes", lambda: not processes(), 20)
left = [str(p) for p in APP.rglob("*")] if APP.exists() else []
expect(f"nothing is left of the program: {left[:10]}", not left)
expect("no shortcut is left", not desktop.exists() and not menu[0].exists())
expect("the data stays for a later install", KEPT.exists())
KEPT.unlink()

# What the user sees after a double click.
wizard = subprocess.Popen(["msiexec", "/i", NEW])
page = 0
while wizard.poll() is None and page < 8:
    time.sleep(6)
    page += 1
    shot(f"double-click-{page}")
    setup = user32.FindWindowW(None, "ALO Setup")
    if setup:
        user32.SetForegroundWindow(setup)
        # Enter: the page's main button.
        for up in (0, 2):
            user32.keybd_event(13, 0, up, 0)
expect(f"a double click installs it, {page} pages", wizard.poll() == 0 and (APP / "ALO.exe").exists())
wait("ALO's window after the double click", lambda: windows("ALO") and processes())
time.sleep(3)
shot("after-double-click")
msiexec("clean", "/x", NEW)

# The copy without an installer, in folders as people name them.
for folder in ("My apps (new) & more", "我的 软件 é"):
    target = Path(os.environ["RUNNER_TEMP"]) / folder
    zipfile.ZipFile(PORTABLE).extractall(target)
    expect("the zip is marked as portable", (target / "ALO/portable.txt").exists())
    alo = subprocess.Popen([str(target / "ALO/ALO.exe")])
    end = time.time() + 40
    while time.time() < end and not windows("ALO"):
        time.sleep(1)
    time.sleep(2)
    shot("portable-" + str(len(folder)))
    seen = windows("ALO")
    subprocess.run(["taskkill", "/f", "/t", "/im", "ALO.exe"], capture_output=True)
    expect(f"the portable ALO starts in '{folder}': {seen}", seen)
    time.sleep(2)

# Without administrator rights, as on most PCs. Windows Server forbids it unless told what Windows 10 and 11 do anyway.
subprocess.run(["reg", "add", r"HKLM\Software\Policies\Microsoft\Windows\Installer", "/v", "DisableMSI", "/t", "REG_DWORD", "/d", "0", "/f"])
log = Path("msi-plain.log").resolve()
subprocess.run(["runas", "/trustlevel:0x20000", f'msiexec /i "{NEW}" /qn /norestart /l*v "{log}"'], capture_output=True, timeout=60)
wait("the installation without administrator rights", lambda: installed() == ["0.1.2"] and (APP / "ALO.exe").exists(), 90)
lines = log.read_text("utf-16", "replace").splitlines() if log.exists() else ["no log"]
print("\n".join("   " + l[:200] for l in lines if re.search("Privileged|elevated|status:|MainEngineThread is", l)))
if failures:
    print("\n".join(lines[-40:]))

if failures:
    sys.exit("FAILED: " + "; ".join(failures))
