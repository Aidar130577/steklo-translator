#!/usr/bin/env bash
set -euo pipefail

sdk="${ANDROID_HOME:?Android SDK not configured}"
manager="$sdk/cmdline-tools/latest/bin/sdkmanager"
if [[ ! -x "$manager" ]]; then
  manager="$(find "$sdk/cmdline-tools" -type f -name sdkmanager -print -quit)"
fi
image='system-images;android-34;default;x86_64'
"$manager" --sdk_root="$sdk" 'emulator' 'platform-tools' "$image"
sudo chmod a+rw /dev/kvm
export ANDROID_AVD_HOME="$(mktemp -d)"
printf 'no\n' | "$(dirname "$manager")/avdmanager" create avd -n translator_ci -k "$image" -p "$ANDROID_AVD_HOME/translator_ci.avd" --force
test -f "$ANDROID_AVD_HOME/translator_ci.ini"
emulator_log="$(mktemp)"
"$sdk/emulator/emulator" -avd translator_ci -no-window -no-audio -no-snapshot -no-boot-anim \
  -gpu swiftshader_indirect > "$emulator_log" 2>&1 &
emulator_pid=$!
adb="$sdk/platform-tools/adb"
cleanup() {
  status=$?
  kill "$emulator_pid" 2>/dev/null || true
  if [[ $status -ne 0 ]]; then
    tail -80 "$emulator_log"
    "$adb" logcat -d -s AndroidRuntime:E || true
  fi
  rm -f "$emulator_log"
  rm -rf "$ANDROID_AVD_HOME"
}
trap cleanup EXIT
"$adb" start-server
for attempt in {1..90}; do
  kill -0 "$emulator_pid" || exit 1
  [[ "$("$adb" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == 1 ]] && break
  sleep 2
done
test "$("$adb" shell getprop sys.boot_completed | tr -d '\r')" = 1
"$adb" shell input keyevent 82
"$adb" install app/build/outputs/apk/debug/app-debug.apk
"$adb" shell am start -W -n kz.translator.dialogue/kz.translator.probe.HomeActivity
"$adb" shell uiautomator dump /sdcard/translator.xml
tree="$("$adb" shell cat /sdcard/translator.xml)"
for label in 'Голосовой перевод' 'Видеоперевод' 'Перевод экрана'; do
  [[ "${tree,,}" == *"${label,,}"* ]]
done
