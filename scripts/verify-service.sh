#!/usr/bin/env bash
# Automated acceptance check for story #123 "Bedtime service and permissions".
#
# Prints one PASS/FAIL line per check and a summary per criterion (a)-(g); exits 0 only if
# every criterion passes. Most behaviour is checked by instrumented UiAutomator tests; this
# script runs them and requires each named test to be present, run (not skipped) and passed.
# It also does what cannot run inside the app's own process:
#   - static manifest checks on the APK (permissions, specialUse service, Play justification),
#   - (b) the recents swipe, black-box with adb on the stock launcher (no instrumentation),
#   - (f)/(g) first-open runs on a FRESH install (POST_NOTIFICATIONS never asked; installing
#     without -g, since revoking a runtime permission kills the app process).
#
# Usage: scripts/verify-service.sh [--no-clean-clone] [--no-device] [--keep-work]
#   (same options and environment as scripts/verify-skeleton.sh)

set -uo pipefail

CLEAN_CLONE=1
DEVICE=1
KEEP_WORK=0
for arg in "$@"; do
    case "$arg" in
        --no-clean-clone) CLEAN_CLONE=0 ;;
        --no-device) DEVICE=0 ;;
        --keep-work) KEEP_WORK=1 ;;
        -h|--help) sed -n '2,14p' "$0"; exit 0 ;;
        *) echo "unknown option: $arg" >&2; exit 2 ;;
    esac
done

REPO="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
WORK="$(mktemp -d -t verify-service.XXXXXX)"
LOGDIR="$WORK/logs"
mkdir -p "$LOGDIR"
CRITERIA=(a b c d e f g)
# shellcheck source=scripts/verify-lib.sh
source "$REPO/scripts/verify-lib.sh"

TEST_PKG="$APP_ID.test"
RUNNER="$TEST_PKG/androidx.test.runner.AndroidJUnitRunner"
LAUNCHER_PKG="com.google.android.apps.nexuslauncher"   # stock launcher of $AVD (pinned)
JUSTIFICATION="Bedtime dims the screen below the system's lowest brightness with an overlay and reduces media volume below the lowest system volume step with an audio effect. Both must stay in effect while the user uses other apps (reading, watching video or listening to music at night), until the user stops Bedtime. No other foreground service type covers a persistent screen-dimming overlay with a media-volume reduction; Bedtime does not play media itself."

# Instrumented tests that must pass in connectedDebugAndroidTest, per criterion.
declare -A CONNECTED=(
    [a]="BedtimeServiceTest#texts_areTheAgreedWording BedtimeServiceTest#open_startsForegroundService_withLowImportanceOngoingNotification BedtimeServiceTest#openAgain_doesNotStartSecondService MainScreenTest#mainScreen_showsBedtimeIsOnAndStop"
    [b]="BedtimeServiceTest#service_keepsRunning_afterHome_andAfterOpeningAnotherApp"
    [c]="BedtimeServiceTest#tapNotification_opensMainScreen"
    [d]="BedtimeServiceTest#notificationStop_removesEffects_stopsService_closesScreen BedtimeServiceTest#notificationStop_fromBackground_removesEffects_stopsService BedtimeServiceTest#notificationStopActionIntent_stopsService BedtimeServiceTest#mainScreenStop_removesEffects_stopsService_removesTask_untilLauncherOpen"
    # (e) has no connected test since #126 removed the overlay-permission flow; the
    # accessibility flow is covered by FirstOpenNotificationTest#firstOpen_grant_leadsToOn
    # on a fresh install (mapped "g e" below).
)
# Fresh-install tests (run one per fresh install with -e bedtimeFreshInstall true): criteria.
FRESH_TESTS=(
    "FirstOpenNotificationTest#firstOpen_grant_leadsToOn:g e"
    "FirstOpenNotificationTest#firstOpen_refuse_leadsToWarning_stopWorks_noAskAgain:g f d"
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
    for c in "${CRITERIA[@]}"; do fail "$c" "app and test APKs build (see $LOGDIR/assemble.log)"; done
    grep -E '^e: |error:' "$LOGDIR/assemble.log" | head -10 | sed 's/^/      /'
fi

# ================================================================= JVM: (g) Android 10-12
section "(g) JVM: no notification prompt on Android 10-12, first open only on 13+"
rm -rf "$SRC/app/build/test-results"
gradle test --warning-mode all >"$LOGDIR/test.log" 2>&1 || true
for t in android10to12_neverPrompts android13plus_promptsOnFirstOpenOnly; do
    out="$(junit_passed "$SRC/app/build/test-results" "$APP_ID.NotificationPermissionPolicyTest#$t" 2>&1)"
    if [[ "$out" == passed ]]; then pass g "$t passed"; else fail g "$t passed, not skipped ($out)"; fi
done

# ================================================================= static manifest
section "(a)(b)(e)(g) manifest: permissions, specialUse service, Play justification"
if [[ "$BUILD_OK" == 1 && -x "$AAPT2" ]]; then
    "$AAPT2" dump xmltree --file AndroidManifest.xml "$APK" >"$LOGDIR/manifest.txt" 2>&1
    "$AAPT2" dump resources "$APK" >"$LOGDIR/resources.txt" 2>&1
    python3 -I - "$LOGDIR/manifest.txt" "$LOGDIR/resources.txt" "$APP_ID" "$JUSTIFICATION" \
        >"$LOGDIR/manifest-checks.txt" 2>&1 <<'PY'
import re, sys
tree, res, app, want = open(sys.argv[1]).read().splitlines(), open(sys.argv[2]).read(), sys.argv[3], sys.argv[4]
# Parse "E: tag" / "A: ns:attr(0x..)=value" lines into nested elements by indentation.
root = {"tag": "root", "attrs": {}, "kids": []}; stack = [(-1, root)]
for line in tree:
    m = re.match(r"^(\s*)(E|A): (.*)$", line)
    if not m: continue
    ind, kind, rest = len(m.group(1)), m.group(2), m.group(3)
    while stack[-1][0] >= ind: stack.pop()
    if kind == "E":
        el = {"tag": rest.split(" ")[0], "attrs": {}, "kids": []}
        stack[-1][1]["kids"].append(el); stack.append((ind, el))
    else:
        a = re.match(r"(?:[^:]*:)*?([A-Za-z]+)\(0x[0-9a-f]+\)=(.*)$", rest) or re.match(r"([A-Za-z]+)=(.*)$", rest)
        if a: stack[-1][1]["attrs"][a.group(1)] = a.group(2)
def walk(el):
    yield el
    for k in el["kids"]: yield from walk(k)
def sval(v):
    m = re.match(r'"(.*)" \(Raw: .*\)$', v) or re.match(r'"(.*)"$', v)
    if m: return m.group(1)
    m = re.match(r"@(0x[0-9a-f]+)", v)
    if m:  # string resource reference: resolve its default value
        r = re.search(r"resource " + m.group(1) + r" \S+\n(?:\s+\(\S*\) )?\s*\"(.*)\"", res)
        return r.group(1) if r else v
    return v
els = list(walk(root))
perms = {sval(e["attrs"].get("name", "")) for e in els if e["tag"] == "uses-permission"}
ok = lambda c, d, cond: print(("PASS" if cond else "FAIL"), c, d)
for p, c in [("FOREGROUND_SERVICE", "a"), ("FOREGROUND_SERVICE_SPECIAL_USE", "a"),
             ("POST_NOTIFICATIONS", "g")]:
    ok(c, f"uses-permission android.permission.{p}", f"android.permission.{p}" in perms)
svc = [e for e in els if e["tag"] == "service" and sval(e["attrs"].get("name", "")) in (f"{app}.BedtimeService", ".BedtimeService")]
ok("a", "service .BedtimeService declared", len(svc) == 1)
s = svc[0] if svc else {"attrs": {}, "kids": []}
fgs = s["attrs"].get("foregroundServiceType", "")
ok("a", f"foregroundServiceType is specialUse only (got {fgs or 'none'})", fgs in ("0x40000000", "1073741824"))
ok("b", "service is not stopWithTask=true", s["attrs"].get("stopWithTask", "") not in ("true", "0xffffffff", "-1"))
props = [k for k in s["kids"] if k["tag"] == "property" and sval(k["attrs"].get("name", "")) == "android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE"]
ok("a", "service has property android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE", len(props) == 1)
got = " ".join(sval(props[0]["attrs"].get("value", "")).replace("\\'", "'").split()) if props else ""
ok("a", "the property value is the Play justification from the story", got == " ".join(want.split()))
PY
    while read -r verdict c desc; do
        if [[ "$verdict" == PASS ]]; then pass "$c" "$desc"; else fail "$c" "$desc"; fi
    done < <(grep -E '^(PASS|FAIL) ' "$LOGDIR/manifest-checks.txt")
    grep -qE '^(PASS|FAIL) ' "$LOGDIR/manifest-checks.txt" || fail a "manifest checks ran (see $LOGDIR/manifest-checks.txt)"
else
    fail a "manifest checks (not run: no APK or no aapt2)"
fi

# ================================================================= device
section "Device: emulator $AVD"
DEVICE_OK=0
if [[ "$DEVICE" == 0 ]]; then
    for c in "${CRITERIA[@]}"; do fail "$c" "device steps not run (--no-device)"; done
elif ensure_emulator >"$LOGDIR/ensure-emulator.log" 2>&1; then
    sed 's/^/  /' "$LOGDIR/ensure-emulator.log"
    export ANDROID_SERIAL="$SERIAL"
    DEVICE_OK=1
else
    sed 's/^/  /' "$LOGDIR/ensure-emulator.log"
    for c in "${CRITERIA[@]}"; do fail "$c" "emulator $AVD is running and booted"; done
fi
[[ "$BUILD_OK" == 1 ]] || DEVICE_OK=0

has_task() { adbs dumpsys activity recents | grep -E 'Recent #' | grep -q "A=[0-9]*:$APP_ID}"; }
no_task() { ! has_task; }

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

if [[ "$DEVICE_OK" == 1 ]]; then
    "$ADB" shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1
    "$ADB" shell wm dismiss-keyguard >/dev/null 2>&1

    # ------------------------------------------------------------- connected tests
    section "(a)(b)(c)(d) ./gradlew connectedDebugAndroidTest"
    rm -rf "$SRC/app/build/outputs/androidTest-results"
    if gradle connectedDebugAndroidTest --warning-mode all >"$LOGDIR/connected.log" 2>&1; then
        info "connectedDebugAndroidTest succeeded"
    else
        info "connectedDebugAndroidTest FAILED (see $LOGDIR/connected.log)"
    fi
    RES="$SRC/app/build/outputs/androidTest-results/connected"
    for c in a b c d; do
        for t in ${CONNECTED[$c]}; do
            out="$(junit_passed "$RES" "$APP_ID.$t" 2>&1)"
            if [[ "$out" == passed ]]; then pass "$c" "$t passed"; else fail "$c" "$t passed, not skipped ($out)"; fi
        done
    done

    # ------------------------------------------------------------- (b) recents swipe, black-box
    section "(b) the service survives the recents swipe (stock launcher $LAUNCHER_PKG, adb only)"
    "$ADB" install -r "$APK" >"$LOGDIR/install-b.log" 2>&1
    adbs am force-stop "$APP_ID" >/dev/null
    adbs pm grant "$APP_ID" android.permission.POST_NOTIFICATIONS >/dev/null
    # #126: the dimming overlay's accessibility service replaces "Display over other apps".
    enable_dimming_service
    home="$(adbs cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tail -1)"
    check b "the HOME activity is the pinned stock launcher ($home)" grep -q "^$LAUNCHER_PKG/" <<<"$home"
    adbs am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "$APP_ID/.MainActivity" >"$LOGDIR/am-start-b.log"
    if wait_until 15 svc_foreground; then pass b "opening Bedtime starts the foreground service"; else fail b "opening Bedtime starts the foreground service"; fi
    pid="$(adbs pidof "$APP_ID")"
    adbs am start -W -n "$APP_ID/.MainActivity" >/dev/null   # Bedtime in front right before APP_SWITCH
    sleep 2
    adbs input keyevent KEYCODE_APP_SWITCH >/dev/null
    sleep 5
    adbs uiautomator dump /sdcard/verify-recents.xml >/dev/null
    bounds="$(adbs cat /sdcard/verify-recents.xml | python3 -I -c '
import re, sys, xml.etree.ElementTree as ET
for n in ET.fromstring(sys.stdin.read()).iter("node"):
    if n.get("package") == sys.argv[1] and n.get("resource-id", "").endswith(":id/snapshot") and n.get("content-desc") == "Bedtime":
        print(" ".join(re.findall(r"\d+", n.get("bounds")))); break' "$LAUNCHER_PKG")"
    if [[ -n "$bounds" ]]; then
        pass b "recents shows the Bedtime card ($bounds)"
        read -r x1 y1 x2 y2 <<<"$bounds"
        # A plain `input swipe` is ignored by this launcher's overview, and drags starting at the
        # card centre were flaky; a stepwise drag from the lower third of the card up to y=250
        # dismissed the card reliably on this emulator.
        x=$(( (x1 + x2) / 2 )); y=$(( y1 + (y2 - y1) * 2 / 3 )); end=250; moves=""
        for dy in 50 150 250 350 450 600 750 900 1050; do
            (( y - dy > end )) && moves+="input motionevent MOVE $x $(( y - dy )); "
        done
        "$ADB" shell "input motionevent DOWN $x $y; ${moves}input motionevent MOVE $x $end; input motionevent UP $x $end"
        if wait_until 5 no_task; then
            pass b "the Bedtime task is gone from recents after the swipe"
        else
            fail b "the Bedtime task is gone from recents after the swipe"
        fi
        sleep 5
        now="$(adbs pidof "$APP_ID")"
        if [[ -n "$pid" && "$now" == "$pid" ]]; then pass b "same process alive 5s after the swipe (pid $pid)"; else fail b "same process alive 5s after the swipe (was '$pid', now '$now')"; fi
        if svc_foreground; then pass b "service still in the foreground after the swipe"; else fail b "service still in the foreground after the swipe"; fi
    else
        fail b "recents shows the Bedtime card (content-desc \"Bedtime\" on $LAUNCHER_PKG:id/snapshot)"
    fi
    adbs input keyevent KEYCODE_HOME >/dev/null
    adbs am force-stop "$APP_ID" >/dev/null

    # ------------------------------------------------------------- (f)(g) fresh installs
    section "(d)(e)(f)(g) first open on a fresh install (no -g), one install per test"
    for entry in "${FRESH_TESTS[@]}"; do
        t="${entry%%:*}"; crits="${entry#*:}"; log="$LOGDIR/instr-${t#*#}.log"
        "$ADB" uninstall "$APP_ID" >/dev/null 2>&1
        "$ADB" uninstall "$TEST_PKG" >/dev/null 2>&1
        if "$ADB" install "$APK" >"$log.install" 2>&1 && "$ADB" install -r -t "$TEST_APK" >>"$log.install" 2>&1; then
            perm="$(adbs dumpsys package "$APP_ID" | grep -m1 'android.permission.POST_NOTIFICATIONS: granted=')"
            [[ "$perm" == *granted=false* ]] || info "POST_NOTIFICATIONS state before $t: '${perm:-not listed}'"
            adbs am instrument -w -r -e class "$APP_ID.$t" -e bedtimeFreshInstall true "$RUNNER" >"$log"
            out="$(instr_ok "$log" 2>&1)"; rc=$?
        else
            out="install failed (see $log.install)"; rc=1
        fi
        for c in $crits; do
            if [[ "$rc" == 0 ]]; then pass "$c" "$t passed on a fresh install ($out)"; else fail "$c" "$t passed on a fresh install ($out; see $log)"; fi
        done
    done
    # Leave a normal install behind (granted), like after the connected run.
    "$ADB" install -r -g "$APK" >/dev/null 2>&1
fi

# ================================================================= summary
print_summary
