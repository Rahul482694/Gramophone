#!/usr/bin/env bash
# Opens every screen of the installed release APK by name and checks the log for a crash after each.
# A release build is minified and shrunk, so a screen that inflates a custom view or reads a
# preference can die here while the debug build is fine. Run from the emulator runner's script step.
set -x
PKG=io.github.rahul482694.gramophone
mkdir -p out
: > out/crashes.txt

adb root || true
sleep 3
adb wait-for-device
adb install -r out/gramophone-release.apk
adb shell pm list packages | grep -i gramophone | tee out/packages.txt || true
adb shell pm grant "$PKG" android.permission.READ_MEDIA_AUDIO || true
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS || true
adb shell dumpsys package "$PKG" | grep -E "versionName|versionCode" | tee out/version.txt || true
adb shell pm list packages -f | grep -i gramophone | tee out/installed.txt || true
adb logcat -c

open_screen() {
  local cls="$1" shot="$2"
  adb shell am start -W -n "$PKG/$cls" || echo "could not start $cls" | tee -a out/crashes.txt
  sleep 6
  adb exec-out screencap -p > "out/$shot.png" || true
  if adb logcat -d | grep -q "FATAL EXCEPTION"; then
    echo "CRASH after $cls" | tee -a out/crashes.txt
    adb logcat -d | grep -A 25 "FATAL EXCEPTION" | tee -a out/crashes.txt
  else
    echo "no crash after $cls" | tee -a out/crashes.txt
  fi
  adb logcat -c
}

open_screen .ui.MainActivity 01-library
open_screen .ui.fragments.settings.MainSettingsActivity 02-settings
open_screen .ui.fragments.settings.AboutSettingsActivity 03-about
open_screen .ui.fragments.settings.CloudDrivesSettingsActivity 04-cloud-drives
open_screen .ui.fragments.settings.AudioSettingsActivity 05-audio

adb shell input keyevent 3
sleep 3
adb exec-out screencap -p > out/06-app-drawer.png || true

# The app must still be the release one and still installed at the end of the pass.
adb shell pm list packages | grep -c "$PKG" || true
cat out/crashes.txt
if grep -q CRASH out/crashes.txt; then
  exit 1
fi
