# Extra Python wheels for Chaquopy

PyPI has no Android wheels for some packages the app needs. The wheels in this folder
are built in CI and installed by Chaquopy's pip with `--find-links app/wheels`.

| File | sha256 |
| --- | --- |
| `cffi-2.1.1-cp315-cp315-android_24_arm64_v8a.whl` | `4b6cdb20e03eaf3ae0f3f57271c5f0e026c544ed9e46f6d9fb9e29919949f4c8` |
| `cffi-2.1.1-cp315-cp315-android_24_x86_64.whl` | `34f008088bf38b1d83d2e04009943f24db58cffc307591ece486bd28d987c1f3` |

## cffi 2.1.1

- Why: `curl_cffi` 0.17.1 (which has an official `cp315 android_24` wheel) requires
  `cffi>=2.1.1`, and cffi publishes no Android wheels. Chaquopy's own package index
  stops at cffi 1.17.1.
- Target: CPython 3.15 (the Chaquopy 17.2.0 runtime, `com.chaquo.python:target:3.15.0-0`),
  Android API level 24 and up (same as the app's `minSdk`), arm64-v8a and x86_64.
- Source: the official `cffi-2.1.1.tar.gz` sdist from PyPI, sha256-checked.
- libffi: libffi 3.5.2 (official release tarball, sha256-checked) is built as a static,
  position-independent library and linked into `_cffi_backend`. Its symbols are hidden
  (`-Wl,--exclude-libs,libffi.a`), so the module only exports `PyInit__cffi_backend` and
  `_cffi_memcpy`. This is needed because the Chaquopy runtime ships no shared
  `libffi.so` (its `_ctypes` links libffi statically). `_cffi_backend` only needs
  `libc.so`, `libm.so`, `libdl.so` and `libpython3.15.so`.
- Runtime dependency: `pycparser` (pure Python, installed from PyPI as usual).

## How they were built

Workflow `.github/workflows/build-cffi-android.yml` ("Build cffi Android wheels"),
with `.github/android-wheels/build-libffi.sh`:

- cibuildwheel 4.4.0, `--platform android`, `CIBW_BUILD="cp315-android_arm64_v8a cp315-android_x86_64"`,
  `ANDROID_API_LEVEL=24`, NDK 27.3.13750724 (chosen by CPython's Android build scripts).
- The x86_64 wheel was tested on an Android emulator by cibuildwheel (import
  `_cffi_backend`, call `abs()` and `strlen()` from libc through cffi, and run a cffi
  callback, which uses a libffi closure). The arm64 wheel cannot run on the x86_64 CI
  machine; it was checked with `readelf` (AArch64, no libffi dependency, no exported
  libffi symbols) and its Python C-API imports were compared against the Chaquopy
  3.15.0 `libpython3.15.so`.
- Built in run 50325772915 (job 155240142378) on commit b135e25 of branch
  `claude/py315-cffi`. The wheels in this folder are byte-identical to that run's
  output (same sha256 as printed in its "Inspect wheels" step).

## How to rebuild

1. Run the "Build cffi Android wheels" workflow from the Actions tab (workflow_dispatch),
   or push a change to the workflow file or to `.github/android-wheels/`. It does not
   run on ordinary pushes.
2. To change versions, edit `CFFI_VERSION` / `CFFI_SDIST_SHA256` in the workflow, or
   `LIBFFI_VERSION` / `LIBFFI_SHA256` in `build-libffi.sh`.
3. Download the `cffi-android-wheels` artifact from the run (the job log also prints
   each wheel as base64 between `BEGIN-WHEEL` and `END-WHEEL` markers), replace the
   files here and update the table above.
