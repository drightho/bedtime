#!/usr/bin/env bash
# Automated acceptance check for story #124 "Control box with Dimming and Quiet sliders".
#
# Prints one PASS/FAIL line per check and a summary per criterion (a)-(h); exits 0 only if
# every criterion passes. Built on scripts/verify-lib.sh, like verify-service.sh:
#   - JVM: LevelsTest (clamping, (c));
#   - static: the string resources `dimming` = "Dimming" and `quiet` = "Quiet" ((b));
#   - device: ./gradlew connectedDebugAndroidTest, each named #124 test must be present, run
#     (not skipped) and passed; then ControlBoxFreshInstallTest on a FRESH install without -g
#     (the refused-notifications warning inside the card, (b));
#   - (h): scripts/verify-service.sh and scripts/verify-skeleton.sh, unchanged, run as child
#     scripts with the same options AFTER this script's own device checks (verify-service.sh
#     uninstalls and reinstalls the app); their files and #122/#123's tests must be unchanged.
#
# Usage: scripts/verify-controlbox.sh [--no-clean-clone] [--no-device] [--keep-work]
#   (same options and environment as scripts/verify-skeleton.sh; BASE_REF, default main, is
#    the ref against which #122/#123's tests and scripts must be unchanged)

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
        -h|--help) sed -n '2,19p' "$0"; exit 0 ;;
        *) echo "unknown option: $arg" >&2; exit 2 ;;
    esac
done

REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
WORK="$(mktemp -d -t verify-controlbox.XXXXXX)"
LOGDIR="$WORK/logs"
mkdir -p "$LOGDIR"
CRITERIA=(a b c d e f g h)
# shellcheck source=scripts/verify-lib.sh
source "$REPO/scripts/verify-lib.sh"

TEST_PKG="$APP_ID.test"
RUNNER="$TEST_PKG/androidx.test.runner.AndroidJUnitRunner"
BASE_REF="${BASE_REF:-main}"

# Instrumented tests that must pass in connectedDebugAndroidTest, per criterion.
declare -A CONNECTED=(
    [a]="ControlBoxTest#launcherOpen_showsCentredCard_launcherVisibleAround ControlBoxTest#notificationOpen_overFullScreenApp_cardOverApp_appNotStopped ControlBoxTest#notificationOpen_afterHome_overFullScreenApp_showsLastLevels_appNotStopped"
    [b]="ControlBoxTest#onState_cardHoldsOnTextStop_andExactlyTwoLevelSliders ControlBoxTest#sliders_ltr_level1AtLeftEnd_level10AtRightEnd ControlBoxComposableTest#onState_twoLevelSliders_withLabelRows ControlBoxComposableTest#onState_notificationsOff_warningInsideCard ControlBoxComposableTest#explanationStates_insideCard_withoutSliders ControlBoxComposableTest#sliders_ltr_level1Left_level10Right ControlBoxComposableTest#sliders_rtl_level1Right_level10Left MainScreenTest#mainScreen_showsBedtimeIsOnAndStop"
    [c]="ControlBoxTest#dragDimming_publishesEveryLevel_whileFingerDown ControlBoxTest#dragQuiet_publishesEveryLevel_whileFingerDown ControlBoxTest#levels_clampTo1to10_onDevice"
    [d]="ControlBoxTest#tapOutside_closesCard_tapNotPassedToApp_bedtimeKeepsRunning ControlBoxTest#back_closesCard_bedtimeKeepsRunning"
    [e]="ControlBoxTest#reopenFromLauncher_afterClose_showsLastLevels ControlBoxTest#reopenFromNotification_afterClose_showsLastLevels ControlBoxTest#notificationOpen_afterHome_overFullScreenApp_showsLastLevels_appNotStopped ControlBoxTest#everyStart_resetsBothLevelsTo10 ControlBoxTest#notificationStop_thenLauncherOpen_resetsBothLevelsTo10 ControlBoxTest#launcherOpen_afterHome_showsLastLevels"
    [f]="ControlBoxTest#contrast_labelsNumbersThumbAndActiveTrack_atLeast7to1_atLevel10 ControlBoxComposableTest#labelRows_textAtLeast18sp"
    [g]="SplashTest#launcherOpen_firstStart_showsSplash_thenCard SplashTest#launcherOpen_afterCardClosed_whileRunning_showsSplash SplashTest#launcherOpen_afterStop_showsSplash SplashTest#launcherOpen_withoutOverlay_showsSplash_thenOverlayExplanation SplashTest#notificationTap_afterCardClosed_noSplash SplashTest#notificationTap_afterHome_noSplash SplashTest#launcherOpen_afterHome_cardAsItWas_noSplash"
)
# Fresh-install tests (run one per fresh install with -e bedtimeFreshInstall true): criteria.
FRESH_TESTS=(
    "ControlBoxFreshInstallTest#refusedNotifications_warningAndSlidersInsideCard:b"
)
# #122/#123 files that (h) requires to be unchanged.
UNCHANGED=(
    scripts/verify-service.sh scripts/verify-skeleton.sh
    app/src/androidTest/java/theawesomes/bedtime/BedtimeServiceTest.kt
    app/src/androidTest/java/theawesomes/bedtime/FirstOpenNotificationTest.kt
    app/src/androidTest/java/theawesomes/bedtime/MainScreenTest.kt
    app/src/androidTest/java/theawesomes/bedtime/OverlayPermissionTest.kt
    app/src/androidTest/java/theawesomes/bedtime/PackageNameInstrumentedTest.kt
    app/src/test/java/theawesomes/bedtime/NotificationPermissionPolicyTest.kt
    app/src/test/java/theawesomes/bedtime/SampleUnitTest.kt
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
    for c in a b c d e f g; do fail "$c" "app and test APKs build (see $LOGDIR/assemble.log)"; done
    grep -E '^e: |error:' "$LOGDIR/assemble.log" | head -10 | sed 's/^/      /'
fi

# ================================================================= JVM: (c) clamping
section "(c) JVM: Levels clamps to 1..10"
rm -rf "$SRC/app/build/test-results"
gradle test --warning-mode all >"$LOGDIR/test.log" 2>&1 || true
for t in dimming_isClampedTo1to10 quiet_isClampedTo1to10 dimmingAndQuiet_areIndependent; do
    out="$(junit_passed "$SRC/app/build/test-results" "$APP_ID.LevelsTest#$t" 2>&1)"
    if [[ "$out" == passed ]]; then pass c "LevelsTest#$t passed"; else fail c "LevelsTest#$t passed, not skipped ($out)"; fi
done

# ================================================================= static: (b) strings
section "(b) static: string resources dimming = \"Dimming\", quiet = \"Quiet\""
if [[ "$BUILD_OK" == 1 && -x "$AAPT2" ]]; then
    "$AAPT2" dump resources "$APK" >"$LOGDIR/resources.txt" 2>&1
    for pair in dimming:Dimming quiet:Quiet; do
        name="${pair%%:*}"; want="${pair#*:}"
        if grep -A1 -E "resource 0x[0-9a-f]+ string/$name\b" "$LOGDIR/resources.txt" | grep -q "\"$want\""; then
            pass b "string/$name = \"$want\""
        else
            fail b "string/$name = \"$want\" (see $LOGDIR/resources.txt)"
        fi
    done
else
    fail b "string resource checks (not run: no APK or no aapt2)"
fi

# ================================================================= (h) unchanged files
section "(h) #122/#123 scripts and tests unchanged against $BASE_REF"
if git -C "$REPO" rev-parse --verify -q "$BASE_REF^{commit}" >/dev/null; then
    for f in "${UNCHANGED[@]}"; do
        check h "$f unchanged against $BASE_REF" git -C "$REPO" diff --quiet "$BASE_REF" "$COMMIT" -- "$f"
    done
else
    fail h "base ref $BASE_REF exists (set BASE_REF)"
fi

# ================================================================= device
section "Device: emulator $AVD"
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

adbs() { "$ADB" shell "$@" 2>/dev/null | tr -d '\r'; }

# Parses `am instrument -w -r` output (see verify-service.sh): OK when at least one test ran and
# every test's final status code is 0 (a skip, -4 or -3, is not OK).
instr_ok() {
    python3 -I - "$1" <<'PY'
import re, sys
text = open(sys.argv[1], errors="replace").read()
codes = [int(c) for c in re.findall(r"^INSTRUMENTATION_STATUS_CODE: (-?\d+)", text, re.M)]
finals = [c for c in codes if c != 1]
print(f"tests={len(finals)} codes={finals}")
sys.exit(0 if finals and all(c == 0 for c in finals) and "FAILURES" not in text
         and "INSTRUMENTATION_CODE: -1" in text else 1)
PY
}

if [[ "$DEVICE_OK" == 1 ]]; then
    "$ADB" shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1
    "$ADB" shell wm dismiss-keyguard >/dev/null 2>&1

    # ------------------------------------------------------------- connected tests
    section "(a)-(g) ./gradlew connectedDebugAndroidTest"
    rm -rf "$SRC/app/build/outputs/androidTest-results"
    if gradle connectedDebugAndroidTest --warning-mode all >"$LOGDIR/connected.log" 2>&1; then
        info "connectedDebugAndroidTest succeeded"
    else
        info "connectedDebugAndroidTest FAILED (see $LOGDIR/connected.log)"
    fi
    RES="$SRC/app/build/outputs/androidTest-results/connected"
    for c in a b c d e f g; do
        for t in ${CONNECTED[$c]}; do
            out="$(junit_passed "$RES" "$APP_ID.$t" 2>&1)"
            if [[ "$out" == passed ]]; then pass "$c" "$t passed"; else fail "$c" "$t passed, not skipped ($out)"; fi
        done
    done
    # The plain run must be clean as a whole: verify-skeleton.sh's junit_ok rejects any failure.
    out="$(junit_ok "$RES" 1 2>&1 | tail -1)"
    if junit_ok "$RES" 1 >/dev/null 2>&1; then pass h "no test failed in the plain run ($out)"; else fail h "no test failed in the plain run ($out)"; fi

    # ------------------------------------------------------------- fresh install
    section "(b) refused notifications on a fresh install (no -g)"
    for entry in "${FRESH_TESTS[@]}"; do
        t="${entry%%:*}"; crits="${entry#*:}"; log="$LOGDIR/instr-${t#*#}.log"
        "$ADB" uninstall "$APP_ID" >/dev/null 2>&1
        "$ADB" uninstall "$TEST_PKG" >/dev/null 2>&1
        if "$ADB" install "$APK" >"$log.install" 2>&1 && "$ADB" install -r -t "$TEST_APK" >>"$log.install" 2>&1; then
            adbs am instrument -w -r -e class "$APP_ID.$t" -e bedtimeFreshInstall true "$RUNNER" >"$log"
            out="$(instr_ok "$log" 2>&1)"; rc=$?
        else
            out="install failed (see $log.install)"; rc=1
        fi
        for c in $crits; do
            if [[ "$rc" == 0 ]]; then pass "$c" "$t passed on a fresh install ($out)"; else fail "$c" "$t passed on a fresh install ($out; see $log)"; fi
        done
    done
    "$ADB" install -r -g "$APK" >/dev/null 2>&1
fi

# ================================================================= (h) regression scripts
section "(h) regression: scripts/verify-service.sh and scripts/verify-skeleton.sh (unchanged)"
for s in verify-service.sh verify-skeleton.sh; do
    log="$LOGDIR/${s%.sh}.log"
    if [[ ! -x "$SRC/scripts/$s" && ! -f "$SRC/scripts/$s" ]]; then
        fail h "$s exists"; continue
    fi
    # Run the committed copy (from SRC) with the same options; it reuses the running emulator.
    bash "$SRC/scripts/$s" "${ARGS[@]}" >"$log" 2>&1
    rc=$?
    result="$(grep -E '^RESULT: ' "$log" | tail -1)"
    if [[ "$rc" == 0 ]]; then pass h "$s PASS ($result)"; else fail h "$s PASS (exit $rc, ${result:-no RESULT line}; see $log)"; fi
    grep -E '^\s+\([a-z]\) (PASS|FAIL)' "$log" | sed "s/^/      $s /"
done

# ================================================================= summary
print_summary
