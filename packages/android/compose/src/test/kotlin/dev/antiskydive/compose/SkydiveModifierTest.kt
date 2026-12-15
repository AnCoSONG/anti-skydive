package dev.antiskydive.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import dev.antiskydive.AntiSkydive
import dev.antiskydive.Detectors
import dev.antiskydive.InputKind
import dev.antiskydive.InputSample
import dev.antiskydive.SkydiveDetectedException
import dev.antiskydive.android.SkydiveGuard
import dev.antiskydive.skydiveGuardOptions
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SkydiveModifierTest {
    @get:Rule
    val compose = createComposeRule()

    @After
    fun tearDown() = AntiSkydive.clearSkydiveHandlers()

    private var clicks = 0

    private fun setContent(guard: SkydiveGuard, target: String = "pay") {
        compose.setContent {
            Box(
                Modifier
                    .size(200.dp)
                    .testTag("box")
                    .skydiveGuard(guard, target)
                    .clickable { clicks++ },
            )
        }
    }

    private fun taps(n: Int, gapMs: Long, holdMs: Long = 5) {
        compose.onNodeWithTag("box").performTouchInput {
            repeat(n) {
                down(center)
                advanceEventTime(holdMs)
                up()
                advanceEventTime(gapMs)
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun `maps taps to touch and click samples with the target label`() {
        val samples = mutableListOf<InputSample>()
        val guard = SkydiveGuard(skydiveGuardOptions { detectors = listOf(dev.antiskydive.Detector("probe") { s, _ -> samples += s; null }) })
        setContent(guard)
        taps(1, gapMs = 500, holdMs = 80)
        assertEquals(listOf(InputKind.TOUCH, InputKind.CLICK), samples.map { it.kind })
        assertTrue(samples.all { it.target == "pay" && it.pointerType == "touch" })
        assertEquals(80.0, samples[1].t - samples[0].t, 0.0)
        assertEquals(1, clicks)
    }

    @Test
    fun `detects 26x tapping and leaves human tapping alone`() {
        val handled = mutableListOf<SkydiveDetectedException>()
        AntiSkydive.onSkydive { handled += it }
        val guard = SkydiveGuard()
        setContent(guard)
        taps(6, gapMs = 450, holdMs = 90)
        assertTrue(handled.isEmpty())
        taps(20, gapMs = 10, holdMs = 5)
        assertEquals(1, handled.size)
        assertTrue((handled[0].speedup ?: 0.0) > 20)
        assertEquals("pay", handled[0].sample.target)
    }

    @Test
    fun `blocking consumes the gesture so clickable never fires`() {
        val guard = SkydiveGuard(
            skydiveGuardOptions {
                block = true
                blockForMs = 60_000.0
                detectors = listOf(Detectors.minInterval(sameSpotPx = 0.0))
            },
        )
        setContent(guard)
        taps(10, gapMs = 10, holdMs = 2)
        val before = clicks
        assertTrue("some taps must be blocked, got $before", before < 10)
        taps(3, gapMs = 600, holdMs = 80)
        assertEquals(before, clicks)
        assertTrue(guard.blocking)
    }
}
