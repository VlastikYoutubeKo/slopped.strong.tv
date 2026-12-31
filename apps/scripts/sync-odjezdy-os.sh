#!/usr/bin/env bash
# Převezme tabuli z odjezdy-system (složka app/) do aplikace Odjezdy TV. Totéž co sync-odjezdy-os.ps1, pro Linux a GitHub.
# Kopírují se všechny moduly kromě systémových: ty na Androidu nahrazuje assets/shim.js.
set -euo pipefail
SRC="${1:?použití: sync-odjezdy-os.sh SLOŽKA_app}"; HERE="$(cd "$(dirname "$0")/.." && pwd)"; DST="$HERE/odjezdy/src/main/assets/app"
[ -f "$SRC/board.js" ] && [ -f "$SRC/VERSION" ] || { echo "Nenalezeno: $SRC/board.js" >&2; exit 1; }
rm -rf "$DST"; mkdir -p "$DST"
for f in "$SRC"/*.js; do case "$(basename "$f")" in updater.js|system.js|displays.js|admin.js) ;; *) cp "$f" "$DST/" ;; esac; done
cp "$SRC"/font.json "$SRC"/stops.json.gz "$SRC"/regions.json.gz "$SRC"/VERSION "$DST/"
for d in themes fonts assets vendor; do cp -r "$SRC/$d" "$DST/"; done
find "$DST" -name '*.md' -delete
echo "tabule $(cat "$DST/VERSION"), $(find "$DST" -type f | wc -l) souborů"
