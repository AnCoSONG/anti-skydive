package dev.antiskydive

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Port of `packages/core/test/guard.test.ts` (engine half) plus threading and JSON cases. */
@OptIn(ExperimentalCoroutinesApi::class)
class GuardEngineTest {
    private class FakeClock : SkydiveClock {
        var t = 0.0
        override fun now() = t
        fun tick(ms: Double) { t += ms }
    }

    private fun engine(clock: FakeClock, configure: SkydiveGuardOptions.() -> Unit = {}) =
        SkydiveGuardEngine(
            skydiveGuardOptions {
                detectors = listOf(Detectors.minInterval())
                configure()
            },
            clock,
        )

    @After
    fun tearDown() = AntiSkydive.clearSkydiveHandlers()

    @Test
    fun `event mode calls global handlers then onDetect and emits on the events flow`() = runTest(UnconfinedTestDispatcher()) {
        val c = FakeClock()
        val order = mutableListOf<String>()
        val off = AntiSkydive.onSkydive { order += "global" }
        val g = engine(c) { onDetect = { order += "local" } }
        val next = async { AntiSkydive.events.first() }
        repeat(5) { c.tick(10.0); g.record(InputKind.CLICK) }
        val emitted = next.await()
        assertEquals(listOf("global", "local"), order)
        assertSame(g.lastError, emitted)
        assertEquals(SKYDIVE_ERROR_CODE, emitted.code)
        off()
    }

    @Test
    fun `throw mode throws from record`() {
        val c = FakeClock()
        val g = engine(c) { mode = SkydiveMode.THROW }
        try {
            repeat(5) { c.tick(5.0); g.record(InputKind.CLICK) }
            fail("expected SkydiveDetectedException")
        } catch (e: SkydiveDetectedError) {
            assertTrue(isSkydiveError(e))
            assertTrue(isSkydiveError(IllegalStateException(e)))
            assertFalse(isSkydiveError(IllegalStateException()))
        }
    }

    @Test
    fun `report mode calls report and does not emit events`() {
        val c = FakeClock()
        val reports = mutableListOf<SkydiveDetectedException>()
        val sent = mutableListOf<Pair<String, String>>()
        val g = engine(c) {
            mode = SkydiveMode.REPORT
            report = { reports += it }
            reportUrl = "https://example.test/skydive"
            reportSender = ReportSender { url, json -> sent += url to json }
        }
        repeat(5) { c.tick(5.0); g.record(InputKind.CLICK) }
        assertEquals(1, reports.size)
        assertEquals(1, sent.size)
        assertEquals("https://example.test/skydive", sent[0].first)
        assertTrue(sent[0].second.contains("\"code\":\"SKYDIVE_DETECTED\""))
    }

    @Test
    fun `cooldown limits dispatches while every detection is still returned`() {
        val c = FakeClock()
        val calls = AtomicInteger()
        AntiSkydive.onSkydive { calls.incrementAndGet() }
        val g = engine(c) { cooldownMs = 1000.0 }
        val results = (0 until 20).map { c.tick(5.0); g.record(InputKind.CLICK) }
        assertTrue(results.count { it != null } > 1)
        assertEquals(1, calls.get())
    }

    @Test
    fun `block cancels the offending event and keeps blocking non-move operations for blockForMs`() {
        val c = FakeClock()
        val g = engine(c) { block = true; blockForMs = 500.0 }
        var delivered = 0
        fun click() {
            c.tick(10.0)
            var cancelled = false
            g.feed(InputSample(InputKind.CLICK, c.now())) { cancelled = true }
            if (!cancelled) delivered++
        }
        repeat(5) { click() }
        assertEquals(4, delivered)
        c.tick(300.0)
        var moveCancelled = false
        g.feed(InputSample(InputKind.POINTER_MOVE, c.now(), 1.0, 1.0, PointerType.MOUSE)) { moveCancelled = true }
        assertFalse(moveCancelled)
        click()
        assertEquals(4, delivered)
        assertTrue(g.blocking)
        c.tick(600.0)
        assertFalse(g.blocking)
    }

    @Test
    fun `a throwing global handler does not break others`() {
        val c = FakeClock()
        val logged = mutableListOf<String>()
        val previous = AntiSkydive.logger
        AntiSkydive.logger = SkydiveLogger { m, _ -> logged += m }
        try {
            val good = AtomicInteger()
            AntiSkydive.onSkydive { throw IllegalStateException("boom") }
            AntiSkydive.onSkydive { good.incrementAndGet() }
            val g = engine(c)
            repeat(5) { c.tick(5.0); g.record(InputKind.CLICK) }
            assertEquals(1, good.get())
            assertEquals(listOf("onSkydive handler failed"), logged)
        } finally {
            AntiSkydive.logger = previous
        }
    }

    @Test
    fun `unsubscribe and clear remove handlers and duplicates register once`() {
        val c = FakeClock()
        val calls = AtomicInteger()
        val h = SkydiveHandler { calls.incrementAndGet() }
        val off = AntiSkydive.onSkydive(h)
        AntiSkydive.onSkydive(h)
        val g = engine(c) { cooldownMs = 0.0 }
        repeat(5) { c.tick(5.0); g.record(InputKind.CLICK) }
        assertEquals(1, calls.get())
        off.unsubscribe()
        c.tick(5.0); g.record(InputKind.CLICK)
        assertEquals(1, calls.get())
    }

    @Test
    fun `reset clears history, cooldown, blocking and lastError`() {
        val c = FakeClock()
        val g = engine(c) { block = true }
        repeat(5) { c.tick(5.0); g.record(InputKind.CLICK) }
        assertNotNull(g.lastError)
        assertTrue(g.blocking)
        g.reset()
        assertNull(g.lastError)
        assertFalse(g.blocking)
        c.tick(5.0)
        assertNull(g.record(InputKind.CLICK))
    }

    @Test
    fun `serializes to the cross-platform JSON shape`() {
        val c = FakeClock()
        val g = engine(c) { source = "checkout" }
        var err: SkydiveDetectedException? = null
        repeat(5) { c.tick(5.0); err = g.record(InputKind.CLICK) ?: err }
        val e = err!!
        val map = e.toMap()
        assertEquals(
            listOf("name", "code", "message", "detector", "reason", "score", "speedup", "kind", "source", "timestamp", "findings"),
            map.keys.toList(),
        )
        assertEquals("SkydiveDetectedError", map["name"])
        assertEquals("minInterval", map["detector"])
        assertEquals("click", map["kind"])
        assertEquals("checkout", map["source"])
        assertEquals(
            "[anti-skydive] Superhuman click input detected by \"minInterval\": " +
                "4 consecutive click intervals below 133ms (median 5.0ms) (~80.0x human speed)",
            e.message,
        )
        val json = e.toJson()
        assertTrue(json.startsWith("{\"name\":\"SkydiveDetectedError\",\"code\":\"SKYDIVE_DETECTED\","))
        assertTrue(json.contains("\"findings\":[{\"detector\":\"minInterval\""))
        assertTrue(json.contains("\"intervals\":[5,5,5,5]"))
    }

    @Test
    fun `strongest finding wins and speedup is the max over findings`() {
        val e = SkydiveDetectedException(
            listOf(Finding("a", "ra", 0.81, 3.0), Finding("b", "rb", 0.95), Finding("c", "rc", 0.9, 12.0)),
            InputSample(InputKind.TOUCH, 0.0),
        )
        assertEquals(listOf("b", "c", "a"), e.findings.map { it.detector })
        assertEquals("b", e.detector)
        assertEquals(12.0, e.speedup!!, 0.0)
        assertFalse(e.toMap().containsKey("source"))
    }

    @Test
    fun `engine is safe under concurrent feeding`() {
        val handled = AtomicInteger()
        AntiSkydive.onSkydive { handled.incrementAndGet() }
        val g = SkydiveGuardEngine(skydiveGuardOptions { cooldownMs = 0.0 })
        val pool = Executors.newFixedThreadPool(8)
        val done = CountDownLatch(8)
        repeat(8) {
            pool.execute {
                repeat(2_000) { g.record(InputKind.CLICK, 10.0, 10.0, PointerType.TOUCH) }
                done.countDown()
            }
        }
        assertTrue(done.await(30, TimeUnit.SECONDS))
        pool.shutdown()
        assertTrue(handled.get() > 0)
        assertNotNull(g.lastError)
    }
}
