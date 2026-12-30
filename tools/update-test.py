#!/usr/bin/env python3
"""The real update on an emulator: installs an old signed ALO, saves a login and a download in it,
lets it find, download and install the new version by tapping through its screens, and checks that
the login and the download are still there. Also offers a version signed with another
key, which ALO must refuse.

Usage: update-test.py old.apk other-key.apk new.apk   (tags in TAGS below; feed on port 8000)
"""
import http.server
import json
import hashlib
import os
import re
import subprocess
import sys
import threading
import time
import xml.etree.ElementTree as ET
from pathlib import Path

PKG = "com.alo.downloader"
HOST = "http://10.0.2.2:8000"  # the runner, seen from the emulator
OTHER_TAG, NEW_TAG = "v0.1.0-beta.2", "v0.1.0-beta.3"
OLD, OTHER, NEW = (Path(p) for p in sys.argv[1:4])
FIXTURE = os.environ["FIXTURE_BASE"] + "/alo-test-image.png"

feed = []
shots = Path("update-shots")
shots.mkdir(exist_ok=True)


def publish(tag, apk):
    feed[:] = [{"tag_name": tag, "assets": [
        {"name": f"ALO-{tag}-x86_64-release.apk", "size": apk.stat().st_size, "browser_download_url": f"{HOST}/apk"},
        {"name": "SHA256SUMS.txt", "browser_download_url": f"{HOST}/sums"}]}]
    Server.apk = apk
    Server.sums = f"{hashlib.sha256(apk.read_bytes()).hexdigest()}  ALO-{tag}-x86_64-release.apk\n".encode()


class Server(http.server.BaseHTTPRequestHandler):
    apk = sums = None

    def do_GET(self):
        cookie = None
        if self.path == "/apk":
            body = self.apk.read_bytes()
        elif self.path == "/sums":
            body = self.sums
        elif self.path.startswith("/feed"):
            body = json.dumps(feed).encode()
        else:
            body, cookie = b"<html><body><h1>ALO test login</h1></body></html>", "session=kept; Max-Age=8640000; Path=/"
        self.send_response(200)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Content-Type", "text/html" if cookie else "application/octet-stream")
        if cookie:
            self.send_header("Set-Cookie", cookie)
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *args):
        print("server:", self.path, flush=True)


def adb(*args, check=False):
    return subprocess.run(["adb", *args], capture_output=True, text=True, check=check).stdout


def nodes():
    adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
    text = adb("shell", "cat", "/sdcard/ui.xml")
    try:
        return list(ET.fromstring(text).iter("node"))
    except ET.ParseError:
        return []


def label(node):
    return node.get("text") or node.get("content-desc") or ""


def find(pattern, timeout=60, must=True):
    end = time.time() + timeout
    while time.time() < end:
        for node in nodes():
            if re.search(pattern, label(node), re.IGNORECASE):
                return node
        time.sleep(1)
    if must:
        fail(f"'{pattern}' did not show up")
    return None


def tap_node(node):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))


def tap(pattern, timeout=60):
    tap_node(find(pattern, timeout))
    print(f"tapped {pattern}", flush=True)
    time.sleep(1)


def scroll():
    adb("shell", "input", "swipe", "500", "1500", "500", "700", "300")
    time.sleep(1)


def shot(name):
    adb("shell", "screencap", "-p", "/sdcard/shot.png")
    adb("pull", "/sdcard/shot.png", str(shots / f"{name}.png"))


def on_screen():
    return [label(n) for n in nodes() if label(n)]


def fail(why):
    shot("failure")
    print("on screen:", on_screen())
    print("\n".join(re.findall(r".*(?:ActivityTaskManager: (?:START|Displayed)|InstallStart|PackageInstaller).*", adb("logcat", "-d"))[-15:]))
    Path("update-logcat.txt").write_text(adb("logcat", "-d"))
    print(adb("logcat", "-d", "-s", "AndroidRuntime:E", "AppUpdater:V", "AppUpdateDownload:V", "PackageInstaller:V", "WM-WorkerWrapper:V"))
    sys.exit(f"FAIL {why}")


def start(*extras):
    adb("shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity", *extras)
    time.sleep(3)


def version():
    return re.search(r"versionName=(\S+)", adb("shell", "dumpsys", "package", PKG)).group(1)


def open_about():
    start("--ez", "app_update", "true")
    find("Check for a new version")


def check_data(when):
    """The saved login (readable, so its encryption key is still there) and the download."""
    start()
    tap("^Library$")
    find("alo-test-image", 30)
    tap("^Settings$")
    tap("^Accounts and cookies$")
    for _ in range(12):
        if find(r"^\d+ cookies, saved", 2, must=False) is not None:
            break
        scroll()
    find(r"^\d+ cookies, saved", 5)
    shot(f"login-{when}")
    adb("shell", "input", "keyevent", "BACK")
    print(f"OK login and download are there {when}", flush=True)


threading.Thread(target=http.server.ThreadingHTTPServer(("0.0.0.0", 8000), Server).serve_forever, daemon=True).start()

# A slow emulator says "Launcher isn't responding" over the app under test.
adb("shell", "settings", "put", "global", "hide_error_dialogs", "1")
adb("install", "-r", str(OLD), check=True)
adb("shell", "pm", "grant", PKG, "android.permission.POST_NOTIFICATIONS")
first = version()
print("installed", first)

# A login on a test page, saved with ALO's own login screen, and a finished download.
start("--es", "login_url", f"{HOST}/login")
time.sleep(5)
tap("^Save$")
start()
adb("shell", f"am start -W -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT '{FIXTURE}' -n {PKG}/.share.ShareActivity")
for _ in range(60):
    if ".png" in adb("shell", "ls", "-R", "/sdcard/Download/ALO"):
        break
    time.sleep(2)
else:
    fail("the test download did not finish")
check_data("before")

open_about()
tap("Check for a new version")
find("This is the newest version")
print("OK nothing new is said to be new", flush=True)

publish(OTHER_TAG, OTHER)
tap("Check for a new version")
tap("^Update$")
find("signed with another key", 180)
shot("other-key")
print("OK a version with another key is refused", flush=True)

publish(NEW_TAG, NEW)
tap("Check for a new version")
find(f"ALO {NEW_TAG[1:]} is available")
shot("available")
tap("^Update$")
find("is ready to install", 180)
shot("ready")
tap("^Install$")
time.sleep(3)
print("after Install:", on_screen(), flush=True)
# The first time Android asks to allow installs from ALO.
if find("^Settings$", 8, must=False) is not None:
    shot("permission")
    tap("^Settings$")
    tap("^Allow from this source$")
    print("allowed:", adb("shell", "appops", "get", PKG, "REQUEST_INSTALL_PACKAGES").strip(), flush=True)
    for _ in range(4):
        time.sleep(3)
        if find("^Install unknown apps$", 1, must=False) is None:
            break
        adb("shell", "input", "keyevent", "BACK")
    print("after allowing:", on_screen(), flush=True)
# Only the installer's own button counts: ALO's card has an "Install" too.
def installer_button():
    return next((n for n in nodes() if "packageinstaller" in n.get("package") and re.search("^(Update|Install)$", label(n), re.IGNORECASE)), None)


for attempt in range(24):
    button = installer_button()
    if button is not None:
        break
    # Back in ALO without the installer: tap Install again, as a user would.
    if attempt % 6 == 5 and find("is ready to install", 1, must=False) is not None:
        tap("^Install$")
    time.sleep(1)
else:
    fail("Android's installer did not ask")
shot("installer")
tap_node(button)
for _ in range(60):
    if version() == NEW_TAG[1:]:
        break
    time.sleep(2)
else:
    fail(f"still {version()}")
print(f"OK updated {first} to {version()}", flush=True)

tap("^Done$")
check_data("after")
open_about()
find(f"Version {re.escape(NEW_TAG[1:])}")
tap("Check for a new version")
find("This is the newest version")
shot("after")
Path("update-logcat.txt").write_text(adb("logcat", "-d"))
print("OK the update test passed")
