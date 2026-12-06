#!/usr/bin/env bash
# Exercise discovery using real release metadata without publishing a pretend update.
set -euo pipefail
scratch=$1
root=$(cd "$(dirname "$0")/../../.." && pwd)
project="$root/mobile/heartpair"
sdk="$ANDROID_HOME/build-tools/35.0.0"
platform="$ANDROID_HOME/platforms/android-35/android.jar"
mkdir -p "$scratch/site/mobile/heartpair" "$scratch/classes"
cp -r "$root/assets" "$root/index.html" "$root/app.js" "$root/styles.css" "$scratch/site/"
cp -r "$project/android" "$project/build-apk.sh" "$scratch/site/mobile/heartpair/"
sed -i -E 's/android:versionName="[^"]+"/android:versionName="0.1"/' "$scratch/site/mobile/heartpair/android/AndroidManifest.xml"
bash "$scratch/site/mobile/heartpair/build-apk.sh"
keytool -genkeypair -keystore "$scratch/fixture.p12" -storepass android -keypass android \
  -alias test -keyalg RSA -keysize 2048 -validity 1 -dname 'CN=Disposable emulator fixture' >/dev/null 2>&1
"$sdk/apksigner" sign --ks "$scratch/fixture.p12" --ks-pass pass:android --out "$scratch/fixture.apk" \
  "$scratch/site/mobile/heartpair/out/HeartPair-unsigned.apk"

javac --release 8 -encoding UTF-8 -cp "$platform" -d "$scratch/classes" \
  "$project/android/src/io/sunset/heartpair/ReleaseInfo.java" "$project/checks/ReleaseCheck.java"
jar cf "$scratch/check.jar" -C "$scratch/classes" .
"$sdk/d8" --min-api 26 --lib "$platform" --output "$scratch/check-dex.jar" "$scratch/check.jar"
remote=/data/local/tmp/heartpair-release-check.jar
adb -s emulator-5554 push "$scratch/check-dex.jar" "$remote" >/dev/null
adb -s emulator-5554 shell chmod 444 "$remote"
adb -s emulator-5554 shell "CLASSPATH=$remote app_process /system/bin io.sunset.heartpair.ReleaseCheck"

# Self-targeting instrumentation can read Android's active accessibility tree without modifying the release APK.
probe="$project/ci/effect-probe"
mkdir -p "$scratch/probe-classes" "$scratch/probe-dex"
"$sdk/aapt2" link -I "$platform" --manifest "$probe/AndroidManifest.xml" -o "$scratch/probe-base.apk"
javac --release 8 -encoding UTF-8 -cp "$platform" -d "$scratch/probe-classes" "$probe/EffectProbe.java"
jar cf "$scratch/probe-classes.jar" -C "$scratch/probe-classes" .
"$sdk/d8" --release --min-api 26 --lib "$platform" --output "$scratch/probe-dex" "$scratch/probe-classes.jar"
(cd "$scratch/probe-dex" && zip -q -0 "$scratch/probe-base.apk" classes.dex)
"$sdk/zipalign" -f 4 "$scratch/probe-base.apk" "$scratch/probe-aligned.apk"
"$sdk/apksigner" sign --ks "$scratch/fixture.p12" --ks-pass pass:android --out "$scratch/probe.apk" "$scratch/probe-aligned.apk"
for serial in emulator-5554 emulator-5556; do
  adb -s "$serial" install --no-streaming -r "$scratch/probe.apk"
done
