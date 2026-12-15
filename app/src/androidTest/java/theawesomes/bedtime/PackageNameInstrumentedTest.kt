package theawesomes.bedtime

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Story #122 (f): sample instrumented test run by `./gradlew connectedDebugAndroidTest`
 * on the emulator Medium_Phone_API_37.0. Also checks the app label from (b).
 */
@RunWith(AndroidJUnit4::class)
class PackageNameInstrumentedTest {

    private val targetContext = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun appContext_hasBedtimePackageName() {
        assertEquals("theawesomes.bedtime", targetContext.packageName)
    }

    @Test
    fun appLabel_isBedtime() {
        val label = targetContext.applicationInfo.loadLabel(targetContext.packageManager)
        assertEquals("Bedtime", label.toString())
    }
}
