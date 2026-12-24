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

# Taps the number pad. The rows sit higher when the thumbprint button is showing (LOW=1).
LOW=0
pin() {
  local y0=1075 cmd="" c n x y; [ $LOW = 1 ] && y0=985
  for c in $(echo "$1" | grep -o .); do
    if [ $c = 0 ]; then x=540; y=$((y0+675)); else n=$((c-1)); x=$((295+(n%3)*243)); y=$((y0+(n/3)*225)); fi
    cmd="$cmd input tap $x $y;"
  done
  cmd="$cmd input tap 781 $((y0+675));"
  sleep 1.5; adb shell "$cmd"
}
adb root >/dev/null; adb wait-for-device; sleep 2
# The whole run's log, so a miss can be explained afterwards.
adb logcat -v time AppLock:V ActivityTaskManager:I AndroidRuntime:E '*:S' > out/full-log.txt &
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

sleep 2; adb shell "screenrecord --time-limit 12 --size 540x1200 /sdcard/open.mp4" & REC=$!
sleep 4; start $A
ok "locked app is covered" LOCK "$(until_front LOCK 8)"; sleep 1; shot 02-locked
wait $REC; adb pull /sdcard/open.mp4 out/ >/dev/null
sleep 3; ok "still locked after waiting" LOCK "$(front)"
pin 1111; sleep 1.5; shot 03-wrong-pin
ok "wrong PIN keeps it locked" LOCK "$(front)"
pin 2468; ok "right PIN opens the app" A "$(until_front A 6)"
home; start $A; ok "leaving right after unlocking locks again" LOCK "$(until_front LOCK 8)"
pin 2468; until_front A 6 >/dev/null
sleep 8; ok "stays open while used" A "$(front)"; shot 04-opened
adb shell am start -a android.settings.WIFI_SETTINGS >/dev/null; sleep 4
ok "moving inside the app does not lock it" A "$(front)"
home; sleep 2; adb shell "screenrecord --time-limit 9 --size 540x1200 /sdcard/again.mp4" & REC=$!
sleep 4; start $A; ok "locks again after leaving" LOCK "$(until_front LOCK 8)"; wait $REC; adb pull /sdcard/again.mp4 out/ >/dev/null
adb shell input keyevent BACK; sleep 2; ok "Back goes to the home screen" HOME "$(front)"
adb shell am start -a android.settings.DISPLAY_SETTINGS >/dev/null
ok "opening it through a side door is covered too" LOCK "$(until_front LOCK 8)"
pin 2468; until_front A 6 >/dev/null; sleep 2

adb shell input keyevent APP_SWITCH; sleep 2; shot 05-recents; adb shell input keyevent APP_SWITCH; sleep 3
say "after recents: $(front)"
home; start $A; until_front LOCK 8 >/dev/null; pin 2468; until_front A 6 >/dev/null; sleep 2
adb shell input keyevent SLEEP; sleep 2; adb shell input keyevent WAKEUP; sleep 1; adb shell wm dismiss-keyguard
ok "screen off locks it" LOCK "$(until_front LOCK 8)"
home

# Lock again after a minute
set_app --ei relock 60000 >/dev/null
start $A; until_front LOCK 8 >/dev/null; pin 2468; [ "$(until_front A 6)" = A ] || { say "PIN typed again"; pin 2468; until_front A 6 >/dev/null; }; sleep 2
home; start $A; sleep 5; ok "1 minute choice: open again soon" A "$(front)"
home; sleep 62; start $A; ok "1 minute choice: locked later" LOCK "$(until_front LOCK 8)"
home; set_app --ei relock 0 >/dev/null

# Own settings
start $ME; ok "own settings are locked" LOCK "$(until_front LOCK 8)"; sleep 1; shot 06-own-lock
pin 2468; ok "PIN opens own settings" SETTINGS "$(until_front SETTINGS 6)"; sleep 3; shot 07-settings
home; start $ME; ok "own settings lock as soon as you leave" LOCK "$(until_front LOCK 8)"
pin 2468; until_front SETTINGS 6 >/dev/null; sleep 2
adb shell input swipe 500 1800 500 500 300; sleep 2; shot 08-apps; home

# Five wrong
start $A; until_front LOCK 8 >/dev/null
for _ in 1 2 3 4 5; do pin 9999; sleep 1; done; shot 09-wait
pin 2468; sleep 2; ok "right PIN refused during the wait" LOCK "$(front)"
sleep 31; pin 2468; ok "works after the wait" A "$(until_front A 6)"; home

# The app is killed
PID=$(adb shell pidof $ME); adb shell kill -9 $PID; sleep 8
say "restarted: old $PID new $(adb shell pidof $ME)"
start $A; ok "locks after being killed" LOCK "$(until_front LOCK 10)"; home

# Phone lock
adb shell locksettings set-pin 1357 >/dev/null; LOW=1; sleep 6
start $A; until_front LOCK 8 >/dev/null; sleep 3; shot 10-phone-lock
adb shell input text 1357; adb shell input keyevent ENTER
ok "phone lock opens the app" A "$(until_front A 8)"; sleep 3; ok "and it stays open" A "$(front)"; home
start $A; until_front LOCK 8 >/dev/null; sleep 3; adb shell input keyevent BACK; sleep 2; shot 11-prompt-closed
ok "closing the phone lock box does not open the app" LOCK "$(front)"
pin 2468; ok "PIN works after closing it" A "$(until_front A 6)"; home
adb shell locksettings clear --old 1357 >/dev/null; LOW=0

# Opened by tapping its icon, while it is still in memory
Y=com.google.android.youtube
set_app --es apps $A,$Y >/dev/null; home
yfront() { case "$(top)" in $Y/*) echo Y;; *) front;; esac; }
tapY() { adb shell input tap 912 1588; }
tapY; ok "icon tap is locked" LOCK "$(until_front LOCK 10)"; pin 2468; sleep 8; shot 14-youtube; say "opened: $(yfront)"; home; sleep 3
adb shell "screenrecord --time-limit 9 --size 540x1200 /sdcard/icon.mp4" & REC=$!
sleep 4; tapY; ok "icon tap locks again" LOCK "$(until_front LOCK 10)"; wait $REC; adb pull /sdcard/icon.mp4 out/ >/dev/null; home
set_app --es apps $A >/dev/null
# Every way to unlock, and the and/or mixes
note() { adb logcat -d -s AppLockTest | grep -F "$1|" | tail -1 | sed "s/.*$1|//" | tr -d '\r'; }
tapm() { adb shell input tap $(note "at|$1"); sleep 1.2; }
keys() { for k in $(echo "$1" | grep -o .); do tapm "key$k"; done; tapm key=; }
type_in() { adb shell input text "$1"; sleep 1.5; }
# Settings' search is its own app, so it is closed too: one miss must not spill into the next checks.
rule() { home; adb shell am force-stop com.google.android.settings.intelligence; adb shell am force-stop $A; set_app --es for $A --es rule "$1" >/dev/null; start $A; ok "lock screen shows for $1" LOCK "$(until_front LOCK 8)"; sleep 2; }
adb shell settings put secure show_ime_with_hard_keyboard 1
set_app --es pin 2468 --es apps $A --es sentence I_am_about_to_doomscroll --es code QR_CODE:kitchen >/dev/null

rule all/any:MATH/any:WAIT; shot 20-list
tapm "Math problems"; shot 21-math
ans=$(note math); for k in $(echo $((ans+1)) | grep -o .); do tapm "math$k"; done; tapm math=
ok "a wrong sum does not count" LOCK "$(front)"
for _ in 1 2 3; do ans=$(note math); for k in $(echo $ans | grep -o .); do tapm "math$k"; done; tapm math=; done
sleep 1; shot 22-half-done; ok "math alone is not enough for math AND wait" LOCK "$(front)"
tapm "Wait 30 seconds"; sleep 10; shot 23-wait; ok "still locked part way through the wait" LOCK "$(front)"
ok "math and the wait open it" A "$(until_front A 30)"

rule all/all:SENTENCE,LETTERS,WHY
tapm "Type my sentence"; sleep 1; tapm box; shot 24-sentence
type_in "I%sam%sabout%sto%sdoomscrol"
adb shell input keycombination 113 29; adb shell input keycombination 113 31; adb shell input keyevent KEYCODE_MOVE_END
for _ in $(seq 30); do printf 'input keyevent DEL; '; done | adb shell
adb shell input keycombination 113 50; sleep 1; type_in l; shot 25-after-paste
ok "pasting the sentence is refused" LOCK "$(front)"
for _ in $(seq 30); do printf 'input keyevent DEL; '; done | adb shell
type_in "I%sam%sabout%sto%sdoomscroll"; shot 26-sentence-done
ok "typing the sentence is one of three" LOCK "$(front)"
tapm "Copy random letters"; sleep 1; tapm box; shot 27-letters; type_in "$(note letters)"
tapm "Say why"; sleep 1; tapm box; type_in "because%sI%sam%sbored%stonight"; shot 28-why; tapm "That's why"
ok "sentence, letters and a reason open it" A "$(until_front A 8)"

rule any/any:MINUTES; shot 29-minutes; tapm "1 minute"
ok "picking minutes opens it" A "$(until_front A 6)"; sleep 35; ok "open during the minute" A "$(front)"
ok "locks when the minute is up, still in use" LOCK "$(until_front LOCK 45)"

rule any/any:MEMORY; sleep 4; shot 30-memory
set -- $(note tiles); for i in $(seq 0 15); do case " $* " in *" $i "*) ;; *) tapm "tile$i"; break;; esac; done
ok "a wrong square does not open it" LOCK "$(front)"; sleep 6
for i in $(note tiles); do tapm "tile$i"; done
ok "memory game opens it" A "$(until_front A 6)"

adb shell pm grant $ME android.permission.ACTIVITY_RECOGNITION
rule any/any:STEPS; set_app --ei walk 12 >/dev/null; sleep 1; shot 31-walk
ok "12 steps are not enough" LOCK "$(front)"
set_app --ei walk 18 >/dev/null; ok "30 steps open it" A "$(until_front A 6)"

adb shell pm grant $ME android.permission.CAMERA
rule any/any:CODE; sleep 3; shot 32-scan
ok "camera runs on the lock screen" yes "$(adb logcat -d -s AppLock | grep -q 'camera picture' && echo yes || echo no)"
set_app --es scan QR_CODE:other >/dev/null; sleep 2; ok "another code does not open it" LOCK "$(front)"
set_app --es scan QR_CODE:kitchen >/dev/null; ok "the saved code opens it" A "$(until_front A 6)"

rule any/any:THUMB; shot 33-no-thumbprint; keys 2468
ok "no thumbprint set up, so the PIN opens it" A "$(until_front A 6)"

adb shell locksettings set-pin 1357 >/dev/null; sleep 6
rule all/all:PIN,PHONE; tapm "App PIN"; keys 2468; sleep 1; ok "PIN alone is not enough for PIN and phone lock" LOCK "$(front)"
tapm "Use phone lock"; sleep 2; shot 34-phone-step; adb shell input text 1357; adb shell input keyevent ENTER
ok "PIN and phone lock open it" A "$(until_front A 8)"; home
adb shell locksettings clear --old 1357 >/dev/null
set_app --es for $A --es rule any/any:PIN >/dev/null

# Picking the ways by hand
tapt() {
  local xy=""
  for _ in 1 2 3 4 5 6; do
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb pull /sdcard/ui.xml out/ui.xml >/dev/null 2>&1
    xy=$(python3 ci/find-text.py out/ui.xml "$1")
    [ -n "$xy" ] && break
    adb shell input swipe 500 1800 500 900 400; sleep 1
  done
  [ -n "$xy" ] && adb shell input tap $xy || say "not on screen: $1"; sleep 2
}
set_app >/dev/null; home; start $ME; until_front LOCK 8 >/dev/null; sleep 2; keys 2468; until_front SETTINGS 6 >/dev/null; sleep 2
tapm own; shot 40-editor; tapt "Add another group"; shot 41-pick; tapt "Math problems"; tapt Done; shot 42-two-boxes
tapt Save; sleep 1; shot 43-saved
ok "picked ways are saved" yes "$(set_app | grep -q 'own=all/any:PIN,THUMB/any:MATH' && echo yes || echo no)"
if [ $B = com.google.android.deskclock ]; then
  set_app --es for $ME --es rule any/any:PIN >/dev/null
  tapt Clock; shot 44-new-app; tapt "Save and lock Clock"; sleep 1; shot 45-locked-list; home
  start $B; ok "an app locked from the list asks" LOCK "$(until_front LOCK 8)"; home
fi
set_app --es apps $A >/dev/null; service

# Split screen: both apps side by side, one of them locked
tid() { adb shell am stack list | grep "$1/" | grep -oE 'taskId=[0-9]+' | head -1 | cut -d= -f2; }
start $A; until_front LOCK 8 >/dev/null; pin 2468; until_front A 6 >/dev/null; sleep 2; home
start $B; sleep 3; TA=$(tid $A)
adb shell wm shell splitscreen moveToSideStage $TA 1 > out/split.txt 2>&1; sleep 5; shot 12-split-b; say "split screen: $(front)"
adb shell wm shell help 2>&1 | grep -i -A12 split >> out/split.txt
adb shell wm shell splitscreen exitSplitScreen $TA >> out/split.txt 2>&1; home
# Small floating window
adb shell settings put global enable_freeform_support 1; adb shell settings put global force_resizable_activities 1
adb shell am force-stop $A; adb shell am start --windowingMode 5 -a android.settings.SETTINGS >/dev/null
sleep 2; shot 12-float-a; sleep 4; shot 12-float-b; say "floating window: $(front)"; adb shell am force-stop $A; home

# Restart the phone
adb logcat -d | grep -E ' AppLock *:|FATAL|E AndroidRuntime' | tail -120 > out/log1.txt
ok "no crashes before the restart" 0 "$(adb logcat -d -b crash | grep -c "$ME")"
adb reboot; adb wait-for-device; for _ in $(seq 60); do [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 2; done; sleep 20
adb shell wm dismiss-keyguard; sleep 3
start $A; for i in 1 2 3 4 5; do shot 13-after-restart-$i; done; ok "locks after a phone restart" LOCK "$(until_front LOCK 20)"; sleep 2; shot 13-after-restart-9

adb logcat -d | grep -E ' AppLock *:|FATAL|E AndroidRuntime' | tail -80 > out/log.txt
ok "no crashes" 0 "$(adb logcat -d -b crash | grep -c "$ME")"
say "passed $(grep -c ^PASS $R), failed $(grep -c ^FAIL $R)"
exit 0
