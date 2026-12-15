#!/usr/bin/env bash
# Automated acceptance check for story #122 "Project skeleton".
#
# Checks every acceptance criterion (a)-(g) and prints one PASS/FAIL line per check,
# then a summary per criterion. Exits 0 only if every criterion passes.
#
# By default it builds a clean clone of the committed HEAD (so uncommitted changes are
# NOT tested), and boots the emulator Medium_Phone_API_37.0 headless when it is not
# already running. An emulator started by this script is shut down on exit.
#
# Usage: scripts/verify-skeleton.sh [--no-clean-clone] [--no-device] [--keep-work]
#   --no-clean-clone  build in the working tree instead of a fresh clone of HEAD
#   --no-device       skip the device steps; (b), (f) and (g) are then reported as FAIL
#                     (not run), so the overall result is a failure
#   --keep-work       keep the temporary work dir (clones, build output)
#
# Environment:
#   JAVA_HOME      used if it is a JDK 25, else /usr/lib/jvm/java-25-openjdk-amd64
#   ANDROID_HOME   default ~/Android/Sdk (ANDROID_SDK_ROOT is set to the same)
#   BOOT_TIMEOUT   seconds to wait for sys.boot_completed (default 300)

set -uo pipefail

AVD="Medium_Phone_API_37.0"
APP_ID="theawesomes.bedtime"
MAIN_ACTIVITY="theawesomes.bedtime.MainActivity"
JDK25_DEFAULT="/usr/lib/jvm/java-25-openjdk-amd64"
BOOT_TIMEOUT="${BOOT_TIMEOUT:-300}"

CLEAN_CLONE=1
DEVICE=1
KEEP_WORK=0
for arg in "$@"; do
    case "$arg" in
        --no-clean-clone) CLEAN_CLONE=0 ;;
        --no-device) DEVICE=0 ;;
        --keep-work) KEEP_WORK=1 ;;
        -h|--help) sed -n '2,22p' "$0"; exit 0 ;;
        *) echo "unknown option: $arg" >&2; exit 2 ;;
    esac
done

REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
WORK="$(mktemp -d -t verify-skeleton.XXXXXX)"
LOGDIR="$WORK/logs"
mkdir -p "$LOGDIR"

# ---------------------------------------------------------------- result bookkeeping
CRITERIA=(a b c d e f g)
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
        local keep; keep="$(mktemp -d -t verify-skeleton-logs.XXXXXX)"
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
tracked() { git -C "$SRC" ls-files --error-unmatch -- "$1"; }

# ================================================================= (a) build
section "(a) ./gradlew assembleDebug builds app-debug.apk from a clean checkout on JDK 25"
for f in gradlew gradlew.bat gradle/wrapper/gradle-wrapper.jar gradle/wrapper/gradle-wrapper.properties gradle/libs.versions.toml; do
    check a "$f is committed" tracked "$f"
done
check a "gradlew is committed as executable (100755)" \
    bash -c "git -C '$SRC' ls-files -s -- gradlew | grep -q '^100755 '"
check a "the wrapper pins a Gradle 9.x distribution" \
    grep -Eq '^distributionUrl=.*/gradle-9\.[0-9]+(\.[0-9]+)*-(bin|all)\.zip[[:space:]]*$' "$SRC/gradle/wrapper/gradle-wrapper.properties"
check a "settings.gradle.kts includes the :app module" \
    grep -Eq 'include\(\s*"(:)?app"\s*\)' "$SRC/settings.gradle.kts"

# All plugin and library versions live in the catalog.
BUILD_SCRIPTS=("$SRC/build.gradle.kts" "$SRC/app/build.gradle.kts" "$SRC/settings.gradle.kts")
check a "no inline plugin versions (version \"...\") in the build scripts" \
    bash -c 'for f; do [[ -f $f ]] || exit 1; done; ! grep -nE "\bversion\s*(\(\s*)?\"" "$@"' _ "${BUILD_SCRIPTS[@]}"
check a "no inline group:name:version coordinates in the build scripts" \
    bash -c 'for f; do [[ -f $f ]] || exit 1; done; ! grep -nE "\"[A-Za-z0-9_.-]+:[A-Za-z0-9_.-]+:[0-9][^\"]*\"" "$@"' _ "${BUILD_SCRIPTS[@]}"
check a "android.suppressUnsupportedCompileSdk is not used" \
    bash -c "! grep -rn --include='*.properties' --include='*.gradle.kts' --include='*.gradle' suppressUnsupportedCompileSdk '$SRC' --exclude-dir=build --exclude-dir=.gradle"

APK=""
BUILD_OK=0
if [[ -x "$SRC/gradlew" ]]; then
    gradle --version >"$LOGDIR/gradle-version.log" 2>&1
    if grep -Eq '^Launcher JVM:\s+25(\.|\s)' "$LOGDIR/gradle-version.log" \
       && ! grep -E '^Daemon JVM:' "$LOGDIR/gradle-version.log" | grep -Eqi 'compatible with java ([0-9]|1[0-9]|2[0-4]|2[6-9]|[3-9][0-9])\b'; then
        pass a "Gradle runs on JVM 25 ($(grep -E '^Launcher JVM:' "$LOGDIR/gradle-version.log" | tr -s ' '))"
    else
        fail a "Gradle runs on JVM 25 (see $LOGDIR/gradle-version.log)"
    fi
    if gradle assembleDebug --warning-mode all --stacktrace >"$LOGDIR/assembleDebug.log" 2>&1; then
        pass a "./gradlew assembleDebug succeeds"
        BUILD_OK=1
    else
        fail a "./gradlew assembleDebug succeeds (see $LOGDIR/assembleDebug.log)"
        tail -20 "$LOGDIR/assembleDebug.log" | sed 's/^/      /'
    fi
    if grep -Eiq 'was tested up to compileSdk|recommend using a newer Android Gradle plugin|compileSdk.*(not been tested|unsupported)|unsupported.*SDK' "$LOGDIR/assembleDebug.log"; then
        fail a "the build does not warn that the SDK is unsupported:"
        grep -Ei 'was tested up to compileSdk|recommend using a newer Android Gradle plugin|compileSdk.*(not been tested|unsupported)|unsupported.*SDK' "$LOGDIR/assembleDebug.log" | head -5 | sed 's/^/      /'
    elif [[ "$BUILD_OK" == 1 ]]; then
        pass a "the build does not warn that the SDK is unsupported"
    else
        fail a "the build does not warn that the SDK is unsupported (build did not run)"
    fi
else
    fail a "./gradlew is present and executable (cannot run the build)"
fi
if [[ -f "$SRC/app/build/outputs/apk/debug/app-debug.apk" ]]; then
    APK="$SRC/app/build/outputs/apk/debug/app-debug.apk"
    pass a "app/build/outputs/apk/debug/app-debug.apk was built"
else
    fail a "app/build/outputs/apk/debug/app-debug.apk was built"
fi

# ================================================================= (c) JVM unit tests
section "(c) ./gradlew test passes at least one sample JVM unit test"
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
if [[ -x "$SRC/gradlew" ]]; then
    rm -rf "$SRC/app/build/test-results"
    if gradle test --warning-mode all >"$LOGDIR/test.log" 2>&1; then
        pass c "./gradlew test succeeds"
    else
        fail c "./gradlew test succeeds (see $LOGDIR/test.log)"
        tail -20 "$LOGDIR/test.log" | sed 's/^/      /'
    fi
    if out="$(junit_ok "$SRC/app/build/test-results" 1 2>&1)"; then
        pass c "at least one JVM unit test ran (not skipped) and none failed ($out)"
    else
        fail c "at least one JVM unit test ran (not skipped) and none failed ($out)"
    fi
else
    fail c "./gradlew test (not run: no gradlew)"
fi

# ================================================================= (d) SDK levels, bytecode
section "(d) compileSdk/targetSdk 37, minSdk 29, Java bytecode target 17"
if [[ -n "$APK" && -x "$AAPT2" ]]; then
    "$AAPT2" dump badging "$APK" >"$LOGDIR/badging.txt" 2>&1
    check d "badging: package name='$APP_ID'"        grep -Eq "^package: name='$APP_ID' " "$LOGDIR/badging.txt"
    check d "badging: compileSdkVersion='37'"        grep -Eq "^package: .* compileSdkVersion='37'" "$LOGDIR/badging.txt"
    check d "badging: targetSdkVersion 37"           grep -Eq "^targetSdkVersion:'37'$" "$LOGDIR/badging.txt"
    check d "badging: minSdkVersion 29"              grep -Eq "^(minSdkVersion|sdkVersion):'29'$" "$LOGDIR/badging.txt"
else
    fail d "APK badging (not run: no APK or no aapt2)"
fi
# Class file major version 61 == Java 17, for every compiled app class of the debug variant.
if [[ -d "$SRC/app/build" ]] && [[ -n "$(find "$SRC/app/build" -path '*debug*' -name MainActivity.class 2>/dev/null | head -1)" ]]; then
    if out="$(python3 -I - "$SRC/app/build" <<'PY'
import os, struct, sys
root = sys.argv[1]
classes, wrong = [], []
for d, _, files in os.walk(root):
    low = d.lower()
    if "debug" not in low or "unittest" in low or "androidtest" in low:
        continue
    if "theawesomes/bedtime" not in d.replace(os.sep, "/"):
        continue
    for f in files:
        if f.endswith(".class"):
            p = os.path.join(d, f)
            with open(p, "rb") as fh:
                head = fh.read(8)
            major = struct.unpack(">H", head[6:8])[0]
            classes.append(p)
            if major != 61:
                wrong.append(f"{os.path.relpath(p, root)} major={major}")
has_main = any(p.endswith("/MainActivity.class") for p in classes)
print(f"{len(classes)} classes checked" + ("; " + "; ".join(wrong[:5]) if wrong else ""))
sys.exit(0 if classes and has_main and not wrong else 1)
PY
)"; then
        pass d "app classes (incl. MainActivity) have class major version 61 / Java 17 ($out)"
    else
        fail d "app classes (incl. MainActivity) have class major version 61 / Java 17 ($out)"
    fi
else
    fail d "compiled MainActivity.class found under app/build (debug)"
fi

# ================================================================= (e) .gitignore
section "(e) .gitignore keeps build output, local.properties and IDE state out of git"
IGN="$WORK/ignore-check"
git clone -q --no-local "$REPO" "$IGN" 2>/dev/null
if [[ "$CLEAN_CLONE" == 0 ]]; then
    # Working-tree mode: test the working tree's .gitignore files, not only the committed ones.
    for g in .gitignore app/.gitignore; do
        [[ -f "$REPO/$g" ]] && mkdir -p "$IGN/$(dirname "$g")" && cp "$REPO/$g" "$IGN/$g"
    done
fi
check e ".gitignore is committed" tracked .gitignore
MUST_IGNORE=(build/dummy.txt app/build/dummy.txt .gradle/dummy.txt local.properties
             .idea/workspace.xml .idea/inner/dummy.xml .kotlin/dummy.txt captures/dummy.txt
             bedtime.iml app/app.iml)
for p in "${MUST_IGNORE[@]}"; do
    mkdir -p "$IGN/$(dirname "$p")" && echo dummy >"$IGN/$p"
done
UNTRACKED="$(git -C "$IGN" status --porcelain --untracked-files=all 2>/dev/null)"
for p in "${MUST_IGNORE[@]}"; do
    if git -C "$IGN" check-ignore -q -- "$p" && ! grep -Fq -- "$p" <<<"$UNTRACKED"; then
        pass e "ignored: $p"
    else
        fail e "ignored: $p"
    fi
done
for p in gradlew gradlew.bat gradle/wrapper/gradle-wrapper.jar gradle/wrapper/gradle-wrapper.properties gradle/libs.versions.toml; do
    if [[ -e "$IGN/$p" ]] && ! git -C "$IGN" check-ignore -q --no-index -- "$p"; then
        pass e "not ignored: $p"
    else
        fail e "not ignored: $p (missing or ignored)"
    fi
done
FORBIDDEN="$(git -C "$SRC" ls-files | grep -E '(^|/)(build|\.gradle|\.idea|\.kotlin|captures)/|(^|/)local\.properties$|\.iml$' || true)"
if [[ -z "$FORBIDDEN" ]]; then
    pass e "no build output, local.properties or IDE state is committed"
else
    fail e "no build output, local.properties or IDE state is committed: $(head -3 <<<"$FORBIDDEN" | tr '\n' ' ')"
fi

# ================================================================= (g) static Material 3 chain
section "(g) static: MainActivity -> setContent -> BedtimeTheme -> material3 MaterialTheme"
MAIN_SRC="$SRC/app/src/main"
MAIN_KT="$(find "$MAIN_SRC" -name MainActivity.kt 2>/dev/null | head -1)"
if [[ -n "$MAIN_KT" ]]; then
    pass g "MainActivity.kt exists (${MAIN_KT#$SRC/})"
    check g "MainActivity is in package $APP_ID"       grep -Eq "^package $APP_ID\s*$" "$MAIN_KT"
    check g "MainActivity extends ComponentActivity"   grep -Eq 'class\s+MainActivity\s*:\s*ComponentActivity\s*\(' "$MAIN_KT"
    check g "setContent wraps the content in BedtimeTheme" \
        perl -0777 -ne 'exit(/setContent\s*\{\s*BedtimeTheme\s*[({]/s ? 0 : 1)' "$MAIN_KT"
else
    fail g "MainActivity.kt exists under app/src/main"
fi
THEME_KT="$(grep -rlE 'fun\s+BedtimeTheme\s*\(' "$MAIN_SRC" 2>/dev/null | head -1)"
if [[ -n "$THEME_KT" ]]; then
    pass g "fun BedtimeTheme is defined (${THEME_KT#$SRC/})"
    check g "BedtimeTheme calls androidx.compose.material3.MaterialTheme" \
        bash -c "grep -Eq '^import androidx\.compose\.material3\.(MaterialTheme|\*)\s*$' '$THEME_KT' && grep -Eq '\bMaterialTheme\s*\(' '$THEME_KT'"
else
    fail g "fun BedtimeTheme is defined under app/src/main"
fi
check g "no Material 2 imports (androidx.compose.material.) in app/src" \
    bash -c "! grep -rnE 'import\s+androidx\.compose\.material\.' '$SRC/app/src'"
# The app depends on the material3 artifact through the catalog.
if out="$(python3 -I - "$SRC/gradle/libs.versions.toml" "$SRC/app/build.gradle.kts" <<'PY' 2>&1
import re, sys, tomllib
cat_path, build_path = sys.argv[1], sys.argv[2]
import os
for p in (cat_path, build_path):
    if not os.path.isfile(p):
        print(f"missing {os.path.basename(os.path.dirname(p))}/{os.path.basename(p)}"); sys.exit(1)
with open(cat_path, "rb") as f:
    cat = tomllib.load(f)
aliases = []
for alias, spec in cat.get("libraries", {}).items():
    if isinstance(spec, str):
        module = spec.rsplit(":", 1)[0] if spec.count(":") >= 2 else spec
    else:
        module = spec.get("module") or f"{spec.get('group')}:{spec.get('name')}"
    if module == "androidx.compose.material3:material3":
        aliases.append(alias)
if not aliases:
    print("no catalog library with module androidx.compose.material3:material3"); sys.exit(1)
build = open(build_path).read()
for a in aliases:
    acc = "libs." + re.sub(r"[-_]", ".", a)
    if re.search(r"\bimplementation\s*\(\s*" + re.escape(acc) + r"\s*\)", build):
        print(f"implementation({acc})"); sys.exit(0)
print(f"app/build.gradle.kts has no implementation(libs.<{'|'.join(aliases)}>)"); sys.exit(1)
PY
)"; then
    pass g "app depends on androidx.compose.material3:material3 from the catalog ($out)"
else
    fail g "app depends on androidx.compose.material3:material3 from the catalog ($out)"
fi

# ================================================================= device: (b), (f), (g)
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

section "Device: emulator $AVD"
DEVICE_OK=0
if [[ "$DEVICE" == 0 ]]; then
    for c in b f g; do fail "$c" "device steps not run (--no-device)"; done
# Not in $(...): ensure_emulator must set SERIAL/STARTED_EMU/EMU_PID in this shell.
elif ensure_emulator >"$LOGDIR/ensure-emulator.log" 2>&1; then
    sed 's/^/  /' "$LOGDIR/ensure-emulator.log"
    export ANDROID_SERIAL="$SERIAL"
    DEVICE_OK=1
    pass b "emulator $AVD is running and booted ($SERIAL)"
    pass f "emulator $AVD is running and booted ($SERIAL)"
else
    sed 's/^/  /' "$LOGDIR/ensure-emulator.log"
    for c in b f g; do fail "$c" "emulator $AVD is running and booted"; done
fi

if [[ "$DEVICE_OK" == 1 ]]; then
    section "(b) installs with adb install -r, launcher shows \"Bedtime\", opens without crashing"
    if [[ -f "$LOGDIR/badging.txt" ]] && grep -q '^launchable-activity:' "$LOGDIR/badging.txt"; then
        check b "badging: launchable-activity name='$MAIN_ACTIVITY'" \
            grep -Eq "^launchable-activity: name='$MAIN_ACTIVITY'" "$LOGDIR/badging.txt"
        act_label="$(sed -nE "s/^launchable-activity: .* label='([^']*)'.*/\1/p" "$LOGDIR/badging.txt" | head -1)"
        app_label="$(sed -nE "s/^application-label:'([^']*)'$/\1/p" "$LOGDIR/badging.txt" | head -1)"
        label="${act_label:-$app_label}"
        if [[ "$label" == "Bedtime" ]]; then pass b "launcher label is \"Bedtime\""; else fail b "launcher label is \"Bedtime\" (got \"$label\")"; fi
    else
        fail b "badging has a launchable activity (no APK or no launcher activity)"
    fi
    if [[ -n "$APK" ]]; then
        if "$ADB" install -r "$APK" >"$LOGDIR/install.log" 2>&1 && grep -q Success "$LOGDIR/install.log"; then
            pass b "adb install -r app-debug.apk succeeds"
        else
            fail b "adb install -r app-debug.apk succeeds ($(tail -1 "$LOGDIR/install.log"))"
        fi
    else
        fail b "adb install -r app-debug.apk (no APK)"
    fi
    resolved="$("$ADB" shell cmd package resolve-activity --brief -a android.intent.action.MAIN \
        -c android.intent.category.LAUNCHER "$APP_ID" 2>/dev/null | tr -d '\r' | tail -1)"
    if [[ "$resolved" == "$APP_ID/.MainActivity" || "$resolved" == "$APP_ID/$MAIN_ACTIVITY" ]]; then
        pass b "MAIN/LAUNCHER resolves to $APP_ID/.MainActivity"
    else
        fail b "MAIN/LAUNCHER resolves to $APP_ID/.MainActivity (got \"$resolved\")"
    fi
    "$ADB" shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1
    "$ADB" shell wm dismiss-keyguard >/dev/null 2>&1
    "$ADB" logcat -c >/dev/null 2>&1
    "$ADB" shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER \
        -n "$APP_ID/.MainActivity" >"$LOGDIR/am-start.log" 2>&1
    if grep -q 'Status: ok' "$LOGDIR/am-start.log" && ! grep -qE '^Error' "$LOGDIR/am-start.log"; then
        pass b "am start -W launches MainActivity"
    else
        fail b "am start -W launches MainActivity ($(tr -d '\r' <"$LOGDIR/am-start.log" | grep -E 'Error|Status' | head -2 | tr '\n' ' '))"
    fi
    sleep 5
    pid="$("$ADB" shell pidof "$APP_ID" 2>/dev/null | tr -d '\r')"
    if [[ -n "$pid" ]]; then pass b "the app process is alive 5s after launch (pid $pid)"; else fail b "the app process is alive 5s after launch"; fi
    "$ADB" shell dumpsys activity activities 2>/dev/null | tr -d '\r' >"$LOGDIR/activities.txt"
    if grep -E 'ResumedActivity|mFocusedApp|topResumedActivity' "$LOGDIR/activities.txt" | grep -q "$APP_ID/.MainActivity"; then
        pass b "MainActivity is the resumed activity"
    else
        fail b "MainActivity is the resumed activity"
    fi
    "$ADB" logcat -d -b main -b system -b crash 2>/dev/null | tr -d '\r' >"$LOGDIR/logcat.txt"
    if awk -v pkg="$APP_ID" '
            /FATAL EXCEPTION/ { look = 5; next }
            look > 0 { look--; if (index($0, "Process: " pkg ",") || $0 ~ ("Process: " pkg "$")) found = 1 }
            END { exit found ? 0 : 1 }' "$LOGDIR/logcat.txt"; then
        fail b "no FATAL EXCEPTION for $APP_ID in logcat (see $LOGDIR/logcat.txt)"
    else
        pass b "no FATAL EXCEPTION for $APP_ID in logcat"
    fi
    # Optional: what is on screen (informational only).
    if "$ADB" shell uiautomator dump /sdcard/verify-ui.xml >/dev/null 2>&1 \
       && "$ADB" shell cat /sdcard/verify-ui.xml 2>/dev/null | grep -q 'text="Bedtime"'; then
        info "uiautomator: \"Bedtime\" is on screen"
    else
        info "uiautomator: \"Bedtime\" not found on screen (informational)"
    fi

    section "(f)+(g)+(b) ./gradlew connectedDebugAndroidTest on $AVD ($SERIAL)"
    if [[ -x "$SRC/gradlew" ]]; then
        rm -rf "$SRC/app/build/outputs/androidTest-results"
        if gradle connectedDebugAndroidTest --warning-mode all >"$LOGDIR/connectedDebugAndroidTest.log" 2>&1; then
            pass f "./gradlew connectedDebugAndroidTest succeeds"
        else
            fail f "./gradlew connectedDebugAndroidTest succeeds (see $LOGDIR/connectedDebugAndroidTest.log)"
            tail -20 "$LOGDIR/connectedDebugAndroidTest.log" | sed 's/^/      /'
        fi
        RES="$SRC/app/build/outputs/androidTest-results/connected"
        PKG_TEST="$APP_ID.PackageNameInstrumentedTest#appContext_hasBedtimePackageName"
        if out="$(junit_ok "$RES" 1 "$PKG_TEST" 2>&1)"; then
            pass f "instrumented tests ran, none failed, incl. $PKG_TEST ($out)"
        else
            fail f "instrumented tests ran, none failed, incl. $PKG_TEST ($out)"
        fi
        for t in MainScreenTest#mainScreen_showsBedtimeText MainScreenTest#bedtimeText_isCentredOnScreen; do
            if out="$(junit_ok "$RES" 1 "$APP_ID.$t" 2>&1)"; then
                pass g "$t passed (real MainActivity shows \"Bedtime\", displayed/centred)"
            else
                fail g "$t passed, not skipped ($(tail -1 <<<"$out"))"
            fi
        done
        LABEL_TEST="$APP_ID.PackageNameInstrumentedTest#appLabel_isBedtime"
        if out="$(junit_ok "$RES" 1 "$LABEL_TEST" 2>&1)"; then
            pass b "$LABEL_TEST passed (app label is \"Bedtime\" at runtime)"
        else
            fail b "$LABEL_TEST passed, not skipped ($(tail -1 <<<"$out"))"
        fi
    else
        fail f "./gradlew connectedDebugAndroidTest (not run: no gradlew)"
        fail g "MainScreenTest (not run: no gradlew)"
        fail b "PackageNameInstrumentedTest#appLabel_isBedtime (not run: no gradlew)"
    fi
fi

# ================================================================= summary
section "Summary for commit $COMMIT"
FAILED=0
for c in "${CRITERIA[@]}"; do
    if (( CRIT_CHECKS[$c] == 0 )); then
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
