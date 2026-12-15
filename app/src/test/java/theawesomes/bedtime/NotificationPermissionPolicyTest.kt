package theawesomes.bedtime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Story #123 (g): the decision whether to show the notification explanation and the system
 * permission dialog. Android 10-12 (API 29-32) never prompts; on 13+ (API 33+) only the first
 * open prompts, i.e. when the permission is not granted and the dialog was never shown.
 * The API 37 flow itself is covered on the emulator by FirstOpenNotificationTest.
 */
class NotificationPermissionPolicyTest {

    private val booleans = listOf(false, true)

    @Test
    fun android10to12_neverPrompts() {
        for (sdk in 29..32) for (granted in booleans) for (asked in booleans) {
            assertFalse(
                "sdk=$sdk granted=$granted asked=$asked",
                shouldAskNotificationPermission(sdk, granted, asked),
            )
        }
    }

    @Test
    fun android13plus_promptsOnFirstOpenOnly() {
        for (sdk in listOf(33, 34, 35, 36, 37)) {
            assertTrue("sdk=$sdk first open", shouldAskNotificationPermission(sdk, granted = false, alreadyAsked = false))
            assertFalse("sdk=$sdk already asked", shouldAskNotificationPermission(sdk, granted = false, alreadyAsked = true))
            assertFalse("sdk=$sdk granted", shouldAskNotificationPermission(sdk, granted = true, alreadyAsked = false))
            assertFalse("sdk=$sdk granted+asked", shouldAskNotificationPermission(sdk, granted = true, alreadyAsked = true))
        }
    }
}
