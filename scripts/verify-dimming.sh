#!/usr/bin/env bash
# Automated acceptance check for story #126 "Dimming overlay".
#
# Prints one PASS/FAIL line per check and a summary per criterion (a)-(h), D9 (the level-1
# readability floor), pins (the two technical pins), man (static manifest/strings, D7), unit (the
# JVM policy tests) and scope (unchanged files + regression child scripts); exits 0 only if every
# criterion passes. Built on scripts/verify-lib.sh:
#   - (a)-(h), D9, pins: plain ./gradlew connectedDebugAndroidTest; every #126 instrumented test
#     must be present, run (not skipped) and passed (junit_passed per test);
#   - unit: ./gradlew testDebugUnitTest; DimmingPolicyTest's eight methods must run and pass and
#     no unit test may fail;
#   - man: the manifest declares DimmingService as an accessibility service and no longer
#     declares SYSTEM_ALERT_WINDOW (D7); strings.xml drops the overlay strings and adds the
#     pinned accessibility ones;
#   - scope: #122-#125 test files and scripts unchanged against BASE_REF except the files D7
#     changes (listed explicitly below), and scripts/verify-controlbox.sh (which runs
#     verify-service.sh and verify-skeleton.sh) plus scripts/verify-levels.sh PASS as children
#     (run with BASE_REF blanked: their own scope checks are hardcoded for their own story and
#     would flag #126's D7 changes, so only their build + device criteria are exercised here).
#
# Usage: scripts/verify-dimming.sh [--no-clean-clone] [--no-device] [--keep-work]
#   (same options and environment as scripts/verify-skeleton.sh). Set BASE_REF to the commit
#   #126 started from to also run the (scope) unchanged-file checks, here and in the children;
#   they only make sense on #126's own branch, so without BASE_REF they are skipped.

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
WORK="$(mktemp -d -t verify-dimming.XXXXXX)"
LOGDIR="$WORK/logs"
mkdir -p "$LOGDIR"
CRITERIA=(a b c d e f g h d9 pins man unit scope)
# shellcheck source=scripts/verify-lib.sh
source "$REPO/scripts/verify-lib.sh"

TEST_PKG="$APP_ID.test"
RUNNER="$TEST_PKG/androidx.test.runner.AndroidJUnitRunner"
BASE_REF="${BASE_REF:-}"

declare -A CONNECTED=(
    [a]="DimmingPixelsTest#level10_bedtimeOn_drawsNoOverlay_pixelsUnchanged"
    [b]="DimmingPixelsTest#allTenLevels_dimToExpectedPixels_monotonicallyDarker"
    [c]="DimmingPixelsTest#coverage_launcher_portrait_appAreaAndBarsDimmed DimmingPixelsTest#coverage_launcher_landscape_appAreaAndBarsDimmed DimmingPixelsTest#coverage_fullScreenApp_immersive_wholeScreenDimmed DimmingPixelsTest#coverage_fullScreenApp_landscape_wholeScreenDimmed DimmingPixelsTest#fullScreenApp_barsHiddenThenShown_portrait_barsDimmedWhenShown DimmingPixelsTest#fullScreenApp_barsHiddenThenShown_landscape_barsDimmedWhenShown"
    [d]="DimmingBehaviourTest#level1_tapsAndTypingReachTheApp_underneath DimmingBehaviourTest#level3_swipeFromStatusBar_opensNotificationShade_throughTheOverlay"
    [e]="DimmingBehaviourTest#sliderChange_newDarknessVisibleWithinBand"
    [f]="DimmingBehaviourTest#stop_removesOverlay_andNothingDrawsAgain_evenIfServiceStillEnabled"
    [g]="AccessibilityPermissionTest#withoutAccessibility_explains_offersSettings_doesNotStart_thenStartsAfterGrant"
    [h]="AccessibilityPermissionTest#revokeWhileRunning_noCrash_serviceSurvives_explainsOnNextOpen_regantResumes"
    [d9]="DimmingPixelsTest#level1_cardDimmed_butLightContentStaysDistinguishable"
    [pins]="DimmingBehaviourTest#serviceEnabled_butBedtimeOff_drawsNothing"
)
UNIT_TESTS=(
    alpha_level10IsNoOverlay_level1Is90PercentBlack
    alpha_everyLevel_isOneTenthPerLevel
    alpha_isMonotonicallyDarkerAsTheLevelDrops
    alpha_outOfRange_isClampedTo1to10LikeLevels
    enabledService_matchedByShortForm_aloneOrInAList
    enabledService_fullFormMatchesTheShortForm
    enabledService_nullEmptyOrOtherServiceIsFalse
    enabledService_similarNamesDoNotMatch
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
    for c in a b c d e f g h d9 pins unit; do fail "$c" "app and test APKs build (see $LOGDIR/assemble.log)"; done
    grep -E '^e: |error:' "$LOGDIR/assemble.log" | head -10 | sed 's/^/      /'
fi

# ================================================================= man (static, D7)
section "man: manifest and strings (D7: the accessibility service replaces the overlay gate)"
MAN="$SRC/app/src/main/AndroidManifest.xml"
STR="$SRC/app/src/main/res/values/strings.xml"
check man "the manifest declares DimmingService as an accessibility service (BIND_ACCESSIBILITY_SERVICE + meta-data)" \
    python3 -I - "$MAN" <<'PY'
import sys, xml.etree.ElementTree as ET
NS = "{http://schemas.android.com/apk/res/android}"
root = ET.parse(sys.argv[1]).getroot()
svc = next((s for s in root.iter("service") if s.get(NS + "name", "").endswith("DimmingService")), None)
assert svc is not None, "no service whose name ends with DimmingService"
assert svc.get(NS + "permission") == "android.permission.BIND_ACCESSIBILITY_SERVICE", svc.get(NS + "permission")
assert any(m.get(NS + "name") == "android.accessibilityservice" for m in svc.findall("meta-data")), "no android.accessibilityservice meta-data"
PY
check man "the manifest no longer declares SYSTEM_ALERT_WINDOW (D7)" \
    bash -c "! grep -q 'SYSTEM_ALERT_WINDOW' '$MAN'"
check man "strings.xml drops the overlay strings (D7)" \
    bash -c "! grep -qE 'overlay_permission_explanation|open_overlay_settings' '$STR'"
check man "strings.xml adds the pinned accessibility strings" \
    bash -c "grep -q 'accessibility_permission_explanation' '$STR' && grep -q 'open_accessibility_settings' '$STR'"

# ================================================================= unit
section "unit: ./gradlew testDebugUnitTest (DimmingPolicyTest pins decisions 4 and 5)"
if gradle testDebugUnitTest --warning-mode all >"$LOGDIR/unit.log" 2>&1; then
    info "testDebugUnitTest succeeded"
else
    info "testDebugUnitTest FAILED or had failures (see $LOGDIR/unit.log)"
fi
URES="$SRC/app/build/test-results/testDebugUnitTest"
if [[ -d "$URES" ]]; then
    out="$(junit_ok "$URES" "${#UNIT_TESTS[@]}" ${UNIT_TESTS[@]/#/$APP_ID.DimmingPolicyTest#} 2>&1)"
    if [[ $? == 0 ]]; then pass unit "DimmingPolicyTest: all ${#UNIT_TESTS[@]} methods ran and passed, no unit test failed ($out)"
    else fail unit "DimmingPolicyTest: all ${#UNIT_TESTS[@]} methods ran and passed, no unit test failed ($out)"; fi
else
    fail unit "unit test results exist under $URES"
fi

# ================================================================= scope (git, no device needed)
section "scope: #122-#125 files unchanged against ${BASE_REF:-(no BASE_REF)} (D7 exceptions listed)"
if [[ -z "$BASE_REF" ]]; then
    info "skipped: no BASE_REF (set it to the commit #126 started from to check #126's scope)"
elif git -C "$REPO" rev-parse --verify -q "$BASE_REF^{commit}" >/dev/null; then
    # The shared library and #122's script: no reason for #126 to change them.
    for f in scripts/verify-lib.sh scripts/verify-skeleton.sh; do
        check scope "$f unchanged" git -C "$REPO" diff --quiet "$BASE_REF" "$COMMIT" -- "$f"
    done
    # Existing test files: none modified, deleted or renamed, except the files D7 changes. New
    # files are fine (#126's own tests and Dimming.kt are new or already stubbed).
    changed="$(git -C "$REPO" diff --name-only --diff-filter=MDRT "$BASE_REF" "$COMMIT" -- app/src/androidTest app/src/test \
        | grep -vE '^app/src/androidTest/java/theawesomes/bedtime/(OverlayPermissionTest|SplashTest|ControlBoxComposableTest|BedtimeTestSupport|FirstOpenNotificationTest|ControlBoxFreshInstallTest|ControlBoxSupport|FullScreenTestActivity|ControlBoxTest)\.kt$')"
    if [[ -z "$changed" ]]; then
        pass scope "existing test files unchanged (except the nine D7/support files listed in the script)"
    else
        fail scope "existing test files unchanged (except the nine D7/support files listed in the script); changed: $(tr '\n' ' ' <<<"$changed")"
    fi
    # The D7 exceptions, spelled out so the summary shows what is allowed to change and why:
    info "D7 may change: OverlayPermissionTest.kt (the overlay flow is replaced), SplashTest.kt (the withoutOverlay test), ControlBoxComposableTest.kt (the NeedOverlay state), BedtimeTestSupport.kt (setOverlayAllowed), FirstOpenNotificationTest.kt + ControlBoxFreshInstallTest.kt (first-open order and fresh-install steps), ControlBoxSupport.kt + FullScreenTestActivity.kt (test support #126's design extended), ControlBoxTest.kt (assertMagentaAroundCard expects the test app dimmed to the current Dimming level, now that the #126 overlay really draws), verify-service.sh + verify-controlbox.sh + verify-levels.sh (appops overlay lines and test lists)"
else
    fail scope "base ref $BASE_REF does not resolve (set BASE_REF to the commit #126 started from)"
fi

# ================================================================= device
section "Device: emulator $AVD"
DEVICE_OK=0
if [[ "$DEVICE" == 0 ]]; then
    for c in a b c d e f g h d9 pins; do fail "$c" "device steps not run (--no-device)"; done
elif ensure_emulator >"$LOGDIR/ensure-emulator.log" 2>&1; then
    sed 's/^/  /' "$LOGDIR/ensure-emulator.log"
    export ANDROID_SERIAL="$SERIAL"
    DEVICE_OK=1
else
    sed 's/^/  /' "$LOGDIR/ensure-emulator.log"
    for c in a b c d e f g h d9 pins; do fail "$c" "emulator $AVD is running and booted"; done
fi
[[ "$BUILD_OK" == 1 ]] || DEVICE_OK=0

if [[ "$DEVICE_OK" == 1 ]]; then
    "$ADB" shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1
    "$ADB" shell wm dismiss-keyguard >/dev/null 2>&1

    # ------------------------------------------------------------- plain run
    section "(a)-(h)(d9)(pins) ./gradlew connectedDebugAndroidTest"
    rm -rf "$SRC/app/build/outputs/androidTest-results"
    if connected_run "$LOGDIR/connected.log"; then
        info "connectedDebugAndroidTest succeeded"
    else
        info "connectedDebugAndroidTest FAILED (see $LOGDIR/connected.log)"
    fi
    RES="$SRC/app/build/outputs/androidTest-results/connected"
    for c in a b c d e f g h d9 pins; do
        for t in ${CONNECTED[$c]}; do
            out="$(junit_passed "$RES" "$APP_ID.$t" 2>&1)"
            if [[ "$out" == passed ]]; then pass "$c" "$t passed"; else fail "$c" "$t passed, not skipped ($out)"; fi
        done
    done
fi

# ================================================================= scope regression
section "scope regression: verify-controlbox.sh (runs verify-service.sh and verify-skeleton.sh) and verify-levels.sh"
for child in verify-controlbox.sh verify-levels.sh; do
    [[ "$NO_CHILDREN" == 1 ]] && { info "$child skipped (VERIFY_NO_CHILDREN=1)"; continue; }
    log="$LOGDIR/$child.log"
    if [[ -f "$SRC/scripts/$child" ]]; then
        # The children run from SRC. BASE_REF is deliberately blanked: each child's own (scope)
        # checks were written for its own story and hardcode that story's exception list, so they
        # would flag #126's legitimate D7 changes (verify-service.sh, OverlayPermissionTest.kt,
        # FirstOpenNotificationTest.kt, ...) as out-of-scope and fail for the wrong reason. With
        # BASE_REF blank those scope checks are skipped; this section still verifies the children's
        # build + device criteria (behavioural regression for #123-#125), and the (scope) section
        # above checks #126's own scope against the D7 exception list.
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

# ================================================================= summary
print_summary