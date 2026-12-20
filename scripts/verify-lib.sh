#!/usr/bin/env bash
# Shared helpers for the acceptance scripts (verify-skeleton.sh, verify-service.sh).
# Source it after setting: CRITERIA (array), CLEAN_CLONE, DEVICE, KEEP_WORK, REPO, WORK, LOGDIR.
# Defines PASS/FAIL bookkeeping, cleanup (shuts down an emulator it started), the JDK 25 /
# Android SDK environment, SRC (clean clone of HEAD or the working tree), gradle, tracked,
# junit_ok, ensure_emulator, print_summary and the device helpers adbs, svc_running,
# svc_foreground, wait_until and instr_ok.

AVD="${AVD:-Medium_Phone_API_37.0}"
APP_ID="${APP_ID:-theawesomes.bedtime}"
JDK25_DEFAULT="${JDK25_DEFAULT:-/usr/lib/jvm/java-25-openjdk-amd64}"
BOOT_TIMEOUT="${BOOT_TIMEOUT:-300}"

# ---------------------------------------------------------------- result bookkeeping
declare -A CRIT_FAILS CRIT_CHECKS
for c in "${CRITERIA[@]}"; do CRIT_FAILS[$c]=0; CRIT_CHECKS[$c]=0; done

pass() { CRIT_CHECKS[$1]=$(( CRIT_CHECKS[$1] + 1 )); printf '  PASS (%s) %s\n' "$1" "$2"; }
fail() { CRIT_CHECKS[$1]=$(( CRIT_CHECKS[$1] + 1 )); CRIT_FAILS[$1]=$(( CRIT_FAILS[$1] + 1 )); printf '  FAIL (%s) %s\n' "$1" "$2"; }
info() { printf '  INFO %s\n' "$1"; }
section() { printf '\n== %s\n' "$1"; }
# check <crit> <description> <command...>: PASS if the command succeeds
check() { local c="$1" d="$2"; shift 2; if "$@" >/dev/null 2>&1; then pass "$c" "$d"; else fail "$c" "$d"; fi; }

# ---------------------------------------------------------------- cleanup
STARTED_EMU=0
EMU_PID=""
SERIAL=""
cleanup() {
    if [[ "$STARTED_EMU" == 1 ]]; then
        echo "Stopping the emulator started by this script ($SERIAL)"
        "$ADB" -s "$SERIAL" emu kill >/dev/null 2>&1 || true
        for _ in $(seq 1 30); do kill -0 "$EMU_PID" 2>/dev/null || break; sleep 1; done
        kill "$EMU_PID" 2>/dev/null || true
    fi
    if [[ "$KEEP_WORK" == 1 ]]; then
        echo "Work dir kept: $WORK"
    else
        # Keep the logs, drop clones and build output.
        local keep; keep="$(mktemp -d -t "$(basename "$0" .sh)-logs.XXXXXX")"
        cp -r "$LOGDIR"/. "$keep"/ 2>/dev/null || true
        rm -rf "$WORK"
        echo "Logs: $keep"
    fi
}
trap cleanup EXIT
trap 'exit 130' INT TERM

# ---------------------------------------------------------------- environment
java_major() { "$1/bin/java" -version 2>&1 | sed -nE '1s/.*version "([0-9]+).*/\1/p'; }
if [[ -n "${JAVA_HOME:-}" && -x "$JAVA_HOME/bin/java" && "$(java_major "$JAVA_HOME")" == 25 ]]; then
    :
else
    export JAVA_HOME="$JDK25_DEFAULT"
fi
export PATH="$JAVA_HOME/bin:$PATH"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
ADB="$ANDROID_HOME/platform-tools/adb"
EMULATOR="$ANDROID_HOME/emulator/emulator"
BUILD_TOOLS="$(ls -1d "$ANDROID_HOME"/build-tools/*/ 2>/dev/null | sort -V | tail -1)"
AAPT2="${BUILD_TOOLS%/}/aapt2"

section "Environment"
COMMIT="$(git -C "$REPO" rev-parse HEAD 2>/dev/null || echo unknown)"
echo "  Repository:   $REPO"
echo "  Commit:       $COMMIT ($(git -C "$REPO" log -1 --format=%s 2>/dev/null))"
if [[ -n "$(git -C "$REPO" status --porcelain --untracked-files=no 2>/dev/null)" && "$CLEAN_CLONE" == 1 ]]; then
    echo "  NOTE: the working tree has uncommitted changes; they are NOT part of the clean clone."
fi
echo "  JAVA_HOME:    $JAVA_HOME (java $(java_major "$JAVA_HOME"))"
echo "  ANDROID_HOME: $ANDROID_HOME"
echo "  aapt2:        $AAPT2"
echo "  Logs:         $LOGDIR"

# ---------------------------------------------------------------- source tree
if [[ "$CLEAN_CLONE" == 1 ]]; then
    SRC="$WORK/clone"
    git clone -q --no-local "$REPO" "$SRC" || { echo "git clone failed" >&2; exit 1; }
    echo "  Build dir:    $SRC (clean clone of $COMMIT)"
else
    SRC="$REPO"
    echo "  Build dir:    $SRC (working tree)"
fi

gradle() { (cd "$SRC" && ./gradlew "$@"); }

# Shared options for running the acceptance scripts together (see scripts/verify-all.sh):
#   VERIFY_NO_CHILDREN=1     do not run the child scripts (verify-service/skeleton/controlbox/levels/
#                            dimming); a criterion that only the children would check is then
#                            reported as skipped instead of failing with "no checks ran".
#   VERIFY_REUSE_CONNECTED=1 do not run ./gradlew connectedDebugAndroidTest again: reuse the results
#                            of the one full run that verify-all.sh did in this same $SRC (marked by
#                            $SRC/.verify-shared-connected-ok, results saved in $SRC/.verify-shared-androidTest-results
#                            and restored to app/build/outputs/androidTest-results). The scripts parse the same XML.
#   VERIFY_ALL_TESTS=1       a standalone script run executes the whole instrumented suite instead of
#                            only the classes it checks (verify-all.sh does the full run itself).
# Unset (the default), a script runs only its own story's instrumented classes.
NO_CHILDREN="${VERIFY_NO_CHILDREN:-0}"
SHARED_OK="$SRC/.verify-shared-connected-ok"
SHARED_RES="$SRC/.verify-shared-androidTest-results"   # copy of the full run's result XML
# connected_run <logfile>: ./gradlew connectedDebugAndroidTest, or its shared results (see above).
connected_run() {
    if [[ "${VERIFY_REUSE_CONNECTED:-0}" == 1 ]]; then
        # Every script deletes app/build/outputs/androidTest-results just before its own gradle run,
        # so restore the saved copy of the shared run's results instead of relying on that directory.
        if [[ -f "$SHARED_OK" && -d "$SHARED_RES" ]]; then
            rm -rf "$SRC/app/build/outputs/androidTest-results"
            mkdir -p "$SRC/app/build/outputs"
            cp -r "$SHARED_RES" "$SRC/app/build/outputs/androidTest-results"
            echo "reused the shared full connected run in $SRC" >"$1"; return 0
        fi
        echo "VERIFY_REUSE_CONNECTED=1 but no successful shared connected run in $SRC" >"$1"; return 1
    fi
    local classes; classes="$(connected_classes)"
    if [[ -n "$classes" && "${VERIFY_ALL_TESTS:-0}" != 1 ]]; then
        echo "running only this story's instrumented classes: $classes" >"$1"
        gradle connectedDebugAndroidTest --warning-mode all \
            "-Pandroid.testInstrumentationRunnerArguments.class=$classes" >>"$1" 2>&1
    else
        gradle connectedDebugAndroidTest --warning-mode all >"$1" 2>&1
    fi
}
# connected_classes: comma-separated fully qualified classes the calling script checks, taken from
# its CONNECTED map ("Class#method" values) plus its EXTRA_CONNECTED_CLASSES array. Empty when the
# script declares none (then the whole suite runs). A standalone script run executes only these;
# VERIFY_ALL_TESTS=1 forces the full suite.
connected_classes() {
    {
        if declare -p CONNECTED >/dev/null 2>&1; then
            local v; for v in "${CONNECTED[@]}"; do printf '%s\n' $v; done
        fi
        local e; for e in ${EXTRA_CONNECTED_CLASSES[@]+"${EXTRA_CONNECTED_CLASSES[@]}"}; do printf '%s\n' "$e"; done
    } | sed 's/#.*//' | grep -v '^$' | sed "s/^\([A-Z]\)/$APP_ID.\1/" | sort -u | paste -sd, -
}
tracked() { git -C "$SRC" ls-files --error-unmatch -- "$1"; }

# Parses JUnit XML results under $1. OK when:
#   - at least $2 tests actually RAN (skipped tests do not count),
#   - no test failed or errored,
#   - every required test in $3.. ("pkg.Class#method", or "pkg.Class" meaning at least one
#     test of that class) is present and PASSED (a skipped test is not passed).
junit_ok() {
    python3 -I - "$@" <<'PY'
import glob, sys, xml.etree.ElementTree as ET
root, minimum = sys.argv[1], int(sys.argv[2])
need = sys.argv[3:]
ran = skipped = bad = 0
passed, classes = set(), set()
for f in glob.glob(root + "/**/*.xml", recursive=True):
    try:
        t = ET.parse(f).getroot()
    except ET.ParseError:
        continue
    for case in t.iter("testcase"):
        cls, name = case.get("classname"), case.get("name")
        classes.add(cls)
        if case.find("skipped") is not None:
            skipped += 1
            print("skipped:", f"{cls}#{name}")
            continue
        ran += 1
        if case.find("failure") is not None or case.find("error") is not None:
            bad += 1
            print("failed:", f"{cls}#{name}")
            continue
        passed.add(cls)
        passed.add(f"{cls}#{name}")
not_passed = [n for n in need if n not in passed]
print(f"ran={ran} skipped={skipped} failed={bad} classes={sorted(classes)}"
      + (f" not-passed={not_passed}" if not_passed else ""))
sys.exit(0 if ran >= minimum and bad == 0 and not not_passed else 1)
PY
}

# junit_passed <results-dir> <pkg.Class#method>: OK when that test is present in the JUnit XML
# results, ran (not skipped) and passed, whatever other tests did. Prints its status.
junit_passed() {
    python3 -I - "$@" <<'PY'
import glob, sys, xml.etree.ElementTree as ET
root, want = sys.argv[1], sys.argv[2]
status = "missing"
for f in glob.glob(root + "/**/*.xml", recursive=True):
    try:
        t = ET.parse(f).getroot()
    except ET.ParseError:
        continue
    for case in t.iter("testcase"):
        if f"{case.get('classname')}#{case.get('name')}" != want:
            continue
        if case.find("skipped") is not None:
            status = "skipped"
        elif case.find("failure") is not None or case.find("error") is not None:
            el = case.find("failure") if case.find("failure") is not None else case.find("error")
            msg = (el.get("message") or el.text or "").strip().splitlines()
            status = "failed: " + msg[0][:160] if msg else "failed"
        else:
            status = "passed"
print(status)
sys.exit(0 if status == "passed" else 1)
PY
}

ensure_emulator() {
    [[ -x "$ADB" && -x "$EMULATOR" ]] || { echo "adb or emulator missing under $ANDROID_HOME"; return 1; }
    "$ADB" start-server >/dev/null 2>&1
    local s name
    for s in $("$ADB" devices | awk '$1 ~ /^emulator-[0-9]+$/ && $2 == "device" {print $1}'); do
        name="$("$ADB" -s "$s" emu avd name 2>/dev/null | head -1 | tr -d '\r')"
        if [[ "$name" == "$AVD" ]]; then
            SERIAL="$s"; echo "reusing running $AVD at $SERIAL"; return 0
        fi
    done
    "$EMULATOR" -list-avds 2>/dev/null | grep -qx "$AVD" || { echo "AVD $AVD does not exist"; return 1; }
    local port=5554 used
    used="$("$ADB" devices | awk '{print $1}')"
    while grep -qx "emulator-$port" <<<"$used" || ss -ltn 2>/dev/null | grep -q ":$port "; do
        port=$(( port + 2 )); (( port > 5682 )) && { echo "no free emulator port"; return 1; }
    done
    SERIAL="emulator-$port"
    echo "booting $AVD headless as $SERIAL (timeout ${BOOT_TIMEOUT}s)"
    "$EMULATOR" -avd "$AVD" -port "$port" -no-window -no-audio -no-boot-anim -no-snapshot-save \
        >"$LOGDIR/emulator.log" 2>&1 &
    EMU_PID=$!
    STARTED_EMU=1
    local deadline=$(( SECONDS + BOOT_TIMEOUT ))
    while (( SECONDS < deadline )); do
        kill -0 "$EMU_PID" 2>/dev/null || { echo "emulator exited (see $LOGDIR/emulator.log)"; return 1; }
        if [[ "$("$ADB" -s "$SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == 1 ]] \
           && "$ADB" -s "$SERIAL" shell pm path android >/dev/null 2>&1; then
            echo "booted after $(( BOOT_TIMEOUT - (deadline - SECONDS) ))s"; return 0
        fi
        sleep 3
    done
    echo "boot timed out after ${BOOT_TIMEOUT}s"
    return 1
}

# Prints one line per criterion and exits 0 only if every criterion passed.
print_summary() {
    section "Summary for commit $COMMIT"
    FAILED=0
    for c in "${CRITERIA[@]}"; do
        if (( CRIT_CHECKS[$c] == 0 )) && [[ "$NO_CHILDREN" == 1 ]]; then
            printf '  (%s) SKIPPED  checked only by the child scripts (VERIFY_NO_CHILDREN=1)\n' "$c"
        elif (( CRIT_CHECKS[$c] == 0 )); then
            printf '  (%s) FAIL  no checks ran\n' "$c"; FAILED=1
        elif (( CRIT_FAILS[$c] > 0 )); then
            printf '  (%s) FAIL  %d of %d checks failed\n' "$c" "${CRIT_FAILS[$c]}" "${CRIT_CHECKS[$c]}"; FAILED=1
        else
            printf '  (%s) PASS  %d checks\n' "$c" "${CRIT_CHECKS[$c]}"
        fi
    done
    if (( FAILED )); then echo "RESULT: FAIL"; exit 1; fi
    echo "RESULT: PASS"
    exit 0
}

# ---------------------------------------------------------------- device helpers
adbs() { "$ADB" shell "$@" 2>/dev/null | tr -d '\r'; }
svc_running() { adbs dumpsys activity services "$APP_ID/.BedtimeService" | grep -q 'ServiceRecord{'; }
svc_foreground() { adbs dumpsys activity services "$APP_ID/.BedtimeService" | grep -q 'isForeground=true'; }
# wait_until <seconds> <command...>: true as soon as the command succeeds, else its last result.
wait_until() { local t="$1"; shift; local end=$(( SECONDS + t )); while (( SECONDS < end )); do "$@" && return 0; sleep 1; done; "$@"; }

# Parses `am instrument -w -r` output: OK when at least one test ran, every test's final
# INSTRUMENTATION_STATUS_CODE is 0 (-4 assumption failure/skip, -3 ignored, -2 failure,
# -1 error are not), and there is no FAILURES summary. The "OK (n tests)" line is NOT trusted.
instr_ok() {
    python3 -I - "$1" <<'PY'
import re, sys
text = open(sys.argv[1], errors="replace").read()
codes = [int(c) for c in re.findall(r"^INSTRUMENTATION_STATUS_CODE: (-?\d+)", text, re.M)]
finals = [c for c in codes if c != 1]          # 1 = test started
print(f"tests={len(finals)} codes={finals}")
sys.exit(0 if finals and all(c == 0 for c in finals) and "FAILURES" not in text
         and "INSTRUMENTATION_CODE: -1" in text else 1)
PY
}
