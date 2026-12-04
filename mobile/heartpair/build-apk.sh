#!/usr/bin/env bash
set -euo pipefail
project_dir="$(cd "$(dirname "$0")" && pwd)"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
platform="${ANDROID_PLATFORM:-35}"
tools_version="${ANDROID_BUILD_TOOLS:-35.0.0}"
build_tools="$sdk/build-tools/$tools_version"
platform_jar="$sdk/platforms/android-$platform/android.jar"
: "${sdk:?Set ANDROID_HOME to an Android SDK installation}"
test -f "$platform_jar" && test -x "$build_tools/d8" || {
  echo "Install platforms;android-$platform and build-tools;$tools_version with sdkmanager." >&2
  exit 1
}
work="$(mktemp -d)"
trap 'rm -rf -- "$work"' EXIT
mkdir -p "$work/gen" "$work/classes" "$work/dex" "$work/site/assets" "$project_dir/out"
site_root="$(cd "$project_dir/../.." && pwd)"
cp "$site_root/index.html" "$site_root/styles.css" "$site_root/app.js" "$work/site/"
cp "$site_root/assets/"*.jpg "$work/site/assets/"
"$build_tools/aapt2" compile --dir "$project_dir/android/res" -o "$work/resources.zip"
"$build_tools/aapt2" link -I "$platform_jar" --manifest "$project_dir/android/AndroidManifest.xml" \
    --java "$work/gen" --auto-add-overlay -A "$work/site" -o "$work/base.apk" "$work/resources.zip"
mapfile -d '' sources < <(find "$project_dir/android/src" "$work/gen" -name '*.java' -print0)
javac --release 8 -encoding UTF-8 -classpath "$platform_jar" -d "$work/classes" "${sources[@]}"
jar cf "$work/classes.jar" -C "$work/classes" .
"$build_tools/d8" --release --min-api 26 --lib "$platform_jar" --output "$work/dex" "$work/classes.jar"
(cd "$work/dex" && zip -q -0 "$work/base.apk" classes.dex)
"$build_tools/zipalign" -f 4 "$work/base.apk" "$project_dir/out/HeartPair-unsigned.apk"
"$build_tools/zipalign" -c 4 "$project_dir/out/HeartPair-unsigned.apk"
sha256sum "$project_dir/out/HeartPair-unsigned.apk"
