package theawesomes.bedtime.audio

import android.media.audiofx.DynamicsProcessing
import android.util.Log

/**
 * Story #128: a session-0 (global output mix) [DynamicsProcessing] used as a pure input gain; every
 * other stage is disabled. The gain is changed in place, the effect is never rebuilt on a change.
 */
class DynamicsGainSink : GainSink {
    private var effect: DynamicsProcessing? = null

    @Synchronized
    override fun open(): Boolean {
        if (effect != null) return true
        var created: DynamicsProcessing? = null
        return try {
            val config = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, CHANNELS,
                false, 0, false, 0, false, 0, false,
            ).build()
            created = DynamicsProcessing(0, 0, config)
            val status = created.setEnabled(true)
            if (status != DynamicsProcessing.SUCCESS || !created.hasControl()) {
                created.release()
                false
            } else {
                effect = created
                true
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Quiet effect could not be opened", e)
            try { created?.release() } catch (_: Throwable) { }
            false
        }
    }

    @Synchronized
    override fun setGainDb(db: Float) {
        try {
            effect?.setInputGainAllChannelsTo(db)
        } catch (e: Throwable) {
            Log.w(TAG, "Quiet gain could not be set", e)
        }
    }

    @Synchronized
    override fun appliedGainDb(): Float? =
        try { effect?.getInputGainByChannelIndex(0) } catch (e: Throwable) { null }

    @Synchronized
    override fun close() {
        val e = effect ?: return
        effect = null
        try { e.release() } catch (t: Throwable) { Log.w(TAG, "Quiet effect release failed", t) }
    }

    private companion object {
        const val TAG = "DynamicsGainSink"
        const val CHANNELS = 2
    }
}
