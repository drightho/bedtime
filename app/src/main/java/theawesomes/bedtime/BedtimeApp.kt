package theawesomes.bedtime

import android.app.Application
import theawesomes.bedtime.audio.QuietEffect

/** Registers Bedtime's effects once per process (story #128: the Quiet audio effect). */
class BedtimeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Effects.registered += QuietEffect.shared
    }
}
