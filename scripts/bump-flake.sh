#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
#
# Points flake.nix at a release's AppImage: its version and the SRI form of the sha256 the
# release manifest lists for linux-appimage. Run by the release workflow after a release is
# published, so the flake follows the releases.
#
#   scripts/bump-flake.sh VERSION MANIFEST.json
#
# Only moves forward: when flake.nix already names a newer version (a release made again from
# an older tag), it changes nothing. Re-releasing the current version refreshes the hash when the
# AppImage changes. Exit 0 either way; "changed" or "unchanged" is printed so the caller knows
# whether to commit.
set -euo pipefail

version=${1:?version}
manifest=${2:?manifest}
root=$(cd "$(dirname "$0")/.." && pwd)
flake="$root/flake.nix"

# The same number as ValenVersion.code and the root build.gradle.kts.
code() {
  [[ "$1" =~ ^([0-9]{1,2})\.([0-9]{1,2})\.([0-9]{1,2})(-(alpha|beta|rc)(\.([0-9]{1,2})(\.([0-9]))?)?)?$ ]] || { echo 0; return; }
  local major=$((10#${BASH_REMATCH[1]}))
  local minor=$((10#${BASH_REMATCH[2]}))
  local patch=$((10#${BASH_REMATCH[3]}))
  [ "$major" -le 20 ] || { echo 0; return; }
  local stage="${BASH_REMATCH[5]}"
  local n=$(( ${BASH_REMATCH[7]:+10#${BASH_REMATCH[7]}} ))
  local sub=$(( ${BASH_REMATCH[9]:+10#${BASH_REMATCH[9]}} ))
  local legacy=0
  if [ "$sub" -eq 0 ]; then
    if [ "$major" -lt 1 ]; then
      legacy=1
    elif [ "$major" -eq 1 ] && [ "$minor" -eq 0 ] && [ "$patch" -eq 0 ]; then
      if [ "$stage" = "alpha" ] || { [ "$stage" = "beta" ] && [ "$n" -le 3 ]; }; then
        legacy=1
      fi
    fi
  fi
  if [ "$legacy" -eq 1 ]; then
    local base=$(( (major * 10000 + minor * 100 + patch) * 1000 ))
    case "$stage" in
      "") echo $(( base + 999 )) ;;
      alpha) echo $(( base + 100 + n )) ;;
      beta) echo $(( base + 200 + n )) ;;
      rc) echo $(( base + 300 + n )) ;;
    esac
  else
    local base=$(( (major * 10000 + minor * 100 + patch) * 10000 ))
    case "$stage" in
      "") echo $(( base + 9999 )) ;;
      alpha) echo $(( base + 1000 + n * 10 + sub )) ;;
      beta) echo $(( base + 2000 + n * 10 + sub )) ;;
      rc) echo $(( base + 3000 + n * 10 + sub )) ;;
    esac
  fi
}

current=$(sed -n 's/^      version = "\(.*\)";$/\1/p' "$flake" | head -n1)
current_hash=$(sed -n 's/^        hash = "\(.*\)";$/\1/p' "$flake" | head -n1)
[ -n "$current" ] || { echo "flake.nix has no top-level version line" >&2; exit 1; }
new_code=$(code "$version")
cur_code=$(code "$current")
[ "$new_code" -gt 0 ] || { echo "not a version: $version" >&2; exit 1; }

hex=$(jq -r '.assets[] | select(.platform == "linux-appimage") | .sha256' "$manifest")
[[ "$hex" =~ ^[0-9a-f]{64}$ ]] || { echo "the manifest has no linux-appimage sha256" >&2; exit 1; }
sri="sha256-$(python3 -c 'import base64,sys; print(base64.b64encode(bytes.fromhex(sys.argv[1])).decode())' "$hex")"

if [ "$new_code" -lt "$cur_code" ]; then
  echo "unchanged (flake.nix is at $current)"
  exit 0
fi
if [ "$version" = "$current" ] && [ "$sri" = "$current_hash" ]; then
  echo "unchanged (flake.nix is at $current)"
  exit 0
fi

sed -i \
  -e "s|^      version = \"$current\";\$|      version = \"$version\";|" \
  -e "s|^        hash = \"sha256-[A-Za-z0-9+/=]*\";\$|        hash = \"$sri\";|" \
  "$flake"
grep -q "version = \"$version\";" "$flake" && grep -q "hash = \"$sri\";" "$flake" \
  || { echo "flake.nix did not take the new version and hash" >&2; exit 1; }
echo "changed ($current -> $version, $sri)"
