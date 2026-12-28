package io.github.eliasmeireles.obdblackbox.data.elm

import io.github.eliasmeireles.obdblackbox.data.bridge.BridgeMessage
import io.github.eliasmeireles.obdblackbox.data.bridge.BridgeProtocol
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A car whose gearbox ECU also answers, before the engine, including rpm: 2000 against the engine's 800. */
class OtherEcusTest : io.github.eliasmeireles.obdblackbox.ResourceTest() {
    private val services = mapOf("03" to "4303074107300700", "07" to "47010715", "0A" to "4A00", "0904" to "490401" + "EXAMPLE-01".hex())

    private fun String.hex() = toByteArray(Charsets.US_ASCII).joinToString("") { "%02X".format(it) }

    private fun car(services: Map<String, String> = this.services, replyDelayMs: Long = 0, onCommand: (String) -> Unit = {}) = FakeElm(
        protocol = "A7",
        values = FakeElm.DEFAULT_VALUES + (0x01 to "81076500"),
        gearbox = mapOf(0x00 to "80100000", 0x01 to "03000000", 0x0C to "1F40"),
        gearboxServices = services,
        replyDelayMs = replyDelayMs,
        onCommand = onCommand,
    )

    private fun next(bridge: ElmBridge, seconds: Long = 10, predicate: (BridgeMessage) -> Boolean): BridgeMessage {
        val deadline = System.nanoTime() + seconds * 1_000_000_000L
        while (System.nanoTime() < deadline) {
            val message = BridgeProtocol.parse(bridge.readLine() ?: error("bridge closed")) ?: continue
            if (predicate(message)) return message
        }
        error("timed out waiting for the bridge")
    }

    private fun reading(bridge: ElmBridge, seconds: Long = 10) =
        (next(bridge, seconds) { it is BridgeMessage.Diagnostics } as BridgeMessage.Diagnostics).reading

    private fun assertEngineRpm(bridge: ElmBridge) {
        bridge.send("PIDS 0C")
        bridge.send("START")
        repeat(5) {
            val sample = next(bridge) { it is BridgeMessage.Sample } as BridgeMessage.Sample
            assertEquals(listOf(0x0C, 0x80), sample.data.getValue(0x0C)!!.toList())
        }
    }

    @Test fun `codes of each ECU come apart and survive the upload format`() {
        val fake = car()
        val bridge = ElmBridge(fake).start()
        try {
            val received = reading(bridge)
            val snapshot = received.snapshot
            assertEquals(listOf("P0133", "P0171"), snapshot.stored)
            assertEquals("18DAF110", snapshot.ecuId)
            val gearbox = snapshot.otherEcus.single()
            assertEquals("18DAF118", gearbox.ecuId)
            assertTrue(gearbox.answered)
            assertEquals(false, gearbox.milOn)
            assertEquals(3, gearbox.dtcCount)
            assertEquals(listOf("P0741", "P0730", "P0700"), gearbox.stored)
            assertEquals(listOf("P0715"), gearbox.pending)
            assertEquals(emptyList<String>(), gearbox.permanent)
            assertEquals("EXAMPLE-01", gearbox.calibrationId)
            assertNull(gearbox.ecuName)
            assertEquals(snapshot, ReceivedDiagnostic.parse(snapshot.toJson().toString()).snapshot)
            assertEngineRpm(bridge)
            assertTrue(fake.received.filterNot { it.startsWith("AT") }.all { it.take(2).toInt(16) in 0x01..0x0A })
        } finally { bridge.close() }
    }

    @Test fun `a slow reading of two ECUs keeps recording the engine`() {
        val bridge = ElmBridge(car(replyDelayMs = 100)).start()
        try {
            bridge.send("PIDS 0C,0D,11,0B")
            bridge.send("START")
            reading(bridge)
            next(bridge) { it is BridgeMessage.Sample }
            bridge.send("DIAG")
            val started = System.nanoTime()
            val samples = mutableListOf<BridgeMessage.Sample>()
            next(bridge) { message -> (message as? BridgeMessage.Sample)?.let { samples += it }; message == BridgeMessage.Ok("DIAG") }
            samples += next(bridge) { it is BridgeMessage.Sample } as BridgeMessage.Sample
            val gap = samples.zipWithNext { a, b -> b.uptimeMs - a.uptimeMs }.max()
            println("two ECUs read in ${(System.nanoTime() - started) / 1_000_000} ms, longest gap between samples $gap ms")
            assertTrue("gap of $gap ms", gap <= 1_000)
            assertTrue(samples.all { it.data.getValue(0x0C)!!.toList() == listOf(0x0C, 0x80) })
        } finally { bridge.close() }
    }

    @Test fun `with one ECU the requests and the reading do not change`() {
        val fake = FakeElm(protocol = "A7")
        val bridge = ElmBridge(fake).start()
        try {
            val received = reading(bridge)
            assertTrue(received.snapshot.otherEcus.isEmpty())
            assertFalse(received.json.contains("other_ecus"))
            assertEquals(listOf("ATCRA18DAF110"), fake.received.filter { it.startsWith("ATCRA") })
            assertEquals(listOf("03", "07", "0A", "0100", "0600"), fake.received.filterNot { it.startsWith("AT") }.takeLast(5))
        } finally { bridge.close() }
    }

    @Test fun `a list the ECU does not report is not an empty list`() {
        val bridge = ElmBridge(car(services - "0A" + ("07" to "7F0711"))).start()
        try {
            val gearbox = reading(bridge).snapshot.otherEcus.single()
            assertEquals(listOf("P0741", "P0730", "P0700"), gearbox.stored)
            assertNull(gearbox.pending)
            assertNull(gearbox.permanent)
        } finally { bridge.close() }
    }

    @Test fun `an ECU that stops answering does not affect the engine and blocks clearing`() {
        val fake = car()
        val bridge = ElmBridge(fake).start()
        val saved = CopyOnWriteArrayList<String>()
        bridge.saveBeforeClear = { saved += it }
        try {
            reading(bridge)
            fake.gearboxSilent = true
            bridge.send("DTC CLEAR")
            val before = reading(bridge).snapshot
            assertEquals(listOf("P0133", "P0171"), before.stored)
            assertEquals(OtherEcu("18DAF118", answered = false), before.otherEcus.single())
            val error = next(bridge) { it is BridgeMessage.Err } as BridgeMessage.Err
            assertTrue(error.reason, error.reason.contains("18DAF118"))
            assertFalse(fake.received.contains("04"))

            fake.gearboxSilent = false
            bridge.send("DTC CLEAR")
            next(bridge) { it == BridgeMessage.Ok("DTC CLEAR") }
            assertTrue(fake.received.contains("04"))
            assertTrue(saved.last().contains("P0741"))
        } finally { bridge.close() }
    }

    @Test fun `an adapter that hangs on another ECU still goes back to the engine`() {
        val fake = car()
        fake.failing = { it == "03" && fake.received.last { sent -> sent.startsWith("ATCRA") } == "ATCRA18DAF118" }
        val bridge = ElmBridge(fake).start()
        try {
            val snapshot = reading(bridge, seconds = 20).snapshot
            assertEquals(listOf("P0133", "P0171"), snapshot.stored)
            assertFalse(snapshot.otherEcus.single().answered)
            assertEngineRpm(bridge)
        } finally { bridge.close() }
    }

    @Test fun `when the adapter does not go back the engine is searched again before any sample`() {
        lateinit var fake: FakeElm
        // Refuses to go back to the engine until the connection to the ECU starts over (ATAR).
        fake = car(onCommand = { command ->
            fake.craSupported = command != "ATCRA18DAF110" || "ATAR" in fake.received || fake.received.count { it == command } == 1
        })
        val bridge = ElmBridge(fake).start()
        try {
            bridge.send("PIDS 0C")
            bridge.send("START")
            assertFalse(reading(bridge, seconds = 30).snapshot.otherEcus.single().answered)
            assertEngineRpm(bridge)
            assertEquals(2, fake.received.count { it == "ATH1" })
            assertEquals(1, fake.received.count { it == "ATCRA18DAF118" })
            assertTrue(fake.received.dropWhile { it != "ATCRA18DAF118" }.takeWhile { it != "ATAR" }.none { it.startsWith("010C") })
        } finally { bridge.close() }
    }
}
