package theawesomes.bedtime

import android.content.Context
import android.os.Build
import java.util.concurrent.CopyOnWriteArrayList

/** Something Bedtime does while it is on (the overlay of #126, the audio effect of #128). */
interface BedtimeEffect {
    /** Called once when Bedtime starts; [context] is the running [BedtimeService]. */
    fun apply(context: Context)

    /** Called once when Bedtime stops; [context] is the running [BedtimeService]. */
    fun remove(context: Context)
}

/** The process-wide list of effects that [BedtimeService] applies and removes; [BedtimeApp] registers the Quiet effect (#128) at process start. */
object Effects {
    val registered: MutableList<BedtimeEffect> = CopyOnWriteArrayList()
}

/**
 * Whether to explain and then ask for POST_NOTIFICATIONS: only on Android 13+ (API 33),
 * only while it is not granted, and only if the system dialog was never shown before.
 */
fun shouldAskNotificationPermission(sdkInt: Int, granted: Boolean, alreadyAsked: Boolean): Boolean =
    sdkInt >= Build.VERSION_CODES.TIRAMISU && !granted && !alreadyAsked
