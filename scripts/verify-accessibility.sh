#!/usr/bin/env bash
# Automated acceptance check for story #139 "Keep the accessibility service enabled across app starts".
#
# Prints one PASS/FAIL line per check and a summary per criterion; exits 0 only if every
# criterion passes. Built on scripts/verify-lib.sh:
#   unit: AccessibilityStateTest (the state decision, JVM) ran and passed;
#   note: AccessibilityNoteComposableTest (the note above the explanation and button; both states
#         show exactly the approved wording) ran and passed in the connected run;
#   text: story #142 (c), (d): the screen's text is at most 300 words and 300 characters
#         (AccessibilityNoteComposableTest) and the installed service reports its description
#         (AccessibilityDescriptionTest); ran and passed in the same connected run;
#   a    with the service enabled once, Stop, then a fresh launcher open shows "on", no explanation, no note;
#   b1   `am kill` after Home (fallback kill -9 with adb root, else SKIPPED, never counted as a
#        pass): the open shows "on" and the overlay window is back once the card is closed;
#   b2   `am force-stop` + wait until the setting is stably gone: the note above the explanation
#        above the button, the service does not start (AccessibilityGatedTest);
#   b3   `pm clear` and a fresh install (uninstall + install) show the explanation without the note;
#   c    `adb install -r`: the measured outcome is pinned in INSTALL_R_OUTCOME below (kept|dropped).
#        Pinned to the emulator measurement (kept); the measurement is printed either way
#        (the implementer records it in the story's (d) comment);
#   e    the earlier accessibility/control box tests (AccessibilityPermissionTest (h), ControlBox*Test)
#        ran and passed in the same connected run, and are unchanged against BASE_REF (default: git merge-base main HEAD, else 311e19f; else SKIPPED).
# (d), the root-cause comment on the story, has no automated test: this script only prints the
# evidence commands' output for force-stop, plain kill and install -r (INFO lines).
#
# The host-side checks read the screen with `uiautomator dump` (no instrumentation start: `am
# instrument` restarts the app process, which would hide a plain kill or an install -r).
#
# Usage: scripts/verify-accessibility.sh [--no-clean-clone] [--no-device] [--keep-work]
#   (same options and environment as scripts/verify-levels.sh; BASE_REF as there).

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
        -h|--help) sed -n '2,30p' "$0"; exit 0 ;;
        *) echo "unknown option: $arg" >&2; exit 2 ;;
    esac
done

# The measured outcome of `adb install -r` over the installed app: "kept" (the service stays in
# enabled_accessibility_services, the control box shows "on") or "dropped" (the control box shows
# the note). Measured on the emulator (story #139, (c)): kept.
INSTALL_R_OUTCOME="kept"

REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
WORK="$(mktemp -d -t verify-accessibility.XXXXXX)"
LOGDIR="$WORK/logs"
mkdir -p "$LOGDIR"
CRITERIA=(unit note text a b1 b2 b3 c e)
# shellcheck source=scripts/verify-lib.sh
source "$REPO/scripts/verify-lib.sh"

TEST_PKG="$APP_ID.test"
RUNNER="$TEST_PKG/androidx.test.runner.AndroidJUnitRunner"
GATED="$APP_ID.AccessibilityGatedTest"
BASE_REF="${BASE_REF:-}"
# Default base: where this branch left main (the story started at 311e19f); verify-all.sh does not set BASE_REF.
if [[ -z "$BASE_REF" ]]; then
    BASE_REF="$(git -C "$REPO" merge-base main HEAD 2>/dev/null || git -C "$REPO" rev-parse --verify -q '311e19f^{commit}' 2>/dev/null || true)"
fi
SERVICE="$APP_ID/.DimmingService"

# The strings pinned by the story (word for word).
export NOTE_TEXT="The Bedtime service was turned off. This can happen when the app is force-stopped."
export EXPL_TEXT="To dim your screen, turn on the Bedtime service in the system Accessibility settings."
export ON_TEXT="Bedtime is on"

UNIT_TESTS=(
    neverEnabled_serviceMissing_showsFirstTimeExplanation
    wasEnabled_serviceNowMissing_showsTheNote
    serviceEnabled_isOn_whateverTheFlag
    flag_isSetOnlyWhenTheServiceIsSeenEnabled
    flag_isNeverClearedWhenTheServiceIsLaterMissing
    lifetime_firstStartThenEnabledThenDroppedKeepsShowingTheNote
    guard_isAccessibilityServiceEnabled_unchanged
)
declare -A CONNECTED=(
    [note]="AccessibilityNoteComposableTest#dropped_showsTheNote_asSeparateElement_aboveExplanation_aboveButton AccessibilityNoteComposableTest#dropped_showsExactlyNoteExplanationButton_andTheButtonStillOpensSettings AccessibilityNoteComposableTest#needAccessibility_showsExactlyExplanationAndButton_withoutTheNote AccessibilityNoteComposableTest#guard_onState_showsNoNote AccessibilityNoteComposableTest#guard_explainNotifications_showsNoNote"
    [text]="AccessibilityNoteComposableTest#dropped_noteExplanationAndButton_areAtMost300WordsAnd300Characters AccessibilityDescriptionTest#installedDimmingService_reportsTheDescription"
    [e]="AccessibilityPermissionTest#withoutAccessibility_explains_offersSettings_doesNotStart_thenStartsAfterGrant AccessibilityPermissionTest#revokeWhileRunning_noCrash_serviceSurvives_explainsOnNextOpen_regantResumes ControlBoxComposableTest#explanationStates_insideCard_withoutSliders ControlBoxComposableTest#onState_twoLevelSliders_withLabelRows"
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
    for c in unit note text a b1 b2 b3 c e; do fail "$c" "app and test APKs build (see $LOGDIR/assemble.log)"; done
    grep -E '^e: |error:' "$LOGDIR/assemble.log" | head -10 | sed 's/^/      /'
fi

# ================================================================= unit
section "unit: ./gradlew testDebugUnitTest (AccessibilityStateTest pins the state decision)"
if [[ "$BUILD_OK" == 1 ]]; then
    if gradle testDebugUnitTest --warning-mode all >"$LOGDIR/unit.log" 2>&1; then
        info "testDebugUnitTest succeeded"
    else
        info "testDebugUnitTest FAILED or had failures (see $LOGDIR/unit.log)"
    fi
    URES="$SRC/app/build/test-results/testDebugUnitTest"
    if [[ -d "$URES" ]]; then
        out="$(junit_ok "$URES" "${#UNIT_TESTS[@]}" ${UNIT_TESTS[@]/#/$APP_ID.AccessibilityStateTest#} 2>&1)"
        if [[ $? == 0 ]]; then pass unit "AccessibilityStateTest: all ${#UNIT_TESTS[@]} methods ran and passed, no unit test failed ($out)"
        else fail unit "AccessibilityStateTest: all ${#UNIT_TESTS[@]} methods ran and passed, no unit test failed ($out)"; fi
    else
        fail unit "unit test results exist under $URES"
    fi
fi

# ================================================================= (e) unchanged tests
section "(e) the earlier accessibility and control box tests are unchanged against ${BASE_REF:-(no base)}"
if [[ -z "$BASE_REF" ]]; then
    echo "  (e) SKIPPED the unchanged-test checks: no BASE_REF and neither 'git merge-base main HEAD' nor 311e19f resolves (NOT counted as a pass)"
elif git -C "$REPO" rev-parse --verify -q "$BASE_REF^{commit}" >/dev/null; then
    for f in AccessibilityPermissionTest ControlBoxComposableTest ControlBoxFreshInstallTest; do
        check e "$f.kt unchanged" git -C "$REPO" diff --quiet "$BASE_REF" "$COMMIT" -- "app/src/androidTest/java/theawesomes/bedtime/$f.kt"
    done
else
    fail e "base ref $BASE_REF exists (set BASE_REF)"
fi

# ================================================================= device
section "Device: emulator $AVD"
DEVICE_OK=0
if [[ "$DEVICE" == 0 ]]; then
    for c in note text a b1 b2 b3 c e; do fail "$c" "device steps not run (--no-device)"; done
elif [[ "$BUILD_OK" == 1 ]] && ensure_emulator >"$LOGDIR/ensure-emulator.log" 2>&1; then
    sed 's/^/  /' "$LOGDIR/ensure-emulator.log"
    export ANDROID_SERIAL="$SERIAL"
    DEVICE_OK=1
elif [[ "$BUILD_OK" == 1 ]]; then
    sed 's/^/  /' "$LOGDIR/ensure-emulator.log"
    for c in note text a b1 b2 b3 c e; do fail "$c" "emulator $AVD is running and booted"; done
fi

STEP=0
# gated <crits> <description> <method> [-e name value ...]: one AccessibilityGatedTest method in a fresh process.
gated() {
    local crits="$1" desc="$2" method="$3"; shift 3
    STEP=$(( STEP + 1 ))
    local log="$LOGDIR/gated-$STEP-$method.log" out rc
    adbs am instrument -w -r -e class "$GATED#$method" -e bedtimeAccessibility true "$@" "$RUNNER" >"$log"
    out="$(instr_ok "$log" 2>&1)"; rc=$?
    for c in $crits; do
        if [[ "$rc" == 0 ]]; then pass "$c" "$desc ($out)"; else fail "$c" "$desc ($out; see $log)"; fi
    done
    return "$rc"
}

enabled_services() { adbs settings get secure enabled_accessibility_services; }
service_listed() { [[ "$(enabled_services)" == *"$SERVICE"* ]]; }

# Enables Bedtime's service and waits until the setting holds for 3 s in a row (after a force-stop
# or pm clear the system removes it asynchronously, see verify-levels.sh).
enable_dimming_service() {
    local stable=0
    for _ in $(seq 1 20); do
        if ! service_listed; then
            adbs settings put secure enabled_accessibility_services "$SERVICE" >/dev/null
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

# Waits until the service has been absent from the setting for 3 polls in a row (never writes it).
wait_service_stably_gone() {
    local gone=0
    for _ in $(seq 1 40); do
        if service_listed; then gone=0; else gone=$((gone + 1)); (( gone >= 3 )) && return 0; fi
        sleep 1
    done
    return 1
}

grant_notifications() { adbs pm grant "$APP_ID" android.permission.POST_NOTIFICATIONS >/dev/null; }
launcher_open() { adbs am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "$APP_ID/.MainActivity" >/dev/null; }
press() { adbs input keyevent "$1" >/dev/null; }

# Prints what the screen shows (fresh UI dump), one word:
#   on | note (note + explanation) | explanation (explanation only) | none
screen_state() {
    adbs uiautomator dump /sdcard/verify-accessibility.xml >/dev/null
    adbs cat /sdcard/verify-accessibility.xml | python3 -I -c '
import os, sys, xml.etree.ElementTree as ET
try:
    texts = {n.get("text", "") for n in ET.fromstring(sys.stdin.read()).iter("node")}
except ET.ParseError:
    texts = set()
if os.environ["ON_TEXT"] in texts: print("on")
elif os.environ["EXPL_TEXT"] in texts: print("note" if os.environ["NOTE_TEXT"] in texts else "explanation")
else: print("none")'
}

# wait_screen <state> [seconds]: true as soon as the screen shows <state> (the 1 s splash comes first).
wait_screen() {
    local want="$1" end=$(( SECONDS + ${2:-15} ))
    while (( SECONDS < end )); do [[ "$(screen_state)" == "$want" ]] && return 0; sleep 1; done
    [[ "$(screen_state)" == "$want" ]]
}
# assert_screen <crit> <state> <description> [seconds]
assert_screen() {
    local crit="$1" want="$2" desc="$3"
    if wait_screen "$want" "${4:-15}"; then pass "$crit" "$desc"; else fail "$crit" "$desc (screen shows: $(screen_state))"; fi
}
# assert_screen_stays <crit> <state> <description>: the screen keeps showing <state> for 3 s.
assert_screen_stays() {
    local crit="$1" want="$2" desc="$3" ok=1
    for _ in 1 2 3; do [[ "$(screen_state)" == "$want" ]] || ok=0; sleep 1; done
    if [[ "$ok" == 1 ]]; then pass "$crit" "$desc"; else fail "$crit" "$desc (screen shows: $(screen_state))"; fi
}

# Prints "left top right bottom" of the node with resource-id (testTag) $1 or text $2.
bounds_of() {
    adbs uiautomator dump /sdcard/verify-accessibility.xml >/dev/null
    adbs cat /sdcard/verify-accessibility.xml | python3 -I -c '
import re, sys, xml.etree.ElementTree as ET
for n in ET.fromstring(sys.stdin.read()).iter("node"):
    rid = n.get("resource-id", "")
    if (sys.argv[1] and (rid == sys.argv[1] or rid.endswith(":id/" + sys.argv[1]))) or (sys.argv[2] and n.get("text") == sys.argv[2]):
        print(" ".join(re.findall(r"\d+", n.get("bounds")))); break' "${1:-}" "${2:-}"
}
tap_text() {
    local b; b="$(bounds_of "" "$1")"; [[ -n "$b" ]] || return 1
    read -r x1 y1 x2 y2 <<<"$b"
    adbs input tap $(( (x1 + x2) / 2 )) $(( (y1 + y2) / 2 )) >/dev/null
}
tap_level() {
    local b; b="$(bounds_of "$1" "")"; [[ -n "$b" ]] || return 1
    read -r x1 y1 x2 y2 <<<"$b"
    python3 -I -c 'import sys; l,r,L=map(int,sys.argv[1:4]); w=r-l; print(int(l + 0.04*w + (L-1)/9*0.92*w))' "$x1" "$x2" "$2" \
        | { read -r x; adbs input tap "$x" $(( (y1 + y2) / 2 )); }
}

# The dimming overlay is a Bedtime window (the card must be closed).
# MainActivity's own window (also while it is finishing) does not count.
overlay_present() { adbs dumpsys window windows | grep -F "$APP_ID" | grep -vF "$APP_ID.test" | grep -vF "MainActivity" | grep -q .; }
activity_window_present() { adbs dumpsys window windows | grep -F "$APP_ID/" | grep -F "MainActivity" | grep -q .; }
# a11y_evidence <label>: the service's bound/crashed lines and the setting (info only, story (d)).
a11y_evidence() {
    info "evidence $1: enabled_accessibility_services=$(enabled_services); $("$ADB" shell dumpsys accessibility 2>/dev/null | tr -d '\r' | grep -iE 'crashed services|bound services' | head -4 | tr -s ' ' | tr '\n' ' ')"
}

if [[ "$DEVICE_OK" == 1 ]]; then
    "$ADB" shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1
    "$ADB" shell wm dismiss-keyguard >/dev/null 2>&1
    "$ADB" logcat -c >/dev/null 2>&1

    # ------------------------------------------------------------- connected run (the composable tests, (e) tests)
    section "(note)(text)(e) ./gradlew connectedDebugAndroidTest"
    rm -rf "$SRC/app/build/outputs/androidTest-results"
    if connected_run "$LOGDIR/connected.log"; then info "connectedDebugAndroidTest succeeded"
    else info "connectedDebugAndroidTest FAILED (see $LOGDIR/connected.log)"; fi
    RES="$SRC/app/build/outputs/androidTest-results/connected"
    for c in note text e; do
        for t in ${CONNECTED[$c]}; do
            out="$(junit_passed "$RES" "$APP_ID.$t" 2>&1)"
            if [[ "$out" == passed ]]; then pass "$c" "$t passed"; else fail "$c" "$t passed, not skipped ($out)"; fi
        done
    done

    "$ADB" install -r -g "$APK" >"$LOGDIR/install.log" 2>&1
    "$ADB" install -r -t "$TEST_APK" >>"$LOGDIR/install.log" 2>&1
    adbs am force-stop "$APP_ID"
    press KEYCODE_HOME

    # ------------------------------------------------------------- (a) Stop, fresh launcher open
    section "(a) service enabled once: Stop, then a fresh launcher open shows \"on\""
    grant_notifications
    enable_dimming_service || info "could not enable the service"
    launcher_open
    assert_screen a on "the first open (service enabled) shows \"on\""
    tap_level dimmingSlider 6; sleep 1   # level 6: the overlay is drawn from now on
    tap_text Stop || info "no Stop button found"
    sleep 2
    launcher_open
    assert_screen a on "after Stop, a fresh launcher open shows \"on\", not the explanation and not the note"
    assert_screen_stays a on "and keeps showing \"on\" (neither the explanation nor the note appears)"

    # ------------------------------------------------------------- (b1) plain kill
    section "(b1) plain kill (run-as kill -9 after Home): \"on\" again, overlay back"
    press KEYCODE_BACK; sleep 1          # close the card: the overlay shows
    if wait_until 10 overlay_present; then info "the overlay window is present before the kill"; else info "no overlay window before the kill"; fi
    press KEYCODE_HOME; sleep 2
    pid_before="$(adbs pidof "$APP_ID")"
    # Kill methods, in order: run-as kill -9 (debuggable build, no root), am kill, kill -9 with adb root.
    # A method counts only if the pid really changed (the old process is gone).
    how=""
    killed() { local p; p="$(adbs pidof "$APP_ID")"; [[ -z "$p" || "$p" != "$pid_before" ]]; }
    if [[ -n "$pid_before" ]]; then
        adbs run-as "$APP_ID" kill -9 "$pid_before" >/dev/null 2>&1; sleep 3
        if killed; then how="run-as kill -9"; fi
        if [[ -z "$how" ]]; then adbs am kill "$APP_ID" >/dev/null; sleep 3; killed && how="am kill"; fi
        if [[ -z "$how" ]] && "$ADB" root >/dev/null 2>&1; then
            sleep 2; "$ADB" shell kill -9 "$pid_before" >/dev/null 2>&1; sleep 3; killed && how="kill -9 (adb root)"
        fi
    fi
    if [[ -z "$how" ]]; then
        printf '  (b1) SKIPPED the process could not be killed (run-as kill -9, am kill and adb root all left pid %s alive): NOT counted as a pass\n' "$pid_before"
    else
        info "process $pid_before ended by: $how; service listed: $(service_listed && echo yes || echo no); enabled_accessibility_services=$(enabled_services)"
        a11y_evidence "after the kill"
        launcher_open
        assert_screen b1 on "after $how, opening Bedtime shows \"on\" (not the explanation, not the note)"
        press KEYCODE_BACK
        end=$(( SECONDS + 10 ))
        while activity_window_present && (( SECONDS < end )); do sleep 1; done
        activity_window_present && info "MainActivity's window is still there 10 s after Back"
        if wait_until 10 overlay_present; then pass b1 "the dimming overlay window is present again once the card is closed"
        else fail b1 "the dimming overlay window is present again once the card is closed"; fi
    fi

    # ------------------------------------------------------------- (b2) force-stop
    section "(b2) am force-stop: the note above the explanation, the service does not start"
    adbs am force-stop "$APP_ID"
    if wait_service_stably_gone; then pass b2 "the system has stably removed the service from enabled_accessibility_services"
    else fail b2 "the system removed the service from enabled_accessibility_services"; fi
    a11y_evidence "after force-stop"
    launcher_open
    assert_screen b2 note "after the force-stop, opening Bedtime shows the note and the explanation"
    assert_screen_stays b2 note "the note stays (the service does not start: no \"on\")"
    if svc_running; then fail b2 "the Bedtime service stays off while the accessibility service is off"
    else pass b2 "the Bedtime service stays off while the accessibility service is off"; fi
    gated b2 "note above explanation above button, second open, enabling returns \"on\" without the note" \
        afterForceStop_showsNoteAboveExplanation_serviceStaysOff_thenEnableReturnsOn
    gated b2 "a user who deliberately disables the service also gets the note" deliberatelyDisabled_showsTheNote

    # ------------------------------------------------------------- (c) install -r
    section "(c) adb install -r over the installed app"
    adbs am force-stop "$APP_ID"
    grant_notifications
    enable_dimming_service || info "could not enable the service"
    launcher_open
    wait_screen on 15 || info "not on before the install -r (screen: $(screen_state))"
    press KEYCODE_HOME; sleep 1
    a11y_evidence "before install -r"
    if "$ADB" install -r "$APK" >"$LOGDIR/update.log" 2>&1; then pass c "adb install -r (update) succeeded"
    else fail c "adb install -r (update) succeeded (see $LOGDIR/update.log)"; fi
    sleep 10
    if service_listed; then measured=kept; else measured=dropped; fi
    info "MEASURED install -r: $measured; enabled_accessibility_services=$(enabled_services)"
    a11y_evidence "after install -r"
    grant_notifications
    launcher_open; sleep 3
    info "after install -r the screen shows: $(screen_state)"
    case "$INSTALL_R_OUTCOME" in
        kept|dropped)
            if [[ "$measured" == "$INSTALL_R_OUTCOME" ]]; then pass c "install -r leaves the service $INSTALL_R_OUTCOME (as pinned)"
            else fail c "install -r leaves the service $INSTALL_R_OUTCOME (as pinned; measured: $measured)"; fi
            if [[ "$INSTALL_R_OUTCOME" == kept ]]; then
                assert_screen c on "after install -r the control box shows \"on\""
            else
                assert_screen c note "after install -r the control box shows the note"
            fi
            ;;
        *) fail c "the install -r outcome is pinned in INSTALL_R_OUTCOME (kept|dropped); it is not pinned yet: measure it, record it in the (d) comment and set it (measured now: $measured)" ;;
    esac

    # ------------------------------------------------------------- (b3) pm clear, fresh install
    section "(b3) pm clear and a fresh install: the explanation without the note"
    adbs am force-stop "$APP_ID"
    adbs pm clear "$APP_ID" >/dev/null
    grant_notifications
    wait_service_stably_gone || info "the service is still listed after pm clear"
    launcher_open
    assert_screen b3 explanation "after pm clear, the first-time explanation is shown, without the note"
    assert_screen_stays b3 explanation "after pm clear, repeated checks never show the note"
    gated b3 "after pm clear: explanation without the note, also over repeated resumes" firstStart_showsExplanationWithoutNote_overRepeatedResumes

    "$ADB" uninstall "$APP_ID" >/dev/null 2>&1
    "$ADB" uninstall "$TEST_PKG" >/dev/null 2>&1
    if "$ADB" install "$APK" >"$LOGDIR/fresh.log" 2>&1 && "$ADB" install -r -t "$TEST_APK" >>"$LOGDIR/fresh.log" 2>&1; then
        grant_notifications
        wait_service_stably_gone || info "the service is still listed after the fresh install"
        launcher_open
        assert_screen b3 explanation "after a fresh install, the first-time explanation is shown, without the note"
        gated b3 "after a fresh install: explanation without the note, also over repeated resumes" firstStart_showsExplanationWithoutNote_overRepeatedResumes
    else
        fail b3 "fresh install (see $LOGDIR/fresh.log)"
    fi
    "$ADB" install -r -g "$APK" >/dev/null 2>&1
    adbs settings delete secure enabled_accessibility_services >/dev/null

    # ------------------------------------------------------------- (d) evidence, no pass/fail
    section "(d) evidence for the root cause (info only, no automated test)"
    info "commands for the story comment: adb shell settings get secure enabled_accessibility_services; adb shell dumpsys accessibility"
    crashes="$("$ADB" logcat -d 2>/dev/null | tr -d '\r' | grep -c 'FATAL EXCEPTION')"
    info "FATAL EXCEPTION lines in logcat during this run: $crashes (a real DimmingService crash would be investigated in the story)"
fi

# ================================================================= summary
print_summary
