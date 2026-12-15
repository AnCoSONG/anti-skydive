package dev.antiskydive.compose

import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType as ComposePointerType
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.debugInspectorInfo
import dev.antiskydive.InputKind
import dev.antiskydive.InputSample
import dev.antiskydive.ObservedSignal
import dev.antiskydive.PointerType
import dev.antiskydive.android.SkydiveGuard

/**
 * Guards this subtree against superhuman-speed input (iOS: `.skydiveGuard()`).
 *
 * - In windows the [guard] already observes through its `Window.Callback` wrapper (every
 *   activity after `AntiSkydive.install`), samples are not fed twice: the modifier only enforces
 *   blocking for this subtree.
 * - Elsewhere (Compose `Dialog` / `Popup` windows, or apps that never call `install`) it maps
 *   pointer input to samples exactly like the window binding: finger down → `touch`, mouse/stylus
 *   down → `pointerdown`, release within the touch slop → `click`, end of a drag → `scroll`,
 *   mouse/stylus move → `pointermove`, labelled with [target].
 *
 * While the guard blocks (`block = true` after a detection), every pointer change of the
 * current gesture is consumed in the `Initial` pass, so `clickable` and other gesture detectors
 * below never fire. Exceptions in `THROW` mode go to the guard's `fatalHandler`.
 *
 * ```kotlin
 * Button(onClick = ::pay, modifier = Modifier.skydiveGuard(target = "pay")) { Text("Pay") }
 * ```
 *
 * @param guard guard to feed; defaults to the global guard ([SkydiveGuard.current]). When there
 *   is none, the modifier does nothing.
 * @param target label copied to samples, e.g. the screen or control name.
 */
public fun Modifier.skydiveGuard(guard: SkydiveGuard? = null, target: String? = null): Modifier = composed(
    inspectorInfo = debugInspectorInfo {
        name = "skydiveGuard"
        properties["guard"] = guard
        properties["target"] = target
    },
) {
    val g = guard ?: SkydiveGuard.current ?: return@composed Modifier
    val view = LocalView.current
    Modifier.pointerInput(g, target, view) {
        val slop = viewConfiguration.touchSlop
        val downs = HashMap<PointerId, Offset>()
        val moved = HashSet<PointerId>()
        var suppress = false
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val observedByWindow = g.isAttached(view)
                var blocked = false
                for (change in event.changes) {
                    val pointerType = pointerTypeOf(change.type)
                    val id = change.id
                    when {
                        change.changedToDownIgnoreConsumed() -> {
                            downs[id] = change.position
                            moved.remove(id)
                            val touch = pointerType == PointerType.TOUCH
                            val kind = if (touch) InputKind.TOUCH else InputKind.POINTER_DOWN
                            val signal = if (touch) ObservedSignal.TOUCH else ObservedSignal.POINTER_DOWN
                            blocked = blocked or g.observe(kind, signal, change, pointerType, target, observedByWindow)
                        }
                        change.changedToUpIgnoreConsumed() -> {
                            val start = downs.remove(id)
                            val wasMoved = moved.remove(id) || (start != null && (change.position - start).getDistance() > slop)
                            val kind = if (wasMoved) InputKind.SCROLL else InputKind.CLICK
                            val signal = if (wasMoved) ObservedSignal.SCROLL else ObservedSignal.CLICK
                            blocked = blocked or g.observe(kind, signal, change, pointerType, target, observedByWindow)
                        }
                        change.positionChanged() -> {
                            val start = downs[id]
                            if (start != null && (change.position - start).getDistance() > slop) moved.add(id)
                            if (pointerType != PointerType.TOUCH) {
                                g.observe(InputKind.POINTER_MOVE, ObservedSignal.POINTER_MOVE, change, pointerType, target, observedByWindow)
                            }
                        }
                    }
                }
                if (blocked) suppress = true
                if (suppress) event.changes.forEach { it.consume() }
                if (event.changes.none { it.pressed }) suppress = false
            }
        }
    }
}

/** Returns `true` when the change must be blocked. */
private fun SkydiveGuard.observe(
    kind: InputKind,
    signal: ObservedSignal,
    change: PointerInputChange,
    pointerType: String,
    target: String?,
    observedByWindow: Boolean,
): Boolean {
    if (observedByWindow || signal !in observe) return kind != InputKind.POINTER_MOVE && running && blocking
    val sample = InputSample(
        kind = kind,
        t = change.uptimeMillis.toDouble(),
        x = change.position.x.toDouble(),
        y = change.position.y.toDouble(),
        pointerType = pointerType,
        target = target,
    )
    return feedObserved(sample)
}

private fun pointerTypeOf(type: ComposePointerType): String = when (type) {
    ComposePointerType.Mouse -> PointerType.MOUSE
    ComposePointerType.Stylus, ComposePointerType.Eraser -> PointerType.PEN
    else -> PointerType.TOUCH
}
