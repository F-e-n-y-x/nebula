package io.github.f_e_n_y_x.nebula

import android.app.ApplicationExitInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The TV log: a stream crashed, Android relaunched Nebula with the same play link 1 s later, and
 * the stream started (and crashed) again. Also: a config change Nebula doesn't handle recreates the
 * activity and drops the stream screen.
 */
class CrashRelaunchTest {
    private val now = 1_000_000L

    @Test fun `a launch right after a native crash doesn't replay the link`() {
        assertTrue(isCrashRelaunch(ApplicationExitInfo.REASON_CRASH_NATIVE, now - 1_000, now))
        assertTrue(isCrashRelaunch(ApplicationExitInfo.REASON_CRASH, now - 2_000, now))
    }

    @Test fun `a normal exit or an old crash is a normal launch`() {
        assertFalse(isCrashRelaunch(ApplicationExitInfo.REASON_USER_REQUESTED, now - 1_000, now))
        assertFalse(isCrashRelaunch(ApplicationExitInfo.REASON_CRASH_NATIVE, now - 60_000, now))
    }

    @Test fun `the stream activity handles the config changes HDR and TVs cause`() {
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
            .parse(File("src/main/AndroidManifest.xml"))
        val ns = "http://schemas.android.com/apk/res/android"
        val activities = doc.getElementsByTagName("activity")
        val main = (0 until activities.length).map { activities.item(it) as org.w3c.dom.Element }
            .first { it.getAttributeNS(ns, "name") == ".MainActivity" }
        val handled = main.getAttributeNS(ns, "configChanges").split('|').toSet()
        for (c in listOf("colorMode", "fontScale", "locale", "layoutDirection", "touchscreen", "mcc", "mnc", "density", "uiMode", "screenSize")) {
            assertTrue("MainActivity must handle $c", c in handled)
        }
    }
}
