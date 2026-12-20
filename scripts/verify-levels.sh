#!/usr/bin/env bash
# Automated acceptance check for story #125 "Remember the levels".
#
# Prints one PASS/FAIL line per check and a summary per criterion (a)-(e); exits 0 only if
# every criterion passes. Built on scripts/verify-lib.sh:
#   - plain ./gradlew connectedDebugAndroidTest: LevelsPersistenceTest and #124's changed (e)
#     tests must be present, run (not skipped) and passed;
#   - adb sequences with LevelsGatedTest (`-e bedtimeLevels true`, one method per am instrument
#     run, so each starts in a fresh process): Stop + force-stop (b1), force-stop while on with
#     levels set by adb taps in that same process (b2), fresh install, pm clear and seeded bad
#     values (c), adb install -r (d);
#   - (e): #122/#123/#124 tests and scripts unchanged against BASE_REF (only ControlBoxTest.kt, SplashTest.kt
#     and the one [e]= line of verify-controlbox.sh may change), and verify-controlbox.sh (which
#     runs verify-service.sh and verify-skeleton.sh) PASSES as a child script.
#
# Usage: scripts/verify-levels.sh [--no-clean-clone] [--no-device] [--keep-work]
#   (same options and environment as scripts/verify-skeleton.sh). Set BASE_REF to the commit
#   #125 started from to also run the (e) unchanged-file checks, here and in the child
#   verify-controlbox.sh; they only make sense on #125's own branch, so without BASE_REF they
#   are skipped.

set -uo pipefail

CLEAN_CLONE=1
DEVICE=1
KEEP_WORK=0
ARGS=("$@")
for arg in "$@"; do
    case "$arg" in
        --no-clean-clone) CLEAN_CLONE=0 ;;
        --no-device) DEVICE=0 ;;
        --keep-work) KEEP_WORK=1 ;;
        -h|--help) sed -n '2,18p' "$0"; exit 0 ;;
        *) echo "unknown option: $arg" >&2; exit 2 ;;
    esac
done

REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
WORK="$(mktemp -d -t verify-levels.XXXXXX)"
LOGDIR="$WORK/logs"
mkdir -p "$LOGDIR"
CRITERIA=(a b c d e)
# shellcheck source=scripts/verify-lib.sh
source "$REPO/scripts/verify-lib.sh"

TEST_PKG="$APP_ID.test"
RUNNER="$TEST_PKG/androidx.test.runner.AndroidJUnitRunner"
GATED="$APP_ID.LevelsGatedTest"
BASE_REF="${BASE_REF:-}"

declare -A CONNECTED=(
    [a]="LevelsPersistenceTest#setOnCard_stop_launcherOpen_showsSavedLevels"
    [d]="LevelsPersistenceTest#dragDimming_savesEveryStep_whileFingerDown LevelsPersistenceTest#setters_saveClampedValues"
    [e]="ControlBoxTest#everyStart_showsSavedLevels ControlBoxTest#notificationStop_thenLauncherOpen_showsSavedLevels"
)

# ================================================================= build
section "Build: assembleDebug, assembleDebugAndroidTest"
APK="$SRC/app/build/outputs/apk/debug/app-debug.apk"
TEST_APK="$SRC/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
if gradle assembleDebug assembleDebugAndroidTest --warning-mode all >"$LOGDIR/assemble.log" 2>&1 \
   && [[ -f "$APK" && -f "$TEST_APK" ]]; then
    BUILD_OK=1; info "app and test APKs built"
else
    BUILD_OK=0
    for c in a b c d; do fail "$c" "app and test APKs build (see $LOGDIR/assemble.log)"; done
    grep -E '^e: |error:' "$LOGDIR/assemble.log" | head -10 | sed 's/^/      /'
fi

# ================================================================= (e) unchanged files
section "(e) #122/#123/#124 tests and scripts unchanged against ${BASE_REF:-(no BASE_REF)}"
if [[ -z "$BASE_REF" ]]; then
    info "skipped: no BASE_REF (set it to the commit #125 started from to check #125's scope)"
elif git -C "$REPO" rev-parse --verify -q "$BASE_REF^{commit}" >/dev/null; then
    for f in scripts/verify-service.sh scripts/verify-skeleton.sh scripts/verify-lib.sh; do
        check e "$f unchanged" git -C "$REPO" diff --quiet "$BASE_REF" "$COMMIT" -- "$f"
    done
    # Existing test files: none modified, deleted or renamed, except ControlBoxTest.kt and
    # SplashTest.kt (#124's SplashTest polls without UiAutomator's idle wait, a user decision in
    # #125's testing). New files are fine.
    changed="$(git -C "$REPO" diff --name-only --diff-filter=MDRT "$BASE_REF" "$COMMIT" -- app/src/androidTest app/src/test \
        | grep -vE '^app/src/androidTest/java/theawesomes/bedtime/(ControlBoxTest|SplashTest)\.kt$')"
    if [[ -z "$changed" ]]; then
        pass e "existing test files unchanged (except ControlBoxTest.kt and SplashTest.kt)"
    else
        fail e "existing test files unchanged (except ControlBoxTest.kt and SplashTest.kt); changed: $(tr '\n' ' ' <<<"$changed")"
    fi
    # verify-controlbox.sh: exactly the one [e]= line replaced.
    diff_cb="$(git -C "$REPO" diff -U0 "$BASE_REF" "$COMMIT" -- scripts/verify-controlbox.sh | grep -E '^[-+]' | grep -vE '^(\+\+\+|---) ')"
    if [[ "$(grep -c '^-' <<<"$diff_cb")" == 1 && "$(grep -c '^+' <<<"$diff_cb")" == 1 ]] \
       && grep -qE '^-[[:space:]]+\[e\]=' <<<"$diff_cb" && grep -qE '^\+[[:space:]]+\[e\]=' <<<"$diff_cb"; then
        pass e "verify-controlbox.sh changes only its [e]= line"
    else
        fail e "verify-controlbox.sh changes only its [e]= line (diff: $(tr '\n' ' ' <<<"${diff_cb:-none}" | cut -c1-200))"
    fi
else
    fail e "base ref $BASE_REF exists (set BASE_REF)"
fi

# ================================================================= device
section "Device: emulator $AVD"
DEVICE_OK=0
if [[ "$DEVICE" == 0 ]]; then
    for c in a b c d; do fail "$c" "device steps not run (--no-device)"; done
elif ensure_emulator >"$LOGDIR/ensure-emulator.log" 2>&1; then
    sed 's/^/  /' "$LOGDIR/ensure-emulator.log"
    export ANDROID_SERIAL="$SERIAL"
    DEVICE_OK=1
else
    sed 's/^/  /' "$LOGDIR/ensure-emulator.log"
    for c in a b c d; do fail "$c" "emulator $AVD is running and booted"; done
fi
[[ "$BUILD_OK" == 1 ]] || DEVICE_OK=0

STEP=0
# gated <crits> <description> <method> [-e name value ...]: one LevelsGatedTest method in a fresh process.
gated() {
    local crits="$1" desc="$2" method="$3"; shift 3
    STEP=$(( STEP + 1 ))
    local log="$LOGDIR/gated-$STEP-$method.log" out rc
    adbs am instrument -w -r -e class "$GATED#$method" -e bedtimeLevels true "$@" "$RUNNER" >"$log"
    out="$(instr_ok "$log" 2>&1)"; rc=$?
    for c in $crits; do
        if [[ "$rc" == 0 ]]; then pass "$c" "$desc ($out)"; else fail "$c" "$desc ($out; see $log)"; fi
    done
    return "$rc"
}

# #126: enables Bedtime's dimming accessibility service and waits until the setting holds for
# 3 s in a row. `am force-stop` (also `pm clear`) of a package whose accessibility service is
# bound makes the system REMOVE that service from enabled_accessibility_services, and it does so
# asynchronously (package broadcast), so the removal can land after a `settings put` issued right
# after the force-stop. Bedtime then lacks the permission and MainActivity shows the
# accessibility explanation instead of starting. Re-put until the setting is stable.
enable_dimming_service() {
    local svc="$APP_ID/.DimmingService" stable=0
    for _ in $(seq 1 20); do
        if [[ "$(adbs settings get secure enabled_accessibility_services)" != *"$svc"* ]]; then
            adbs settings put secure enabled_accessibility_services "$svc" >/dev/null
            adbs settings put secure accessibility_enabled 1 >/dev/null
            stable=0
        else
            stable=$((stable + 1))
            (( stable >= 3 )) && return 0
        fi
        sleep 1
    done
    return 1
}

grant_all() {
    adbs pm grant "$APP_ID" android.permission.POST_NOTIFICATIONS >/dev/null
    # #126: the dimming overlay's accessibility service replaces "Display over other apps".
    enable_dimming_service
}

# After a force-stop: no process and no service for 10 s (Bedtime starts only when opened).
assert_no_restart() {
    local crit="$1" ok=1
    for _ in $(seq 1 10); do
        if [[ -n "$(adbs pidof "$APP_ID")" ]] || svc_running; then ok=0; break; fi
        sleep 1
    done
    if [[ "$ok" == 1 ]]; then pass "$crit" "Bedtime does not start again by itself within 10 s of the force-stop"
    else fail "$crit" "Bedtime does not start again by itself within 10 s of the force-stop"; fi
}

launcher_open() { adbs am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "$APP_ID/.MainActivity" >/dev/null; }

# Prints "left top right bottom" of the node with resource-id $1 in a fresh UI dump.
bounds_of() {
    adbs uiautomator dump /sdcard/verify-levels.xml >/dev/null
    adbs cat /sdcard/verify-levels.xml | python3 -I -c '
import re, sys, xml.etree.ElementTree as ET
for n in ET.fromstring(sys.stdin.read()).iter("node"):
    if n.get("resource-id") == sys.argv[1] or n.get("resource-id", "").endswith(":id/" + sys.argv[1]):
        print(" ".join(re.findall(r"\d+", n.get("bounds")))); break' "$1"
}

# Prints the level N shown in the label "<name> N" in a fresh UI dump.
shown_level() {
    adbs uiautomator dump /sdcard/verify-levels.xml >/dev/null
    adbs cat /sdcard/verify-levels.xml | python3 -I -c '
import re, sys, xml.etree.ElementTree as ET
for n in ET.fromstring(sys.stdin.read()).iter("node"):
    m = re.fullmatch(re.escape(sys.argv[1]) + r"\s+(\d+)", n.get("text", ""))
    if m: print(m.group(1)); break' "$1"
}

# Taps the slider with resource-id $1 at level $2 (level L at (L-1)/9 of the track, 4% insets).
tap_level() {
    local b; b="$(bounds_of "$1")"
    [[ -n "$b" ]] || return 1
    read -r x1 y1 x2 y2 <<<"$b"
    python3 -I -c 'import sys; l,r,L=map(int,sys.argv[1:4]); w=r-l; print(int(l + 0.04*w + (L-1)/9*0.92*w))' "$x1" "$x2" "$2" \
        | { read -r x; adbs input tap "$x" $(( (y1 + y2) / 2 )); }
}

if [[ "$DEVICE_OK" == 1 ]]; then
    "$ADB" shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1
    "$ADB" shell wm dismiss-keyguard >/dev/null 2>&1

    # ------------------------------------------------------------- plain run
    section "(a)(d)(e) ./gradlew connectedDebugAndroidTest"
    rm -rf "$SRC/app/build/outputs/androidTest-results"
    if connected_run "$LOGDIR/connected.log"; then
        info "connectedDebugAndroidTest succeeded"
    else
        info "connectedDebugAndroidTest FAILED (see $LOGDIR/connected.log)"
    fi
    RES="$SRC/app/build/outputs/androidTest-results/connected"
    for c in a d e; do
        for t in ${CONNECTED[$c]}; do
            out="$(junit_passed "$RES" "$APP_ID.$t" 2>&1)"
            if [[ "$out" == passed ]]; then pass "$c" "$t passed"; else fail "$c" "$t passed, not skipped ($out)"; fi
        done
    done

    "$ADB" install -r -g "$APK" >"$LOGDIR/install.log" 2>&1
    "$ADB" install -r -t "$TEST_APK" >>"$LOGDIR/install.log" 2>&1
    grant_all

    # ------------------------------------------------------------- (a)(b1)
    section "(a)(b1) set 3/4 on the card, Stop, am force-stop, open from the launcher"
    gated "a b" "levels 3/4 set on the card, then Stop" setOnCard_thenStop -e setDimming 3 -e setQuiet 4
    adbs am force-stop "$APP_ID"
    assert_no_restart b
    gated "a b" "after Stop + force-stop, a launcher open shows 3/4 (never 10) and Levels is 3/4" \
        launcherOpen_showsStoredLevels -e expectDimming 3 -e expectQuiet 4

    # ------------------------------------------------------------- (b2)
    section "(b2) levels set by adb taps while Bedtime is on, then am force-stop"
    adbs am force-stop "$APP_ID"
    # #126: the force-stop disabled the (bound) dimming accessibility service; enable it again,
    # as the user would, so this launcher open starts Bedtime instead of showing the explanation.
    enable_dimming_service
    launcher_open
    if wait_until 15 svc_foreground; then pass b "a launcher open (am start) starts the foreground service"
    else fail b "a launcher open (am start) starts the foreground service"; fi
    sleep 2
    tap_level dimmingSlider 6; sleep 1
    tap_level quietSlider 7; sleep 1
    d="$(shown_level Dimming)"; q="$(shown_level Quiet)"
    info "levels shown after the adb taps: Dimming ${d:-?} Quiet ${q:-?} (aimed at 6/7)"
    if [[ -n "$d" && -n "$q" && "$d" != 10 && "$q" != 10 && "$d$q" != 34 ]] && svc_foreground; then
        pass b "levels changed to $d/$q (not 10, not the stored 3/4) in the running process"
        sleep 1
        adbs am force-stop "$APP_ID"
        if svc_running; then fail b "the force-stop ended the service"; else pass b "the force-stop ended the service"; fi
        assert_no_restart b
        gated b "after a force-stop while on, a launcher open shows $d/$q (never 10) and Levels is $d/$q" \
            launcherOpen_showsStoredLevels -e expectDimming "$d" -e expectQuiet "$q"
    else
        fail b "levels changed by adb taps to non-10 values other than 3/4 while on (shown: '${d}'/'${q}')"
    fi
    adbs am force-stop "$APP_ID"

    # ------------------------------------------------------------- (d) update
    section "(d) adb install -r keeps the saved levels"
    gated d "levels 5/7 set on the card, then Stop" setOnCard_thenStop -e setDimming 5 -e setQuiet 7
    if "$ADB" install -r "$APK" >"$LOGDIR/update.log" 2>&1; then pass d "adb install -r (update) succeeded"
    else fail d "adb install -r (update) succeeded (see $LOGDIR/update.log)"; fi
    grant_all
    gated d "after the update, a launcher open shows 5/7" launcherOpen_showsStoredLevels -e expectDimming 5 -e expectQuiet 7

    # ------------------------------------------------------------- (c) pm clear
    section "(c) pm clear counts as a first start"
    gated c "levels 3/4 set on the card, then Stop" setOnCard_thenStop -e setDimming 3 -e setQuiet 4
    adbs pm clear "$APP_ID" >/dev/null
    grant_all
    gated c "after pm clear, a launcher open shows 10/10" launcherOpen_showsStoredLevels -e expectDimming 10 -e expectQuiet 10

    # ------------------------------------------------------------- (c) seeded values
    section "(c) missing, unreadable or out-of-range stored values give 10 (per level)"
    for spec in "missing missing false 10 10" "0 11 false 10 10" "-3 4 false 10 4" "string:abc 5 false 10 5" \
                "6 string:x false 6 10" "missing missing true 10 10" "1 10 false 1 10"; do
        read -r sd sq sc ed eq <<<"$spec"
        gated c "stored dimming=$sd quiet=$sq corrupt=$sc gives $ed/$eq" storedValues_fallBackTo10 \
            -e storedDimming "$sd" -e storedQuiet "$sq" -e storedCorrupt "$sc" -e expectDimming "$ed" -e expectQuiet "$eq"
    done

    # ------------------------------------------------------------- (c) fresh install
    section "(c) fresh install: both levels 10"
    "$ADB" uninstall "$APP_ID" >/dev/null 2>&1
    "$ADB" uninstall "$TEST_PKG" >/dev/null 2>&1
    if "$ADB" install "$APK" >"$LOGDIR/fresh.log" 2>&1 && "$ADB" install -r -t "$TEST_APK" >>"$LOGDIR/fresh.log" 2>&1; then
        grant_all
        gated c "after a fresh install, a launcher open shows 10/10" launcherOpen_showsStoredLevels -e expectDimming 10 -e expectQuiet 10
    else
        fail c "fresh install (see $LOGDIR/fresh.log)"
    fi
    "$ADB" install -r -g "$APK" >/dev/null 2>&1
fi

# ================================================================= (e) regression
section "(e) regression: scripts/verify-controlbox.sh (runs verify-service.sh and verify-skeleton.sh)"
log="$LOGDIR/verify-controlbox.log"
if [[ "$NO_CHILDREN" == 1 ]]; then
    info "verify-controlbox.sh skipped (VERIFY_NO_CHILDREN=1)"
elif [[ -f "$SRC/scripts/verify-controlbox.sh" ]]; then
    # The child runs from SRC, which in clean-clone mode is a clone with no local $BASE_REF
    # branch: pass the base as a commit id, which resolves there too (empty: skipped there too).
    base_sha=""
    [[ -n "$BASE_REF" ]] && base_sha="$(git -C "$REPO" rev-parse --verify -q "$BASE_REF^{commit}" || echo "$BASE_REF")"
    BASE_REF="$base_sha" bash "$SRC/scripts/verify-controlbox.sh" "${ARGS[@]}" >"$log" 2>&1
    rc=$?
    result="$(grep -E '^RESULT: ' "$log" | tail -1)"
    if [[ "$rc" == 0 ]]; then pass e "verify-controlbox.sh PASS ($result)"; else fail e "verify-controlbox.sh PASS (exit $rc, ${result:-no RESULT line}; see $log)"; fi
    grep -E '^  PASS \(h\) verify-(service|skeleton)\.sh|^  FAIL \(h\) verify-(service|skeleton)\.sh|^  \([a-h]\) (PASS|FAIL)' "$log" | sed 's/^/      /'
else
    fail e "verify-controlbox.sh exists"
fi

# ================================================================= summary
print_summary
