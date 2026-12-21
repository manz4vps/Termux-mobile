#!/usr/bin/env bash
# Mengunduh semua yang dibundel ke APK: proot, code-server, rootfs Ubuntu/Debian.
set -euo pipefail
cd "$(dirname "$0")/.."
A=app/src/main/assets
J=app/src/main/jniLibs/arm64-v8a
W=$(mktemp -d)
mkdir -p "$A" "$J"

echo "== proot (dari repo Termux) =="
T=https://packages.termux.dev/apt/termux-main
curl -fsSL --retry 3 "$T/dists/stable/main/binary-aarch64/Packages" -o "$W/Packages"
pkgfile() {
  awk -v p="$1" 'BEGIN{RS="";FS="\n"} {n="";f="";for(i=1;i<=NF;i++){if($i~/^Package: /)n=substr($i,10);if($i~/^Filename: /)f=substr($i,11)} if(n==p){print f;exit}}' "$W/Packages"
}
for p in proot libtalloc; do
  f=$(pkgfile "$p"); f=${f#./}
  [ -n "$f" ] || { echo "paket $p tidak ketemu"; exit 1; }
  curl -fsSL --retry 3 "$T/$f" -o "$W/$p.deb"
  dpkg-deb -x "$W/$p.deb" "$W/x"
done
P=$(find "$W/x" -path '*usr/bin/proot' | head -1)
L=$(find "$W/x" -path '*libexec/proot/loader' | head -1)
TL=$(find "$W/x" -name 'libtalloc.so.2' | head -1)
[ -n "$P" ] && [ -n "$L" ] && [ -n "$TL" ] || { echo "file proot/loader/libtalloc tidak ketemu"; find "$W/x" -type f; exit 1; }
cp -L "$P"  "$J/libproot.so"
cp -L "$L"  "$J/libproot-loader.so"
cp -L "$TL" "$J/libtalloc.so"
patchelf --replace-needed libtalloc.so.2 libtalloc.so "$J/libproot.so"
patchelf --remove-rpath "$J/libproot.so" || true
chmod 755 "$J"/*.so
readelf -d "$J/libproot.so" | grep -E 'NEEDED|RPATH|RUNPATH' || true

echo "== code-server (terbaru, arm64 standalone + Node bawaan) =="
mkdir -p "$W/cs"
gh release download -R coder/code-server -p '*-linux-arm64.tar.gz' -D "$W/cs"
mv "$(ls "$W"/cs/*.tar.gz | head -1)" "$A/code-server.tar.gz"
ls -lh "$A/code-server.tar.gz"

echo "== rootfs Ubuntu/Debian arm64 (linuxcontainers.org) =="
list=(
  "ubuntu|focal|Ubuntu 20.04"
  "ubuntu|jammy|Ubuntu 22.04"
  "ubuntu|noble|Ubuntu 24.04"
  "debian|bullseye|Debian 11"
  "debian|bookworm|Debian 12"
  "debian|trixie|Debian 13"
)
entries=()
for item in "${list[@]}"; do
  IFS='|' read -r os code label <<< "$item"
  base="https://images.linuxcontainers.org/images/$os/$code/arm64/default/"
  dirs=$(curl -fsSL --retry 3 "$base" | grep -oE 'href="[0-9]{8}_[0-9]{2}[^"]*/"' | sed -E 's/^href="//; s/"$//' | sort | tail -n 4 | sort -r || true)
  out="$A/rootfs-$os-$code.tar.xz"; ok=0
  for d in $dirs; do
    if curl -fL --retry 3 --retry-delay 5 -o "$out" "${base}${d}rootfs.tar.xz"; then ok=1; break; fi
  done
  if [ "$ok" != 1 ]; then echo "PERINGATAN: $label gagal diunduh, dilewati"; continue; fi
  size=$(( $(stat -c%s "$out") / 1048576 ))
  echo "$label: ${size} MB"
  entries+=("{\"id\":\"$os-$code\",\"label\":\"$label\",\"file\":\"rootfs-$os-$code.tar.xz\",\"sizeMb\":$size}")
done
[ ${#entries[@]} -gt 0 ] || { echo "tidak ada rootfs yang berhasil"; exit 1; }
json=$(IFS=,; echo "[${entries[*]}]")
echo "$json" > "$A/distros.json"
echo "== selesai =="; du -sh "$A"
