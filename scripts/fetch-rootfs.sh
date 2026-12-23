#!/usr/bin/env bash
# Mengunduh rootfs (arm64 + armhf) lalu membuat manifest.json di folder dist/ (diunggah ke release "assets").
set -euo pipefail
cd "$(dirname "$0")/.."
A=dist
W=$(mktemp -d)
mkdir -p "$A"


echo "== rootfs Ubuntu/Debian arm64 (linuxcontainers.org) =="
list=(
  "ubuntu|jammy|Ubuntu 22.04"
  "ubuntu|noble|Ubuntu 24.04"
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

# Ubuntu dari ubuntu-base resmi (tar.gz -> diubah ke tar.xz)
add_ubuntu_base() {  # $1=codename $2=label $3..=daftar URL kandidat
  local code=$1 label=$2 u ok=0; shift 2
  for u in "$@"; do
    if curl -fL --retry 3 -o "$W/ub.tar.gz" "$u"; then ok=1; break; fi
  done
  if [ "$ok" = 1 ]; then
    gzip -dc "$W/ub.tar.gz" | xz -T0 -6 > "$A/rootfs-ubuntu-$code.tar.xz"
    local size=$(( $(stat -c%s "$A/rootfs-ubuntu-$code.tar.xz") / 1048576 ))
    echo "$label: ${size} MB"
    entries+=("{\"id\":\"ubuntu-$code\",\"label\":\"$label\",\"file\":\"rootfs-ubuntu-$code.tar.xz\",\"sizeMb\":$size}")
  else
    echo "PERINGATAN: $label dilewati"
  fi
}
echo "== Ubuntu 20.04 & 26.04 (ubuntu-base resmi) =="
UB=https://cdimage.ubuntu.com/ubuntu-base/releases/20.04/release/
fn=$(curl -fsSL --retry 3 "$UB" | grep -oE 'ubuntu-base-20\.04\.[0-9]+-base-arm64\.tar\.gz' | sort -uV | tail -1 || true)
[ -n "$fn" ] && add_ubuntu_base focal "Ubuntu 20.04" "$UB$fn" || echo "PERINGATAN: Ubuntu 20.04 tidak ketemu"
add_ubuntu_base resolute "Ubuntu 26.04" \
  "https://cdimage.ubuntu.com/ubuntu-base/resolute/daily/current/resolute-base-arm64.tar.gz" \
  "https://cdimage.ubuntu.com/ubuntu-base/releases/26.04.1/release/ubuntu-base-26.04.1-base-arm64.tar.gz"

# Debian 11 dari image Docker resmi (diekspor, tidak dijalankan)
echo "== Debian 11 (docker debian:bullseye-slim arm64) =="
if docker pull --platform linux/arm64 debian:bullseye-slim >/dev/null \
   && cid=$(docker create --platform linux/arm64 debian:bullseye-slim /bin/true) \
   && docker export "$cid" | xz -T0 -6 > "$A/rootfs-debian-bullseye.tar.xz"; then
  docker rm "$cid" >/dev/null || true
  size=$(( $(stat -c%s "$A/rootfs-debian-bullseye.tar.xz") / 1048576 ))
  echo "Debian 11: ${size} MB"
  entries+=("{\"id\":\"debian-bullseye\",\"label\":\"Debian 11\",\"file\":\"rootfs-debian-bullseye.tar.xz\",\"sizeMb\":$size}")
else
  echo "PERINGATAN: Debian 11 dilewati"
fi
[ ${#entries[@]} -gt 0 ] || { echo "tidak ada rootfs yang berhasil"; exit 1; }
json=$(IFS=,; echo "[${entries[*]}]")
echo "{\"distros\":$json}" > "$A/manifest.json"
cat "$A/manifest.json"

# ---------- HP 32-bit (armhf) ----------
echo "== rootfs armhf =="
entries32=()
add32() {  # $1=id $2=label $3=nama file
  local size=$(( $(stat -c%s "$A/$3") / 1048576 ))
  echo "$2 armhf: ${size} MB"
  entries32+=("{\"id\":\"$1\",\"label\":\"$2\",\"file\":\"$3\",\"sizeMb\":$size}")
}
lxc32() {  # $1=os $2=codename -> 0 kalau berhasil (linuxcontainers.org)
  local os=$1 code=$2 d dirs
  local base="https://images.linuxcontainers.org/images/$os/$code/armhf/default/"
  local out="$A/rootfs-$os-$code-armhf.tar.xz"
  dirs=$(curl -fsSL --retry 3 "$base" | grep -oE 'href="[0-9]{8}_[0-9]{2}[^"]*/"' | sed -E 's/^href="//; s/"$//' | sort | tail -n 4 | sort -r || true)
  for d in $dirs; do
    if curl -fL --retry 3 --retry-delay 5 -o "$out" "${base}${d}rootfs.tar.xz"; then return 0; fi
  done
  rm -f "$out"; return 1
}
ub32() {  # $1=codename $2=seri (22.04) atau "-" $3...=URL tambahan -> 0 kalau berhasil (ubuntu-base resmi)
  local code=$1 ver=$2 u fn dir v; shift 2
  local out="$A/rootfs-ubuntu-$code-armhf.tar.xz"
  local urls=("$@")
  if [ "$ver" != "-" ]; then
    v=${ver//./\\.}; dir="https://cdimage.ubuntu.com/ubuntu-base/releases/$ver/release/"
    fn=$(curl -fsSL --retry 3 "$dir" | grep -oE "ubuntu-base-$v\\.[0-9]+-base-armhf\\.tar\\.gz" | sort -uV | tail -1 || true)
    if [ -n "$fn" ]; then urls=("$dir$fn" "${urls[@]}"); fi
  fi
  for u in "${urls[@]}"; do
    if curl -fL --retry 3 -o "$W/ub32.tar.gz" "$u" 2>/dev/null; then
      gzip -dc "$W/ub32.tar.gz" | xz -T0 -6 > "$out"; return 0
    fi
  done
  rm -f "$out"; return 1
}
deb32() {  # $1=codename -> 0 kalau berhasil (image Docker resmi linux/arm/v7, hanya diekspor)
  local code=$1 cid out="$A/rootfs-debian-$1-armhf.tar.xz"
  if docker pull --platform linux/arm/v7 "debian:$code-slim" >/dev/null \
     && cid=$(docker create --platform linux/arm/v7 "debian:$code-slim" /bin/true) \
     && docker export "$cid" | xz -T0 -6 > "$out"; then
    docker rm "$cid" >/dev/null || true; return 0
  fi
  rm -f "$out"; return 1
}

if ub32 focal 20.04; then add32 ubuntu-focal "Ubuntu 20.04" rootfs-ubuntu-focal-armhf.tar.xz; else echo "PERINGATAN: Ubuntu 20.04 armhf dilewati"; fi
if lxc32 ubuntu jammy || ub32 jammy 22.04; then add32 ubuntu-jammy "Ubuntu 22.04" rootfs-ubuntu-jammy-armhf.tar.xz; else echo "PERINGATAN: Ubuntu 22.04 armhf dilewati"; fi
if lxc32 ubuntu noble || ub32 noble 24.04; then add32 ubuntu-noble "Ubuntu 24.04" rootfs-ubuntu-noble-armhf.tar.xz; else echo "PERINGATAN: Ubuntu 24.04 armhf dilewati"; fi
if ub32 resolute - "https://cdimage.ubuntu.com/ubuntu-base/resolute/daily/current/resolute-base-armhf.tar.gz" "https://cdimage.ubuntu.com/ubuntu-base/releases/26.04.1/release/ubuntu-base-26.04.1-base-armhf.tar.gz"; then add32 ubuntu-resolute "Ubuntu 26.04" rootfs-ubuntu-resolute-armhf.tar.xz; else echo "PERINGATAN: Ubuntu 26.04 armhf dilewati"; fi
if deb32 bullseye; then add32 debian-bullseye "Debian 11" rootfs-debian-bullseye-armhf.tar.xz; else echo "PERINGATAN: Debian 11 armhf dilewati"; fi
if lxc32 debian bookworm || deb32 bookworm; then add32 debian-bookworm "Debian 12" rootfs-debian-bookworm-armhf.tar.xz; else echo "PERINGATAN: Debian 12 armhf dilewati"; fi
if lxc32 debian trixie || deb32 trixie; then add32 debian-trixie "Debian 13" rootfs-debian-trixie-armhf.tar.xz; else echo "PERINGATAN: Debian 13 armhf dilewati"; fi

if [ ${#entries32[@]} -gt 0 ]; then
  json32=$(IFS=,; echo "[${entries32[*]}]")
  echo "{\"distros\":$json32}" > "$A/manifest-armhf.json"
  cat "$A/manifest-armhf.json"
else
  echo "PERINGATAN: tidak ada rootfs armhf, HP 32-bit belum bisa dipakai"
fi

echo "== selesai =="; du -sh "$A"
