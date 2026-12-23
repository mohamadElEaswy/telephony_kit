#!/usr/bin/env bash
# Runs the integration tests in example/integration_test on a connected
# emulator, with every runtime permission and the dialer and SMS roles.
#
#   tool/run_emulator_tests.sh [device]        (default: emulator-5554)
#
# Use an emulator, not your own phone: the tests make this app the default
# phone and SMS app, and they add and delete messages and calls.
set -euo pipefail
cd "$(dirname "$0")/../example"

device="${1:-emulator-5554}"
app=dev.telephonykit.telephony_kit_example
apk=build/app/outputs/flutter-apk/app-debug.apk
adb() { command adb -s "$device" "$@"; }

flutter build apk --debug --target-platform android-x64

# Android turns a new calling account off, and only the user can turn it on.
# voip_test.dart waits while this loop does it.
service=dev.telephonykit.telephony_kit.TelephonyKitConnectionService
while sleep 2; do
  adb shell telecom set-phone-account-enabled "$app/$service" emulator-test 0
done >/dev/null 2>&1 &
trap 'kill %1' EXIT

# Runs one test file. Tries again only if Flutter could not connect to the
# app, because then no test has run.
run_test() {
  local log
  log=$(mktemp)
  flutter test "$1" -d "$device" 2>&1 | tee "$log" && return 0
  grep -q "Failed to start Dart Development Service" "$log" || return 1
  echo "Flutter could not connect to the app. Trying once more."
  setup_app
  flutter test "$1" -d "$device"
}

# `flutter test` updates this install and keeps its permissions and roles,
# then uninstalls the app. So set it up again for each run.
setup_app() {
  adb install -r -g "$apk"
  adb shell cmd role add-role-holder android.app.role.DIALER "$app"
  adb shell cmd role add-role-holder android.app.role.SMS "$app"
  adb shell appops set "$app" SYSTEM_ALERT_WINDOW allow
  adb logcat -c || true
}

failed=()
for test in integration_test/*_test.dart; do
  echo "::group::$test"
  setup_app
  if ! run_test "$test"; then
    failed+=("$test")
    echo "Crashes and calls in the device log:"
    adb logcat -d -s AndroidRuntime:E DEBUG:F libc:F ActivityManager:I flutter:* Telecom:W | tail -150
  fi
  echo "::endgroup::"
done

if ((${#failed[@]})); then
  echo "Failed: ${failed[*]}"
  exit 1
fi
echo "All integration tests passed."
