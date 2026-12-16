#!/usr/bin/env bash
# Build a signed release APK, write dist/version.json with SHA-256, and optionally publish a GitHub Release.
# Usage:
#   ./release.sh "Release notes"
#   ./release.sh --local-only "Release notes"
set -euo pipefail
cd "$(dirname "$0")"

local_only=0
notes=""
while [[ $# -gt 0 ]]; do
  case "$1" in
    --local-only) local_only=1; shift ;;
    --notes) notes=${2:-}; shift 2 ;;
    *) notes=$1; shift ;;
  esac
done

export JAVA_HOME="${JAVA_HOME:-$HOME/.local/android/jdk}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/.local/android/sdk}"

source version.properties
code=$((versionCode + 1))
minor=${versionName#*.}
name="0.$((minor + 1))"

./gradlew -q :core:test :app:assembleRelease -PversionCode="$code" -PversionName="$name"

apk_src="app/build/outputs/apk/release/app-release.apk"
if [[ ! -f "$apk_src" ]]; then
  echo "Expected signed release APK at $apk_src" >&2
  exit 1
fi

apksigner=$(ls -1d "$ANDROID_HOME"/build-tools/*/apksigner | sort -V | tail -n 1)
cert_info=$(PATH="$JAVA_HOME/bin:$PATH" "$apksigner" verify --print-certs "$apk_src")
if echo "$cert_info" | grep -q "CN=Android Debug"; then
  echo "Refusing to release an APK signed with Android Debug key. Configure ~/.config/wa-summary/signing.properties." >&2
  exit 1
fi

mkdir -p dist
cp "$apk_src" dist/chat-digest.apk
sha256=$(sha256sum dist/chat-digest.apk | awk '{print $1}')
repo_slug=$(git remote get-url origin | sed -E 's#(git@github\.com:|https://github\.com/)##; s#\.git$##')
release_url="https://github.com/$repo_slug/releases/tag/v$name"

python3 -c 'import json,sys; print(json.dumps({"versionCode":int(sys.argv[1]),"versionName":sys.argv[2],"apk":"chat-digest.apk","sha256":sys.argv[3],"notes":sys.argv[4],"releaseUrl":sys.argv[5]}, indent=2))' \
  "$code" "$name" "$sha256" "$notes" "$release_url" > dist/version.json

printf 'versionCode=%s\nversionName=%s\n' "$code" "$name" > version.properties
echo "built v$name ($code), sha256=$sha256"

if [[ "$local_only" -eq 1 ]]; then
  echo "skipped git push and GitHub release (--local-only)"
  exit 0
fi

git add version.properties
git commit -m "Release v$name"
git push origin HEAD:main

body="${notes:-Release v$name}

SHA-256: \`$sha256\`
versionCode: $code"

gh release create "v$name" dist/chat-digest.apk dist/version.json \
  --title "Chat Digest v$name" \
  --notes "$body" \
  --latest

echo "published GitHub release v$name ($code)"
