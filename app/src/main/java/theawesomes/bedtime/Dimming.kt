package theawesomes.bedtime

/**
 * Story #126's pure decisions, kept free of Android APIs so the JVM tests can pin them
 * (the Effects.kt pattern: top-level functions in this package, called unqualified).
 *
 * Decision 4 (alpha): a simple black overlay with alpha = (10 - L) x 10%, read as pixel-value
 * scaling; level 10 draws no overlay, level 1 draws 90% black. Levels outside 1..10 are clamped
 * inside [dimmingAlpha] itself.
 *
 * Decision 5 / technical pin (matching): the enabled-service predicate accepts both the short
 * form "pkg/.Class" and the full form "pkg/pkg.Class" in the raw
 * Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES list ("pkg/.Cls:pkg2/.Cls2:..."); an entry
 * matches only by EXACT EQUALITY with one of the two forms of [service] - no trimming,
 * case-sensitive; a null or empty list matches nothing.
 */
const val DIMMING_SERVICE_COMPONENT = "theawesomes.bedtime/.DimmingService"

/** The overlay's black alpha for dimming level [level], clamped to Levels.MIN..Levels.MAX. */
fun dimmingAlpha(level: Int): Float {
    val clamped = level.coerceIn(1, 10)
    return (10 - clamped) / 10f
}

/**
 * Whether [service] is enabled: an entry of the colon-separated [enabledServices] list (the raw
 * Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES string) matches only by exact equality with the
 * short form "pkg/.Class" or the full form "pkg/pkg.Class" of [service]. [service] may be given
 * in either form; both are derived from it. No trimming, case-sensitive; null or empty list is
 * false.
 */
fun isAccessibilityServiceEnabled(enabledServices: String?, service: String): Boolean {
    if (enabledServices.isNullOrEmpty()) return false
    val slash = service.indexOf('/')
    if (slash <= 0 || slash == service.lastIndex) return false // not a "pkg/Class" component
    val pkg = service.substring(0, slash)
    val classPart = service.substring(slash + 1)
    val short: String
    val full: String
    if (classPart.startsWith(".")) {
        short = service // already the short form "pkg/.Class"
        full = "$pkg/$pkg$classPart" // "pkg/pkg.Class"
    } else {
        short = "$pkg/.${classPart.substringAfterLast('.')}"
        full = service // already the full form "pkg/pkg.Class"
    }
    return enabledServices.split(':').any { it == short || it == full }
}

/** What the accessibility check decides (story #139). */
enum class AccessibilityDecision { On, NeedAccessibility, NeedAccessibilityDropped }

/** Enabled -> On; missing after it was once enabled -> the dropped note; never enabled -> first-time explanation. */
fun accessibilityScreenState(serviceEnabled: Boolean, wasEverEnabled: Boolean): AccessibilityDecision = when {
    serviceEnabled -> AccessibilityDecision.On
    wasEverEnabled -> AccessibilityDecision.NeedAccessibilityDropped
    else -> AccessibilityDecision.NeedAccessibility
}

/** The persisted flag: set when the service is seen enabled, never cleared when it is later missing. */
fun accessibilityWasEnabled(previous: Boolean, serviceEnabled: Boolean): Boolean = previous || serviceEnabled
