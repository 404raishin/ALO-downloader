#!/usr/bin/env python3
"""Fills desktop/bundle/windows-x64 with what the Windows version starts: Python with yt-dlp and
gallery-dl, ffmpeg, aria2c and QuickJS. Every download is pinned by its SHA-256.

    python tools/desktop-bundle.py [--downloads FOLDER]
"""

import argparse
import ctypes
import hashlib
import io
import os
import re
import shutil
import subprocess
import sys
import time
import urllib.request
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
BUNDLE = ROOT / "desktop/bundle/windows-x64"
REQUIREMENTS = ROOT / "desktop/python-requirements.txt"
BRIDGE = [ROOT / "desktop/host/src/main/python", ROOT / "app/src/main/python"]
PYTHON = "3.15.3"

GITHUB = "https://github.com/"
FFMPEG = "ffmpeg-n8.1.3-1018-g945159fc5b-win64-gpl-shared-8.1"
DOWNLOADS = {
    "python": (
        f"https://www.python.org/ftp/python/{PYTHON}/python-{PYTHON}-embed-amd64.zip",
        "7a81e95e5d28752c0a22b3eb6511738ce22749c78d58785bcd41678477b1be50",
    ),
    # BtbN keeps the last build of a month for two years.
    "ffmpeg": (
        GITHUB + f"BtbN/FFmpeg-Builds/releases/download/autobuild-2026-11-30-12-45/{FFMPEG}.zip",
        "c857d67074b27ebbe31f22aaffea840dbf471d199c141b7fa89f1f18c28c4022",
    ),
    "aria2": (
        GITHUB + "aria2/aria2/releases/download/release-1.37.0/aria2-1.37.0-win-64bit-build1.zip",
        "67d015301eef0b612191212d564c5bb0a14b5b9c4796b76454276a4d28d9b288",
    ),
    "quickjs-ng": (
        GITHUB + "quickjs-ng/quickjs/releases/download/v0.19.0/qjs-windows-x86_64.exe",
        "b1315b129faab4fd7fa466946289f33446917476e86cbb5ad523124318e6628c",
    ),
    "quickjs-ng licence": (
        "https://raw.githubusercontent.com/quickjs-ng/quickjs/v0.19.0/LICENSE",
        "96f73f9d2a16c21a36b418f06073be26e7d6d5e7c1bc99756b21a4f2c74ef171",
    ),
}


def fetch(name, folder):
    url, expected = DOWNLOADS[name]
    file = folder / url.rsplit("/", 1)[1]
    for attempt in range(4):
        if not file.exists():
            try:
                request = urllib.request.Request(url, headers={"User-Agent": "alo-build"})
                with urllib.request.urlopen(request, timeout=120) as answer:
                    file.write_bytes(answer.read())
            except OSError as error:
                if attempt == 3:
                    raise
                print(f"{name}: {error}, trying again")
                time.sleep(5 * (attempt + 1))
                continue
        data = file.read_bytes()
        actual = hashlib.sha256(data).hexdigest()
        if actual == expected:
            return data
        file.unlink()
        sys.exit(f"{name}: {url} has SHA-256 {actual}, expected {expected}")


def unzip(data, wanted, target):
    """Writes the entries for which ``wanted(path in the zip)`` gives a file name."""
    target.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(io.BytesIO(data)) as archive:
        for entry in archive.namelist():
            name = None if entry.endswith("/") else wanted(entry)
            if name:
                (target / name).write_bytes(archive.read(entry))


def check_versions():
    """The phone and the PC run the same engines."""
    phone = dict(re.findall(r'install\("([\w-]+)==([\w.]+)"\)', (ROOT / "app/build.gradle.kts").read_text("utf-8")))
    ours = dict(re.findall(r"^([\w-]+)==([\w.]+)", REQUIREMENTS.read_text("utf-8"), re.M))
    different = [f"{name}: phone {version}, PC {ours.get(name)}" for name, version in phone.items() if ours.get(name) != version]
    if different:
        sys.exit("desktop/python-requirements.txt and app/build.gradle.kts differ: " + ", ".join(different))


def python(downloads, licenses):
    home = BUNDLE / "python"
    # Without the installer helpers and the version of python.exe that has no output.
    unneeded = {"pythonw.exe", "python.cat", "_msi.pyd", "winsound.pyd", "LICENSE.txt"}
    data = fetch("python", downloads)
    unzip(data, lambda name: name not in unneeded and name, home)
    unzip(data, lambda name: name == "LICENSE.txt" and "Python.txt", licenses)
    minor = "".join(PYTHON.split(".")[:2])
    (home / f"python{minor}._pth").write_text(f"python{minor}.zip\n.\nsite-packages\n")

    packages = home / "site-packages"
    subprocess.run(
        [
            sys.executable, "-m", "pip", "install", "--quiet", "--disable-pip-version-check", "--no-compile", "--no-deps",
            "--require-hashes", "--only-binary", ":all:", "--platform", "win_amd64", "--implementation", "cp",
            "--python-version", ".".join(PYTHON.split(".")[:2]), "--target", str(packages), "-r", str(REQUIREMENTS),
        ],
        check=True,
    )
    for name in ("bin", "share", "Cryptodome/SelfTest", "curl_cffi/cli"):
        shutil.rmtree(packages / name, ignore_errors=True)
    for file in packages.rglob("*.pyi"):
        file.unlink()
    for info in packages.glob("*.dist-info"):
        package = info.name.split("-")[0]
        for file in [f for f in info.rglob("*") if f.is_file() and re.match(r"(LICEN[SC]E|COPYING|NOTICE)", f.name, re.I)]:
            file.replace(licenses / f"{package} {file.stem}.txt")
    compile_packages(home / "python.exe", packages)


def compile_packages(interpreter, packages):
    """Only bytecode is shipped: smaller, and nothing has to be compiled or written on the PC."""
    if os.name != "nt":
        print("Not on Windows: site-packages stay source files")
        return
    code = (
        "import compileall, py_compile, sys; "
        "sys.exit(not compileall.compile_dir(sys.argv[1], quiet=1, legacy=True, stripdir=sys.argv[1], "
        "invalidation_mode=py_compile.PycInvalidationMode.UNCHECKED_HASH))"
    )
    subprocess.run([str(interpreter), "-I", "-X", "utf8", "-c", code, str(packages)], check=True)
    for file in packages.rglob("*.py"):
        file.unlink()


def tools(downloads, licenses):
    folder = BUNDLE / "tools"

    def from_ffmpeg(entry):
        name = entry.rsplit("/", 1)[1]
        return "/bin/" in entry and name.endswith((".exe", ".dll")) and name != "ffplay.exe" and name

    data = fetch("ffmpeg", downloads)
    unzip(data, from_ffmpeg, folder)
    unzip(data, lambda name: name.endswith("/LICENSE.txt") and "FFmpeg.txt", licenses)
    data = fetch("aria2", downloads)
    unzip(data, lambda name: name.endswith("/aria2c.exe") and "aria2c.exe", folder)
    unzip(data, lambda name: name.endswith("/COPYING") and "aria2.txt", licenses)
    unzip(data, lambda name: name.endswith("/LICENSE.OpenSSL") and "aria2 OpenSSL.txt", licenses)
    (folder / "qjs.exe").write_bytes(fetch("quickjs-ng", downloads))
    use_utf8(folder / "qjs.exe")
    (licenses / "QuickJS-ng.txt").write_bytes(fetch("quickjs-ng licence", downloads))


def use_utf8(program):
    """QuickJS reads file names in the PC's old code page, which has no 陈 on an English Windows.

    A manifest is how Windows is told that a program expects UTF-8.
    """
    if os.name != "nt":
        return
    manifest = (
        '<assembly xmlns="urn:schemas-microsoft-com:asm.v1" manifestVersion="1.0"><application xmlns="urn:schemas-microsoft-com:asm.v3">'
        '<windowsSettings><activeCodePage xmlns="http://schemas.microsoft.com/SMI/2019/WindowsSettings">UTF-8</activeCodePage>'
        "</windowsSettings></application></assembly>"
    ).encode()
    kernel = ctypes.WinDLL("kernel32", use_last_error=True)
    kernel.BeginUpdateResourceW.restype = ctypes.c_void_p
    update = ctypes.c_void_p(kernel.BeginUpdateResourceW(str(program), False))
    manifest_type, first = ctypes.c_void_p(24), ctypes.c_void_p(1)
    if not update or not kernel.UpdateResourceW(update, manifest_type, first, 0, manifest, len(manifest)) or not kernel.EndUpdateResourceW(update, False):
        raise ctypes.WinError(ctypes.get_last_error())


def sources(licenses):
    lines = ["ALO starts these programs. Only qjs.exe is changed: it got a manifest that asks Windows for UTF-8 file names.", "Their source code is at the same places.", ""]
    lines += [f"{name}: {url}" for name, (url, _) in DOWNLOADS.items() if "licence" not in name]
    lines += [f"{name} {version}: https://pypi.org/project/{name}/{version}/" for name, version in re.findall(r"^([\w-]+)==([\w.]+)", REQUIREMENTS.read_text("utf-8"), re.M)]
    lines += ["", "FFmpeg build scripts: https://github.com/BtbN/FFmpeg-Builds"]
    (licenses / "SOURCES.txt").write_text("\n".join(lines) + "\n", "utf-8")


def size(path):
    return sum(f.stat().st_size for f in path.rglob("*") if f.is_file()) if path.is_dir() else path.stat().st_size


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--downloads", type=Path, default=ROOT / "desktop/build/bundle-downloads")
    downloads = parser.parse_args().downloads
    downloads.mkdir(parents=True, exist_ok=True)
    check_versions()

    shutil.rmtree(BUNDLE, ignore_errors=True)
    licenses = BUNDLE / "licenses"
    licenses.mkdir(parents=True)
    python(downloads, licenses)
    tools(downloads, licenses)
    sources(licenses)
    bridge = BUNDLE / "bridge"
    bridge.mkdir()
    for folder in BRIDGE:
        for file in folder.glob("*.py"):
            shutil.copy(file, bridge)

    for part in [BUNDLE / "python/site-packages", *sorted(BUNDLE.iterdir())]:
        print(f"{size(part) / 1e6:8.1f} MB  {part.relative_to(BUNDLE)}")
    print(f"{size(BUNDLE) / 1e6:8.1f} MB  in all")


if __name__ == "__main__":
    main()
