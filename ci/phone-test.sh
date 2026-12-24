#!/bin/bash
# Installs App Lock on a virtual phone and tries to get past it. Writes out/results.txt.
mkdir -p out; R=out/results.txt; : > $R
ME=com.fatherman.applock
say() { echo "$*" | tee -a $R; }
ok() { if [ "$2" = "$3" ]; then say "PASS $1"; else say "FAIL $1 (wanted $2, got $3)"; shot "fail-$(echo "$1" | tr -c 'a-zA-Z0-9\n' '-')"; fi; }
shot() { adb exec-out screencap -p > "out/$1.png"; }
top() { adb shell dumpsys activity activities | grep -m1 -E 'topResumedActivity|ResumedActivity:' | grep -oE '[a-zA-Z0-9_.]+/[a-zA-Z0-9_.$]+' | head -1; }
front() { case "$(top)" in $ME/*LockActivity) echo LOCK;; $ME/*) echo SETTINGS;; $A/*) echo A;; $B/*) echo B;; *auncher*) echo HOME;; *) top;; esac; }
# Waits up to $2 seconds for screen $1, then prints what is showing.
until_front() { for _ in $(seq $(( $2 * 2 ))); do [ "$(front)" = "$1" ] && break; sleep 0.5; done; front; }
start() { adb shell monkey -p "$1" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1; }
home() { adb shell input keyevent HOME; sleep 3; }
set_app() { adb shell am broadcast -n $ME/.CiReceiver "$@" | tail -1; }
service() { adb shell settings put secure enabled_accessibility_services $ME/$ME.LockService; adb shell settings put secure accessibility_enabled 1; sleep 3; }

adb root >/dev/null; adb wait-for-device; sleep 2
adb shell settings put system screen_off_timeout 1800000
A=com.android.settings
for p in com.google.android.deskclock com.google.android.contacts com.android.contacts com.google.android.calendar com.android.chrome; do
  adb shell pm path $p >/dev/null 2>&1 && adb shell cmd package resolve-activity --brief -c android.intent.category.LAUNCHER $p | grep -q / && B=$p && break
done
say "Android $(adb shell getprop ro.build.version.release), locked app $A, other app $B"
adb install -r "$1" | tail -1 | tee -a $R

# First run, before anything is set.
start $ME; sleep 4; shot 01-first-run
ok "opens on first run" SETTINGS "$(front)"
home

set_app --es pin 2468 --es apps $A; service
say "$(set_app)"

start $B; ok "app not chosen opens normally" B "$(until_front B 8)"; sleep 2
ok "and stays open" B "$(front)"; home

adb shell "screenrecord --time-limit 8 /sdcard/open.mp4" & REC=$!
sleep 1.5; start $A
ok "locked app is covered" LOCK "$(until_front LOCK 8)"; sleep 1; shot 02-locked
wait $REC; adb pull /sdcard/open.mp4 out/ >/dev/null
sleep 3; ok "still locked after waiting" LOCK "$(front)"
adb shell input text 1111; sleep 1.5; shot 03-wrong-pin
ok "wrong PIN keeps it locked" LOCK "$(front)"
adb shell input text 2468; ok "right PIN opens the app" A "$(until_front A 6)"
sleep 8; ok "stays open while used" A "$(front)"; shot 04-opened
adb shell am start -a android.settings.WIFI_SETTINGS >/dev/null; sleep 4
ok "moving inside the app does not lock it" A "$(front)"
home; start $A; ok "locks again after leaving" LOCK "$(until_front LOCK 8)"
adb shell input keyevent BACK; sleep 2; ok "Back goes to the home screen" HOME "$(front)"
adb shell am start -a android.settings.DISPLAY_SETTINGS >/dev/null
ok "opening it through a side door is covered too" LOCK "$(until_front LOCK 8)"
adb shell input text 2468; until_front A 6 >/dev/null; sleep 2

adb shell input keyevent APP_SWITCH; sleep 2; shot 05-recents; adb shell input keyevent APP_SWITCH; sleep 3
say "after recents: $(front)"
home; start $A; until_front LOCK 8 >/dev/null; adb shell input text 2468; until_front A 6 >/dev/null; sleep 2
adb shell input keyevent SLEEP; sleep 2; adb shell input keyevent WAKEUP; sleep 1; adb shell wm dismiss-keyguard
ok "screen off locks it" LOCK "$(until_front LOCK 8)"
home

# Lock again after a minute
set_app --ei relock 60000 >/dev/null
start $A; until_front LOCK 8 >/dev/null; adb shell input text 2468; until_front A 6 >/dev/null; sleep 2
home; start $A; sleep 5; ok "1 minute choice: open again soon" A "$(front)"
home; sleep 62; start $A; ok "1 minute choice: locked later" LOCK "$(until_front LOCK 8)"
home; set_app --ei relock 0 >/dev/null

# Own settings
start $ME; ok "own settings are locked" LOCK "$(until_front LOCK 8)"; sleep 1; shot 06-own-lock
adb shell input text 2468; ok "PIN opens own settings" SETTINGS "$(until_front SETTINGS 6)"; sleep 3; shot 07-settings
adb shell input swipe 500 1800 500 500 300; sleep 2; shot 08-apps; home

# Five wrong
start $A; until_front LOCK 8 >/dev/null
for _ in 1 2 3 4 5; do adb shell input text 9999; sleep 1; done; shot 09-wait
adb shell input text 2468; sleep 2; ok "right PIN refused during the wait" LOCK "$(front)"
sleep 31; adb shell input text 2468; ok "works after the wait" A "$(until_front A 6)"; home

# The app is killed
PID=$(adb shell pidof $ME); adb shell kill -9 $PID; sleep 8
say "restarted: old $PID new $(adb shell pidof $ME)"
start $A; ok "locks after being killed" LOCK "$(until_front LOCK 10)"; home

# Phone lock
adb shell locksettings set-pin 1357 >/dev/null; sleep 1
start $A; until_front LOCK 8 >/dev/null; sleep 3; shot 10-phone-lock
adb shell input text 1357; adb shell input keyevent ENTER
ok "phone lock opens the app" A "$(until_front A 8)"; sleep 3; ok "and it stays open" A "$(front)"; home
start $A; until_front LOCK 8 >/dev/null; sleep 3; adb shell input keyevent BACK; sleep 2; shot 11-prompt-closed
ok "closing the phone lock box does not open the app" LOCK "$(front)"
adb shell input text 2468; ok "PIN works after closing it" A "$(until_front A 6)"; home
adb shell locksettings clear --old 1357 >/dev/null

# Split screen
start $B; sleep 3
TB=$(adb shell am stack list | grep -m1 "$B" | grep -oE 'taskId=[0-9]+' | cut -d= -f2)
say "split try: $(adb shell am start -n $(adb shell cmd package resolve-activity --brief -c android.intent.category.LAUNCHER $A | tail -1) --windowingMode 6 2>&1 | tail -1)"
sleep 5; shot 12-split; say "split: $(front)"; home

# Restart the phone
adb reboot; adb wait-for-device; for _ in $(seq 60); do [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 2; done; sleep 20
adb shell wm dismiss-keyguard; sleep 3
start $A; ok "locks after a phone restart" LOCK "$(until_front LOCK 20)"; shot 13-after-restart

adb logcat -d | grep -E 'AppLock|AndroidRuntime|FATAL' | tail -80 > out/log.txt
ok "no crashes" 0 "$(adb logcat -d -b crash | grep -c "$ME")"
say "passed $(grep -c ^PASS $R), failed $(grep -c ^FAIL $R)"
exit 0
