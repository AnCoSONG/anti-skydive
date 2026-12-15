package dev.antiskydive.android

import android.app.Activity
import android.app.Application
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewConfiguration
import android.view.Window
import android.view.accessibility.AccessibilityEvent
import dev.antiskydive.AntiSkydive
import dev.antiskydive.InputKind
import dev.antiskydive.InputSample
import dev.antiskydive.ObservedSignal
import dev.antiskydive.SkydiveAnalyzer
import dev.antiskydive.SkydiveClock
import dev.antiskydive.SkydiveDetectedException
import dev.antiskydive.SkydiveGuardEngine
import dev.antiskydive.SkydiveGuardOptions
import dev.antiskydive.SkydiveLogger
import java.util.WeakHashMap

/**
 * Android platform binding (Web: `createSkydiveGuard`). Observes every touch, mouse, stylus and
 * key event of the windows it is attached to by wrapping their `Window.Callback`
 * (`dispatchTouchEvent`, `dispatchKeyEvent`, `dispatchGenericMotionEvent`), plus clicks performed
 * by accessibility services and activity navigation, and feeds them to a [SkydiveGuardEngine].
 *
 * Most apps call [AntiSkydive.install] once in `Application.onCreate`, which creates a guard and
 * attaches it to every activity through `Application.ActivityLifecycleCallbacks`:
 *
 * ```kotlin
 * class App : Application() {
 *     override fun onCreate() {
 *         super.onCreate()
 *         AntiSkydive.install(this) { mode = SkydiveMode.EVENT; block = true }
 *         AntiSkydive.onSkydive { error -> Telemetry.report(error.toMap()) }
 *     }
 * }
 * ```
 *
 * Native mapping (cross-platform contract): finger down → [InputKind.TOUCH]; mouse/stylus down →
 * [InputKind.POINTER_DOWN]; touch-up within the touch slop → [InputKind.CLICK]; end of a drag →
 * [InputKind.SCROLL]; mouse/stylus move and hover → [InputKind.POINTER_MOVE]; key down (no
 * repeats) → [InputKind.KEY_DOWN]; activity resumed → [InputKind.NAVIGATION]. Motion samples use
 * `MotionEvent.getEventTime()`, other samples `SystemClock.uptimeMillis()`.
 *
 * Every sample is classified with [InputSignals]; a sample carrying one of
 * [SkydiveGuardOptions.untrustedSignals] gets `trusted = false` (used by the opt-in
 * `Detectors.syntheticEvents()`).
 *
 * Window callbacks run on the UI thread; [feed], [record] and the read-only properties are
 * thread-safe and may be called from any thread.
 */
public class SkydiveGuard internal constructor(
    options: SkydiveGuardOptions,
    devices: InputDeviceLookup,
) {
    /** Creates a guard. Nothing is observed until [install] or [attach] is called. */
    @JvmOverloads
    public constructor(options: SkydiveGuardOptions = SkydiveGuardOptions()) : this(options, InputDeviceLookup.SYSTEM)

    /** Platform-independent half: analyzer, cooldown, blocking and dispatch. */
    public val engine: SkydiveGuardEngine = SkydiveGuardEngine(options, options.clock ?: UptimeClock)

    /** The pure detection engine. */
    public val analyzer: SkydiveAnalyzer get() = engine.analyzer

    /** Native signals this guard observes. */
    public val observe: Set<ObservedSignal> = options.observe.toSet()
    private val untrustedSignals: Set<String> = options.untrustedSignals.toSet()
    private val accessibilityActionsUntrusted = options.accessibilityActionsUntrusted
    private val fatalHandler = options.fatalHandler
    internal val classifier = SignalClassifier(devices)

    private val windows = WeakHashMap<Window, SkydiveWindowCallback>()
    private var application: Application? = null

    @Volatile
    private var _running = true

    @Volatile
    internal var lastPhysicalInputAt: Double = Double.NEGATIVE_INFINITY

    /** `false` after [stop]: attached windows pass input through untouched. */
    public val running: Boolean get() = _running

    /** Last dispatched detection, if any. */
    public val lastError: SkydiveDetectedException? get() = engine.lastError

    /** `true` while blocking input after a detection (requires `block = true`). */
    public val blocking: Boolean get() = engine.blocking

    /** Resumes observation after [stop]. */
    public fun start() {
        _running = true
    }

    /** Pauses observation; windows stay wrapped but input passes through untouched. */
    public fun stop() {
        _running = false
    }

    /**
     * Attaches to every activity of [application]: activities created from now on, and already
     * running ones at their next `onStart`. Idempotent.
     */
    public fun install(application: Application): SkydiveGuard {
        synchronized(windows) {
            if (this.application === application) return this
            this.application?.unregisterActivityLifecycleCallbacks(lifecycle)
            this.application = application
        }
        application.registerActivityLifecycleCallbacks(lifecycle)
        return this
    }

    /** Stops tracking activities and detaches from every window. */
    public fun uninstall() {
        val app = synchronized(windows) { application.also { application = null } }
        app?.unregisterActivityLifecycleCallbacks(lifecycle)
        val attached = synchronized(windows) { windows.keys.toList() }
        attached.forEach(::detach)
    }

    /** Attaches to [activity]'s window. */
    public fun attach(activity: Activity): Boolean = attach(activity.window)

    /**
     * Wraps [window]'s callback (activities, dialogs, any window you own). Must be called on the
     * window's UI thread after the window has a callback. Returns `false` if it has none.
     */
    public fun attach(window: Window): Boolean {
        val wrapper: SkydiveWindowCallback
        synchronized(windows) {
            if (windows.containsKey(window)) return true
            val current = window.callback ?: return false
            if (current is SkydiveWindowCallback && current.guard === this) return true
            val slop = ViewConfiguration.get(window.context).scaledTouchSlop
            wrapper = SkydiveWindowCallback(current, this, window, slop)
            window.callback = wrapper
            windows[window] = wrapper
        }
        window.peekDecorView()?.let { if (isAttachedToWindowCompat(it)) wrapper.installAccessibility() }
        return true
    }

    /** Restores [window]'s original callback (or turns the wrapper into a pass-through if it was re-wrapped). */
    public fun detach(window: Window) {
        val wrapper = synchronized(windows) { windows.remove(window) } ?: return
        wrapper.active = false
        if (window.callback === wrapper) window.callback = wrapper.delegate
        wrapper.uninstallAccessibility()
    }

    /** `true` when [view] lives in a window this guard observes. */
    public fun isAttached(view: View): Boolean {
        val root = view.rootView
        return synchronized(windows) { windows.keys.any { it.peekDecorView() === root } }
    }

    /**
     * Feeds a fully formed sample.
     * @throws SkydiveDetectedException in `THROW` mode when the detection is dispatched.
     */
    public fun feed(sample: InputSample): SkydiveDetectedException? = engine.feed(sample)

    /**
     * Records an operation of [kind] now (submits, navigation in single-activity apps, API calls...).
     * @throws SkydiveDetectedException in `THROW` mode when the detection is dispatched.
     */
    @JvmOverloads
    public fun record(
        kind: InputKind,
        target: String? = null,
        x: Double? = null,
        y: Double? = null,
        pointerType: String? = null,
        trusted: Boolean? = null,
    ): SkydiveDetectedException? = engine.record(kind, x, y, pointerType, trusted, target)

    /** Clears history, cooldown, blocking and [lastError]. */
    public fun reset(): Unit = engine.reset()

    /**
     * A `TextWatcher` that records [InputKind.INPUT] on every user edit. Add it to fields whose
     * typing speed matters. Programmatic `setText` calls are recorded too, so add the watcher
     * after initial values are set.
     */
    @JvmOverloads
    public fun textWatcher(target: String? = null): TextWatcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable?) {
            if (_running && ObservedSignal.INPUT in observe) {
                feedObserved(InputSample(InputKind.INPUT, engine.now(), target = target), null)
            }
        }
    }

    /** `false` when [signals] contains one of the configured untrusted signals. */
    public fun trusted(signals: Set<String>): Boolean {
        for (s in signals) if (s in untrustedSignals) return false
        return true
    }

    /**
     * Entry point for platform bindings (window callbacks, the Compose modifier, custom views)
     * that observe native input themselves. Unlike [feed] it never throws: in `THROW` mode the
     * exception goes to `fatalHandler`. Does nothing after [stop].
     *
     * @return `true` when the native event must be blocked.
     */
    public fun feedObserved(sample: InputSample): Boolean = _running && feedObserved(sample, null)

    internal fun feedObserved(sample: InputSample, cancel: (() -> Unit)?): Boolean {
        var blocked = false
        try {
            engine.feed(sample) {
                blocked = true
                cancel?.invoke()
            }
        } catch (e: SkydiveDetectedException) {
            try {
                fatalHandler(e)
            } catch (t: SkydiveDetectedException) {
                throw t
            } catch (t: Throwable) {
                AntiSkydive.logger.log("fatalHandler failed", t)
            }
        }
        return blocked
    }

    internal fun onAccessibilityClick(event: AccessibilityEvent) {
        if (!_running || ObservedSignal.ACCESSIBILITY_ACTION !in observe) return
        val now = engine.now()
        if (now - lastPhysicalInputAt <= ACCESSIBILITY_CORRELATION_MS) return
        val signals = setOf(InputSignals.ACCESSIBILITY_ACTION)
        val trusted = if (accessibilityActionsUntrusted && !trusted(signals)) false else null
        feedObserved(
            InputSample(InputKind.CLICK, now, trusted = trusted, target = event.className?.toString(), signals = signals),
            null,
        )
    }

    private val lifecycle = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
            attach(activity)
        }

        override fun onActivityStarted(activity: Activity) {
            attach(activity)
        }

        override fun onActivityResumed(activity: Activity) {
            if (_running && ObservedSignal.NAVIGATION in observe) {
                feedObserved(InputSample(InputKind.NAVIGATION, engine.now(), target = activity.javaClass.simpleName), null)
            }
        }

        override fun onActivityDestroyed(activity: Activity) {
            detach(activity.window)
        }

        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    }

    public companion object {
        /** Clicks reported by accessibility within this many ms after physical input belong to that input. */
        public const val ACCESSIBILITY_CORRELATION_MS: Double = 500.0

        @Volatile
        private var _current: SkydiveGuard? = null

        /** The guard created by [installGlobal] / [AntiSkydive.install], if any. */
        @JvmStatic
        public val current: SkydiveGuard? get() = _current

        /**
         * Creates the process-wide guard, attaches it to every activity of [application] and
         * routes SDK diagnostics to `android.util.Log` (tag `AntiSkydive`). Replaces any previous
         * global guard.
         */
        @JvmStatic
        @JvmOverloads
        public fun installGlobal(application: Application, options: SkydiveGuardOptions = SkydiveGuardOptions()): SkydiveGuard {
            AntiSkydive.logger = AndroidLogger
            val guard = SkydiveGuard(options)
            synchronized(this) {
                _current?.uninstall()
                _current = guard
            }
            return guard.install(application)
        }

        /** Uninstalls the global guard. */
        @JvmStatic
        public fun uninstallGlobal() {
            synchronized(this) {
                _current?.uninstall()
                _current = null
            }
        }

        private fun isAttachedToWindowCompat(view: View): Boolean =
            if (Build.VERSION.SDK_INT >= 19) view.isAttachedToWindow else view.windowToken != null
    }
}

private object UptimeClock : SkydiveClock {
    override fun now(): Double = SystemClock.uptimeMillis().toDouble()
}

private object AndroidLogger : SkydiveLogger {
    override fun log(message: String, throwable: Throwable?) {
        android.util.Log.w("AntiSkydive", message, throwable)
    }
}
