#!/usr/bin/env bash
# Vendor the page-block icons (Lucide, ISC; the upstream LICENSE also carries
# Feather's MIT notice) from the lucide-static npm tarball.
#
# Usage:  bin/vendor-block-icons.sh <lucide-static version>
#
# Pinned release: lucide-static 1.83.0
# Upstream:       https://github.com/lucide-icons/lucide (https://lucide.dev)
# Tarball:        https://registry.npmjs.org/lucide-static/-/lucide-static-1.83.0.tgz
#
# Fetches the tarball with curl into a fresh temp directory, checks the registry's
# sha512 integrity value when the version is the pinned one (for another version it
# prints the value to paste into PINNED_INTEGRITY, after you have checked it against
# the registry), extracts, and copies ONLY icons/<name>.svg for each name in
# block-icons.txt (the single list), plus the package LICENSE, into
# app/src/main/webapp/images/blocks/icons/. Fails if a listed name is missing.
# icons.css is hand-kept: one .pb-icon-<name> rule per listed name
# (BlockStylesThemeContractTest pins list, files and stylesheet together).
# Nothing fetched is ever executed.
set -euo pipefail

PINNED_VERSION="1.83.0"
PINNED_INTEGRITY="sha512-GOJktV2eBckh8MAHAOajiW+DErsADmQrGHNoyT57Un6F/Xrq2MP3IwIhgIUHaekyCtKNawJjSCXMI5ND3yRxbQ=="

version="${1:?usage: bin/vendor-block-icons.sh <lucide-static version>}"
[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo "not a plain version: $version" >&2; exit 2; }

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
list="$root/app/src/main/resources/com/wikantik/pressroom/business/shortcodes/block-icons.txt"
dest="$root/app/src/main/webapp/images/blocks/icons"

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

curl --fail --silent --show-error --location --output "$work/lucide.tgz" \
  "https://registry.npmjs.org/lucide-static/-/lucide-static-${version}.tgz"

integrity="sha512-$(openssl dgst -sha512 -binary "$work/lucide.tgz" | base64 -w0)"
if [[ "$version" == "$PINNED_VERSION" ]]; then
  [[ "$integrity" == "$PINNED_INTEGRITY" ]] || { echo "integrity mismatch for $version: $integrity" >&2; exit 1; }
else
  echo "version $version is not the pinned $PINNED_VERSION; its integrity is $integrity" >&2
fi

mkdir "$work/pkg"
tar -xzf "$work/lucide.tgz" -C "$work/pkg" --strip-components=1

mkdir -p "$dest"
find "$dest" -maxdepth 1 -name '*.svg' -delete
while IFS= read -r name || [[ -n "$name" ]]; do
  [[ -z "$name" ]] && continue
  [[ "$name" =~ ^[a-z0-9-]+$ ]] || { echo "bad icon name: $name" >&2; exit 1; }
  [[ -f "$work/pkg/icons/$name.svg" ]] || { echo "lucide-static $version has no icon '$name'" >&2; exit 1; }
  cp "$work/pkg/icons/$name.svg" "$dest/$name.svg"
done < "$list"
cp "$work/pkg/LICENSE" "$dest/LICENSE"
echo "vendored $(find "$dest" -name '*.svg' | wc -l) icons from lucide-static $version"
