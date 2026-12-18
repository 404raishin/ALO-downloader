#!/usr/bin/env bash
# Imports the arm64 APK's Python packages (yt-dlp, curl_cffi, cffi) on Android's own libc
# (bionic) and checks browser impersonation end to end, without an Android emulator: a
# Termux container supplies bionic, Chaquopy's Maven package supplies Python 3.15 for
# arm64-v8a. Needs an arm64 Linux machine with Docker, plus curl, unzip and python3.
#
# Usage: tools/arm64/run-bionic-check.sh path/to/app-arm64-v8a-debug.apk
# Set ALO_HTTPS_URL to a small media file to also download it over HTTPS as a browser.
set -euo pipefail

apk=$(realpath "$1")
repo=$(cd "$(dirname "$0")/../.." && pwd)
chaquopy=${CHAQUOPY_PYTHON:-3.15.0-0}
base=https://repo1.maven.org/maven2/com/chaquo/python/target/$chaquopy
work=$(mktemp -d)

curl -fsSL --retry 3 -o "$work/target.zip" "$base/target-$chaquopy-arm64-v8a.zip"
curl -fsSL --retry 3 -o "$work/stdlib.zip" "$base/target-$chaquopy-stdlib.zip"
mkdir -p "$work/py/lib/python3.15/lib-dynload" "$work/py/libs" "$work/req"
unzip -q -j "$work/target.zip" 'jniLibs/arm64-v8a/*' -d "$work/py/libs"
unzip -q -j "$work/target.zip" 'lib-dynload/arm64-v8a/*' -d "$work/py/lib/python3.15/lib-dynload"
unzip -q "$work/stdlib.zip" -d "$work/py/lib/python3.15"

# Chaquopy keeps pip packages in zip files named assets/chaquopy/requirements-*.imy.
python3 - "$apk" "$work/req" <<'PY'
import io, sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as apk:
    for name in apk.namelist():
        if name.startswith("assets/chaquopy/requirements") and name.endswith(".imy"):
            with zipfile.ZipFile(io.BytesIO(apk.read(name))) as imy:
                imy.extractall(sys.argv[2])
                print("unpacked %s (%d files)" % (name, len(imy.namelist())))
PY

cp -r "$repo/app/src/main/python" "$work/alo"
cp "$repo/tools/arm64/launcher.c" "$repo/tools/arm64/bionic_check.py" "$repo/testdata/alo-test-clip.mp4" "$work/"
chmod -R a+rwX "$work"

docker run --rm --security-opt seccomp:unconfined -v "$work:/work" -e ALO_HTTPS_URL="${ALO_HTTPS_URL:-}" \
    termux/termux-docker:aarch64 bash -c '
    set -e
    apt-get update -q > /dev/null
    apt-get install -yq clang > /dev/null
    clang -O2 -o /work/python3.15 /work/launcher.c -ldl
    export LD_LIBRARY_PATH=/work/py/libs PYTHONHOME=/work/py PYTHONPATH=/work/req:/work/alo
    export PYTHONDONTWRITEBYTECODE=1 ALO_CLIP=/work/alo-test-clip.mp4 TMPDIR=/work/tmp
    mkdir -p "$TMPDIR"
    /work/python3.15 -s /work/bionic_check.py
'
