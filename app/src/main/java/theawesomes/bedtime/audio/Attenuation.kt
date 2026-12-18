package theawesomes.bedtime.audio

/**
 * Story #127 (spike): attenuation in dB between two RMS levels, 20 * log10(after / before).
 * Negative = quieter, 0 = unchanged.
 *
 * Contract: before > 0 and after >= 0, both finite (NaN, +Infinity and -Infinity are non-finite and rejected), else IllegalArgumentException. after == 0 (silence)
 * returns Double.NEGATIVE_INFINITY. Never NaN, never divides by zero.
 */
fun attenuationDb(rmsBefore: Double, rmsAfter: Double): Double {
    require(rmsBefore.isFinite() && rmsBefore > 0.0) { "rmsBefore must be finite and > 0, was $rmsBefore" }
    require(rmsAfter.isFinite() && rmsAfter >= 0.0) { "rmsAfter must be finite and >= 0, was $rmsAfter" }
    if (rmsAfter == 0.0) return Double.NEGATIVE_INFINITY
    return 20.0 * kotlin.math.log10(rmsAfter / rmsBefore)
}
