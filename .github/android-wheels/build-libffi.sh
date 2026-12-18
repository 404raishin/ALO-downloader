#!/usr/bin/env bash
# Builds a static, position-independent libffi for one Android ABI and installs it
# into the target Python prefix that cibuildwheel is building against.
#
# Runs as cibuildwheel's CIBW_BEFORE_BUILD_ANDROID step, so the environment already
# holds the Android cross-compile variables (CC, AR, RANLIB, CFLAGS, LDFLAGS) and
# PKG_CONFIG_LIBDIR=<target prefix>/lib/pkgconfig.
#
# Why static: the Chaquopy Python 3.15 runtime has no shared libffi (its _ctypes module
# links libffi statically), so cffi's _cffi_backend must carry its own copy.
set -euo pipefail

LIBFFI_VERSION="3.5.2"
LIBFFI_SHA256="f3a3082a23b37c293a4fcd1053147b371f2ff91fa7ea1b2a52e335676bac82dc"

: "${CIBW_HOST_TRIPLET:?must run inside the cibuildwheel Android build environment}"
: "${PKG_CONFIG_LIBDIR:?}"
: "${CC:?}"

prefix="$(cd "$PKG_CONFIG_LIBDIR/../.." && pwd)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

echo "Building libffi $LIBFFI_VERSION for $CIBW_HOST_TRIPLET into $prefix"
curl -fsSL --retry 3 -o "$work/libffi.tar.gz" \
  "https://github.com/libffi/libffi/releases/download/v${LIBFFI_VERSION}/libffi-${LIBFFI_VERSION}.tar.gz"
echo "${LIBFFI_SHA256}  $work/libffi.tar.gz" | sha256sum -c -
tar -xzf "$work/libffi.tar.gz" -C "$work"

cd "$work/libffi-${LIBFFI_VERSION}"
./configure \
  --host="$CIBW_HOST_TRIPLET" \
  --prefix="$prefix" \
  --libdir="$prefix/lib" \
  --disable-shared \
  --enable-static \
  --with-pic \
  --disable-docs \
  --disable-multi-os-directory
make -j"$(nproc)"
make install

# Keep libffi's symbols private to _cffi_backend, so they can never clash with the
# copy of libffi that is linked into the runtime's _ctypes module. cffi's setup.py
# passes pkg-config's "other" link flags straight to the linker.
pc="$prefix/lib/pkgconfig/libffi.pc"
sed -i -E 's|^(Libs:.*)$|\1 -Wl,--exclude-libs,libffi.a|' "$pc"
cat "$pc"

# Make sure only the static archive can be picked up by -lffi.
if ls "$prefix"/lib/libffi.so* >/dev/null 2>&1; then
  echo "Unexpected shared libffi in $prefix/lib" >&2
  exit 1
fi
ls -l "$prefix/lib/libffi.a" "$prefix/include/ffi.h"
