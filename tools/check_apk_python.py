#!/usr/bin/env python3
"""Lists the Python packages bundled in an APK by Chaquopy and checks that some are present.

Chaquopy stores pip packages in assets/chaquopy/requirements-common.imy (pure Python) and
requirements-<abi>.imy (native code); both are zip files. CI runs this on the arm64 APK to
prove curl_cffi (browser impersonation) and its cffi backend were installed, because no
arm64 emulator is available to import them for real.

Usage: check_apk_python.py APK [--require NAME ...]
NAME is a top-level module or package (e.g. curl_cffi, _cffi_backend). Exits 1 when one
is missing.
"""

import argparse
import io
import sys
import zipfile


def bundled(apk_path):
    """Returns {asset name: [entry names]} for every Chaquopy requirements archive."""
    found = {}
    with zipfile.ZipFile(apk_path) as apk:
        for name in apk.namelist():
            if name.startswith("assets/chaquopy/requirements") and name.endswith(".imy"):
                with zipfile.ZipFile(io.BytesIO(apk.read(name))) as imy:
                    found[name] = imy.namelist()
    return found


def top_level(entry):
    first = entry.split("/", 1)[0]
    # Extension modules at the top level: _cffi_backend.cpython-315-aarch64-linux-android.so
    return first.split(".", 1)[0] if "/" not in entry else first


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("apk")
    parser.add_argument("--require", action="append", default=[], help="module that must be bundled")
    args = parser.parse_args()

    archives = bundled(args.apk)
    if not archives:
        print("No Chaquopy requirements archives in %s" % args.apk)
        return 1
    modules = {}
    for asset, entries in sorted(archives.items()):
        dists = sorted({e.split("/", 1)[0] for e in entries if e.split("/", 1)[0].endswith(".dist-info")})
        print("%s: %d files" % (asset, len(entries)))
        for dist in dists:
            print("  " + dist[: -len(".dist-info")])
        for entry in entries:
            modules.setdefault(top_level(entry), []).append((asset, entry))

    missing = []
    for name in args.require:
        hits = modules.get(name, [])
        if not hits:
            missing.append(name)
            continue
        native = [e for _, e in hits if e.endswith(".so")]
        print("OK %s: %d files in %s; native: %s" % (
            name, len(hits), ", ".join(sorted({a for a, _ in hits})), ", ".join(native) or "none"))
    if missing:
        print("MISSING: " + ", ".join(missing))
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
