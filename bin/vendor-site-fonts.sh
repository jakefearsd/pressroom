#!/usr/bin/env bash
# Vendors the web fonts the `site` theme self-hosts (CSP font-src 'self').
#
# Source: the Fontsource repackaging of each family on the public npm registry
# (https://registry.npmjs.org/<pkg>/-/<name>-<version>.tgz). Every package is
# licensed OFL-1.1; its LICENSE is copied to fonts/licenses/<Family>-OFL.txt.
# Only the LATIN-subset woff2 files are kept (a non-Latin glyph falls back
# through the font stack to the system face: an accepted limitation).
#
# Pinned versions (the table below is the single source of truth):
#   @fontsource-variable/inter                5.3.0  Inter              wght normal
#   @fontsource-variable/source-serif-4       5.3.1  Source Serif 4     wght normal + italic
#   @fontsource-variable/source-sans-3        5.3.1  Source Sans 3      wght normal + italic
#   @fontsource-variable/cormorant-garamond   5.3.0  Cormorant Garamond wght normal + italic
#   @fontsource-variable/jost                 5.3.0  Jost               wght normal
#   @fontsource-variable/dm-sans              5.3.0  DM Sans           wght normal
#   @fontsource/dm-serif-display              5.3.0  DM Serif Display   400 normal (static)
# IBM Plex is NOT vendored: the PLEX pair reuses the /webjars/ibm__plex-* files.
#
# Size budget: all fonts/*.woff2 together at most 1,200,000 bytes (SiteFontsTest).
# It is a cost to readers on every first visit; the stylesheet only requests
# the pair a blog uses.
#
# Usage: bin/vendor-site-fonts.sh   (needs curl, tar, network; idempotent)
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="$ROOT/app/src/main/webapp/themes/site/fonts"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

# package | version | family | licence file stem | file prefix | styles (n=normal, i=italic) | weight range | variable?
TABLE='@fontsource-variable/inter|5.3.0|Inter|Inter|inter|n|100 900|v
@fontsource-variable/source-serif-4|5.3.1|Source Serif 4|SourceSerif4|source-serif-4|ni|200 900|v
@fontsource-variable/source-sans-3|5.3.1|Source Sans 3|SourceSans3|source-sans-3|ni|200 900|v
@fontsource-variable/cormorant-garamond|5.3.0|Cormorant Garamond|CormorantGaramond|cormorant-garamond|ni|300 700|v
@fontsource-variable/jost|5.3.0|Jost|Jost|jost|n|100 900|v
@fontsource-variable/dm-sans|5.3.0|DM Sans|DMSans|dm-sans|n|100 1000|v
@fontsource/dm-serif-display|5.3.0|DM Serif Display|DMSerifDisplay|dm-serif-display|n|400|s'

# Fontsource's own latin unicode-range, identical for every family here.
LATIN_RANGE='U+0000-00FF,U+0131,U+0152-0153,U+02BB-02BC,U+02C6,U+02DA,U+02DC,U+0304,U+0308,U+0329,U+2000-206F,U+20AC,U+2122,U+2191,U+2193,U+2212,U+2215,U+FEFF,U+FFFD'

rm -rf "$OUT"
mkdir -p "$OUT/licenses"
FACES="$OUT/font-faces.txt"
: > "$FACES"

while IFS='|' read -r pkg version family stem prefix styles weight kind; do
  name="${pkg#*/}"
  dir="$WORK/$name"
  mkdir -p "$dir"
  curl -fsSL "https://registry.npmjs.org/$pkg/-/$name-$version.tgz" | tar xz -C "$dir"
  pkgdir="$dir/package"
  grep -q "SIL OPEN FONT LICENSE" "$pkgdir/LICENSE" || { echo "$pkg: not OFL" >&2; exit 1; }
  cp "$pkgdir/LICENSE" "$OUT/licenses/$stem-OFL.txt"
  for style in $(echo "$styles" | grep -o .); do
    [ "$style" = n ] && css_style=normal && fs=normal || { css_style=italic; fs=italic; }
    if [ "$kind" = v ]; then file="$prefix-latin-wght-$fs.woff2"; else file="$prefix-latin-400-$fs.woff2"; fi
    [ -f "$pkgdir/files/$file" ] || { echo "$pkg: missing $file" >&2; exit 1; }
    cp "$pkgdir/files/$file" "$OUT/$file"
    cat >> "$FACES" <<FACE
@font-face {
    font-family: "$family";
    font-style: $css_style;
    font-weight: $weight;
    font-display: swap;
    src: url("\$url.site/themes/site/fonts/$file") format("woff2");
    unicode-range: $LATIN_RANGE;
}

FACE
  done
done <<< "$TABLE"

echo "Vendored $(ls "$OUT"/*.woff2 | wc -l) fonts, $(cat "$OUT"/*.woff2 | wc -c) bytes."
