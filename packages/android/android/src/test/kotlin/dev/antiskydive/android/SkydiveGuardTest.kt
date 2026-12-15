package dev.antiskydive.android

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.Looper
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.Window
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import dev.antiskydive.AntiSkydive
import dev.antiskydive.Detectors
import dev.antiskydive.InputKind
import dev.antiskydive.ObservedSignal
import dev.antiskydive.SkydiveClock
import dev.antiskydive.SkydiveDetectedException
import dev.antiskydive.SkydiveGuardOptions
import dev.antiskydive.SkydiveMode
import dev.antiskydive.skydiveGuardOptions
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

class TestActivity : Activity() {
    lateinit var button: Button
    var clicks = 0
    var cancels = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        button = object : Button(this) {
            override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                if (event.actionMasked == MotionEvent.ACTION_CANCEL) cancels++
                return super.dispatchTouchEvent(event)
            }
        }
        button.setOnClickListener { clicks++ }
        val root = FrameLayout(this)
        root.addView(button, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [21, 34])
class SkydiveGuardTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private var clock = 10_000.0
    private val fakeClock = SkydiveClock { clock }
    private val realDevices = InputDeviceLookup { false }
    private val controllers = mutableListOf<ActivityController<TestActivity>>()
    private var guard: SkydiveGuard? = null

    @After
    fun tearDown() {
        guard?.uninstall()
        SkydiveGuard.uninstallGlobal()
        AntiSkydive.clearSkydiveHandlers()
        controllers.forEach { it.pause().stop().destroy() }
    }

    private fun newGuard(configure: SkydiveGuardOptions.() -> Unit = {}): SkydiveGuard {
        val options = skydiveGuardOptions {
            clock = fakeClock
            configure()
        }
        return SkydiveGuard(options, realDevices).install(app).also { guard = it }
    }

    private fun launch(): TestActivity {
        val c = Robolectric.buildActivity(TestActivity::class.java).setup()
        controllers += c
        return c.get()
    }

    private fun motion(
        action: Int,
        t: Long,
        x: Float = 100f,
        y: Float = 100f,
        downTime: Long = t,
        deviceId: Int = 7,
        toolType: Int = MotionEvent.TOOL_TYPE_FINGER,
        source: Int = InputDevice.SOURCE_TOUCHSCREEN,
        flags: Int = 0,
    ): MotionEvent {
        val props = arrayOf(MotionEvent.PointerProperties().apply { id = 0; this.toolType = toolType })
        val coords = arrayOf(MotionEvent.PointerCoords().apply { this.x = x; this.y = y; pressure = 0.6f; size = 0.1f })
        return MotionEvent.obtain(downTime, t, action, 1, props, coords, 0, 0, 1f, 1f, deviceId, 0, source, flags)
    }

    /** Dispatches a full tap through the real input path (decor view → window callback → views). */
    private fun tap(activity: Activity, t: Long, holdMs: Long = 5, x: Float = 100f, deviceId: Int = 7, toolType: Int = MotionEvent.TOOL_TYPE_FINGER) {
        val decor = activity.window.decorView
        clock = t.toDouble()
        decor.dispatchTouchEvent(motion(MotionEvent.ACTION_DOWN, t, x = x, deviceId = deviceId, toolType = toolType))
        clock = (t + holdMs).toDouble()
        decor.dispatchTouchEvent(motion(MotionEvent.ACTION_UP, t + holdMs, x = x, downTime = t, deviceId = deviceId, toolType = toolType))
        idle()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test
    fun `install wraps activity window callbacks and uninstall restores them`() {
        val g = newGuard()
        val activity = launch()
        val wrapper = activity.window.callback
        assertTrue(wrapper is SkydiveWindowCallback)
        assertTrue(g.isAttached(activity.button))
        g.uninstall()
        assertSame(activity, activity.window.callback)
        assertFalse(g.isAttached(activity.button))
    }

    @Test
    fun `attach is idempotent`() {
        val g = newGuard()
        val activity = launch()
        val wrapper = activity.window.callback
        assertTrue(g.attach(activity))
        assertSame(wrapper, activity.window.callback)
    }

    @Test
    fun `human paced taps reach the app and are not detected`() {
        val handled = mutableListOf<SkydiveDetectedException>()
        AntiSkydive.onSkydive { handled += it }
        newGuard()
        val activity = launch()
        var t = 20_000L
        val gaps = longArrayOf(420, 610, 380, 900, 515, 470, 760, 333, 640, 580, 445, 820)
        for (gap in gaps) {
            tap(activity, t, holdMs = 70 + gap % 40)
            t += gap
        }
        assertEquals(gaps.size, activity.clicks)
        assertTrue(handled.isEmpty())
    }

    @Test
    fun `26x skydive taps are detected through the window callback`() {
        val handled = mutableListOf<SkydiveDetectedException>()
        AntiSkydive.onSkydive { handled += it }
        val g = newGuard()
        val activity = launch()
        var t = 20_000L
        repeat(30) { i ->
            tap(activity, t, holdMs = 5, x = 50f + (i * 37) % 200)
            t += 15
        }
        assertEquals(1, handled.size)
        val e = handled[0]
        assertEquals("SKYDIVE_DETECTED", e.code)
        assertTrue(e.kind == InputKind.TOUCH || e.kind == InputKind.CLICK)
        assertTrue("speedup ${e.speedup}", (e.speedup ?: 0.0) > 20)
        assertSame(e, g.lastError)
        assertEquals(30, activity.clicks)
    }

    @Test
    fun `block swallows following operations and cancels a gesture blocked mid-way`() {
        val g = newGuard {
            block = true
            blockForMs = 2000.0
            // Only time clicks (touch-up), so the detection lands mid-gesture.
            detectors = listOf(Detectors.minInterval(minMs = mapOf(InputKind.TOUCH to 0.0), sameSpotPx = 0.0))
        }
        val activity = launch()
        val decor = activity.window.decorView
        // Four fast taps, then a fifth whose DOWN is delivered and whose UP triggers the detection.
        var t = 20_000L
        repeat(4) { tap(activity, t, holdMs = 1); t += 10 }
        assertEquals(4, activity.clicks)
        clock = t.toDouble()
        decor.dispatchTouchEvent(motion(MotionEvent.ACTION_DOWN, t))
        clock = (t + 2).toDouble()
        decor.dispatchTouchEvent(motion(MotionEvent.ACTION_UP, t + 2, downTime = t))
        idle()
        assertNotNull(g.lastError)
        assertEquals(4, activity.clicks)
        assertEquals(1, activity.cancels)
        assertTrue(g.blocking)
        // Still blocked: a slow tap does not reach the app.
        tap(activity, t + 500, holdMs = 80)
        assertEquals(4, activity.clicks)
        // After blockForMs input flows again.
        tap(activity, t + 3000, holdMs = 80)
        assertEquals(5, activity.clicks)
        assertFalse(g.blocking)
    }

    @Test
    fun `throw mode routes uncatchable window exceptions to fatalHandler while feed throws`() {
        val fatal = mutableListOf<SkydiveDetectedException>()
        val g = newGuard {
            mode = SkydiveMode.THROW
            detectors = listOf(Detectors.minInterval(sameSpotPx = 0.0))
            fatalHandler = { fatal += it }
        }
        val activity = launch()
        var t = 20_000L
        repeat(5) { tap(activity, t, holdMs = 2); t += 10 }
        assertEquals(1, fatal.size)
        g.reset()
        try {
            repeat(5) { clock += 5.0; g.record(InputKind.SUBMIT, target = "pay") }
            fail("expected SkydiveDetectedException")
        } catch (e: SkydiveDetectedException) {
            assertEquals(InputKind.SUBMIT, e.kind)
        }
    }

    @Test
    fun `injected events are untrusted and flagged by syntheticEvents`() {
        val handled = mutableListOf<SkydiveDetectedException>()
        AntiSkydive.onSkydive { handled += it }
        newGuard { detectors = listOf(Detectors.syntheticEvents()) }
        val activity = launch()
        tap(activity, 20_000, holdMs = 90)
        assertTrue(handled.isEmpty())
        tap(activity, 21_000, holdMs = 90, deviceId = 0, toolType = MotionEvent.TOOL_TYPE_UNKNOWN)
        assertEquals(1, handled.size)
        @Suppress("UNCHECKED_CAST")
        val signals = handled[0].findings[0].details["signals"] as List<String>
        assertEquals(listOf(InputSignals.UNKNOWN_TOOL, InputSignals.VIRTUAL_DEVICE), signals)
    }

    @Test
    fun `fast injected key presses are detected and blocked keys are swallowed`() {
        val handled = mutableListOf<SkydiveDetectedException>()
        AntiSkydive.onSkydive { handled += it }
        val g = newGuard { block = true; detectors = listOf(Detectors.minInterval(sameSpotPx = 0.0)) }
        val activity = launch()
        val decor = activity.window.decorView
        var t = 20_000L
        repeat(6) {
            clock = t.toDouble()
            decor.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A, 0))
            decor.dispatchKeyEvent(KeyEvent(t, t + 1, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_A, 0))
            t += 10
        }
        assertEquals(1, handled.size)
        assertEquals(InputKind.KEY_DOWN, handled[0].kind)
        assertTrue(g.blocking)
    }

    @Test
    fun `navigation is recorded on activity resume`() {
        val kinds = mutableListOf<String?>()
        newGuard {
            detectors = listOf(dev.antiskydive.Detector("probe") { s, _ -> kinds += "${s.kind}:${s.target}"; null })
        }
        launch()
        assertTrue(kinds.contains("navigation:TestActivity"))
    }

    @Test
    fun `observe filters native signals`() {
        val kinds = mutableListOf<InputKind>()
        newGuard {
            observe = setOf(ObservedSignal.CLICK)
            detectors = listOf(dev.antiskydive.Detector("probe") { s, _ -> kinds += s.kind; null })
        }
        val activity = launch()
        tap(activity, 20_000, holdMs = 80)
        assertEquals(listOf(InputKind.CLICK), kinds)
    }

    @Test
    fun `drags are scrolls not clicks`() {
        val kinds = mutableListOf<InputKind>()
        newGuard { detectors = listOf(dev.antiskydive.Detector("probe") { s, _ -> kinds += s.kind; null }) }
        val activity = launch()
        kinds.clear()
        val decor = activity.window.decorView
        decor.dispatchTouchEvent(motion(MotionEvent.ACTION_DOWN, 20_000, x = 10f))
        decor.dispatchTouchEvent(motion(MotionEvent.ACTION_MOVE, 20_016, x = 120f, downTime = 20_000))
        decor.dispatchTouchEvent(motion(MotionEvent.ACTION_UP, 20_032, x = 200f, downTime = 20_000))
        assertEquals(listOf(InputKind.TOUCH, InputKind.SCROLL), kinds)
    }

    @Test
    fun `mouse input maps to pointerdown, pointermove and click`() {
        val samples = mutableListOf<String>()
        newGuard { detectors = listOf(dev.antiskydive.Detector("probe") { s, _ -> samples += "${s.kind}/${s.pointerType}"; null }) }
        val activity = launch()
        samples.clear()
        val decor = activity.window.decorView
        val mouse = MotionEvent.TOOL_TYPE_MOUSE
        val src = InputDevice.SOURCE_MOUSE
        decor.dispatchGenericMotionEvent(motion(MotionEvent.ACTION_HOVER_MOVE, 20_000, toolType = mouse, source = src))
        decor.dispatchTouchEvent(motion(MotionEvent.ACTION_DOWN, 20_100, toolType = mouse, source = src))
        decor.dispatchTouchEvent(motion(MotionEvent.ACTION_UP, 20_180, toolType = mouse, source = src, downTime = 20_100))
        assertEquals(listOf("pointermove/mouse", "pointerdown/mouse", "click/mouse"), samples)
    }

    @Test
    fun `accessibility-service clicks without physical input are recorded with their signal`() {
        val samples = mutableListOf<dev.antiskydive.InputSample>()
        newGuard { detectors = listOf(dev.antiskydive.Detector("probe") { s, _ -> samples += s; null }) }
        val am = app.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        shadowOf(am).setEnabled(true)
        val activity = launch()
        samples.clear()
        clock = 50_000.0
        activity.button.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null)
        val click = samples.single()
        assertEquals(InputKind.CLICK, click.kind)
        assertEquals(setOf(InputSignals.ACCESSIBILITY_ACTION), click.signals)
        assertNull(click.trusted)
        // A click right after a physical tap belongs to that tap and is not double counted.
        samples.clear()
        tap(activity, 60_000, holdMs = 80)
        assertEquals(listOf(InputKind.TOUCH, InputKind.CLICK), samples.map { it.kind })
    }

    @Test
    fun `global install exposes the guard and replaces the previous one`() {
        val first = AntiSkydive.install(app) { clock = fakeClock }
        assertSame(first, AntiSkydive.guard)
        val second = AntiSkydive.install(app, SkydiveGuardOptions())
        assertSame(second, SkydiveGuard.current)
        val activity = launch()
        assertSame(second, (activity.window.callback as SkydiveWindowCallback).guard)
        AntiSkydive.uninstall()
        assertNull(AntiSkydive.guard)
        assertSame(activity, activity.window.callback)
    }

    @Test
    fun `stop passes input through and start resumes`() {
        val handled = mutableListOf<SkydiveDetectedException>()
        AntiSkydive.onSkydive { handled += it }
        val g = newGuard { detectors = listOf(Detectors.minInterval(sameSpotPx = 0.0)) }
        val activity = launch()
        g.stop()
        var t = 20_000L
        repeat(6) { tap(activity, t, holdMs = 2); t += 10 }
        assertTrue(handled.isEmpty())
        g.start()
        repeat(6) { tap(activity, t, holdMs = 2); t += 10 }
        assertEquals(1, handled.size)
    }

    @Test
    fun `dialog windows can be attached explicitly`() {
        val g = newGuard()
        val activity = launch()
        val dialog = android.app.Dialog(activity)
        dialog.setContentView(FrameLayout(activity))
        dialog.show()
        val window: Window = dialog.window!!
        assertTrue(g.attach(window))
        assertTrue(window.callback is SkydiveWindowCallback)
        g.detach(window)
        assertFalse(window.callback is SkydiveWindowCallback)
        dialog.dismiss()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SignalClassifierTest {
    private val classifier = SignalClassifier { id -> if (id == 9) true else if (id > 100) null else false }

    private fun event(deviceId: Int, toolType: Int, source: Int, flags: Int = 0): MotionEvent {
        val props = arrayOf(MotionEvent.PointerProperties().apply { id = 0; this.toolType = toolType })
        val coords = arrayOf(MotionEvent.PointerCoords())
        return MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 1, props, coords, 0, 0, 1f, 1f, deviceId, 0, source, flags)
    }

    @Test
    fun `real touchscreen input has no signals`() {
        assertEquals(emptySet<String>(), classifier.motion(event(3, MotionEvent.TOOL_TYPE_FINGER, InputDevice.SOURCE_TOUCHSCREEN), 0))
    }

    @Test
    fun `instrumentation style events are flagged`() {
        val legacy = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 1f, 1f, 0)
        val s = classifier.motion(legacy, 0)
        assertTrue(InputSignals.VIRTUAL_DEVICE in s)
        assertTrue(InputSignals.UNKNOWN_TOOL in s)
    }

    @Test
    fun `virtual, unregistered, generated and obscured signals`() {
        val f = MotionEvent.TOOL_TYPE_FINGER
        val ts = InputDevice.SOURCE_TOUCHSCREEN
        assertEquals(setOf(InputSignals.VIRTUAL_DEVICE), classifier.motion(event(9, f, ts), 0))
        assertEquals(setOf(InputSignals.UNREGISTERED_DEVICE), classifier.motion(event(500, f, ts), 0))
        assertEquals(setOf(InputSignals.UNKNOWN_SOURCE), classifier.motion(event(3, f, InputDevice.SOURCE_KEYBOARD), 0))
        assertEquals(setOf(InputSignals.GENERATED_GESTURE), classifier.motion(event(3, f, ts, InputSignals.FLAG_IS_GENERATED_GESTURE), 0))
        assertEquals(setOf(InputSignals.OBSCURED), classifier.motion(event(3, f, ts, MotionEvent.FLAG_WINDOW_IS_OBSCURED), 0))
    }

    @Test
    fun `key signals distinguish IME keys from injected virtual keys`() {
        val injected = KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A, 0)
        assertEquals(KeyCharacterMap.VIRTUAL_KEYBOARD, injected.deviceId)
        assertTrue(InputSignals.VIRTUAL_KEY in classifier.key(injected))
        val ime = KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, KeyEvent.FLAG_SOFT_KEYBOARD, InputDevice.SOURCE_KEYBOARD)
        assertFalse(InputSignals.VIRTUAL_KEY in classifier.key(ime))
        val hardware = KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A, 0, 0, 4, 30, 0, InputDevice.SOURCE_KEYBOARD)
        assertEquals(emptySet<String>(), classifier.key(hardware))
    }
}
