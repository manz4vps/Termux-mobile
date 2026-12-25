#!/usr/bin/env bash
# Mengambil bootstrap Termux (64-bit & 32-bit) dari rilis resmi termux-packages ke folder dist/.
set -euo pipefail
cd "$(dirname "$0")/.."
A=dist
W=$(mktemp -d)
mkdir -p "$A"

tags=$(gh release list -R termux/termux-packages --limit 100 --json tagName -q '.[].tagName' | grep '^bootstrap-' || true)
tag=$(echo "$tags" | grep 'apt-android-7' | head -1 || true)
[ -n "$tag" ] || tag=$(echo "$tags" | head -1)
[ -n "$tag" ] || { echo "tidak ada rilis bootstrap di termux-packages"; exit 1; }
echo "bootstrap dipakai: $tag"

for pair in aarch64:arm64 arm:armhf; do
  src=${pair%%:*}; dst=${pair##*:}
  if gh release download "$tag" -R termux/termux-packages -p "bootstrap-$src.zip" -D "$W"; then
    mv "$W/bootstrap-$src.zip" "$A/bootstrap-$dst.zip"
    size=$(( $(stat -c%s "$A/bootstrap-$dst.zip") / 1048576 ))
    echo "{\"tag\":\"$tag\",\"file\":\"bootstrap-$dst.zip\",\"sizeMb\":$size}" > "$A/termux-$dst.json"
    echo "$dst: ${size} MB"
  else
    echo "PERINGATAN: bootstrap $src tidak ada di $tag"
  fi
done
[ -e "$A/termux-arm64.json" ] || { echo "bootstrap arm64 wajib ada"; exit 1; }
ls -lh "$A"
