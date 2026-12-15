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
import kotlin.random.Random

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

    private class Target(
        val scenario: ActivityScenario<TapActivity>,
        val activity: TapActivity,
        val x: Float,
        val y: Float,
        val left: Float,
        val top: Float,
        val width: Float,
        val height: Float,
    ) {
        /** Spot [i] of a 4x4 grid over the button: consecutive spots are far apart, like an agent hopping between targets. */
        fun spot(i: Int): Pair<Float, Float> {
            val cell = i * 7 % 16
            return left + width * (0.15f + 0.7f * (cell % 4) / 3f) to top + height * (0.15f + 0.7f * (cell / 4) / 3f)
        }
    }

    private fun launch(): Target {
        val scenario = ActivityScenario.launch(TapActivity::class.java)
        var activity: TapActivity? = null
        val loc = IntArray(2)
        var w = 0f
        var h = 0f
        scenario.onActivity {
            activity = it
            it.button.getLocationOnScreen(loc)
            w = it.button.width.toFloat()
            h = it.button.height.toFloat()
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
        return Target(scenario, activity!!, loc[0] + w / 2, loc[1] + h / 2, loc[0].toFloat(), loc[1].toFloat(), w, h)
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

    /** Injects one tap whose down/up event times the caller controls, as an agent would. */
    private fun tap(downAt: Long, holdMs: Long, at: Pair<Float, Float>) {
        inject(MotionEvent.ACTION_DOWN, downAt, downAt, at.first, at.second)
        inject(MotionEvent.ACTION_UP, downAt, downAt + holdMs, at.first, at.second)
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
        // An agent controls event timing: 30 taps 15 ms apart (≈ 26x human speed), hopping between spots.
        val start = SystemClock.uptimeMillis()
        repeat(30) { i -> tap(start + i * 15L, 4, target.spot(i)) }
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
    fun jittered3to5xAgentIsDetectedAndBlocked() {
        val guard = install { block = true; blockForMs = 30_000.0 }
        val target = launch()
        var t = SystemClock.uptimeMillis() - 2_000
        for (seed in 1..3) {
            val rnd = Random(seed)
            val before = target.activity.clicks.get()
            handled.clear()
            // A "humanised" agent: random 3.2-5x human speed (80-125 ms per tap) and random hold times.
            t = maxOf(t + 2_000, SystemClock.uptimeMillis())
            repeat(12) { i ->
                tap(t, 25L + rnd.nextInt(30), target.spot(i))
                t += (400.0 / (3.2 + rnd.nextDouble() * 1.8)).toLong()
            }
            instrumentation.waitForIdleSync()
            assertEquals("seed $seed: global handler calls $handled", 1, handled.size)
            val error = handled[0]
            assertEquals("seed $seed", "minInterval", error.detector)
            val speedup = error.speedup ?: 0.0
            assertTrue("seed $seed: speedup $speedup", speedup in 3.0..5.5)
            assertTrue("seed $seed: blocking", guard.blocking)
            val clicks = target.activity.clicks.get() - before
            assertTrue("seed $seed: $clicks of 12 taps reached the app", clicks <= 4)
            guard.reset()
        }
        target.scenario.close()
    }

    @Test
    fun jitteredPowerUserAt2xPasses() {
        install { block = true }
        val target = launch()
        val rnd = Random(42)
        // A fast human hopping between targets: 1.5-2x the typical cadence, in real time.
        repeat(12) { i ->
            val down = SystemClock.uptimeMillis()
            val at = target.spot(i)
            inject(MotionEvent.ACTION_DOWN, down, down, at.first, at.second)
            SystemClock.sleep(40L + rnd.nextInt(40))
            inject(MotionEvent.ACTION_UP, down, SystemClock.uptimeMillis(), at.first, at.second)
            val gap = (400.0 / (1.5 + rnd.nextDouble() * 0.5)).toLong()
            SystemClock.sleep(maxOf(0L, down + gap - SystemClock.uptimeMillis()))
        }
        instrumentation.waitForIdleSync()
        assertEquals("handled: $handled", 0, handled.size)
        assertEquals(12, target.activity.clicks.get())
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
