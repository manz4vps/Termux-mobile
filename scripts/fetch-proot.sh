#!/usr/bin/env bash
# Mengunduh proot (64-bit & 32-bit) dari repo Termux ke jniLibs.
set -euo pipefail
cd "$(dirname "$0")/.."
W=$(mktemp -d)
T=https://packages.termux.dev/apt/termux-main

fetch_arch() {  # $1 = arsitektur Termux (aarch64|arm), $2 = folder ABI Android
  local ta=$1 J="app/src/main/jniLibs/$2" X="$W/x-$1" p f
  mkdir -p "$J" "$X"
  echo "== proot $ta -> $2 =="
  curl -fsSL --retry 3 "$T/dists/stable/main/binary-$ta/Packages" -o "$W/Packages-$ta"
  pkgfile() {
    awk -v p="$1" 'BEGIN{RS="";FS="\n"} {n="";f="";for(i=1;i<=NF;i++){if($i~/^Package: /)n=substr($i,10);if($i~/^Filename: /)f=substr($i,11)} if(n==p){print f;exit}}' "$W/Packages-$ta"
  }
  for p in proot libtalloc libandroid-shmem; do
    f=$(pkgfile "$p"); f=${f#./}
    [ -n "$f" ] || { echo "paket $p ($ta) tidak ketemu"; return 1; }
    curl -fsSL --retry 3 "$T/$f" -o "$W/$p-$ta.deb"
    dpkg-deb -x "$W/$p-$ta.deb" "$X"
  done
  local P L TL SH
  P=$(find "$X" -path '*usr/bin/proot' | head -1)
  L=$(find "$X" -path '*libexec/proot/loader' | head -1)
  TL=$(find "$X" -name 'libtalloc.so.2' | head -1)
  SH=$(find "$X" -name 'libandroid-shmem.so' | head -1)
  [ -n "$P" ] && [ -n "$L" ] && [ -n "$TL" ] && [ -n "$SH" ] || { echo "file proot/loader/lib tidak lengkap ($ta)"; find "$X" -type f; return 1; }
  cp -L "$P"  "$J/libproot.so"
  cp -L "$L"  "$J/libproot-loader.so"
  cp -L "$TL" "$J/libtalloc.so"
  cp -L "$SH" "$J/libandroid-shmem.so"
  patchelf --replace-needed libtalloc.so.2 libtalloc.so "$J/libproot.so"
  patchelf --remove-rpath "$J/libproot.so" || true
  chmod 755 "$J"/*.so
  readelf -d "$J/libproot.so" | grep -E 'NEEDED|RPATH|RUNPATH' || true
}

fetch_arch aarch64 arm64-v8a
fetch_arch arm armeabi-v7a || echo "PERINGATAN: proot 32-bit gagal, HP 32-bit tidak akan jalan"
echo "== selesai =="; ls -lR app/src/main/jniLibs | head -30
