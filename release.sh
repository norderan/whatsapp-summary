#!/usr/bin/env bash
# Build a new version and publish it to dist/ (served over Tailscale), so the app can update itself.
# usage: ./release.sh "what changed"
set -euo pipefail
cd "$(dirname "$0")"
export JAVA_HOME=~/.local/android/jdk ANDROID_HOME=~/.local/android/sdk
source version.properties
code=$((versionCode + 1)); minor=${versionName#*.}; name="0.$((minor + 1))"
./gradlew -q :core:test :app:assembleDebug -PversionCode=$code -PversionName=$name
mkdir -p dist
cp app/build/outputs/apk/debug/app-debug.apk dist/chat-digest.apk
notes=${1:-}
python3 -c 'import json,sys; print(json.dumps({"versionCode":int(sys.argv[1]),"versionName":sys.argv[2],"apk":"chat-digest.apk","notes":sys.argv[3]}))' "$code" "$name" "$notes" > dist/version.json
printf 'versionCode=%s\nversionName=%s\n' "$code" "$name" > version.properties
echo "published $name ($code)"
