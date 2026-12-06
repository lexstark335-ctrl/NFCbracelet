#!/usr/bin/env bash
# Usage: bash ci/emulator.sh /absolute/or/relative/path/to/signed.apk
set -euo pipefail
if [[ $# != 1 || ! -f "$1" ]]; then echo "Usage: $0 path/to/signed.apk" >&2; exit 2; fi
apk=$(realpath "$1")
script_dir=$(cd "$(dirname "$0")" && pwd)
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
: "${sdk:?ANDROID_HOME must point to the Android SDK}"
image=${EMULATOR_IMAGE:-"system-images;android-35;default;x86_64"}
tools_dir="$sdk/cmdline-tools/latest/bin"
export PATH="$tools_dir:$sdk/platform-tools:$sdk/emulator:$PATH"
for tool in adb sdkmanager avdmanager python3; do command -v "$tool" >/dev/null; done
if [[ ! -c /dev/kvm ]]; then echo "No KVM device; two hardware-accelerated emulators are required." >&2; exit 2; fi
if [[ "${GITHUB_ACTIONS:-}" == true ]]; then
  # Keep access for both virtual phones if udev reapplies the runner's defaults.
  runner_group=$(id -gn)
  printf 'KERNEL=="kvm", GROUP="%s", MODE="0660", OPTIONS+="static_node=kvm"\n' "$runner_group" | sudo tee /etc/udev/rules.d/99-heartpair-kvm.rules >/dev/null
  sudo udevadm control --reload-rules
  sudo udevadm trigger --name-match=kvm
  sudo udevadm settle
  sudo chgrp "$runner_group" /dev/kvm
  sudo chmod g+rw /dev/kvm
elif [[ ! -r /dev/kvm || ! -w /dev/kvm ]]; then
  sudo setfacl -m "u:$(id -un):rw" /dev/kvm
fi
evidence=${HEARTPAIR_EVIDENCE:-"$PWD/heartpair-evidence"}
mkdir -p "$evidence"
evidence=$(realpath "$evidence")
work=$(mktemp -d)
export ANDROID_AVD_HOME="$work/avds"
mkdir -p "$ANDROID_AVD_HOME"
pids=()
cleanup() {
  local result=$?
  trap - EXIT
  if (( result != 0 )); then
    for serial in emulator-5554 emulator-5556; do
      if timeout 4 adb -s "$serial" get-state >/dev/null 2>&1; then
        timeout 8 adb -s "$serial" logcat -d -v brief -s AndroidRuntime:E ActivityManager:W ActivityTaskManager:W > "$evidence/$serial-errors.log" 2>&1 || true
        timeout 8 adb -s "$serial" exec-out screencap -p > "$evidence/$serial-failure.png" 2>/dev/null || true
      fi
    done
  fi
  for pid in "${pids[@]}"; do kill "$pid" >/dev/null 2>&1 || true; done
  wait || true
  rm -rf -- "$work"
  exit "$result"
}
trap cleanup EXIT
echo "Installing/checking Android image $image"
sdkmanager --install emulator platform-tools "$image" > "$evidence/sdk-install.log" 2>&1 || { tail -30 "$evidence/sdk-install.log"; exit 2; }
command -v emulator >/dev/null
emulator -accel-check
sha256sum "$apk" | tee "$evidence/tested-apk.sha256"
adb start-server
for port in 5554 5556; do
  name="heartpair-$port"
  echo no | avdmanager create avd --name "$name" --package "$image" --device pixel_2 > "$evidence/avd-$port.log" 2>&1 || { cat "$evidence/avd-$port.log"; exit 2; }
  emulator -accel-check
  # Explicit geometry keeps the UI stable across SDK releases; separate AVDs keep keys and data independent.
  emulator -avd "$name" -port "$port" -accel on -cores 2 -memory 2048 -no-window -no-audio \
    -no-snapshot -no-boot-anim -gpu swiftshader_indirect -camera-back none -camera-front none \
    > "$evidence/emulator-$port.log" 2>&1 &
  pids+=("$!")
done
for index in 0 1; do
  port=$((5554 + 2 * index))
  serial="emulator-$port"
  deadline=$((SECONDS + 420))
  until [[ "$(timeout 5 adb -s "$serial" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)" == 1 ]]; do
    if ! kill -0 "${pids[$index]}" 2>/dev/null || (( SECONDS >= deadline )); then
      tail -55 "$evidence/emulator-$port.log"
      echo "$serial failed to boot" >&2
      exit 2
    fi
    sleep 2
  done
  echo "$serial booted"
done
bash "$script_dir/update-fixture.sh" "$work/update-test"
previous="$work/HeartPair-1.4.apk"
curl --fail --location --silent --show-error --retry 3 \
  "https://github.com/lexstark335-ctrl/NFCbracelet/releases/download/heartpair-v1.4/HeartPair.apk" -o "$previous"
echo "da29639f772e7c88c485d28caced105b6df3f679d8bd3f1dd8f8f6a8e6c8b8c1  $previous" | sha256sum --check
python3 -u "$script_dir/emulator_test.py" --update-fixture "$work/update-test/fixture.apk" --apk "$apk" --previous-apk "$previous" --evidence "$evidence" 2>&1 | tee "$evidence/test.log"
