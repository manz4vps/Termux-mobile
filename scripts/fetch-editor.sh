#!/usr/bin/env bash
# Mengunduh CodeMirror 5.65.16 (versi yang sama dengan panel) ke assets, supaya editor jalan offline.
set -euo pipefail
cd "$(dirname "$0")/.."
V=5.65.16
B="https://cdnjs.cloudflare.com/ajax/libs/codemirror/$V"
D=app/src/main/assets/editor/cm
mkdir -p "$D"

get() {  # $1=path di cdnjs  $2=nama file lokal  $3=1 kalau wajib
  if curl -fsSL --retry 3 "$B/$1" -o "$D/$2" && [ -s "$D/$2" ]; then return 0; fi
  rm -f "$D/$2"
  if [ "${3:-0}" = 1 ]; then echo "GAGAL (wajib): $1"; exit 1; fi
  echo "PERINGATAN: $1 dilewati"
}

get codemirror.min.js codemirror.min.js 1
get codemirror.min.css codemirror.min.css 1
get theme/ayu-mirage.min.css ayu-mirage.min.css 1
get addon/fold/foldgutter.min.css foldgutter.min.css
get addon/scroll/simplescrollbars.min.css simplescrollbars.min.css

for a in search/searchcursor edit/matchbrackets edit/closebrackets selection/active-line \
         fold/foldcode fold/foldgutter fold/brace-fold fold/indent-fold fold/xml-fold \
         scroll/simplescrollbars mode/simple mode/overlay; do
  get "addon/$a.min.js" "addon-$(basename "$a").min.js"
done

get mode/meta.min.js mode-meta.min.js
for m in javascript yaml xml css properties toml python shell clike markdown nginx htmlmixed \
         go ruby rust php dockerfile diff sql lua http; do
  get "mode/$m/$m.min.js" "mode-$m.min.js"
done

echo "== editor siap =="; du -sh "$D"; ls "$D" | wc -l
