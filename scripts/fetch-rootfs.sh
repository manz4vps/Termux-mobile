#!/usr/bin/env bash
# Pemakaian: scripts/fetch-rootfs.sh [arm64|armhf]
# Mengunduh code-server + rootfs lalu membuat manifest di folder dist/ (diunggah ke release "assets").
set -euo pipefail
cd "$(dirname "$0")/.."
ARCH=${1:-arm64}
A=dist
W=$(mktemp -d)
mkdir -p "$A"
case "$ARCH" in
  arm64) CSPAT='*-linux-arm64.tar.gz';  DPLAT=linux/arm64 ;;
  armhf) CSPAT='*-linux-armv7l.tar.gz'; DPLAT=linux/arm/v7 ;;
  *) echo "arsitektur tidak dikenal: $ARCH"; exit 1 ;;
esac
entries=()

echo "== code-server ($ARCH) =="
mkdir -p "$W/cs"
found=0
for tag in $(gh release list -R coder/code-server --exclude-pre-releases --limit 25 --json tagName -q '.[].tagName'); do
  if gh release download "$tag" -R coder/code-server -p "$CSPAT" -D "$W/cs" 2>/dev/null; then found=1; break; fi
done
[ "$found" = 1 ] || { echo "code-server untuk $ARCH tidak ditemukan"; exit 1; }
cs=$(ls "$W"/cs/*.tar.gz | head -1)
CSV=$(basename "$cs" | sed -E 's/code-server-([0-9.]+)-linux.*/\1/')
mv "$cs" "$A/code-server-$ARCH.tar.gz"
CSSIZE=$(( $(stat -c%s "$A/code-server-$ARCH.tar.gz") / 1048576 ))
echo "code-server $CSV: ${CSSIZE} MB"

add_entry() {  # $1=id $2=label $3=nama file di dist/
  local size=$(( $(stat -c%s "$A/$3") / 1048576 ))
  echo "$2: ${size} MB"
  entries+=("{\"id\":\"$1\",\"label\":\"$2\",\"file\":\"$3\",\"sizeMb\":$size}")
}

# Ubuntu dari ubuntu-base resmi (tar.gz -> tar.xz)
add_ubuntu_base() {  # $1=codename $2=label $3...=URL kandidat
  local code=$1 label=$2 u ok=0; shift 2
  for u in "$@"; do
    [ -n "$u" ] || continue
    if curl -fL --retry 3 -o "$W/ub.tar.gz" "$u" 2>/dev/null; then ok=1; break; fi
  done
  if [ "$ok" = 1 ]; then
    gzip -dc "$W/ub.tar.gz" | xz -T0 -6 > "$A/$ARCH-rootfs-ubuntu-$code.tar.xz"
    add_entry "ubuntu-$code" "$label" "$ARCH-rootfs-ubuntu-$code.tar.xz"
  else
    echo "PERINGATAN: $label ($ARCH) dilewati"
  fi
}
ub_latest() {  # $1=seri, mis. 22.04 -> URL point release terbaru
  local v=${1//./\\.} dir="https://cdimage.ubuntu.com/ubuntu-base/releases/$1/release/" fn
  fn=$(curl -fsSL --retry 3 "$dir" | grep -oE "ubuntu-base-$v\\.[0-9]+-base-$ARCH\\.tar\\.gz" | sort -uV | tail -1 || true)
  if [ -n "$fn" ]; then echo "$dir$fn"; fi
}
ub_resolute() {
  add_ubuntu_base resolute "Ubuntu 26.04" \
    "https://cdimage.ubuntu.com/ubuntu-base/resolute/daily/current/resolute-base-$ARCH.tar.gz" \
    "https://cdimage.ubuntu.com/ubuntu-base/releases/26.04.1/release/ubuntu-base-26.04.1-base-$ARCH.tar.gz"
}

add_lxc() {  # $1=os $2=codename $3=label  (hanya arm64)
  local os=$1 code=$2 label=$3 d ok=0 dirs
  local base="https://images.linuxcontainers.org/images/$os/$code/$ARCH/default/"
  local out="$A/$ARCH-rootfs-$os-$code.tar.xz"
  dirs=$(curl -fsSL --retry 3 "$base" | grep -oE 'href="[0-9]{8}_[0-9]{2}[^"]*/"' | sed -E 's/^href="//; s/"$//' | sort | tail -n 4 | sort -r || true)
  for d in $dirs; do
    if curl -fL --retry 3 --retry-delay 5 -o "$out" "${base}${d}rootfs.tar.xz"; then ok=1; break; fi
  done
  if [ "$ok" = 1 ]; then add_entry "$os-$code" "$label" "$ARCH-rootfs-$os-$code.tar.xz"
  else rm -f "$out"; echo "PERINGATAN: $label ($ARCH) dilewati"; fi
}

add_docker_debian() {  # $1=codename $2=label  (image resmi, hanya diekspor)
  local code=$1 label=$2 cid out="$A/$ARCH-rootfs-debian-$1.tar.xz"
  if docker pull --platform "$DPLAT" "debian:$code-slim" >/dev/null \
     && cid=$(docker create --platform "$DPLAT" "debian:$code-slim" /bin/true) \
     && docker export "$cid" | xz -T0 -6 > "$out"; then
    docker rm "$cid" >/dev/null || true
    add_entry "debian-$code" "$label" "$ARCH-rootfs-debian-$code.tar.xz"
  else
    rm -f "$out"; echo "PERINGATAN: $label ($ARCH) dilewati"
  fi
}

echo "== rootfs ($ARCH) =="
if [ "$ARCH" = arm64 ]; then
  add_ubuntu_base focal "Ubuntu 20.04" "$(ub_latest 20.04)"
  add_lxc ubuntu jammy "Ubuntu 22.04"
  add_lxc ubuntu noble "Ubuntu 24.04"
  ub_resolute
  add_docker_debian bullseye "Debian 11"
  add_lxc debian bookworm "Debian 12"
  add_lxc debian trixie "Debian 13"
else
  add_ubuntu_base focal "Ubuntu 20.04" "$(ub_latest 20.04)"
  add_ubuntu_base jammy "Ubuntu 22.04" "$(ub_latest 22.04)"
  add_ubuntu_base noble "Ubuntu 24.04" "$(ub_latest 24.04)"
  ub_resolute
  add_docker_debian bullseye "Debian 11"
  add_docker_debian bookworm "Debian 12"
  add_docker_debian trixie "Debian 13"
fi

[ ${#entries[@]} -gt 0 ] || { echo "tidak ada rootfs yang berhasil"; exit 1; }
json=$(IFS=,; echo "[${entries[*]}]")
echo "{\"codeServer\":{\"version\":\"$CSV\",\"file\":\"code-server-$ARCH.tar.gz\",\"sizeMb\":$CSSIZE},\"distros\":$json}" > "$A/manifest-$ARCH.json"
# nama lama untuk app versi sebelumnya (arm64)
if [ "$ARCH" = arm64 ]; then cp "$A/manifest-arm64.json" "$A/manifest.json"; fi
cat "$A/manifest-$ARCH.json"; echo
du -sh "$A"
