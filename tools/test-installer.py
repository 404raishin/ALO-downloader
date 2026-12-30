#!/usr/bin/env python3
"""The real installer on a real Windows: installs ALO, starts it, updates it while it runs, checks
that its data stays, and uninstalls it. Needs Pillow.
Usage: test-installer.py old.msi new.msi portable.zip   (versions 0.1.0-beta.1 and 0.1.0-beta.2)
"""
import base64
import ctypes
import ctypes.wintypes as w
import io
import json
import os
import re
import subprocess
import sys
import time
import zipfile
from pathlib import Path

from PIL import ImageGrab

sys.stdout.reconfigure(encoding="utf-8")
OLD, NEW = (str(Path(p).resolve()) for p in sys.argv[1:3])
PORTABLE = sys.argv[3]
LOCAL = Path(os.environ["LOCALAPPDATA"])
APP = LOCAL / "ALO Downloader"
DATA = LOCAL / "ALO"
KEPT = DATA / "kept-by-test.txt"
user32 = ctypes.windll.user32
failures = []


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


def start_alo():
    subprocess.Popen([str(APP / "ALO.exe")])
    pid, _ = (wait("ALO's window", lambda: windows("ALO")) or [(0, "")])[0]
    time.sleep(5)
    expect("the window belongs to the installed ALO", pid in processes())
    return pid


expect("the installer has ALO's own actions", b"CloseAlo" in Path(OLD).read_bytes())
expect("installs without a question", msiexec("install", "/i", OLD) == 0)
expect("it is in the user's own folder", (APP / "ALO.exe").exists())
expect(f"Windows lists it: {installed()}", installed() == ["0.1.1"])
menu = list((Path(os.environ["APPDATA"]) / "Microsoft/Windows/Start Menu/Programs").rglob("ALO.lnk"))
desktop = Path(powershell("[Environment]::GetFolderPath('Desktop')")) / "ALO.lnk"
expect(f"start menu {menu} and desktop shortcut", len(menu) == 1 and desktop.exists())
size = sum(f.stat().st_size for f in APP.rglob("*") if f.is_file())
sizes = sorted(((f.stat().st_size >> 20, f.name) for f in APP.rglob("*") if f.is_file()), reverse=True)
print("INFO biggest files (MB):", sizes[:14])
print(f"INFO msi {os.path.getsize(OLD) >> 20} MB, installed {size >> 20} MB")

first = start_alo()
shot("installed")
print("INFO processes", processes())
KEPT.write_text("logins")
second = subprocess.Popen([str(APP / "ALO.exe"), "https://example.com/video"])
wait("the end of a second start", lambda: second.poll() is not None)
expect("a second start hands over", second.returncode == 0 and [p for p, _ in windows("ALO")] == [first])

expect("updates while ALO runs", msiexec("update", "/i", NEW) == 0)
expect(f"only the new version is left: {installed()}", installed() == ["0.1.2"])
print("INFO after the update", processes())
time.sleep(3)
expect("the old ALO was closed", not windows("ALO"))
expect("the data is still there", KEPT.read_text() == "logins")
start_alo()
shot("updated")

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
