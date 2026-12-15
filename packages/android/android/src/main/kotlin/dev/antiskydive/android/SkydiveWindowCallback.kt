package dev.antiskydive.android

import android.os.Build
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.Menu
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeProvider
import android.os.Bundle
import dev.antiskydive.InputKind
import dev.antiskydive.InputSample
import dev.antiskydive.ObservedSignal
import dev.antiskydive.PointerType
import kotlin.math.hypot

/**
 * Wraps an existing `Window.Callback`. Observes input before the window's views see it and,
 * while the guard blocks, swallows operations. A gesture that becomes blocked mid-way is
 * cancelled for the views with a synthetic `ACTION_CANCEL`, so view state stays consistent.
 */
internal class SkydiveWindowCallback(
    val delegate: Window.Callback,
    val guard: SkydiveGuard,
    private val window: Window,
    private val touchSlop: Int,
) : Window.Callback by delegate {

    @Volatile
    var active = true

    private val downX = FloatArray(MAX_POINTERS)
    private val downY = FloatArray(MAX_POINTERS)
    private val moved = BooleanArray(MAX_POINTERS)
    private var suppressGesture = false
    private var gestureDelivered = false
    private val blockedKeys = HashSet<Int>()
    private var accessibilityDelegate: AccessibilityTap? = null

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) suppressGesture = false
        val blocked = active && guard.running && observeMotion(event, action)
        if (blocked && !suppressGesture) {
            suppressGesture = true
            if (gestureDelivered) {
                val cancel = MotionEvent.obtain(event)
                cancel.action = MotionEvent.ACTION_CANCEL
                delegate.dispatchTouchEvent(cancel)
                cancel.recycle()
                gestureDelivered = false
            }
        }
        if (suppressGesture) return true
        gestureDelivered = action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_CANCEL
        return delegate.dispatchTouchEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (active && guard.running) {
            val action = event.actionMasked
            val pointerType = InputSignals.pointerType(event.getToolType(0))
            val kind = when {
                action == MotionEvent.ACTION_HOVER_MOVE && pointerType != PointerType.TOUCH &&
                    ObservedSignal.POINTER_MOVE in guard.observe -> InputKind.POINTER_MOVE
                action == MotionEvent.ACTION_SCROLL && ObservedSignal.SCROLL in guard.observe -> InputKind.SCROLL
                else -> null
            }
            if (kind != null && guard.feedObserved(motionSample(kind, event, 0, pointerType), null) &&
                kind != InputKind.POINTER_MOVE
            ) {
                return true
            }
        }
        return delegate.dispatchGenericMotionEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount == 0 && active && guard.running) {
                    guard.lastPhysicalInputAt = guard.engine.now()
                    if (ObservedSignal.KEY_DOWN in guard.observe) {
                        val signals = guard.classifier.key(event)
                        val sample = InputSample(
                            InputKind.KEY_DOWN,
                            event.eventTime.toDouble(),
                            trusted = guard.trusted(signals),
                            signals = signals,
                        )
                        if (guard.feedObserved(sample, null)) blockedKeys.add(code)
                    }
                }
                if (code in blockedKeys) return true
            }
            KeyEvent.ACTION_UP -> if (blockedKeys.remove(code)) return true
        }
        return delegate.dispatchKeyEvent(event)
    }

    override fun onAttachedToWindow() {
        delegate.onAttachedToWindow()
        installAccessibility()
    }

    override fun onProvideKeyboardShortcuts(data: MutableList<KeyboardShortcutGroup>?, menu: Menu?, deviceId: Int) {
        if (Build.VERSION.SDK_INT >= 24) delegate.onProvideKeyboardShortcuts(data, menu, deviceId)
    }

    override fun onPointerCaptureChanged(hasCapture: Boolean) {
        if (Build.VERSION.SDK_INT >= 26) delegate.onPointerCaptureChanged(hasCapture)
    }

    /** Returns `true` when the guard asked to block this event. */
    private fun observeMotion(event: MotionEvent, action: Int): Boolean {
        val observe = guard.observe
        when (action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val index = event.actionIndex
                val id = event.getPointerId(index)
                if (id < MAX_POINTERS) {
                    downX[id] = event.getX(index)
                    downY[id] = event.getY(index)
                    moved[id] = false
                }
                guard.lastPhysicalInputAt = guard.engine.now()
                val pointerType = InputSignals.pointerType(event.getToolType(index))
                val kind = if (pointerType == PointerType.TOUCH) InputKind.TOUCH else InputKind.POINTER_DOWN
                val signal = if (kind == InputKind.TOUCH) ObservedSignal.TOUCH else ObservedSignal.POINTER_DOWN
                if (signal !in observe) return guard.blocking
                return guard.feedObserved(motionSample(kind, event, index, pointerType), null)
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until event.pointerCount) {
                    val id = event.getPointerId(i)
                    if (id < MAX_POINTERS && !moved[id] &&
                        hypot(event.getX(i) - downX[id], event.getY(i) - downY[id]) > touchSlop
                    ) {
                        moved[id] = true
                    }
                }
                val pointerType = InputSignals.pointerType(event.getToolType(0))
                if (pointerType != PointerType.TOUCH && ObservedSignal.POINTER_MOVE in observe) {
                    guard.feedObserved(motionSample(InputKind.POINTER_MOVE, event, 0, pointerType), null)
                }
                return false
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val index = event.actionIndex
                val id = event.getPointerId(index)
                val wasMoved = id < MAX_POINTERS && (
                    moved[id] || hypot(event.getX(index) - downX[id], event.getY(index) - downY[id]) > touchSlop
                    )
                guard.lastPhysicalInputAt = guard.engine.now()
                val kind = if (wasMoved) InputKind.SCROLL else InputKind.CLICK
                val signal = if (wasMoved) ObservedSignal.SCROLL else ObservedSignal.CLICK
                if (signal !in observe) return guard.blocking
                val pointerType = InputSignals.pointerType(event.getToolType(index))
                return guard.feedObserved(motionSample(kind, event, index, pointerType), null)
            }
            else -> return false
        }
    }

    private fun motionSample(kind: InputKind, event: MotionEvent, index: Int, pointerType: String): InputSample {
        val signals = guard.classifier.motion(event, index)
        return InputSample(
            kind = kind,
            t = event.eventTime.toDouble(),
            x = event.getX(index).toDouble(),
            y = event.getY(index).toDouble(),
            pointerType = pointerType,
            trusted = guard.trusted(signals),
            signals = signals,
        )
    }

    fun installAccessibility() {
        if (accessibilityDelegate != null || ObservedSignal.ACCESSIBILITY_ACTION !in guard.observe) return
        val decor = window.peekDecorView() ?: return
        val previous = if (Build.VERSION.SDK_INT >= 29) decor.accessibilityDelegate else null
        if (previous is AccessibilityTap) return
        val tap = AccessibilityTap(this, previous)
        decor.accessibilityDelegate = tap
        accessibilityDelegate = tap
    }

    fun uninstallAccessibility() {
        val tap = accessibilityDelegate ?: return
        accessibilityDelegate = null
        val decor = window.peekDecorView() ?: return
        if (Build.VERSION.SDK_INT < 29 || decor.accessibilityDelegate === tap) decor.accessibilityDelegate = tap.previous
    }

    /**
     * Sees every accessibility event bubbling up to the decor view. Clicks with no physical
     * input before them were performed by an accessibility service (`ACTION_CLICK`).
     */
    private class AccessibilityTap(
        private val owner: SkydiveWindowCallback,
        val previous: View.AccessibilityDelegate?,
    ) : View.AccessibilityDelegate() {
        override fun onRequestSendAccessibilityEvent(host: ViewGroup, child: View, event: AccessibilityEvent): Boolean {
            val type = event.eventType
            if (owner.active &&
                (type == AccessibilityEvent.TYPE_VIEW_CLICKED || type == AccessibilityEvent.TYPE_VIEW_LONG_CLICKED)
            ) {
                owner.guard.onAccessibilityClick(event)
            }
            return previous?.onRequestSendAccessibilityEvent(host, child, event)
                ?: super.onRequestSendAccessibilityEvent(host, child, event)
        }

        override fun sendAccessibilityEvent(host: View, eventType: Int) {
            previous?.sendAccessibilityEvent(host, eventType) ?: super.sendAccessibilityEvent(host, eventType)
        }

        override fun sendAccessibilityEventUnchecked(host: View, event: AccessibilityEvent) {
            previous?.sendAccessibilityEventUnchecked(host, event) ?: super.sendAccessibilityEventUnchecked(host, event)
        }

        override fun dispatchPopulateAccessibilityEvent(host: View, event: AccessibilityEvent): Boolean =
            previous?.dispatchPopulateAccessibilityEvent(host, event) ?: super.dispatchPopulateAccessibilityEvent(host, event)

        override fun onPopulateAccessibilityEvent(host: View, event: AccessibilityEvent) {
            previous?.onPopulateAccessibilityEvent(host, event) ?: super.onPopulateAccessibilityEvent(host, event)
        }

        override fun onInitializeAccessibilityEvent(host: View, event: AccessibilityEvent) {
            previous?.onInitializeAccessibilityEvent(host, event) ?: super.onInitializeAccessibilityEvent(host, event)
        }

        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
            previous?.onInitializeAccessibilityNodeInfo(host, info) ?: super.onInitializeAccessibilityNodeInfo(host, info)
        }

        override fun getAccessibilityNodeProvider(host: View): AccessibilityNodeProvider? =
            if (previous != null) previous.getAccessibilityNodeProvider(host) else super.getAccessibilityNodeProvider(host)

        override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean =
            previous?.performAccessibilityAction(host, action, args) ?: super.performAccessibilityAction(host, action, args)
    }

    private companion object {
        const val MAX_POINTERS = 32
    }
}
