package dev.antiskydive.sample

import dev.antiskydive.AntiSkydive
import dev.antiskydive.SkydiveDetectedException
import dev.antiskydive.android.SkydiveGuard
import dev.antiskydive.android.guard
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** End-to-end: the sample's Application installs the guard and the simulated agent is caught. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SampleAppTest {
    @Test
    fun `simulated skydive agent is detected by the globally installed guard`() {
        val handled = mutableListOf<SkydiveDetectedException>()
        AntiSkydive.onSkydive { handled += it }
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertNotNull(AntiSkydive.guard)
        val guard = AntiSkydive.guard!!
        assertTrue(activity.window.callback.javaClass.name.endsWith("SkydiveWindowCallback"))
        assertTrue(guard.isAttached(activity.window.decorView))
        runBlocking { activity.simulateSkydive(100f, 300f) }
        assertEquals(1, handled.size)
        assertEquals("sample", handled[0].source)
        SkydiveGuard.uninstallGlobal()
        AntiSkydive.clearSkydiveHandlers()
    }
}
