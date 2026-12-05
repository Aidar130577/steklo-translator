#!/usr/bin/env bash
set -euo pipefail

sdk="${ANDROID_HOME:?Android SDK not configured}"
manager="$sdk/cmdline-tools/latest/bin/sdkmanager"
if [[ ! -x "$manager" ]]; then
  manager="$(find "$sdk/cmdline-tools" -type f -name sdkmanager -print -quit)"
fi
api="${ANDROID_API:-34}"
image="system-images;android-$api;default;x86_64"
"$manager" --sdk_root="$sdk" 'emulator' 'platform-tools' "$image"
sudo chmod a+rw /dev/kvm
export ANDROID_AVD_HOME="$(mktemp -d)"
printf 'no\n' | "$(dirname "$manager")/avdmanager" create avd -n translator_ci -k "$image" -p "$ANDROID_AVD_HOME/translator_ci.avd" --force
test -f "$ANDROID_AVD_HOME/translator_ci.ini"
emulator_log="$(mktemp)"
"$sdk/emulator/emulator" -avd translator_ci -no-window -no-audio -no-snapshot -no-boot-anim -memory 2048 -cores 2 \
  -gpu swiftshader_indirect > "$emulator_log" 2>&1 &
emulator_pid=$!
adb="$sdk/platform-tools/adb"
cleanup() {
  status=$?
  if [[ $status -ne 0 ]]; then
    tail -80 "$emulator_log" || true
    timeout 10 "$adb" logcat -d -s AndroidRuntime:E libc:F DEBUG:E || true
  fi
  kill "$emulator_pid" 2>/dev/null || true
  for attempt in {1..20}; do
    kill -0 "$emulator_pid" 2>/dev/null || break
    sleep 1
  done
  if kill -0 "$emulator_pid" 2>/dev/null; then
    kill -KILL "$emulator_pid" 2>/dev/null || true
  fi
  wait "$emulator_pid" 2>/dev/null || true
  rm -f "$emulator_log" || true
  for attempt in {1..5}; do
    if rm -rf "$ANDROID_AVD_HOME"; then
      exit "$status"
    fi
    sleep 1
  done
  echo "WARNING: could not remove temporary AVD directory" >&2
  exit "$status"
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
"$adb" shell svc wifi disable
"$adb" shell svc data disable
if "$adb" shell pm path com.google.android.gms | grep -q '^package:'; then
  echo 'Expected AOSP image without Google Play Services' >&2
  exit 1
fi
"$adb" install app/build/outputs/apk/debug/app-debug.apk
"$adb" shell am start -W -n kz.translator.dialogue.v04/kz.translator.probe.HomeActivity
"$adb" shell uiautomator dump /sdcard/translator.xml
tree="$("$adb" shell cat /sdcard/translator.xml)"
for label in 'Голосовой перевод' 'Видеоперевод' 'Перевод экрана'; do
  [[ "${tree,,}" == *"${label,,}"* ]]
done

snapshot() {
  "$adb" shell uiautomator dump /sdcard/translator.xml >/dev/null
  "$adb" shell cat /sdcard/translator.xml
}

tap_label() {
  local coordinates
  coordinates="$(snapshot | python3 -c '
import re
import sys
import xml.etree.ElementTree as ET
label = sys.argv[1].casefold()
for node in ET.parse(sys.stdin).iter("node"):
    if node.get("text", "").casefold() == label:
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds", "")))
        print((x1+x2)//2, (y1+y2)//2)
        break
else:
    sys.exit("UI label missing: " + label)
' "$1")"
  read -r x y <<< "$coordinates"
  "$adb" shell input tap "$x" "$y"
}

assert_label() {
  local current
  current="$(snapshot)"
  [[ "${current,,}" == *"${1,,}"* ]]
}

tap_label 'Видеоперевод'
assert_label 'Только диагностика звука'
assert_label 'Русский голос'
"$adb" shell input keyevent 4
tap_label 'Перевод экрана'
assert_label 'Pinduoduo'
"$adb" shell input keyevent 4
tap_label 'Голосовой перевод'
assert_label 'Скачать модель перевода'
"$adb" shell input swipe 250 650 250 200 400
tap_label 'Личный словарь'
assert_label 'Сохранить'
echo 'PASS: video, screen setup, voice setup and personal dictionary views'

if [[ "${ANDROID_TEST_MODELS:-}" != "" ]]; then
  testapk=app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
  package=kz.translator.dialogue.v04
  "$adb" install "$testapk"
  "$adb" shell run-as "$package" mkdir -p files/commercial-smoke
  for path in "$ANDROID_TEST_MODELS"/*; do
    filename="${path##*/}"
    [[ "$filename" =~ ^[A-Za-z0-9._-]+$ ]]
    timeout 90 "$adb" push "$path" "/data/local/tmp/$filename"
    timeout 45 "$adb" shell "cat /data/local/tmp/$filename | run-as $package sh -c 'cat > files/commercial-smoke/$filename'"
    "$adb" shell rm "/data/local/tmp/$filename"
  done
  echo "Running offline translation with real weights"
  test_result="$(timeout 150 "$adb" shell am instrument -w "$package.test/kz.translator.probe.CommercialInstrumentation")"
  printf '%s\n' "$test_result"
  [[ "$test_result" == *'PASS: six offline routes and missing-model recovery on Android'* ]]
fi
