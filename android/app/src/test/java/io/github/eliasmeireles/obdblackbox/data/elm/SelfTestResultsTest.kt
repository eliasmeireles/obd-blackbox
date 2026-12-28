package io.github.eliasmeireles.obdblackbox.data.elm

import io.github.eliasmeireles.obdblackbox.ResourceTest
import io.github.eliasmeireles.obdblackbox.data.bridge.BridgeMessage
import io.github.eliasmeireles.obdblackbox.data.bridge.BridgeProtocol
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfTestResultsTest : ResourceTest() {
    /** Signed and unsigned values, an unknown scaling, a test not run yet and a failure, in single and long replies. */
    private val car = mapOf(
        0x01 to "01050A00640000012C" + "01828BFFCEFF9C0032",
        0x21 to "2181200064000000B4",
        0x3C to "3C83FE000000000000",
        0xA4 to "A40C24008400000078",
        0xE1 to "E1907F04A000001000",
    )

    private val log = CopyOnWriteArrayList<String>()
    private val trace = object : ElmTrace { override fun log(text: String) { log += text } }

    private fun read(selfTests: Map<Int, String>, configure: (FakeElm) -> Unit = {}): List<TestResult>? {
        val fake = FakeElm(selfTests = selfTests)
        val elm = Elm327(fake)
        elm.initialize()
        elm.connectEcu()
        configure(fake)
        return SelfTestReader(elm, trace).read()
    }

    private fun next(bridge: ElmBridge, seconds: Long = 10, predicate: (BridgeMessage) -> Boolean): BridgeMessage {
        val deadline = System.nanoTime() + seconds * 1_000_000_000L
        while (System.nanoTime() < deadline) {
            val message = BridgeProtocol.parse(bridge.readLine() ?: error("bridge closed")) ?: continue
            if (predicate(message)) return message
        }
        error("timed out waiting for the bridge")
    }

    private fun reading(bridge: ElmBridge, seconds: Long = 10) =
        (next(bridge, seconds) { it is BridgeMessage.Diagnostics } as BridgeMessage.Diagnostics).reading.snapshot

    @Test fun `long replies give every test with signed and unsigned values`() {
        assertEquals(
            listOf(
                TestResult(0xA4, 0x0C, 132.0, null, 120.0, ""),
                TestResult(0x01, 0x82, -0.05, -0.1, 0.05, "V"),
                TestResult(0x21, 0x81, 0.390625, null, 0.703125, ""),
                TestResult(0x01, 0x05, 12.2, null, 36.6, "mV"),
                TestResult(0xE1, 0x90, 1184.0, null, 4096.0, null),
                TestResult(0x3C, 0x83, null, null, null, "Pa"),
            ),
            read(car),
        )
    }

    @Test fun `outcome and margin follow the limits`() {
        fun result(value: Double?, min: Double?, max: Double?) = TestResult(1, 1, value, min, max, "V")
        assertEquals(false, result(132.0, null, 120.0).passed)
        assertEquals(-12.0, result(132.0, null, 120.0).margin!!, 0.0)
        assertEquals(true, result(120.0, null, 120.0).passed)
        assertEquals(false, result(1.0, 2.0, 5.0).passed)
        assertEquals(1.0, result(4.0, 2.0, 5.0).margin!!, 0.0)
        assertNull(result(4.0, 2.0, 5.0).marginOfLimit)
        assertEquals(true, result(4.0, null, null).passed)
        assertNull(result(null, null, null).passed)
    }

    @Test fun `scaling with offset and an unknown signed scaling`() {
        val record = { scaling: Int, value: Int -> listOf(1, 0x80, scaling, value shr 8, value and 0xFF, 0, 1, 0, 2) }
        assertEquals(TestResult(1, 0x80, 50.0, -39.9, -39.8, "°C"), SelfTestReader.decode(record(0x16, 900)))
        assertEquals(TestResult(1, 0x80, -2.0, 1.0, 2.0, null), SelfTestReader.decode(record(0xD0, 0xFFFE)))
    }

    @Test fun `a reply that lost a frame or belongs to another monitor is discarded`() {
        val lost = "!014\r0:4601050A0064\r2:FFCEFF9C003200"
        assertEquals(listOf(0x21), read(mapOf(0x01 to lost, 0x02 to car.getValue(0x21), 0x21 to car.getValue(0x21)))!!.map { it.monitor })
        assertEquals(2, log.count { "discarded" in it })
    }

    @Test fun `a car without mode 06 is told apart from a reading that failed`() {
        assertEquals(emptyList<TestResult>(), read(emptyMap()))
        assertNull(read(car) { fake -> fake.failing = { it == "0600" } })
        assertNull(read(mapOf(0x01 to "!NO DATA")))
    }

    @Test fun `the bridge sends the results and keeps the codes when the car has none`() {
        for (selfTests in listOf(car, emptyMap())) {
            val bridge = ElmBridge(FakeElm(selfTests = selfTests), trace = trace).start()
            try {
                val snapshot = reading(bridge)
                assertEquals(listOf("P0133", "P0171"), snapshot.stored)
                assertEquals(if (selfTests.isEmpty()) 0 else 6, snapshot.testResults!!.size)
                assertEquals(snapshot, ReceivedDiagnostic.parse(snapshot.toJson().toString()).snapshot)
                assertTrue(log.any { it.startsWith("self-test results took") && it.endsWith("${snapshot.testResults!!.size} tests") })
            } finally { bridge.close() }
        }
    }

    @Test fun `an adapter that hangs in mode 06 does not cost the codes nor the results already read`() {
        val fake = FakeElm(selfTests = car)
        fake.failing = { it == "0621" }
        val bridge = ElmBridge(fake).start()
        try {
            val snapshot = reading(bridge, seconds = 20)
            assertEquals(listOf("P0133", "P0171"), snapshot.stored)
            assertEquals(setOf(0x01), snapshot.testResults!!.map { it.monitor }.toSet())
            bridge.send("PIDS 0C")
            bridge.send("START")
            next(bridge) { it is BridgeMessage.Sample && it.data[0x0C]?.toList() == listOf(0x0C, 0x80) }
        } finally { bridge.close() }
    }

    @Test fun `mode 06 is read on connecting on request and before clearing only`() {
        val fake = FakeElm(selfTests = car)
        val bridge = ElmBridge(fake).start()
        fun asked() = fake.received.count { it == "0600" }
        try {
            assertTrue(reading(bridge).testResults != null)
            bridge.send("DIAG event")
            assertNull(reading(bridge).testResults)
            assertEquals(1, asked())
            bridge.send("DIAG")
            assertTrue(reading(bridge).testResults != null)
            bridge.send("DTC CLEAR")
            assertTrue(reading(bridge).testResults != null)
            assertNull(reading(bridge).testResults)
            assertEquals(3, asked())
            bridge.send("PIDS 0C,0D")
            bridge.send("START")
            repeat(5) { next(bridge) { it is BridgeMessage.Sample } }
            assertEquals(3, asked())
        } finally { bridge.close() }
    }

    @Test fun `120 tests fit in one line without losing codes`() {
        val monitor = { id: Int -> (1..10).joinToString("") { test -> "%02X%02X0A%04X0001%04X".format(id, 0x80 + test, 0x7000 + id * test, 0xFF00) } }
        val snapshot = ReceivedDiagnostic.parse("""{"t":1,"reason":"connect"}""").snapshot.copy(
            stored = List(30) { "P01%02X".format(it) }, pending = List(30) { "P02%02X".format(it) }, permanent = List(30) { "P03%02X".format(it) },
            values = (1..80).associate { "a_long_signal_name_$it" to 12.156862745098039 },
            testResults = read((1..12).associateWith(monitor))!!,
        )
        assertEquals(120, snapshot.testResults!!.size)
        val fitted = snapshot.fitting(BridgeProtocol.MAX_DIAG_LINE_BYTES - "DIAG ".length)
        val line = "DIAG ${fitted.toJson()}"
        println("120 tests: ${"DIAG ${snapshot.toJson()}".toByteArray().size} bytes before, ${line.toByteArray().size} after, ${fitted.testResultsOmitted} omitted")
        assertTrue(line.toByteArray().size <= 8192)
        val received = (BridgeProtocol.parse(line) as BridgeMessage.Diagnostics).reading.snapshot
        assertEquals(snapshot.stored, received.stored)
        assertEquals(snapshot.permanent, received.permanent)
        assertTrue(received.testResultsOmitted > 0)
        assertEquals(120, received.testResults!!.size + received.testResultsOmitted)
        assertEquals(snapshot.testResults!!.take(received.testResults!!.size), received.testResults)
    }

    @Test fun `extra time with a slow adapter`() {
        val bridge = ElmBridge(FakeElm(selfTests = car, replyDelayMs = 100), trace = trace).start()
        try {
            reading(bridge, seconds = 30)
            println(log.filter { "took" in it }.joinToString("\n"))
        } finally { bridge.close() }
    }

    @Test fun `readings without the field or with items of another format still open`() {
        val old = ReceivedDiagnostic.parse("""{"t":1,"reason":"connect"}""").snapshot
        assertNull(old.testResults)
        assertFalse(old.toJson().has("test_results"))
        val newer = ReceivedDiagnostic.parse("""{"t":1,"reason":"connect","test_results":[{"new":1},["21","81",1,null,2,"V","extra"]]}""").snapshot
        assertEquals(listOf(TestResult(0x21, 0x81, 1.0, null, 2.0, "V")), newer.testResults)
    }
}
