#!/usr/bin/env bash
# Runs inside the emulator step of GitHub Actions.
set -x
mkdir -p ci-out/shots
# The emulator's own apps sometimes freeze; their popup would cover the app under test.
adb shell settings put global hide_error_dialogs 1
ffmpeg -loglevel error -f lavfi -i testsrc2=size=640x360:rate=30 -f lavfi -i sine=frequency=440 -t 8 -pix_fmt yuv420p -shortest sample.mp4
mkdir -p app/src/androidTest/assets
cp sample.mp4 app/src/androidTest/assets/sample_clip.mp4
adb shell mkdir -p /sdcard/Movies
adb push sample.mp4 /sdcard/Movies/sample_clip.mp4
adb shell content call --uri content://media --method scan_volume --arg external_primary
adb logcat -c
./gradlew connectedDebugAndroidTest --stacktrace > ci-out/device-tests.log 2>&1
status=$?
# Show which test failed in the job page itself, so it can be read from a phone.
if [ $status -ne 0 ]; then
  grep -E 'FAILED|Error:|Exception|UiTest.kt|DeviceTest.kt|What went wrong' -A2 ci-out/device-tests.log | head -80
fi
adb pull /data/local/tmp/shots ci-out/ || true
adb logcat -d -s AURORA_PERF:I > ci-out/perf.log
adb logcat -d -b crash > ci-out/crash.log
cp -r app/build/outputs/androidTest-results ci-out/test-results 2>/dev/null || true

# Check that the shrunk release build (the one you install) starts without crashing.
adb logcat -c -b crash
adb install -r app/build/outputs/apk/release/app-release.apk >> ci-out/release-smoke.log 2>&1 || {
  adb uninstall app.aurora.gallery
  adb install app/build/outputs/apk/release/app-release.apk >> ci-out/release-smoke.log 2>&1
}
adb shell am start -W -n app.aurora.gallery/.MainActivity >> ci-out/release-smoke.log 2>&1
sleep 8
if adb shell pidof app.aurora.gallery >/dev/null && [ -z "$(adb logcat -d -b crash)" ]; then
  echo "release build starts: OK" >> ci-out/release-smoke.log
else
  echo "release build starts: FAILED" >> ci-out/release-smoke.log
  adb logcat -d -b crash >> ci-out/release-smoke.log
  status=1
fi
exit $status
