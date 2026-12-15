package dev.antiskydive.android.test

import android.app.Application
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.antiskydive.AntiSkydive
import dev.antiskydive.Detectors
import dev.antiskydive.InputKind
import dev.antiskydive.SkydiveDetectedException
import dev.antiskydive.SkydiveGuardOptions
import dev.antiskydive.android.SkydiveGuard
import dev.antiskydive.android.guard
import dev.antiskydive.android.install
import dev.antiskydive.android.uninstall
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Collections

/**
 * Real-device tests: input is injected through `Instrumentation.sendPointerSync`, i.e. the
 * system InputDispatcher → ViewRootImpl → DecorView → the guard's Window.Callback → views.
 */
@RunWith(AndroidJUnit4::class)
class OnDeviceGuardTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val handled: MutableList<SkydiveDetectedException> = Collections.synchronizedList(mutableListOf())

    @After
    fun tearDown() {
        AntiSkydive.uninstall()
        AntiSkydive.clearSkydiveHandlers()
    }

    private fun install(configure: SkydiveGuardOptions.() -> Unit = {}): SkydiveGuard {
        val guard = AntiSkydive.install(app, configure)
        AntiSkydive.onSkydive { handled += it }
        return guard
    }

    private class Target(val scenario: ActivityScenario<TapActivity>, val activity: TapActivity, val x: Float, val y: Float)

    private fun launch(): Target {
        val scenario = ActivityScenario.launch(TapActivity::class.java)
        var activity: TapActivity? = null
        var x = 0f
        var y = 0f
        scenario.onActivity {
            activity = it
            val loc = IntArray(2)
            it.button.getLocationOnScreen(loc)
            x = loc[0] + it.button.width / 2f
            y = loc[1] + it.button.height / 2f
        }
        // Injection only targets our own windows: wait until the activity really owns input focus,
        // closing system dialogs (e.g. "System UI isn't responding" on slow emulators) meanwhile.
        val deadline = SystemClock.uptimeMillis() + 30_000
        var focused = false
        var attempt = 0
        while (!focused && SystemClock.uptimeMillis() < deadline) {
            instrumentation.waitForIdleSync()
            scenario.onActivity { focused = it.hasWindowFocus() }
            if (!focused) {
                if (attempt++ % 20 == 0) clearSystemUi()
                SystemClock.sleep(100)
            }
        }
        assertTrue("TapActivity never got window focus. ${focusDump()}", focused)
        return Target(scenario, activity!!, x, y)
    }

    @Before
    fun clearSystemUi() {
        shell("input keyevent KEYCODE_WAKEUP")
        shell("svc power stayon true")
        shell("wm dismiss-keyguard")
        shell("am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS")
    }

    private fun shell(command: String): String {
        val pfd = instrumentation.uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes().toString(Charsets.UTF_8) }
    }

    private fun focusDump(): String =
        (shell("dumpsys window") + shell("dumpsys power")).lines()
            .filter { line ->
                listOf("mCurrentFocus", "mFocusedApp", "mWakefulness=", "mDreamingLockscreen", "isStatusBarKeyguard", "mShowingLockscreen")
                    .any { it in line }
            }
            .distinct()
            .joinToString(" | ") { it.trim() }

    private fun inject(action: Int, downTime: Long, eventTime: Long, x: Float, y: Float) {
        val ev = MotionEvent.obtain(downTime, eventTime, action, x, y, 0)
        ev.source = InputDevice.SOURCE_TOUCHSCREEN
        try {
            instrumentation.sendPointerSync(ev)
        } catch (e: SecurityException) {
            throw AssertionError("tap at ($x, $y) hit another app's window. ${focusDump()}", e)
        } finally {
            ev.recycle()
        }
    }

    @Test
    fun guardInstallsOnRealActivityWindows() {
        val guard = install()
        val target = launch()
        assertEquals(guard, AntiSkydive.guard)
        target.scenario.onActivity {
            assertTrue(it.window.callback.javaClass.name, it.window.callback.javaClass.simpleName == "SkydiveWindowCallback")
            assertTrue(guard.isAttached(it.button))
        }
        target.scenario.close()
    }

    @Test
    fun humanPacedTapsPassThrough() {
        install { block = true }
        val target = launch()
        val gaps = longArrayOf(520, 740, 460, 880, 610, 690, 430, 800)
        for (gap in gaps) {
            val down = SystemClock.uptimeMillis()
            inject(MotionEvent.ACTION_DOWN, down, down, target.x, target.y)
            SystemClock.sleep(80)
            inject(MotionEvent.ACTION_UP, down, SystemClock.uptimeMillis(), target.x, target.y)
            SystemClock.sleep(gap)
        }
        instrumentation.waitForIdleSync()
        assertEquals("handled: $handled", 0, handled.size)
        assertEquals(gaps.size, target.activity.clicks.get())
        target.scenario.close()
    }

    @Test
    fun injected26xTapsAreDetectedBlockedAndReachTheGlobalHandler() = runBlocking {
        val guard = install { block = true; blockForMs = 30_000.0; source = "on-device" }
        val target = launch()
        val event = async(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
            withTimeout(30_000) { AntiSkydive.events.first() }
        }
        // An agent controls event timing: 30 taps 15 ms apart (≈ 26x human speed).
        val start = SystemClock.uptimeMillis()
        repeat(30) { i ->
            val t = start + i * 15L
            inject(MotionEvent.ACTION_DOWN, t, t, target.x, target.y)
            inject(MotionEvent.ACTION_UP, t, t + 4, target.x, target.y)
        }
        instrumentation.waitForIdleSync()

        val emitted = event.await()
        assertEquals("global handler calls", 1, handled.size)
        val error = handled[0]
        assertEquals(error, emitted)
        assertEquals("SKYDIVE_DETECTED", error.code)
        assertEquals("on-device", error.source)
        assertTrue("speedup ${error.speedup}", (error.speedup ?: 0.0) > 20)
        assertTrue("blocking", guard.blocking)
        val clicks = target.activity.clicks.get()
        assertTrue("taps reaching the app after detection must be blocked, got $clicks of 30", clicks < 5)
        target.scenario.close()
    }

    @Test
    fun instrumentationInjectedEventsCarryInjectionSignals() {
        install { detectors = listOf(Detectors.syntheticEvents()) }
        val target = launch()
        val down = SystemClock.uptimeMillis()
        inject(MotionEvent.ACTION_DOWN, down, down, target.x, target.y)
        SystemClock.sleep(90)
        inject(MotionEvent.ACTION_UP, down, SystemClock.uptimeMillis(), target.x, target.y)
        instrumentation.waitForIdleSync()
        assertEquals(1, handled.size)
        val error = handled[0]
        assertEquals(InputKind.TOUCH, error.kind)
        @Suppress("UNCHECKED_CAST")
        val signals = error.findings[0].details["signals"] as List<String>
        assertTrue("signals $signals", signals.isNotEmpty())
        target.scenario.close()
    }
}
