#!/bin/bash
# Uses the app on an emulator the way a person would, and saves what it looks like.
PKG=com.wellsey.wherenext
OUT=smoke
mkdir -p $OUT
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb root; sleep 3; adb wait-for-device
adb shell setprop persist.sys.timezone Europe/London
adb shell settings put global auto_time 0
adb shell settings put global hide_error_dialogs 1
sleep 20   # let the emulator settle after starting
adb shell settings put system time_12_24 24
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS
adb shell pm grant $PKG android.permission.ACCESS_COARSE_LOCATION
adb shell pm grant $PKG android.permission.ACCESS_FINE_LOCATION
adb emu geo fix -1.5478 53.7965   # central Leeds

dump() { rm -f "$OUT/ui.xml"; adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb pull /sdcard/ui.xml "$OUT/ui.xml" >/dev/null 2>&1; }
find_it() { grep -oE "(text|content-desc)=\"$1\"[^>]*bounds=\"[^\"]*\"" "$OUT/ui.xml" | tail -1 | sed -E 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]"/\1 \2 \3 \4/'; }
press() { adb shell input tap $(( ($1+$3)/2 )) $(( ($2+$4)/2 )); sleep 2; }
calm() { dump; }
tap() { # taps the last thing whose text or description matches, waiting a little for it to appear
  for _ in 1 2 3; do
    calm; b=$(find_it "$1")
    if [ -n "$b" ]; then press $b; return; fi
    sleep 2
  done
  echo "MISSING on screen: $1"
}
shot() { sleep "${2:-2}"; adb exec-out screencap -p > "$OUT/$1.png"; }
plan() { # search text, a pattern for the result to pick
  tap "Add a plan"; adb shell input text "$1"; sleep 5
}
adb logcat -c; adb logcat -b crash -c
D=$(date +%m%d); Y=$(date +%Y)
adb shell date "${D}0800$Y.00"

adb shell am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n $PKG/.MainActivity
sleep 1; adb exec-out screencap -p > $OUT/00-opening.png
shot 01-empty 5
tap "Plan a trip"; [ -n "$(dump; find_it "New trip")" ] || { echo "Could not start"; exit 1; }
tap "Town, city or country"; adb shell input text "Lisbon"; shot 02-destination 5
tap "Lisbon"; shot 03-trip 3
tap "Save trip"; shot 04-no-plans 2

if [ -z "$QUICK" ]; then   # QUICK goes straight to the lookup tests
plan "Belem%sTower"; shot 05-lookup 1
tap "Tower of Bel[^\"]*"; shot 06-picked 6
tap "Time, Set a time"; tap "OK"; shot 07-timed 1
tap "Save plan"; shot 08-one-plan 2
plan "Time%sOut%sMarket"; tap "Time Out Market[^\"]*"; sleep 3; tap "Save plan"
# A place shared from Google Maps
adb shell "am start -a android.intent.action.SEND -t text/plain -n $PKG/.StopActivity --es android.intent.extra.TEXT 'Castelo de Sao Jorge
R. de Santa Cruz do Castelo, Lisboa
https://maps.app.goo.gl/abc123'"
shot 09-shared 2
tap "Save plan"; shot 10-day 2
tap "Mark Time Out Market[^\"]* as done"; shot 11-done 1
tap "Whole trip"; shot 12-whole 1
tap "Directions"; sleep 6; tap "SKIP"; shot 13-directions 8
adb shell dumpsys activity activities | grep -m3 -iE "topResumed|mResumed" | tee $OUT/directions.txt
adb shell am start -n $PKG/.MainActivity; sleep 2
tap "Settings"; shot 14-settings 1
adb shell input swipe 540 1600 540 600; sleep 1
tap "Add the widget"; shot 14b-widget-ask 3
tap "Add to home screen"; adb shell input keyevent KEYCODE_HOME; shot 14c-widget 3
adb shell am start -n $PKG/.MainActivity; sleep 2; tap "Settings"
adb shell input keyevent KEYCODE_BACK

# The plan is at 10:00 with a one-hour alert, so 09:00 should notify
adb shell dumpsys alarm | grep -A3 "$PKG" | head -12
adb shell date "${D}0859$Y.55"; sleep 12
adb shell cmd statusbar expand-notifications; shot 15-notification 2
adb shell dumpsys notification --noredact | grep -E "android.title=|android.text=" | tee $OUT/notes.txt
adb shell cmd statusbar collapse
adb shell cmd uimode night yes
adb shell am start -n $PKG/.MainActivity; shot 16-dark 3
adb shell am force-stop $PKG; adb shell am start -n $PKG/.MainActivity; shot 17-after-restart 3

fi
adb shell cmd uimode night no; sleep 2
# Lookup: country first, near me, kinds of place
adb shell am start -n $PKG/.MainActivity; sleep 2
tap "Settings"; adb shell input swipe 540 1600 540 900; sleep 1; tap "Country to suggest first"; shot 20-countries 1
tap "United Kingdom"; shot 21-uk 1
adb shell input keyevent KEYCODE_BACK; sleep 1
look() { adb emu geo fix -1.5478 53.7965 >/dev/null; tap "Add a plan"; sleep 2; }
back() { adb shell input keyevent KEYCODE_BACK; sleep 1; adb shell input keyevent KEYCODE_BACK; sleep 1; tap "LEAVE"; }
look; tap "Pubs"; shot 22-pubs-lisbon 5
tap "Near me"; shot 23-pubs-me 8
tap "Train stations"; shot 24-trains-me 5
adb shell input swipe 700 640 200 640 300; sleep 1; tap "Shops"; shot 25-shops-me 5
tap "Attractions"; shot 26-see-me 5
tap "Search for a place"; adb shell input text "leeds%strain%sstation"; sleep 5; adb shell input keyevent KEYCODE_BACK; shot 27-leeds-station 1
tap "Leeds station"; shot 28-picked 5
tap "Change place"; tap "Search for a place"; adb shell input text "pubs%sin%syork"; sleep 6; adb shell input keyevent KEYCODE_BACK; shot 29-pubs-york 1
tap "pubs in york"; adb shell input keycombination 113 29; adb shell input keyevent KEYCODE_DEL; adb shell input text "tesco"; sleep 5; adb shell input keyevent KEYCODE_BACK; shot 30-tesco 1
back
adb shell am force-stop $PKG; adb shell am start -n $PKG/.MainActivity; sleep 3
tap "Lisbon. Switch trip"; tap "NEW TRIP"; tap "Town, city or country"; adb shell input text "Boston"; sleep 5; adb shell input keyevent KEYCODE_BACK; shot 31-boston 1

adb logcat -d -b crash > "$OUT/crash.txt"
if [ -s $OUT/crash.txt ]; then echo "=== CRASH ==="; cat $OUT/crash.txt; else echo "No crashes"; fi
exit 0
