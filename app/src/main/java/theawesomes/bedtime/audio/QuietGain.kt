package theawesomes.bedtime.audio

/**
 * Story #128 STUB (design stage, wrong behaviour on purpose): the implementer replaces the bodies.
 * Contract: quietGain(level) = 0.1 * level.coerceIn(Levels.MIN, Levels.MAX); gainToDb(gain) =
 * (20 * log10(gain)).toFloat(), IllegalArgumentException if gain <= 0.
 */
fun quietGain(level: Int): Double = 1.0

fun gainToDb(gain: Double): Float = 0f
