package io.github.eliasmeireles.obdblackbox.data.bridge

import io.github.eliasmeireles.obdblackbox.data.SourceStatus
import io.github.eliasmeireles.obdblackbox.domain.Signal
import io.github.eliasmeireles.obdblackbox.domain.obd.Pid
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeSourceTest : io.github.eliasmeireles.obdblackbox.ResourceTest() {
    private class ScriptedConnection(lines: List<String>) : BridgeConnection {
        private val incoming = LinkedBlockingQueue(lines.map { Line(it) })
        val sent = mutableListOf<String>()
        override fun readLine(): String? = incoming.take().value
        override fun send(line: String) { sent += line }
        override fun close() { incoming.put(Line(null)) }
        private data class Line(val value: String?)
    }

    private val script = listOf(
        "HELLO tmb/1 fw=fake-0.1 mode=sim",
        "OK RATE",
        "S 1 100 0C=0C80 0D=00 42=3714 49=NA",
        "STATUS bus=ok rx=10 tx=10 err=0",
        "DTC stored=P0101 pending=",
        "S 2 300 0C=0000 0D=00",
    )

    @Test fun `handshake configures the bridge and samples become snapshots`() = runBlocking {
        val link = ScriptedConnection(script)
        val source = BridgeSource({ link }, pids = listOf(Pid.RPM, Pid.SPEED), clock = { 7L }, ioDispatcher = Dispatchers.IO)
        val snapshots = withTimeout(5_000) { source.snapshots().take(2).toList() }
        assertEquals(listOf("RATE 200", "PIDS 0C,0D", "START"), link.sent)
        assertEquals(800.0, snapshots[0][Signal.RPM]!!, 0.001)
        assertEquals(14.1, snapshots[0][Signal.MODULE_VOLTAGE]!!, 0.001)
        assertFalse(snapshots[0].values.containsKey(Signal.PEDAL))
        assertEquals(7L, snapshots[0].timestampMs)
        assertEquals(0.0, snapshots[1][Signal.RPM]!!, 0.0)
        assertEquals(listOf("P0101"), source.dtcs.value!!.stored)
        val status = source.status.value as SourceStatus.Connected
        assertTrue(status.simulatedCar)
        assertEquals("ok", status.bus)
    }

    @Test fun `failed connection is reported and retried`() = runBlocking {
        var attempts = 0
        val link = ScriptedConnection(script)
        val transport = BridgeTransport { if (attempts++ == 0) throw IOException("sem rota") else link }
        val source = BridgeSource(transport, retryDelayMs = 10, ioDispatcher = Dispatchers.IO)
        withTimeout(5_000) { source.snapshots().first() }
        assertEquals(2, attempts)
    }

    /** Every coroutine starts late, as on a busy phone: the reader is cancelled before anything it launched has run. */
    private object LateDispatcher : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            thread(isDaemon = true) { Thread.sleep(200); block.run() }
        }
    }

    @Test(timeout = 10_000) fun `cancelling right after connecting still closes the link`() {
        runBlocking {
            val source = BridgeSource({ ScriptedConnection(script) }, ioDispatcher = LateDispatcher)
            source.snapshots().first()
        }
    }

    @Test fun `trouble codes cannot be requested without a connection`() {
        assertFalse(BridgeSource({ throw IOException("x") }).requestDtcs())
    }

    /** Virtual clock that only moves when told; [rests] counts the long waits. */
    private class Waits(override var mayRest: Boolean = true, private val onRest: (Int) -> Boolean) : RetryWait {
        var rests = 0
        override suspend fun rest(ms: Long): Boolean {
            assertEquals(BridgeSource.REST_MS, ms)
            rests++
            return onRest(rests)
        }
    }

    private class Stop : RuntimeException()

    @Test fun `a short drop keeps the fast pace and a long absence rests between attempts`() = runBlocking {
        var now = 0L
        var attempts = 0
        val waits = Waits { rests -> if (rests == 3) throw Stop() else false }
        val transport = BridgeTransport {
            attempts++
            now += 60_000
            throw IOException("fora de alcance")
        }
        val source = BridgeSource(transport, clock = { now }, retryDelayMs = 1, ioDispatcher = Dispatchers.IO, retryWait = waits)
        runCatching { withTimeout(5_000) { source.snapshots().toList() } }
        // Four attempts within the first five minutes, then one per rest.
        assertEquals(3, waits.rests)
        assertEquals(7, attempts)
    }

    @Test fun `a sign of the car starts the fast pace over`() = runBlocking {
        var now = 0L
        val attemptsAtRest = mutableListOf<Int>()
        var attempts = 0
        val waits = Waits { rests -> attemptsAtRest += attempts; if (rests == 2) throw Stop() else true }
        val transport = BridgeTransport { attempts++; now += 60_000; throw IOException("fora de alcance") }
        val source = BridgeSource(transport, clock = { now }, retryDelayMs = 1, ioDispatcher = Dispatchers.IO, retryWait = waits)
        runCatching { withTimeout(5_000) { source.snapshots().toList() } }
        assertEquals(listOf(5, 10), attemptsAtRest)
    }

    @Test fun `with the app on screen it never rests`() = runBlocking {
        var now = 0L
        var attempts = 0
        val waits = Waits(mayRest = false) { throw Stop() }
        val link = ScriptedConnection(script)
        val transport = BridgeTransport { now += 60_000; if (attempts++ < 12) throw IOException("fora de alcance") else link }
        val source = BridgeSource(transport, clock = { now }, retryDelayMs = 1, ioDispatcher = Dispatchers.IO, retryWait = waits)
        withTimeout(5_000) { source.snapshots().first() }
        assertEquals(0, waits.rests)
    }

    @Test fun `an adapter left on in a parked car is released after a while`() = runBlocking {
        var now = 0L
        val waits = Waits { throw Stop() }
        val link = object : BridgeConnection {
            var lines = 0
            var closed = false
            override fun readLine(): String {
                now += 60_000
                return if (lines++ == 0) "HELLO tmb/1 fw=x mode=can" else if (lines % 2 == 0) "S $lines 1 0C=NA" else "STATUS bus=silent rx=0 tx=1 err=1"
            }
            override fun send(line: String) = Unit
            override fun close() { closed = true }
        }
        val source = BridgeSource({ link }, clock = { now }, retryDelayMs = 1, ioDispatcher = Dispatchers.IO, retryWait = waits)
        runCatching { withTimeout(5_000) { source.snapshots().toList() } }
        assertEquals(1, waits.rests)
        assertTrue(link.closed)
        assertEquals("o carro está desligado", (source.status.value as SourceStatus.Disconnected).reason)
    }
}
