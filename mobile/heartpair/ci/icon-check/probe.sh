#!/usr/bin/env bash
set -euo pipefail
project=$(cd "$(dirname "$0")" && pwd)
evidence=$1
work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
tools="$ANDROID_HOME/build-tools/35.0.0"
android="$ANDROID_HOME/platforms/android-35/android.jar"
mkdir -p "$work/classes" "$work/dex"
cat > "$work/AndroidManifest.xml" <<'XML'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="io.sunset.iconqa">
  <uses-sdk android:minSdkVersion="33" android:targetSdkVersion="35"/>
  <queries><package android:name="io.sunset.heartpair"/></queries>
  <application android:debuggable="true" android:label="Launcher icon check"/>
  <instrumentation android:name=".Probe" android:targetPackage="io.sunset.iconqa"/>
</manifest>
XML
"$tools/aapt2" link -I "$android" --manifest "$work/AndroidManifest.xml" -o "$work/probe.apk"
javac --release 8 -classpath "$android" -d "$work/classes" "$project/Probe.java"
jar cf "$work/classes.jar" -C "$work/classes" .
"$tools/d8" --min-api 33 --lib "$android" --output "$work/dex" "$work/classes.jar"
(cd "$work/dex" && zip -q "$work/probe.apk" classes.dex)
"$tools/zipalign" -f 4 "$work/probe.apk" "$work/qa.apk"
keytool -genkeypair -storetype PKCS12 -keystore "$work/test.p12" -storepass emulator-test-only -alias test -keyalg RSA -keysize 2048 -validity 2 -dname CN=EmulatorTest >/dev/null 2>&1
"$tools/apksigner" sign --ks "$work/test.p12" --ks-pass pass:emulator-test-only "$work/qa.apk"
adb -s emulator-5556 install --no-streaming "$work/qa.apk"
adb -s emulator-5556 shell am instrument -w -r io.sunset.iconqa/.Probe | tee "$evidence/launcher-check.log"
grep -Fq 'INSTRUMENTATION_CODE: -1' "$evidence/launcher-check.log"
grep -Fq 'Pink adaptive launcher icon:' "$evidence/launcher-check.log"
adb -s emulator-5556 exec-out run-as io.sunset.iconqa cat files/launcher-icon.png > "$evidence/launcher-icon-android15.png"
echo 'PASS Android loaded the pink launcher icon and its transparent monochrome layer after upgrading from 1.1'
