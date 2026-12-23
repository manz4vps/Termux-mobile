#!/usr/bin/env bash
# Mengunduh proot (dari repo Termux) untuk HP 64-bit (arm64) dan 32-bit (armv7) lalu menaruhnya di jniLibs.
set -euo pipefail
cd "$(dirname "$0")/.."
T=https://packages.termux.dev/apt/termux-main

for pair in "aarch64:arm64-v8a" "arm:armeabi-v7a"; do
  A=${pair%%:*}; ABI=${pair##*:}
  J=app/src/main/jniLibs/$ABI
  W=$(mktemp -d)
  mkdir -p "$J"

  echo "== proot $A -> $ABI (dari repo Termux) =="
  curl -fsSL --retry 3 "$T/dists/stable/main/binary-$A/Packages" -o "$W/Packages"
  pkgfile() {
    awk -v p="$1" 'BEGIN{RS="";FS="\n"} {n="";f="";for(i=1;i<=NF;i++){if($i~/^Package: /)n=substr($i,10);if($i~/^Filename: /)f=substr($i,11)} if(n==p){print f;exit}}' "$W/Packages"
  }
  for p in proot libtalloc libandroid-shmem; do
    f=$(pkgfile "$p"); f=${f#./}
    [ -n "$f" ] || { echo "paket $p ($A) tidak ketemu"; exit 1; }
    curl -fsSL --retry 3 "$T/$f" -o "$W/$p.deb"
    dpkg-deb -x "$W/$p.deb" "$W/x"
  done
  P=$(find "$W/x" -path '*usr/bin/proot' | head -1)
  L=$(find "$W/x" -path '*libexec/proot/loader' | head -1)
  TL=$(find "$W/x" -name 'libtalloc.so.2' | head -1)
  [ -n "$P" ] && [ -n "$L" ] && [ -n "$TL" ] || { echo "file proot/loader/libtalloc ($A) tidak ketemu"; find "$W/x" -type f; exit 1; }
  cp -L "$P"  "$J/libproot.so"
  cp -L "$L"  "$J/libproot-loader.so"
  cp -L "$TL" "$J/libtalloc.so"
  SH=$(find "$W/x" -name 'libandroid-shmem.so' | head -1)
  [ -n "$SH" ] || { echo "libandroid-shmem.so ($A) tidak ketemu"; exit 1; }
  cp -L "$SH" "$J/libandroid-shmem.so"
  readelf -d "$J/libandroid-shmem.so" | grep -E 'NEEDED' || true
  patchelf --replace-needed libtalloc.so.2 libtalloc.so "$J/libproot.so"
  patchelf --remove-rpath "$J/libproot.so" || true
  chmod 755 "$J"/*.so
  readelf -d "$J/libproot.so" | grep -E 'NEEDED|RPATH|RUNPATH' || true
  ls -lh "$J"
done
echo "== proot siap =="
