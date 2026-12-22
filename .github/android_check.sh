#!/usr/bin/env bash
# Run inside the Android emulator job: installs SID for the child's phone,
# makes it Device Owner, runs its device tests and tries to get rid of it.
set -u
cd mobile/android/child/build/outputs/apk
fails=0
pass() { echo "PASS $1"; }
fail() { echo "FAIL $1"; fails=$((fails + 1)); }

adb install -r debug/child-debug.apk >/dev/null
adb install -r androidTest/debug/child-debug-androidTest.apk >/dev/null
out=$(adb shell dpm set-device-owner com.sidcon.sid.child/.Admin 2>&1)
echo "$out" | grep -q "Success" && pass "SID becomes Device Owner" || fail "SID becomes Device Owner ($out)"

adb shell am instrument -w com.sidcon.sid.child.test/androidx.test.runner.AndroidJUnitRunner | tee /tmp/instrument.txt
grep -q "^OK (" /tmp/instrument.txt && pass "device tests" || fail "device tests"

out=$(adb uninstall com.sidcon.sid.child 2>&1)
echo "$out" | grep -qi "Success" && fail "SID can't be uninstalled ($out)" || pass "SID can't be uninstalled ($out)"
out=$(adb shell pm disable-user com.sidcon.sid.child 2>&1)
echo "$out" | grep -qi "new state: disabled" && fail "SID can't be disabled ($out)" || pass "SID can't be disabled"
out=$(adb shell dpm remove-active-admin com.sidcon.sid.child/.Admin 2>&1)
adb shell dpm list-owners 2>&1 | grep -q com.sidcon.sid.child && pass "SID stays Device Owner" || fail "SID stays Device Owner ($out)"

# Android restarts SID's service when it stops.
adb shell am force-stop com.sidcon.sid.child
sleep 3
adb shell am start -n com.sidcon.sid.child/.MainActivity >/dev/null
sleep 5
adb shell dumpsys activity services com.sidcon.sid.child | grep -q "Guard" && pass "SID's service is running" || fail "SID's service is running"
adb exec-out screencap -p > /tmp/sid-child.png || true
# The parent app's first screen, for a look at it.
adb install -r ../../../../parent/build/outputs/apk/debug/parent-debug.apk >/dev/null 2>&1 && adb shell am start -n com.sidcon.sid.parent/.MainActivity >/dev/null && sleep 6 && adb exec-out screencap -p > /tmp/sid-parent.png || true

echo
[ $fails -eq 0 ] && echo "All checks passed." || echo "$fails checks failed."
exit $fails
