#!/usr/bin/env bash
# Runs every acceptance script once, sharing one clone, one build, one emulator and ONE full
# instrumented test run. Replaces running verify-quiet.sh (or verify-dimming.sh, ...) with their
# nested child scripts, which reran the whole earlier suite about sixteen times (hours).
#
#   1. one clean clone of HEAD (or the working tree with --no-clean-clone), one headless emulator
#      Medium_Phone_API_37.0 (never a physical device), one assembleDebug + assembleDebugAndroidTest;
#   2. ONE full ./gradlew connectedDebugAndroidTest; on success it leaves $SRC/.verify-shared-connected-ok;
#   3. each script runs once, in this order, from the clone with --no-clean-clone and
#        VERIFY_NO_CHILDREN=1      (it does not run the other scripts again)
#        VERIFY_REUSE_CONNECTED=1  (it reads the results of step 2 instead of running gradle again)
#      verify-skeleton, verify-service, verify-controlbox, verify-levels, verify-dimming, verify-quiet,
#      verify-accessibility.
#      Their own adb steps (fresh installs, pm clear, black-box end to end, unit tests, manifest
#      checks) still run. Their per-criterion lines are repeated below.
#
# Usage: scripts/verify-all.sh [--no-clean-clone] [--keep-work] [script ...]
#   script ...  run only these (names with or without "verify-" and ".sh", e.g. "quiet levels").
# Exits 0 only if the shared build and run succeeded and every script passed.
# Not run by this script (set them in the environment to check a story's own scope):
#   BASE_REF  is passed through unchanged to every script.

set -uo pipefail

CLEAN_CLONE=1
DEVICE=1
KEEP_WORK=0
WANT=()
for arg in "$@"; do
    case "$arg" in
        --no-clean-clone) CLEAN_CLONE=0 ;;
        --keep-work) KEEP_WORK=1 ;;
        -h|--help) awk 'NR>1 && $0 !~ /^#/{exit} NR>1 {print}' "$0"; exit 0 ;;
        -*) echo "unknown option: $arg" >&2; exit 2 ;;
        *) arg="${arg#verify-}"; WANT+=("${arg%.sh}") ;;
    esac
done
ARGS=(--no-clean-clone)
[[ "$KEEP_WORK" == 1 ]] && ARGS+=(--keep-work)

ALL=(skeleton service controlbox levels dimming quiet accessibility)
[[ ${#WANT[@]} -eq 0 ]] && WANT=("${ALL[@]}")
for w in "${WANT[@]}"; do
    [[ " ${ALL[*]} " == *" $w "* ]] || { echo "unknown script: $w (known: ${ALL[*]})" >&2; exit 2; }
done

REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
WORK="$(mktemp -d -t verify-all.XXXXXX)"
LOGDIR="$WORK/logs"
mkdir -p "$LOGDIR"
CRITERIA=(build emulator connected "${WANT[@]}")
# shellcheck source=scripts/verify-lib.sh
source "$REPO/scripts/verify-lib.sh"

# ================================================================= build
section "Build: assembleDebug, assembleDebugAndroidTest (once, shared)"
if gradle assembleDebug assembleDebugAndroidTest --warning-mode all >"$LOGDIR/assemble.log" 2>&1; then
    pass build "app and test APKs build"
else
    fail build "app and test APKs build (see $LOGDIR/assemble.log)"
    grep -E '^e: |error:' "$LOGDIR/assemble.log" | head -10 | sed 's/^/      /'
fi

# ================================================================= emulator
section "Device: emulator $AVD (once, shared)"
RAN_DEVICE=0
if ensure_emulator >"$LOGDIR/ensure-emulator.log" 2>&1; then
    sed 's/^/  /' "$LOGDIR/ensure-emulator.log"
    export ANDROID_SERIAL="$SERIAL"
    pass emulator "emulator $AVD is running and booted ($SERIAL)"
    RAN_DEVICE=1
else
    sed 's/^/  /' "$LOGDIR/ensure-emulator.log"
    fail emulator "emulator $AVD is running and booted"
fi

# ================================================================= one full connected run
section "./gradlew connectedDebugAndroidTest (once, shared by every script)"
rm -rf "$SRC/.verify-shared-connected-ok" "$SRC/.verify-shared-androidTest-results"
if [[ "$RAN_DEVICE" == 1 && "${CRIT_FAILS[build]}" == 0 ]]; then
    if gradle connectedDebugAndroidTest --warning-mode all >"$LOGDIR/connected.log" 2>&1; then
        cp -r "$SRC/app/build/outputs/androidTest-results" "$SRC/.verify-shared-androidTest-results" \
            && : >"$SRC/.verify-shared-connected-ok"
        pass connected "connectedDebugAndroidTest succeeded"
    else
        fail connected "connectedDebugAndroidTest FAILED (see $LOGDIR/connected.log)"
    fi
else
    fail connected "connectedDebugAndroidTest not run (no build or no emulator)"
fi

# ================================================================= the scripts, once each
for s in "${WANT[@]}"; do
    section "verify-$s.sh (VERIFY_NO_CHILDREN=1 VERIFY_REUSE_CONNECTED=1)"
    log="$LOGDIR/verify-$s.log"
    if [[ ! -f "$SRC/scripts/verify-$s.sh" ]]; then fail "$s" "verify-$s.sh exists"; continue; fi
    # Run the committed copy from the clone, so it uses the shared build and the running emulator.
    VERIFY_NO_CHILDREN=1 VERIFY_REUSE_CONNECTED=1 bash "$SRC/scripts/verify-$s.sh" "${ARGS[@]}" >"$log" 2>&1
    rc=$?
    result="$(grep -E '^RESULT: ' "$log" | tail -1)"
    if [[ "$rc" == 0 ]]; then pass "$s" "verify-$s.sh PASS ($result)"; else fail "$s" "verify-$s.sh PASS (exit $rc, ${result:-no RESULT line}; see $log)"; fi
    grep -E '^  \(.*\) (PASS|FAIL|SKIPPED)' "$log" | sed 's/^/      /'
done

print_summary
