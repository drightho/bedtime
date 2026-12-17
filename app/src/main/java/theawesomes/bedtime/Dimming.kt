package theawesomes.bedtime

/**
 * Story #126 test scaffolding: the pure decisions of the dimming overlay, with the API shape
 * the design tests pin (like Effects.kt's shouldAskNotificationPermission: pure functions over
 * plain values, JVM-testable). The stub deliberately does NOT implement them yet, so every test
 * that depends on them is red until the feature exists.
 *
 * TODO(#126): replace with the real implementation (decisions 4 and 5 of #126):
 *  - [dimmingAlpha] is the alpha mapping of decision 4: alpha = (10 - L) / 10, level coerced
 *    to 1..10 like [Levels]; level 10 is 0 (no overlay), level 1 is 0.9. Pixel-value scaling,
 *    no gamma correction.
 *  - [isAccessibilityServiceEnabled] answers whether the service component is in the raw
 *    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES string: a colon-separated list of
 *    flattened components; an entry matches when it equals the short form "pkg/.Class" or the
 *    full form "pkg/pkg.Class". No trimming, case-sensitive.
 */
// TODO(#126): replace with real implementation
fun dimmingAlpha(level: Int): Float = 0f

// TODO(#126): replace with real implementation
fun isAccessibilityServiceEnabled(enabledServices: String?, service: String): Boolean = false