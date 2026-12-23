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
echo "== rootfs armhf (linuxcontainers.org) =="
entries32=()
for item in "${list[@]}"; do
  IFS='|' read -r os code label <<< "$item"
  base="https://images.linuxcontainers.org/images/$os/$code/armhf/default/"
  dirs=$(curl -fsSL --retry 3 "$base" | grep -oE 'href="[0-9]{8}_[0-9]{2}[^"]*/"' | sed -E 's/^href="//; s/"$//' | sort | tail -n 4 | sort -r || true)
  out="$A/rootfs-$os-$code-armhf.tar.xz"; ok=0
  for d in $dirs; do
    if curl -fL --retry 3 --retry-delay 5 -o "$out" "${base}${d}rootfs.tar.xz"; then ok=1; break; fi
  done
  if [ "$ok" != 1 ]; then echo "PERINGATAN: $label armhf gagal diunduh, dilewati"; continue; fi
  size=$(( $(stat -c%s "$out") / 1048576 ))
  echo "$label armhf: ${size} MB"
  entries32+=("{\"id\":\"$os-$code\",\"label\":\"$label\",\"file\":\"rootfs-$os-$code-armhf.tar.xz\",\"sizeMb\":$size}")
done
if [ ${#entries32[@]} -gt 0 ]; then
  json32=$(IFS=,; echo "[${entries32[*]}]")
  echo "{\"distros\":$json32}" > "$A/manifest-armhf.json"
  cat "$A/manifest-armhf.json"
else
  echo "PERINGATAN: tidak ada rootfs armhf, HP 32-bit belum bisa dipakai"
fi

echo "== selesai =="; du -sh "$A"
