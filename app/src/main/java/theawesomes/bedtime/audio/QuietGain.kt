package theawesomes.bedtime.audio

import kotlin.math.log10
import theawesomes.bedtime.Levels

/** Story #128: the linear amplitude gain of Quiet level [level] (clamped to 1..10): 0.1 x level, so 10 is exactly 1.0. */
fun quietGain(level: Int): Double = 0.1 * level.coerceIn(Levels.MIN, Levels.MAX)

/** A linear amplitude [gain] in dB (20 x log10); 1.0 is 0 dB. [gain] must be > 0. */
fun gainToDb(gain: Double): Float {
    require(gain > 0.0) { "gain must be > 0, was $gain" }
    return (20.0 * log10(gain)).toFloat()
}
