#!/bin/bash
# Packs Material Web and the icons into the page's material.js. Only needed when material.js, the icon list or the
# versions in package.json change: the result is checked in, so building the plugin needs no Node.
# Needs `npm ci` here first, and esbuild (its path in ESBUILD, or on the PATH).
set -euo pipefail
cd "$(dirname "$0")"
WEB=../paper/src/main/resources/web
ICONS="search close person group location_on shield layers add remove content_copy link center_focus_strong forest grid_on local_fire_department public flag fence dark_mode navigation deployed_code travel_explore location_on-fill arrow_back straighten undo dns storefront-fill home-fill cyclone-fill flag-fill star-fill info-fill warning-fill castle-fill train-fill sailing-fill hardware-fill agriculture-fill celebration-fill light_mode-fill bedtime-fill schedule light_mode bedtime check"
node --input-type=module -e '
  import { readFileSync, writeFileSync } from "node:fs";
  const out = {};
  for (const n of process.argv.slice(1)) out[n] = / d="([^"]+)"/.exec(readFileSync(`node_modules/@material-symbols/svg-400/rounded/${n}.svg`, "utf8"))[1];
  writeFileSync("icons.json", JSON.stringify(out));
' $ICONS
"${ESBUILD:-esbuild}" material.js --bundle --minify --format=iife --target=es2022 --alias:icons=./icons.json --legal-comments=none --outfile="$WEB/material.js"
rm icons.json
{
  echo "material.js contains Material Web and Material Symbols (Google, Apache License 2.0), tslib (Microsoft, 0BSD)"
  echo "and Lit (Google, BSD 3-Clause)."
  for f in @material/web/LICENSE lit/LICENSE; do printf '\n\n==== %s ====\n\n' "$f"; cat "node_modules/$f"; done
} > "$WEB/LICENSES.txt"
