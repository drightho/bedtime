package theawesomes.bedtime.audio

/**
 * Story #128: the one place that applies an input gain to the output mix. open() never throws and
 * returns false on any failure; close() is idempotent; appliedGainDb() is null when nothing is open.
 */
interface GainSink {
    fun open(): Boolean
    fun setGainDb(db: Float)
    fun appliedGainDb(): Float?
    fun close()
}
