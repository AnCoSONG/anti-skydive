package dev.antiskydive

import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** A global detection handler, see [AntiSkydive.onSkydive]. */
public fun interface SkydiveHandler {
    public fun onSkydive(error: SkydiveDetectedException)
}

/** Removes a registration returned by [AntiSkydive.onSkydive]. Idempotent. */
public fun interface Unsubscribe {
    public fun unsubscribe()

    public operator fun invoke(): Unit = unsubscribe()
}

/** Destination for diagnostics the SDK itself emits (e.g. a failing handler). */
public fun interface SkydiveLogger {
    public fun log(message: String, throwable: Throwable?)
}

/**
 * Process-wide entry point: the global handler registry and the event stream.
 *
 * Every guard and analyzer-driven dispatch in the process reports here first, so the R&D team
 * handles every detection in one place:
 *
 * ```kotlin
 * AntiSkydive.onSkydive { error ->
 *     analytics.track("skydive", error.toMap())
 * }
 * ```
 *
 * All members are thread-safe.
 */
public object AntiSkydive {
    private val handlers = CopyOnWriteArrayList<SkydiveHandler>()

    private val _events = MutableSharedFlow<SkydiveDetectedException>(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /**
     * Detections dispatched in [SkydiveMode.EVENT] mode. Hot, never completes, no replay;
     * slow collectors lose the oldest items beyond a buffer of 64.
     */
    @JvmStatic
    public val events: SharedFlow<SkydiveDetectedException> = _events.asSharedFlow()

    /** Where SDK diagnostics go. The Android binding routes this to `android.util.Log`. */
    @JvmStatic
    @Volatile
    public var logger: SkydiveLogger = SkydiveLogger { message, t ->
        System.err.println("[anti-skydive] $message")
        t?.printStackTrace()
    }

    /**
     * Registers a global handler invoked for every dispatched detection, from every guard, in
     * every mode, **before** the mode-specific behaviour. Handlers run in registration order on
     * the thread that observed the input (the main thread for UI input). Registering the same
     * instance twice has no effect.
     *
     * @return an [Unsubscribe] that removes this handler.
     */
    @JvmStatic
    public fun onSkydive(handler: SkydiveHandler): Unsubscribe {
        handlers.addIfAbsent(handler)
        return Unsubscribe { offSkydive(handler) }
    }

    /** Removes [handler]. */
    @JvmStatic
    public fun offSkydive(handler: SkydiveHandler) {
        handlers.remove(handler)
    }

    /** Removes every global handler. */
    @JvmStatic
    public fun clearSkydiveHandlers() {
        handlers.clear()
    }

    /** Delivers [error] to every global handler. A throwing handler never breaks the others. */
    @JvmStatic
    public fun emitSkydive(error: SkydiveDetectedException) {
        for (h in handlers) {
            try {
                h.onSkydive(error)
            } catch (t: Throwable) {
                logger.log("onSkydive handler failed", t)
            }
        }
    }

    internal fun emitEvent(error: SkydiveDetectedException) {
        _events.tryEmit(error)
    }
}
