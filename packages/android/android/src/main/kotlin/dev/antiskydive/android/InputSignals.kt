package dev.antiskydive.android

import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import dev.antiskydive.PointerType

/**
 * Names of the injection signals Android exposes on input events. Each one alone is weak
 * evidence; [dev.antiskydive.SkydiveGuardOptions.untrustedSignals] decides which ones make a
 * sample `trusted = false`.
 */
public object InputSignals {
    /** `deviceId <= 0` on a motion event (Instrumentation, `adb shell input`, `injectInputEvent`), or `InputDevice.isVirtual`. */
    public const val VIRTUAL_DEVICE: String = "virtual-device"

    /** `deviceId` that no registered `InputDevice` owns. */
    public const val UNREGISTERED_DEVICE: String = "unregistered-device"

    /** `MotionEvent.TOOL_TYPE_UNKNOWN` (e.g. `MotionEvent.obtain` without pointer properties). */
    public const val UNKNOWN_TOOL: String = "unknown-tool"

    /** `SOURCE_UNKNOWN`, or a pointer event whose source is not of the pointer class. */
    public const val UNKNOWN_SOURCE: String = "unknown-source"

    /** Gesture synthesized by an accessibility service (`dispatchGesture`, framework flag `0x8`). */
    public const val GENERATED_GESTURE: String = "generated-gesture"

    /** Key event from the virtual keyboard device that was not sent by a soft keyboard (IME). */
    public const val VIRTUAL_KEY: String = "virtual-key"

    /** Click performed by an accessibility service with no physical input before it. */
    public const val ACCESSIBILITY_ACTION: String = "accessibility-action"

    /** The window was (partially) obscured by an overlay (tapjacking indicator, not injection). */
    public const val OBSCURED: String = "obscured"

    /** `MotionEvent.FLAG_IS_GENERATED_GESTURE`, hidden framework API. */
    internal const val FLAG_IS_GENERATED_GESTURE: Int = 0x8

    /** `MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED`, public since API 29. */
    internal const val FLAG_WINDOW_IS_PARTIALLY_OBSCURED: Int = 0x2

    internal fun pointerType(toolType: Int): String = when (toolType) {
        MotionEvent.TOOL_TYPE_MOUSE -> PointerType.MOUSE
        MotionEvent.TOOL_TYPE_STYLUS, MotionEvent.TOOL_TYPE_ERASER -> PointerType.PEN
        else -> PointerType.TOUCH
    }
}

/** Resolves input devices. Results are cached per id because lookups may cross a binder. */
internal fun interface InputDeviceLookup {
    /** `null` when unregistered, otherwise whether the device is virtual. */
    fun isVirtual(deviceId: Int): Boolean?

    companion object {
        val SYSTEM: InputDeviceLookup = CachingLookup { id -> InputDevice.getDevice(id)?.isVirtual }
    }
}

private class CachingLookup(private val resolve: (Int) -> Boolean?) : InputDeviceLookup {
    private val cache = HashMap<Int, Int>()

    override fun isVirtual(deviceId: Int): Boolean? = synchronized(cache) {
        val cached = cache.getOrPut(deviceId) {
            when (resolve(deviceId)) {
                null -> 0
                false -> 1
                true -> 2
            }
        }
        when (cached) {
            0 -> null
            1 -> false
            else -> true
        }
    }
}

/** Extracts injection signals from native events. Pure function of the event fields. */
internal class SignalClassifier(private val devices: InputDeviceLookup = InputDeviceLookup.SYSTEM) {
    fun motion(ev: MotionEvent, pointerIndex: Int): Set<String> {
        var out: MutableSet<String>? = null
        fun add(s: String) {
            (out ?: HashSet<String>(4).also { out = it }).add(s)
        }
        val deviceId = ev.deviceId
        if (deviceId <= 0) {
            add(InputSignals.VIRTUAL_DEVICE)
        } else {
            when (devices.isVirtual(deviceId)) {
                null -> add(InputSignals.UNREGISTERED_DEVICE)
                true -> add(InputSignals.VIRTUAL_DEVICE)
                false -> Unit
            }
        }
        if (ev.getToolType(pointerIndex) == MotionEvent.TOOL_TYPE_UNKNOWN) add(InputSignals.UNKNOWN_TOOL)
        val source = ev.source
        if (source == InputDevice.SOURCE_UNKNOWN || source and InputDevice.SOURCE_CLASS_POINTER == 0) {
            add(InputSignals.UNKNOWN_SOURCE)
        }
        val flags = ev.flags
        if (flags and InputSignals.FLAG_IS_GENERATED_GESTURE != 0) add(InputSignals.GENERATED_GESTURE)
        if (flags and (MotionEvent.FLAG_WINDOW_IS_OBSCURED or InputSignals.FLAG_WINDOW_IS_PARTIALLY_OBSCURED) != 0) {
            add(InputSignals.OBSCURED)
        }
        return out ?: emptySet()
    }

    fun key(ev: KeyEvent): Set<String> {
        var out: MutableSet<String>? = null
        fun add(s: String) {
            (out ?: HashSet<String>(4).also { out = it }).add(s)
        }
        val deviceId = ev.deviceId
        if (deviceId == KeyCharacterMap.VIRTUAL_KEYBOARD) {
            if (ev.flags and KeyEvent.FLAG_SOFT_KEYBOARD == 0) add(InputSignals.VIRTUAL_KEY)
        } else if (deviceId <= 0) {
            add(InputSignals.VIRTUAL_DEVICE)
        } else {
            when (devices.isVirtual(deviceId)) {
                null -> add(InputSignals.UNREGISTERED_DEVICE)
                true -> add(InputSignals.VIRTUAL_DEVICE)
                false -> Unit
            }
        }
        if (ev.source == InputDevice.SOURCE_UNKNOWN) add(InputSignals.UNKNOWN_SOURCE)
        return out ?: emptySet()
    }
}
