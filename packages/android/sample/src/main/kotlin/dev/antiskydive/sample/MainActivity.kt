package dev.antiskydive.sample

import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.antiskydive.AntiSkydive
import dev.antiskydive.SkydiveMode
import dev.antiskydive.android.guard
import dev.antiskydive.compose.skydiveGuard
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) { SampleScreen() }
            }
        }
    }

    fun reinstall(mode: SkydiveMode, block: Boolean) {
        (application as SampleApp).installGuard(mode, block)
        AntiSkydive.guard?.attach(this)
    }

    /**
     * Plays a computer-use agent: [count] taps at [intervalMs] spacing (15 ms ≈ 26x human speed),
     * injected into this window's real input path like `Instrumentation` would.
     */
    suspend fun simulateSkydive(x: Float, y: Float, count: Int = 30, intervalMs: Long = 15) {
        val decor = window.decorView
        repeat(count) { i ->
            val down = SystemClock.uptimeMillis()
            // Agents hop between targets; same-spot spam is left to the absolute rate limit.
            val px = x + (i % 4 - 1.5f) * 32f
            decor.dispatchTouchEvent(event(MotionEvent.ACTION_DOWN, down, down, px, y))
            decor.dispatchTouchEvent(event(MotionEvent.ACTION_UP, down, down + 4, px, y))
            delay(intervalMs)
        }
    }

    private fun event(action: Int, downTime: Long, time: Long, x: Float, y: Float): MotionEvent =
        MotionEvent.obtain(downTime, time, action, x, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
}

@Composable
private fun SampleScreen() {
    val activity = LocalContext.current as MainActivity
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf(SkydiveMode.EVENT) }
    var block by remember { mutableStateOf(false) }
    var taps by remember { mutableIntStateOf(0) }
    var targetCenter by remember { mutableStateOf(Pair(0f, 0f)) }
    val log = remember { mutableStateListOf<String>() }

    DisposableEffect(Unit) {
        val off = AntiSkydive.onSkydive { e ->
            val speed = e.speedup?.let { " ~%.1fx".format(it) } ?: ""
            log.add(0, "onSkydive  ${e.detector}  ${e.kind}$speed")
        }
        onDispose { off() }
    }
    LaunchedEffect(Unit) {
        AntiSkydive.events.collect { e -> log.add(0, "events     ${e.reason}") }
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("anti-skydive sample", style = MaterialTheme.typography.headlineSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SkydiveMode.entries.forEach { m ->
                FilterChip(
                    selected = mode == m,
                    onClick = { mode = m; activity.reinstall(mode, block) },
                    label = { Text(m.name.lowercase()) },
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = block, onCheckedChange = { block = it; activity.reinstall(mode, block) })
            Text("  block input after a detection")
        }
        Button(
            onClick = { taps++ },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("tap")
                .skydiveGuard(target = "tap-button")
                .onCenter { targetCenter = it },
        ) { Text("Tap me like a human  ($taps)") }
        OutlinedButton(
            onClick = { scope.launch { activity.simulateSkydive(targetCenter.first, targetCenter.second) } },
            modifier = Modifier.fillMaxWidth().testTag("skydive"),
        ) { Text("Simulate Skydive agent (26x human speed)") }
        OutlinedButton(onClick = { AntiSkydive.guard?.reset(); log.clear(); taps = 0 }, modifier = Modifier.fillMaxWidth()) {
            Text("Reset")
        }
        Card(Modifier.fillMaxWidth().weight(1f)) {
            LazyColumn(Modifier.padding(12.dp)) {
                if (log.isEmpty()) item { Text("No detections yet.") }
                items(log) { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

private fun Modifier.onCenter(block: (Pair<Float, Float>) -> Unit): Modifier =
    onGloballyPositioned { coords ->
        val pos = coords.localToWindow(Offset.Zero)
        block(pos.x + coords.size.width / 2f to pos.y + coords.size.height / 2f)
    }
