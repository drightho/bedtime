#!/usr/bin/env bash
# Automated acceptance check for story #128 "Quiet: media volume reduction".
#
# Prints one PASS/FAIL line per check and a summary per criterion (a)-(g) plus man, unit and
# scope; exits 0 only if every criterion passes. Built on scripts/verify-lib.sh:
#   - unit: QuietGainTest (JVM): the gain curve 0.1 x L, dB, clamping, the output-reachability table;
#   - man (static): the BUILT APK's manifest (aapt2, not a grep that comments could satisfy) requests
#     MODIFY_AUDIO_SETTINGS and names theawesomes.bedtime.BedtimeApp as the application class; the string
#     `quiet_unreachable`. That BedtimeApp registers QuietEffect.shared is checked by BEHAVIOUR, below;
#   - device: ./gradlew connectedDebugAndroidTest on the headless -no-audio emulator
#     Medium_Phone_API_37.0; each named test must be present, run (not skipped) and passed;
#   - the two real-sink tests (real DynamicsProcessing, dumpsys media.audio_flinger, a playing
#     AudioTrack) are hard requirements on the emulator: a skip or a failure FAILS the script;
#   - black-box end to end (adb only, no test APK involved, emulator only): force-stop Bedtime,
#     open it from the launcher with stored Quiet level 1, `dumpsys media.audio_flinger` must show an
#     enabled Dynamics Processing on session 0 held by Bedtime's process; Stop removes it; start again,
#     force-stop, it is gone (process death). This covers BedtimeApp's registration, the real
#     DynamicsGainSink and (f) including force-stop;
#   - scope: verify-dimming.sh, verify-levels.sh and verify-controlbox.sh (each runs the earlier
#     ones) run as child scripts; with BASE_REF set, earlier tests and scripts must be unchanged.
#
# What the emulator cannot do: it has no audio output, so loudness is not measured. (a), (c), (f)
# and the audible part of (d) are verified by proxies the owner accepted: the gain function exactly,
# the gain read back from the live effect, and unchanged stream volumes. The loudness evidence is
# the #127 real-device measurement.
#
# Usage: scripts/verify-quiet.sh [--no-clean-clone] [--no-device] [--keep-work]
#   (same options and environment as scripts/verify-skeleton.sh). Set BASE_REF to the commit
#   #128 started from to also check that earlier stories' tests and scripts are unchanged.
#   QUIET_ONLY_E2E=1 runs only the build and the black-box end-to-end part (criteria b and f; it
#   skips the static, unit, scope and connected-test steps and the nested scripts) for a quick
#   check on the emulator. Unset (the default), the script runs everything as described above.
#   QUIET_SKIP_SCOPE=1 skips only the nested child scripts (verify-controlbox/levels/dimming, which
#   rerun the whole earlier suite about sixteen times in total and take hours). Everything else
#   runs; this script's own connected run already executes every earlier story's tests too. The
#   (scope) criterion is then not reported, unless BASE_REF is set (its unchanged-file checks run).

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
        -h|--help) awk 'NR>1 && $0 !~ /^#/{exit} NR>1 {print}' "$0"; exit 0 ;;
        *) echo "unknown option: $arg" >&2; exit 2 ;;
    esac
done

REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
WORK="$(mktemp -d -t verify-quiet.XXXXXX)"
LOGDIR="$WORK/logs"
mkdir -p "$LOGDIR"
E2E_ONLY="${QUIET_ONLY_E2E:-0}"
SKIP_SCOPE="${QUIET_SKIP_SCOPE:-0}"
if [[ "$E2E_ONLY" == 1 ]]; then CRITERIA=(b f)
elif [[ "$SKIP_SCOPE" == 1 && -z "${BASE_REF:-}" ]]; then CRITERIA=(a b c d e f g man unit)
else CRITERIA=(a b c d e f g man unit scope); fi
# shellcheck source=scripts/verify-lib.sh
source "$REPO/scripts/verify-lib.sh"

BASE_REF="${BASE_REF:-}"
QE="QuietEffectTest"

declare -A CONNECTED=(
    [a]="$QE#level10_effectiveGainIsZeroDb $QE#levelBackTo10_returnsToZeroDb"
    [b]="$QE#start_opensEffectOnce_atTheSavedLevel $QE#everyLevel_setsItsGain_onTheSameEffect $QE#dragQuietSlider_setsEffectGain $QE#realDynamicsSink_openSetReadClose_listedOnSession0 $QE#realDynamicsSink_gainChangesInPlace_whilePlaybackKeepsAdvancing"
    [c]="$QE#atLowestMusicVolume_effectStaysActive_minus20dB"
    [d]="QuietLatencyTest#level10to1_withinBand_noRestart QuietLatencyTest#level1to5_withinBand_noRestart QuietLatencyTest#level5to10_withinBand_noRestart QuietLatencyTest#dragSlider_appliesEachLevel_withoutRestart"
    [e]="$QE#streamVolumesAndRingerMode_unchanged_beforeDuringAfter"
    [f]="$QE#stopIntent_releasesEffect $QE#cardStopButton_releasesEffect $QE#notificationStop_releasesEffect $QE#serviceDestroy_releasesEffect $QE#secondCycle_reappliesCurrentLevel_andReleasesAgain"
    [g]="QuietUnreachableTest#effectCannotOpen_showsNote_bedtimeKeepsRunning QuietUnreachableTest#outputNotCovered_showsNote_effectStaysOpen QuietUnreachableTest#reachable_showsNoNote QuietUnreachableTest#effectFailureAndFlaggedOutput_isEffect QuietUnreachableTest#outputConnectedLater_refreshOutputs_showsNote_thenClearsIt QuietUnreachableTest#noteClearedAtStop_andAbsentAtNextReachableStart QuietUnreachableTest#systemOutputTypes_matchesAudioManager"
    [man]="$QE#modifyAudioSettings_isRequestedByBedtime"
)
# unit test -> criterion
declare -A UNIT=(
    [a]="level10_isGainOne_andZeroDb_exactly"
    [b]="level1_isTenPercent_aboutMinus20dB everyLevel_isLinear_pointOneTimesL everyLowerLevel_isStrictlyQuieter outOfRangeLevels_clampLikeLevels gainToDb_isTwentyLog10_forEveryLevel gainToDb_agreesWith127Ruler gainToDb_rejectsNonPositiveGain"
    [g]="builtInSpeaker_isReachable builtInAndWiredOutputs_areReachable emptyAndUnknownSets_areReachable everyFlaggedType_alone_isUnreachable speakerPlusAFlaggedOutput_isUnreachable"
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
    for c in a b c d e f g man; do fail "$c" "app and test APKs build (see $LOGDIR/assemble.log)"; done
    grep -E '^e: |error:' "$LOGDIR/assemble.log" | head -10 | sed 's/^/      /'
fi

# ================================================================= man (static)
section "man: manifest, application class, strings"
if [[ "$E2E_ONLY" == 1 ]]; then info "skipped (QUIET_ONLY_E2E=1)"; else
MAN="$SRC/app/src/main/AndroidManifest.xml"
STR="$SRC/app/src/main/res/values/strings.xml"
MAIN="$SRC/app/src/main/java/theawesomes/bedtime"
if [[ "$BUILD_OK" == 1 ]]; then
    check man "the built APK requests MODIFY_AUDIO_SETTINGS (aapt2 dump permissions)" \
        bash -c "'$AAPT2' dump permissions '$APK' | grep -q \"name='android.permission.MODIFY_AUDIO_SETTINGS'\""
    check man "the built APK's application element names theawesomes.bedtime.BedtimeApp (aapt2 dump xmltree)" \
        python3 -I -c '
import re, subprocess, sys
out = subprocess.run([sys.argv[1], "dump", "xmltree", "--file", "AndroidManifest.xml", sys.argv[2]], capture_output=True, text=True, check=True).stdout
app = out.split("E: application", 1)[1].split("E: ", 1)[0]
m = re.search(r"android:name\(0x01010003\)=\"([^\"]+)\"", app)
assert m and m.group(1) in (".BedtimeApp", "theawesomes.bedtime.BedtimeApp"), m and m.group(1)
' "$AAPT2" "$APK"
else
    fail man "the built APK requests MODIFY_AUDIO_SETTINGS (no build)"
    fail man "the built APK names BedtimeApp as the application class (no build)"
fi
check man "strings.xml has quiet_unreachable" bash -c "grep -q 'name=\"quiet_unreachable\"' '$STR'"
check man "TAG_QUIET_NOTE is \"quietNote\"" bash -c "grep -q '^const val TAG_QUIET_NOTE = \"quietNote\"' '$MAIN/MainActivity.kt'"
fi

# ================================================================= unit
section "unit: ./gradlew testDebugUnitTest (QuietGainTest)"
if [[ "$E2E_ONLY" == 1 ]]; then info "skipped (QUIET_ONLY_E2E=1)"; else
if gradle testDebugUnitTest --warning-mode all >"$LOGDIR/unit.log" 2>&1; then
    info "testDebugUnitTest succeeded"
else
    info "testDebugUnitTest FAILED or had failures (see $LOGDIR/unit.log)"
fi
URES="$SRC/app/build/test-results/testDebugUnitTest"
if [[ -d "$URES" ]]; then
    for c in "${!UNIT[@]}"; do
        for t in ${UNIT[$c]}; do
            out="$(junit_passed "$URES" "$APP_ID.QuietGainTest#$t" 2>&1)"
            if [[ "$out" == passed ]]; then pass "$c" "QuietGainTest#$t passed"; else fail "$c" "QuietGainTest#$t passed ($out)"; fi
        done
    done
    out="$(junit_ok "$URES" 13 2>&1)"
    if [[ $? == 0 ]]; then pass unit "unit tests: at least 13 ran, none failed ($out)"; else fail unit "unit tests: at least 13 ran, none failed ($out)"; fi
else
    fail unit "unit test results exist under $URES"
fi
fi

# ================================================================= scope (git)
section "scope: earlier stories' tests and scripts unchanged against ${BASE_REF:-(no BASE_REF)}"
if [[ "$E2E_ONLY" == 1 ]]; then
    info "skipped (QUIET_ONLY_E2E=1)"
elif [[ -z "$BASE_REF" ]]; then
    info "skipped: no BASE_REF (set it to the commit #128 started from to check #128's scope)"
elif git -C "$REPO" rev-parse --verify -q "$BASE_REF^{commit}" >/dev/null; then
    for f in scripts/verify-lib.sh scripts/verify-skeleton.sh scripts/verify-service.sh scripts/verify-controlbox.sh scripts/verify-levels.sh scripts/verify-dimming.sh; do
        check scope "$f unchanged" git -C "$REPO" diff --quiet "$BASE_REF" "$COMMIT" -- "$f"
    done
    changed="$(git -C "$REPO" diff --name-only --diff-filter=MDRT "$BASE_REF" "$COMMIT" -- app/src/androidTest app/src/test)"
    if [[ -z "$changed" ]]; then pass scope "existing test files unchanged (new files only)"
    else fail scope "existing test files unchanged; changed: $(tr '\n' ' ' <<<"$changed")"; fi
else
    fail scope "base ref $BASE_REF does not resolve (set BASE_REF)"
fi

# ================================================================= device
section "Device: emulator $AVD (never a physical device)"
DEVICE_OK=0
if [[ "$DEVICE" == 0 ]]; then
    for c in a b c d e f g; do fail "$c" "device steps not run (--no-device)"; done
elif ensure_emulator >"$LOGDIR/ensure-emulator.log" 2>&1; then
    sed 's/^/  /' "$LOGDIR/ensure-emulator.log"
    export ANDROID_SERIAL="$SERIAL"
    DEVICE_OK=1
else
    sed 's/^/  /' "$LOGDIR/ensure-emulator.log"
    for c in a b c d e f g; do fail "$c" "emulator $AVD is running and booted"; done
fi
[[ "$BUILD_OK" == 1 ]] || DEVICE_OK=0

if [[ "$DEVICE_OK" == 1 ]]; then
    "$ADB" shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1
    "$ADB" shell wm dismiss-keyguard >/dev/null 2>&1

    section "(a)-(g) ./gradlew connectedDebugAndroidTest"
    if [[ "$E2E_ONLY" == 1 ]]; then info "skipped (QUIET_ONLY_E2E=1)"; else
    rm -rf "$SRC/app/build/outputs/androidTest-results"
    if connected_run "$LOGDIR/connected.log"; then
        info "connectedDebugAndroidTest succeeded"
    else
        info "connectedDebugAndroidTest FAILED (see $LOGDIR/connected.log)"
    fi
    RES="$SRC/app/build/outputs/androidTest-results/connected"
    for c in a b c d e f g man; do
        for t in ${CONNECTED[$c]}; do
            out="$(junit_passed "$RES" "$APP_ID.$t" 2>&1)"
            if [[ "$out" == passed ]]; then pass "$c" "$t passed"; else fail "$c" "$t passed, not skipped ($out)"; fi
        done
    done
    fi
fi

# ================================================================= black-box end to end (emulator only)
section "end to end (adb only): launcher open -> session-0 effect -> Stop / force-stop -> gone"
# Parses `dumpsys media.audio_flinger`: exit 0 when an ENABLED "Dynamics Processing" effect on session 0
# lists the given pid as a client (format: "N effects for session S", "Effect ID n:", the values line under
# "Session State Registered Internal Enabled Suspended:", "- name: ...", then a Clients table).
dp_on_session0() {
    local pid; pid="$(adbs pidof "$APP_ID" | awk '{print $1}')"
    [[ -n "$pid" ]] || return 1
    adbs dumpsys media.audio_flinger | python3 -I -c '
import re, sys
pid = sys.argv[1]; text = sys.stdin.read()
for chain in re.split(r"(?=^\s*\d+ effects for session \d+)", text, flags=re.M):
    m = re.match(r"\s*\d+ effects for session (\d+)", chain)
    if not m or m.group(1) != "0": continue
    for blk in re.split(r"(?=^\s*Effect ID \d+:\s*$)", chain, flags=re.M)[1:]:
        blk = blk.split("HAL dump")[0]
        v = re.search(r"^\s*\d+\s+\d+\s+([yn])\s+([yn])\s+([yn])\s+([yn])\s*$", blk, re.M)
        if v and v.group(3) == "y" and "name: Dynamics Processing" in blk and re.search(r"^\s*" + pid + r"\s+\d+\s+(yes|no)", blk, re.M):
            sys.exit(0)
sys.exit(1)' "$pid"
}
tap_text() {
    adbs uiautomator dump /sdcard/verify-quiet.xml >/dev/null
    adbs cat /sdcard/verify-quiet.xml | python3 -I -c '
import re, sys, xml.etree.ElementTree as ET
for n in ET.fromstring(sys.stdin.read()).iter("node"):
    if n.get("text") == sys.argv[1]:
        l, t, r, b = map(int, re.findall(r"\d+", n.get("bounds"))); print((l + r) // 2, (t + b) // 2); break' "$1" \
        | { read -r x y; [[ -n "${x:-}" ]] || exit 1; adbs input tap "$x" "$y"; }
}
launcher_open() { adbs am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "$APP_ID/.MainActivity" >/dev/null; }
seed_level1() {
    printf '%s' '<?xml version="1.0" encoding="utf-8" standalone="yes" ?><map><int name="dimming" value="10" /><int name="quiet" value="1" /></map>' >"$LOGDIR/bedtime.xml"
    "$ADB" push "$LOGDIR/bedtime.xml" /data/local/tmp/verify-quiet-bedtime.xml >/dev/null 2>&1 \
        && adbs "run-as $APP_ID sh -c 'mkdir -p shared_prefs && cp /data/local/tmp/verify-quiet-bedtime.xml shared_prefs/bedtime.xml'" >/dev/null
}
grant_all() {
    adbs pm grant "$APP_ID" android.permission.POST_NOTIFICATIONS >/dev/null
    local svc="$APP_ID/.DimmingService" stable=0
    for _ in $(seq 1 20); do
        if [[ "$(adbs settings get secure enabled_accessibility_services)" != *"$svc"* ]]; then
            adbs settings put secure enabled_accessibility_services "$svc" >/dev/null
            adbs settings put secure accessibility_enabled 1 >/dev/null; stable=0
        else stable=$((stable + 1)); (( stable >= 3 )) && return 0; fi
        sleep 1
    done
    return 1
}
if [[ "$DEVICE_OK" == 1 ]]; then
    if [[ "${ANDROID_SERIAL:-}" != emulator-* ]]; then
        fail b "end to end: refusing to run on '${ANDROID_SERIAL:-}' (emulators only)"; fail f "end to end: emulators only"
    # gradle's connected run uninstalled the app: put it back, with permissions granted.
    elif "$ADB" install -r -g "$APK" >"$LOGDIR/e2e-install.log" 2>&1; then
        for round in 1 2; do
            adbs am force-stop "$APP_ID"
            seed_level1
            grant_all
            adbs input keyevent KEYCODE_WAKEUP; adbs wm dismiss-keyguard >/dev/null
            launcher_open
            if wait_until 15 dp_on_session0; then pass b "round $round: launcher open (stored Quiet level 1) -> an enabled Dynamics Processing on session 0 is held by Bedtime's process"
            else fail b "round $round: launcher open (stored Quiet level 1) -> an enabled Dynamics Processing on session 0 is held by Bedtime's process"; fi
            if [[ "$round" == 1 ]]; then
                # The launcher open shows the splash first, then the card; the effect is already on during the
                # splash, so wait for the Stop button to appear (tap_text taps it at the first success).
                if wait_until 15 tap_text Stop; then
                    stopped() { ! dp_on_session0 && ! svc_running; }
                    if wait_until 15 stopped; then pass f "round 1: tapping Stop removes the session-0 effect and the service"
                    else fail f "round 1: tapping Stop removes the session-0 effect and the service"; fi
                else fail f "round 1: the Stop button was found and tapped"; fi
            else
                pid="$(adbs pidof "$APP_ID" | awk '{print $1}')"
                adbs am force-stop "$APP_ID"
                gone() { adbs dumpsys media.audio_flinger | python3 -I -c '
import re, sys
t = sys.stdin.read(); sys.exit(1 if re.search(r"^\s*" + sys.argv[1] + r"\s+\d+\s+(yes|no)\s", t, re.M) and "Dynamics Processing" in t else 0)' "${pid:-0}"; }
                if wait_until 15 gone; then pass f "round 2: force-stop (process death) releases the session-0 effect"
                else fail f "round 2: force-stop (process death) releases the session-0 effect"; fi
            fi
        done
    else
        fail b "end to end: installing the app APK (see $LOGDIR/e2e-install.log)"
        fail f "end to end: installing the app APK"
    fi
fi

# ================================================================= scope regression
section "scope regression: verify-dimming.sh, verify-levels.sh, verify-controlbox.sh (each runs the earlier scripts)"
for child in verify-controlbox.sh verify-levels.sh verify-dimming.sh; do
    [[ "$E2E_ONLY" == 1 ]] && { info "$child skipped (QUIET_ONLY_E2E=1)"; continue; }
    [[ "$SKIP_SCOPE" == 1 || "$NO_CHILDREN" == 1 ]] && { info "$child skipped (QUIET_SKIP_SCOPE=1 or VERIFY_NO_CHILDREN=1)"; continue; }
    log="$LOGDIR/$child.log"
    if [[ -f "$SRC/scripts/$child" ]]; then
        # BASE_REF is blanked: each child's own scope checks hardcode its own story's exceptions.
        BASE_REF= bash "$SRC/scripts/$child" "${ARGS[@]}" >"$log" 2>&1
        rc=$?
        result="$(grep -E '^RESULT: ' "$log" | tail -1)"
        if [[ "$rc" == 0 ]]; then pass scope "$child PASS ($result)"
        else fail scope "$child PASS (exit $rc, ${result:-no RESULT line}; see $log)"; fi
        grep -E '^  \(.*\) (PASS|FAIL)' "$log" | sed 's/^/      /'
    else
        fail scope "$child exists"
    fi
done

print_summary
