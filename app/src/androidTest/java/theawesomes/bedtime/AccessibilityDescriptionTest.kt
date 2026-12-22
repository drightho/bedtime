package theawesomes.bedtime

import android.content.ComponentName
import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Story #142 (d): the installed DimmingService reports its description to Android. This is what the
 * service reports, not how the Settings page displays it. The service need not be enabled.
 */
@RunWith(AndroidJUnit4::class)
class AccessibilityDescriptionTest {

    @Test
    fun installedDimmingService_reportsTheDescription() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        val dimming = ComponentName(context, DimmingService::class.java)
        val services = manager.installedAccessibilityServiceList.filter {
            val info = it.resolveInfo.serviceInfo
            ComponentName(info.packageName, info.name) == dimming
        }
        assertEquals("DimmingService is installed once", 1, services.size)
        assertEquals(
            A11y.SERVICE_DESCRIPTION,
            services.single().loadDescription(context.packageManager),
        )
    }
}
