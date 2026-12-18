package theawesomes.bedtime.audio

/** Story #128 STUB: the real session-0 DynamicsProcessing sink is the implementer's job. */
class DynamicsGainSink : GainSink {
    override fun open(): Boolean = false
    override fun setGainDb(db: Float) = Unit
    override fun appliedGainDb(): Float? = null
    override fun close() = Unit
}
