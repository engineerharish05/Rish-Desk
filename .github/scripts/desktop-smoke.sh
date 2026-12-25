#!/usr/bin/env bash
# Runs desktop mode on an emulator with a second display. Android's "simulate secondary displays"
# option is not used because accessibility gestures are refused on that display type.
set -u
PKG=com.rishdeskdroid.app
A11Y=$PKG/$PKG.desktop.DesktopAccessibilityService

fail() {
  echo "::error::$1"
  echo "::error::screen=$SIZE display=$DISPLAY_ID $(adb shell dumpsys window | grep -E "mCurrentFocus" | tr -d '\r' | tr '\n' ' ')"
  adb logcat -d | grep -E "FATAL EXCEPTION|AndroidRuntime|RishDesk  *:|D RishDesk|W RishDesk|Shizuku" | tail -8 | while IFS= read -r line; do echo "::error::$line"; done
  exit 1
}
pass() { echo "::notice::PASS $1"; }
alive() { adb logcat -d | grep -A8 "FATAL EXCEPTION" | grep -q "$PKG" && fail "crash during: $1"; return 0; }
touched() { adb logcat -d -s RishDesk:D | grep -q "desktop touched"; }

adb root >/dev/null; sleep 3
adb install -r -g app/build/outputs/apk/debug/*.apk >/dev/null || fail "install"
adb shell settings put system screen_off_timeout 600000
adb shell settings put secure immersive_mode_confirmations confirmed
adb emu multidisplay add 1 1280 720 160 0 || fail "could not add a second display"
sleep 15
DISPLAY_ID=$(adb shell dumpsys display | grep -oE "mDisplayId=[0-9]+" | cut -d= -f2 | grep -v '^0$' | head -1)
[ -n "$DISPLAY_ID" ] || fail "no second display: $(adb shell dumpsys display | grep -E 'DisplayDeviceInfo' | tr -d '\r' | tr '\n' ' ' | cut -c1-900)"
SIZE=$(adb shell wm size | grep -oE "[0-9]+x[0-9]+" | tail -1)
W=${SIZE%x*}; H=${SIZE#*x}

# Taps the first on-screen element whose text starts with $1
tap_text() {
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  local bounds
  bounds=$(adb shell cat /sdcard/ui.xml | tr '>' '\n' | grep -i "text=\"$1" | grep -oE 'bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' | head -1)
  [ -n "$bounds" ] || fail "no '$1' on screen: $(adb shell cat /sdcard/ui.xml | grep -oE 'text="[^"]+"' | tr '\n' ' ' | cut -c1-600)"
  read -r x1 y1 x2 y2 <<<"$(echo "$bounds" | grep -oE '[0-9]+' | tr '\n' ' ')"
  adb shell input tap $(((x1 + x2) / 2)) $(((y1 + y2) / 2))
  sleep 4
}
open_session() {
  adb shell am force-stop $PKG
  adb logcat -c
  adb shell am start -W -n $PKG/.MainActivity >/dev/null
  sleep 6
  adb shell am start -W --display "$DISPLAY_ID" -n $PKG/.desktop.DesktopActivity >/dev/null
  sleep 3
  adb shell am start -W --display 0 -n $PKG/.desktop.TrackpadActivity >/dev/null
  sleep 6
}
tap_pad() { adb shell input tap $((W * 3 / 4)) $((H * 3 / 5)); sleep 3; }

# 1. No Shizuku, no accessibility: everything opens and nothing crashes
open_session
alive "open without any trackpad backend"
adb shell dumpsys activity activities | grep -q "desktop.DesktopActivity" || fail "desktop activity missing"
adb shell dumpsys activity activities | grep -q "desktop.TrackpadActivity" || fail "trackpad activity missing"
tap_pad
alive "tap without backend"
touched && fail "a tap reached the desktop with no backend"
pass "desktop and trackpad open with no backend"

# 2. Basic mode through the accessibility service
# No force-stop here: Android handles it late and then switches the service off again
adb shell input keyevent KEYCODE_HOME
adb shell appops set $PKG SYSTEM_ALERT_WINDOW allow
adb shell settings put secure enabled_accessibility_services $A11Y
adb shell settings put secure accessibility_enabled 1
for _ in $(seq 1 30); do
  adb logcat -d -s RishDesk:D | grep -q "accessibility connected" && break
  sleep 2
done
adb logcat -d -s RishDesk:D | grep -q "accessibility connected" || fail "accessibility service never connected"
adb logcat -c
adb shell am start -W --display "$DISPLAY_ID" -n $PKG/.desktop.DesktopActivity >/dev/null
sleep 4
adb shell am start -W --display 0 -n $PKG/.desktop.TrackpadActivity >/dev/null
sleep 6
tap_pad
alive "accessibility tap"
touched || fail "accessibility trackpad tap did not reach the external display"
pass "accessibility trackpad tap reaches the external display"
# A two-finger-free swipe moves the pointer; a crash here would be in the pointer path
adb shell input swipe $((W / 3)) $((H / 3)) $((W / 2)) $((H / 2)) 600
sleep 2
alive "accessibility pointer move"
adb shell settings put secure accessibility_enabled 0
adb shell settings delete secure enabled_accessibility_services >/dev/null

# 3. Full mode through Shizuku
URL=$(curl -sSf -H "Authorization: Bearer $GH_TOKEN" https://api.github.com/repos/RikkaApps/Shizuku/releases/latest \
  | grep -oE '"browser_download_url": *"[^"]+\.apk"' | head -1 | cut -d'"' -f4)
curl -sSfL "$URL" -o /tmp/shizuku.apk || fail "could not download Shizuku"
adb install -r /tmp/shizuku.apk >/dev/null || fail "install Shizuku"
DIR=$(adb shell pm path moe.shizuku.privileged.api | head -1 | sed 's/^package://; s#/base.apk##' | tr -d '\r')
# Start the server as the shell user without restarting adbd, which would kill it
adb shell su 2000 "$DIR/lib/x86_64/libshizuku.so" || fail "Shizuku server did not start"
sleep 5
adb shell ps -A | grep -q shizuku_server || fail "Shizuku server is not running"
pass "Shizuku server running"
open_session
alive "open with Shizuku"
# The same steps a user takes: Setup on the trackpad, then Allow in Shizuku's own dialog
tap_text "Setup"
tap_text "Allow all the time"
alive "Shizuku permission"
sleep 8
adb shell ps -A | grep -q "$PKG:shell" || fail "Shizuku user service did not start"
pass "Shizuku user service running"
adb logcat -c
tap_pad
alive "Shizuku tap"
touched || fail "Shizuku trackpad tap did not reach the external display"
pass "Shizuku trackpad tap reaches the external display"
# The pointer window exists on the second display
adb shell dumpsys window windows | grep -A4 "Window{.*$PKG}" | grep -q "mDisplayId=$DISPLAY_ID" \
  || fail "no pointer window on the external display"
pass "pointer drawn on the external display"
# Tapping the first icon on the desktop opens that app on the second display
others_on_display() {
  adb shell dumpsys activity activities \
    | awk -v d="Display #$DISPLAY_ID " '/^Display #/ {on = index($0, d) == 1} on' \
    | grep -oE "ActivityRecord\{[^}]*\}" | grep -v "$PKG" \
    | grep -oE " [a-zA-Z0-9_.]+/[a-zA-Z0-9_.]+" | sort -u
}
BEFORE=$(others_on_display)
adb shell input -d "$DISPLAY_ID" tap 68 125
sleep 8
NEW=$(comm -13 <(echo "$BEFORE") <(others_on_display) | tr -d '\r' | tr '\n' ' ')
[ -n "${NEW// /}" ] || fail "tapping a desktop icon did not open an app; before: $(echo $BEFORE)"
pass "apps open on the external display:$NEW"
alive "open an app on the external display"
adb shell am start -W --display 0 -n $PKG/.MainActivity >/dev/null
adb emu multidisplay del 1 >/dev/null
sleep 5
alive "external display removed"
pass "removing the display does not crash"
