#!/usr/bin/env bash
# Automated acceptance check for story #128 "Quiet: media volume reduction".
#
# Prints one PASS/FAIL line per check and a summary per criterion (a)-(g) plus man, unit and
# scope; exits 0 only if every criterion passes. Built on scripts/verify-lib.sh:
#   - unit: QuietGainTest (JVM): the gain curve 0.1 x L, dB, clamping, the output-reachability table;
#   - man (static): MODIFY_AUDIO_SETTINGS in the MAIN manifest, BedtimeApp declared as the
#     application class and registering QuietEffect.shared, the string `quiet_unreachable`;
#   - device: ./gradlew connectedDebugAndroidTest on the headless -no-audio emulator
#     Medium_Phone_API_37.0; each named test must be present, run (not skipped) and passed;
#   - the real-effect smoke test (QuietEffectTest#realDynamicsSink_openSetReadClose) is the only
#     test that may skip; skipped prints INFO, passed prints PASS (b), never a failure;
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
CRITERIA=(a b c d e f g man unit scope)
# shellcheck source=scripts/verify-lib.sh
source "$REPO/scripts/verify-lib.sh"

BASE_REF="${BASE_REF:-}"
QE="QuietEffectTest"

declare -A CONNECTED=(
    [a]="$QE#level10_effectiveGainIsZeroDb $QE#levelBackTo10_returnsToZeroDb"
    [b]="$QE#start_opensEffectOnce_atTheSavedLevel $QE#everyLevel_setsItsGain_onTheSameEffect $QE#dragQuietSlider_setsEffectGain"
    [c]="$QE#atLowestMusicVolume_effectStaysActive_minus20dB"
    [d]="QuietLatencyTest#level10to1_withinBand_noRestart QuietLatencyTest#level1to5_withinBand_noRestart QuietLatencyTest#level5to10_withinBand_noRestart QuietLatencyTest#dragSlider_appliesEachLevel_withoutRestart"
    [e]="$QE#streamVolumesAndRingerMode_unchanged_beforeDuringAfter"
    [f]="$QE#stopIntent_releasesEffect $QE#cardStopButton_releasesEffect $QE#notificationStop_releasesEffect $QE#serviceDestroy_releasesEffect $QE#secondCycle_reappliesCurrentLevel_andReleasesAgain"
    [g]="QuietUnreachableTest#effectCannotOpen_showsNote_bedtimeKeepsRunning QuietUnreachableTest#outputNotCovered_showsNote_effectStaysOpen QuietUnreachableTest#reachable_showsNoNote QuietUnreachableTest#noteClearedAtStop_andAbsentAtNextReachableStart QuietUnreachableTest#systemOutputTypes_matchesAudioManager"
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
MAN="$SRC/app/src/main/AndroidManifest.xml"
STR="$SRC/app/src/main/res/values/strings.xml"
MAIN="$SRC/app/src/main/java/theawesomes/bedtime"
check man "the MAIN manifest requests MODIFY_AUDIO_SETTINGS (the session-0 effect needs it)" \
    python3 -I - "$MAN" <<'PY'
import sys, xml.etree.ElementTree as ET
NS = "{http://schemas.android.com/apk/res/android}"
root = ET.parse(sys.argv[1]).getroot()
assert any(p.get(NS + "name") == "android.permission.MODIFY_AUDIO_SETTINGS" for p in root.findall("uses-permission")), "not requested"
PY
check man "the manifest declares BedtimeApp as the application class (android:name=.BedtimeApp)" \
    python3 -I - "$MAN" <<'PY'
import sys, xml.etree.ElementTree as ET
NS = "{http://schemas.android.com/apk/res/android}"
app = ET.parse(sys.argv[1]).getroot().find("application")
assert app.get(NS + "name") in (".BedtimeApp", "theawesomes.bedtime.BedtimeApp"), app.get(NS + "name")
PY
check man "BedtimeApp registers QuietEffect.shared in Effects.registered" \
    bash -c "grep -q 'class BedtimeApp' '$MAIN/BedtimeApp.kt' && grep -q 'Effects.registered' '$MAIN/BedtimeApp.kt' && grep -q 'QuietEffect.shared' '$MAIN/BedtimeApp.kt'"
check man "strings.xml has quiet_unreachable" bash -c "grep -q 'name=\"quiet_unreachable\"' '$STR'"
check man "TAG_QUIET_NOTE is \"quietNote\"" bash -c "grep -q 'const val TAG_QUIET_NOTE = \"quietNote\"' '$MAIN/MainActivity.kt'"

# ================================================================= unit
section "unit: ./gradlew testDebugUnitTest (QuietGainTest)"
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

# ================================================================= scope (git)
section "scope: earlier stories' tests and scripts unchanged against ${BASE_REF:-(no BASE_REF)}"
if [[ -z "$BASE_REF" ]]; then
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
    rm -rf "$SRC/app/build/outputs/androidTest-results"
    if gradle connectedDebugAndroidTest --warning-mode all >"$LOGDIR/connected.log" 2>&1; then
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
    # The real DynamicsProcessing smoke test: may skip on an image that cannot create the effect.
    smoke="$APP_ID.$QE#realDynamicsSink_openSetReadClose"
    out="$(junit_passed "$RES" "$smoke" 2>&1)"
    case "$out" in
        passed)  pass b "real session-0 DynamicsProcessing opened, set, read back and released on $AVD" ;;
        skipped) info "real-effect smoke test SKIPPED on $AVD (the emulator could not open a session-0 DynamicsProcessing); only the fake-sink tests ran" ;;
        *)       fail b "real-effect smoke test did not fail ($out)" ;;
    esac
fi

# ================================================================= scope regression
section "scope regression: verify-dimming.sh, verify-levels.sh, verify-controlbox.sh (each runs the earlier scripts)"
for child in verify-controlbox.sh verify-levels.sh verify-dimming.sh; do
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
