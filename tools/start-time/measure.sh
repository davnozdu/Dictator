#!/bin/zsh
# measure.sh <label> <rounds>: cold start of the settings and of the keyboard, read with summary.py. The phone is the
# one in ANDROID_SERIAL; the keyboard that was in use is put back at the end. Logs go to build/start-time.
d() { adb "$@"; }; LOGS=${0:h}/../../build/start-time; mkdir -p $LOGS
P=io.github.davnozdu.dictator; IME=$P/dev.patrickgold.florisboard.FlorisImeService
OLD=$(d shell settings get secure default_input_method | tr -d '\r')
restore() { d shell ime set "$OLD" >/dev/null; d shell ime disable $IME >/dev/null; d shell input keyevent KEYCODE_HOME; echo "keyboard back: $(d shell settings get secure default_input_method)"; }
trap restore EXIT
LA=$(d shell cmd package resolve-activity --brief -c android.intent.category.LAUNCHER $P | tail -1 | tr -d '\r')
for i in $(seq $2); do d shell am force-stop $P; sleep 1; d shell am start -W -n $LA | tr -d '\r' | grep TotalTime | sed "s/^/$1 settings /"; sleep 2; done
d shell input keyevent KEYCODE_HOME; d shell ime enable $IME >/dev/null
for i in $(seq $2); do
  d shell ime set "$OLD" >/dev/null; d shell am force-stop $P; d shell am force-stop com.android.settings.intelligence; sleep 1; d logcat -c
  d shell ime set $IME >/dev/null; d shell am start -a android.settings.APP_SEARCH_SETTINGS >/dev/null 2>&1; sleep 4
  d logcat -d -v epoch | tr -d "\r" > $LOGS/log_$1_$i.txt
  d shell input keyevent KEYCODE_HOME; sleep 0.5
done
