#!/usr/bin/env python3
"""Lists the Python packages bundled in an APK by Chaquopy and checks that some are present.

Chaquopy stores pip packages in assets/chaquopy/requirements-common.imy (pure Python) and
requirements-<abi>.imy (native code); both are zip files. CI runs this on the arm64 APK to
prove curl_cffi (browser impersonation) and its cffi backend were installed, because no
arm64 emulator is available to import them for real.

Usage: check_apk_python.py APK [--require NAME ...] [--abi ABI]
NAME is a top-level module or package (e.g. curl_cffi, _cffi_backend). With --abi, every
native library in those archives must be an ELF file for that ABI whose needed libraries
are system libraries or ship in the APK. Exits 1 when a check fails.
"""

import argparse
import io
import posixpath
import struct
import sys
import zipfile

# e_machine values of the ABIs ALO builds.
MACHINES = {"arm64-v8a": 183, "x86_64": 62}

# Libraries every Android device provides (NDK stable APIs).
SYSTEM_LIBS = {
    "libc.so", "libm.so", "libdl.so", "liblog.so", "libz.so", "libandroid.so", "libjnigraphics.so",
    "libEGL.so", "libGLESv2.so", "libGLESv3.so", "libOpenSLES.so", "libmediandk.so", "libvulkan.so",
}


def bundled(apk_path):
    """Returns {asset name: [entry names]} for every Chaquopy requirements archive."""
    found = {}
    with zipfile.ZipFile(apk_path) as apk:
        for name in apk.namelist():
            if name.startswith("assets/chaquopy/requirements") and name.endswith(".imy"):
                with zipfile.ZipFile(io.BytesIO(apk.read(name))) as imy:
                    found[name] = imy.namelist()
    return found


def elf_info(data):
    """Returns (e_machine, [needed library names]) of a 64-bit little-endian ELF file."""
    if data[:4] != b"\x7fELF" or data[4] != 2 or data[5] != 1:
        raise ValueError("not a 64-bit little-endian ELF file")
    machine = struct.unpack_from("<H", data, 18)[0]
    phoff, = struct.unpack_from("<Q", data, 32)
    phentsize, phnum = struct.unpack_from("<HH", data, 54)
    loads, dynamic = [], None
    for i in range(phnum):
        p_type, _, p_offset, p_vaddr, _, p_filesz, _, _ = struct.unpack_from("<IIQQQQQQ", data, phoff + i * phentsize)
        if p_type == 1:  # PT_LOAD
            loads.append((p_vaddr, p_offset, p_filesz))
        elif p_type == 2:  # PT_DYNAMIC
            dynamic = (p_offset, p_filesz)
    if dynamic is None:
        return machine, []

    def file_offset(vaddr):
        for start, offset, size in loads:
            if start <= vaddr < start + size:
                return offset + vaddr - start
        raise ValueError("address 0x%x is not loaded" % vaddr)

    needed, strtab = [], None
    for pos in range(dynamic[0], dynamic[0] + dynamic[1], 16):
        tag, value = struct.unpack_from("<qQ", data, pos)
        if tag == 0:
            break
        if tag == 1:  # DT_NEEDED
            needed.append(value)
        elif tag == 5:  # DT_STRTAB
            strtab = file_offset(value)

    def string(offset):
        end = data.index(b"\0", strtab + offset)
        return data[strtab + offset:end].decode()

    return machine, [string(n) for n in needed]


def check_native(apk_path, archives, abi):
    """Checks the ABI and needed libraries of every native file in the archives."""
    with zipfile.ZipFile(apk_path) as apk:
        apk_libs = {posixpath.basename(n) for n in apk.namelist() if n.startswith("lib/%s/" % abi)}
        problems = []
        for asset in sorted(archives):
            with zipfile.ZipFile(io.BytesIO(apk.read(asset))) as imy:
                names = [n for n in imy.namelist() if n.endswith(".so") or ".so." in posixpath.basename(n)]
                bundled_libs = {posixpath.basename(n) for n in names}
                for name in names:
                    try:
                        machine, needed = elf_info(imy.read(name))
                    except ValueError as exc:
                        problems.append("%s: %s" % (name, exc))
                        continue
                    if machine != MACHINES[abi]:
                        problems.append("%s: ELF machine %d, expected %d (%s)" % (name, machine, MACHINES[abi], abi))
                    missing = [lib for lib in needed if lib not in SYSTEM_LIBS and lib not in apk_libs and lib not in bundled_libs]
                    if missing:
                        problems.append("%s: needs %s, which the APK does not contain" % (name, ", ".join(missing)))
                print("%s: %d native libraries checked for %s" % (asset, len(names), abi))
    for problem in problems:
        print("BAD " + problem)
    return not problems


def top_level(entry):
    first = entry.split("/", 1)[0]
    # Extension modules at the top level: _cffi_backend.cpython-315-aarch64-linux-android.so
    return first.split(".", 1)[0] if "/" not in entry else first


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("apk")
    parser.add_argument("--require", action="append", default=[], help="module that must be bundled")
    parser.add_argument("--abi", choices=sorted(MACHINES), help="check native libraries for this ABI")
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
    ok = True
    if missing:
        print("MISSING: " + ", ".join(missing))
        ok = False
    if args.abi and not check_native(args.apk, archives, args.abi):
        ok = False
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
