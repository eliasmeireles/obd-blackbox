package io.github.eliasmeireles.obdblackbox.data.upload

import io.github.eliasmeireles.obdblackbox.data.SourceKind
import io.github.eliasmeireles.obdblackbox.data.recording.CompositeRecorder
import io.github.eliasmeireles.obdblackbox.data.recording.FileRecorderFactory
import io.github.eliasmeireles.obdblackbox.data.recording.SessionInfo
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UploaderTest : io.github.eliasmeireles.obdblackbox.ResourceTest() {
    private class MemoryQueue : UploadQueue {
        val sessions = mutableMapOf<String, Pair<SessionInfo, Boolean>>()
        val samples = mutableListOf<QueuedSample>()
        private var nextId = 1L
        override fun addSession(info: SessionInfo) { sessions.putIfAbsent(info.id, info to false) }
        override fun enqueue(sessionId: String, timestampMs: Long, json: String) { samples += QueuedSample(nextId++, sessionId, json) }
        override fun unregisteredSessions() = sessions.values.filter { !it.second }.map { it.first }
        override fun markRegistered(sessionId: String) { sessions[sessionId] = sessions.getValue(sessionId).first to true }
        override fun markUnregistered(sessionId: String) { sessions[sessionId] = sessions.getValue(sessionId).first to false }
        override fun nextBatch(limit: Int): List<QueuedSample> {
            val first = samples.firstOrNull() ?: return emptyList()
            return samples.filter { it.sessionId == first.sessionId }.take(limit)
        }
        override fun remove(ids: List<Long>) { samples.removeAll { it.id in ids } }
        override fun pendingCount() = samples.size.toLong()
        val diagnostics = mutableListOf<QueuedDiagnostic>()
        override fun enqueueDiagnostic(sessionId: String, json: String) { diagnostics += QueuedDiagnostic(nextId++, sessionId, json) }
        override fun nextDiagnostics(limit: Int) = diagnostics.take(limit)
        override fun removeDiagnostics(ids: List<Long>) { diagnostics.removeAll { it.id in ids } }
        val logs = mutableListOf<QueuedLog>()
        override fun enqueueLog(json: String) { logs += QueuedLog(nextId++, json) }
        override fun nextLogs(limit: Int) = logs.take(limit)
        override fun removeLogs(ids: List<Long>) { logs.removeAll { it.id in ids } }
    }

    private class FakeClient(
        var sessionResult: ApiResult = ApiResult.Ok,
        var samplesResult: ApiResult = ApiResult.Ok,
        override val live: Boolean = false,
        var logsResult: ApiResult = ApiResult.Ok,
        var diagnosticResult: ApiResult = ApiResult.Ok,
    ) : MonitorApiClient {
        var connections = 0
        var disconnects = 0
        override fun maintainConnection(config: ServerConfig) { connections++ }
        override fun disconnect() { disconnects++ }
        val diagnosticPosts = mutableListOf<Pair<String, String>>()
        override fun postDiagnostics(config: ServerConfig, sessionId: String, json: String): ApiResult {
            assertTrue(putSessions.contains(sessionId))
            diagnosticPosts += sessionId to json
            return diagnosticResult
        }
        val putSessions = mutableListOf<String>()
        val posts = mutableListOf<String>()
        val logPosts = mutableListOf<List<String>>()
        override fun postLogs(config: ServerConfig, entries: List<String>): ApiResult = logsResult.also { logPosts += entries }
        override fun putSession(config: ServerConfig, session: SessionInfo): ApiResult = sessionResult.also { putSessions += session.id }
        override fun postSamples(config: ServerConfig, sessionId: String, samples: List<String>): ApiResult = samplesResult.also { posts += UploadPayload.batch(samples) }
    }

    private class FixedConfig(var config: ServerConfig) : ServerConfigStore {
        override fun load() = config
        override fun save(config: ServerConfig) { this.config = config }
    }

    private val configured = FixedConfig(ServerConfig("https://example.test", "key"))

    private fun queueWith(samples: Int, session: String = "s1") = MemoryQueue().apply {
        addSession(SessionInfo(session, SourceKind.SIMULATION, 0L))
        repeat(samples) { enqueue(session, it.toLong(), "{\"t\":$it}") }
    }

    @Test fun `without api key nothing is sent`() {
        val client = FakeClient()
        val uploader = Uploader(queueWith(3), client, FixedConfig(ServerConfig("https://example.test", "")))
        assertEquals(UploadOutcome.NOT_CONFIGURED, uploader.runOnce())
        assertTrue(client.posts.isEmpty())
        assertFalse(uploader.status.value.configured)
    }

    @Test fun `registers the session, sends the batch and empties the queue`() {
        val queue = queueWith(3)
        val client = FakeClient()
        val uploader = Uploader(queue, client, configured, clock = { 42L })
        assertEquals(UploadOutcome.IDLE, uploader.runOnce())
        assertEquals(listOf("s1"), client.putSessions)
        assertEquals(0L, queue.pendingCount())
        assertEquals(42L, uploader.status.value.lastSuccessMs)
    }

    @Test fun `full batch asks to run again immediately`() {
        val uploader = Uploader(queueWith(5), FakeClient(), configured, batchSize = 2)
        assertEquals(UploadOutcome.SENT_MORE, uploader.runOnce())
    }

    @Test fun `network failure keeps samples for retry`() {
        val queue = queueWith(3)
        val uploader = Uploader(queue, FakeClient(samplesResult = ApiResult.Failed(null, "timeout")), configured)
        assertEquals(UploadOutcome.FAILED, uploader.runOnce())
        assertEquals(3L, queue.pendingCount())
        assertNotNull(uploader.status.value.lastError)
    }

    @Test fun `unknown session on server is registered again`() {
        val queue = queueWith(3)
        val client = FakeClient(samplesResult = ApiResult.Failed(404, "HTTP 404"))
        val uploader = Uploader(queue, client, configured)
        uploader.runOnce()
        client.samplesResult = ApiResult.Ok
        uploader.runOnce()
        assertEquals(listOf("s1", "s1"), client.putSessions)
        assertEquals(0L, queue.pendingCount())
    }

    /** Refuses the whole batch when it holds a bad item, like the server does. */
    private class StrictClient(private val bad: Set<String>, private val code: Int = 400) : MonitorApiClient {
        val stored = mutableListOf<String>()
        var requests = 0
        var offline = false
        private fun accept(items: List<String>): ApiResult {
            requests++
            if (offline) return ApiResult.Failed(503, "HTTP 503")
            if (items.any { it in bad }) return ApiResult.Failed(code, "HTTP $code")
            stored += items
            return ApiResult.Ok
        }
        override fun putSession(config: ServerConfig, session: SessionInfo): ApiResult = ApiResult.Ok
        override fun postSamples(config: ServerConfig, sessionId: String, samples: List<String>) = accept(samples)
        override fun postLogs(config: ServerConfig, entries: List<String>) = accept(entries)
    }

    private fun json(numbers: Iterable<Int>) = numbers.map { "{\"t\":$it}" }

    /** Runs until the uploader has nothing left to do; a loop on the same bad item fails instead of hanging. */
    private fun drain(uploader: Uploader) {
        repeat(3_000) { if (uploader.runOnce() != UploadOutcome.SENT_MORE) return }
        error("the queue never drained")
    }

    @Test fun `only the refused samples are dropped, wherever they are`() {
        val cases = listOf(setOf(0), setOf(250), setOf(499), setOf(1199), setOf(3, 498, 700), (100..339).toSet(), (0..1199).toSet())
        for (code in listOf(400, 413)) for (bad in cases) {
            val queue = queueWith(1200)
            val client = StrictClient(json(bad).toSet(), code)
            val dropped = mutableListOf<String>()
            drain(Uploader(queue, client, configured, log = { _, _, message -> dropped += message }))

            assertEquals(json((0..1199) - bad), client.stored)
            assertEquals(0L, queue.pendingCount())
            assertEquals(List(bad.size) { "sample dropped, refused by the server: HTTP $code" }, dropped)
            assertTrue("${client.requests} requests for ${bad.size} bad samples", client.requests <= 25 + 20 * minOf(bad.size, 3) + bad.size)
        }
    }

    @Test fun `losing the server while isolating a bad sample drops nothing`() {
        val queue = queueWith(8)
        val client = StrictClient(json(listOf(0)).toSet())
        val uploader = Uploader(queue, client, configured)
        repeat(3) { uploader.runOnce() } // 8, 4 and 2 refused: the next request carries only the bad sample
        client.offline = true
        assertEquals(UploadOutcome.FAILED, uploader.runOnce())
        assertEquals(8L, queue.pendingCount())
        client.offline = false
        drain(uploader)
        assertEquals(json(1..7), client.stored)
    }

    @Test fun `only the refused log entry is dropped`() {
        val queue = queueWith(0).apply { json(0..299).forEach(::enqueueLog) }
        val client = StrictClient(json(listOf(150)).toSet())
        drain(Uploader(queue, client, configured))
        assertEquals(json((0..299) - 150), client.stored)
        assertTrue(queue.logs.isEmpty())
    }

    @Test fun `session registration failure stops before sending samples`() {
        val client = FakeClient(sessionResult = ApiResult.Failed(401, "HTTP 401"))
        val uploader = Uploader(queueWith(3), client, configured)
        assertEquals(UploadOutcome.FAILED, uploader.runOnce())
        assertTrue(client.posts.isEmpty())
    }

    @Test fun `reports a live link after sending through a streaming client`() {
        val uploader = Uploader(queueWith(2), FakeClient(live = true), configured)

        uploader.runOnce()

        assertTrue(uploader.status.value.live)
    }

    @Test fun `logs go out in the same cycle once the samples are caught up`() {
        val queue = queueWith(1).apply { enqueueLog("{\"id\":\"a\"}") }
        val client = FakeClient()
        val uploader = Uploader(queue, client, configured, batchSize = 10)

        uploader.runOnce()
        assertEquals(1, client.posts.size)
        assertEquals(listOf(listOf("{\"id\":\"a\"}")), client.logPosts)
        assertTrue(queue.logs.isEmpty())
    }

    @Test fun `logs are not starved while new samples arrive every cycle`() {
        val queue = queueWith(1).apply { enqueueLog("{\"id\":\"a\"}") }
        val client = FakeClient()
        val uploader = Uploader(queue, client, configured, batchSize = 10)

        repeat(3) { cycle ->
            uploader.runOnce()
            queue.enqueue("s1", 10L + cycle, "{}")
        }
        assertEquals(1, client.logPosts.size)
    }

    @Test fun `logs wait while a backlog of samples is being sent`() {
        val queue = queueWith(5).apply { enqueueLog("{}") }
        val client = FakeClient()
        val uploader = Uploader(queue, client, configured, batchSize = 2)

        assertEquals(UploadOutcome.SENT_MORE, uploader.runOnce())
        assertTrue(client.logPosts.isEmpty())
    }

    @Test fun `a server without the logs api keeps the logs and does not slow the samples`() {
        var now = 0L
        val queue = queueWith(0).apply { enqueueLog("{}") }
        val client = FakeClient(logsResult = ApiResult.Failed(404, "HTTP 404"))
        val uploader = Uploader(queue, client, configured, clock = { now })

        assertEquals(UploadOutcome.IDLE, uploader.runOnce())
        assertEquals(1, queue.logs.size)
        queue.enqueue("s1", 1, "{}")
        assertEquals(UploadOutcome.IDLE, uploader.runOnce())
        assertTrue(queue.samples.isEmpty())
        assertEquals(1, client.logPosts.size)
        now = 61_000
        uploader.runOnce()
        assertEquals(2, client.logPosts.size)
    }

    @Test fun `diagnostics retain raw JSON and are sent after registering the session`() {
        val queue = queueWith(0).apply { enqueueDiagnostic("s1", "{\"t\":1,\"future_field\":true}") }
        val client = FakeClient()
        val uploader = Uploader(queue, client, configured)
        assertEquals(UploadOutcome.SENT_MORE, uploader.runOnce())
        assertEquals(listOf("s1" to "{\"t\":1,\"future_field\":true}"), client.diagnosticPosts)
        assertTrue(queue.diagnostics.isEmpty())
    }

    @Test fun `diagnostic 404 registers the session again and retries the snapshot`() {
        val queue = queueWith(0).apply { enqueueDiagnostic("s1", "{}") }
        val client = FakeClient(diagnosticResult = ApiResult.Failed(404, "sessão ausente"))
        val uploader = Uploader(queue, client, configured)
        assertEquals(UploadOutcome.FAILED, uploader.runOnce())
        assertEquals(1, queue.diagnostics.size)
        client.diagnosticResult = ApiResult.Ok
        uploader.runOnce()
        assertEquals(listOf("s1", "s1"), client.putSessions)
        assertTrue(queue.diagnostics.isEmpty())
    }

    @Test fun `invalid diagnostics are dropped`() {
        val queue = queueWith(0).apply { enqueueDiagnostic("s1", "{}") }
        val logged = mutableListOf<String>()
        val client = FakeClient(diagnosticResult = ApiResult.Failed(400, "inválido"))
        val uploader = Uploader(queue, client, configured, log = { _, _, message -> logged += message })
        assertEquals(UploadOutcome.FAILED, uploader.runOnce())
        assertTrue(queue.diagnostics.isEmpty())
        assertEquals(listOf("diagnostic dropped, refused by the server: inválido"), logged)
    }

    @Test fun `oversized diagnostics are dropped`() {
        val queue = queueWith(0).apply { enqueueDiagnostic("s1", "{}") }
        val uploader = Uploader(queue, FakeClient(diagnosticResult = ApiResult.Failed(413, "grande")), configured)
        uploader.runOnce()
        assertTrue(queue.diagnostics.isEmpty())
    }

    @Test fun `diagnostic network failures retain the snapshot for retry`() {
        val queue = queueWith(0).apply { enqueueDiagnostic("s1", "{}") }
        val uploader = Uploader(queue, FakeClient(diagnosticResult = ApiResult.Failed(null, "sem rede")), configured)
        assertEquals(UploadOutcome.FAILED, uploader.runOnce())
        assertEquals(1, queue.diagnostics.size)
    }

    @Test fun `with a server the diagnostic is uploaded and also stays on the phone`() {
        val directory = createTempDirectory().toFile()
        try {
            val queue = MemoryQueue()
            CompositeRecorder.factory(FileRecorderFactory(directory), QueueRecorder.factory(queue))
                .create(SessionInfo("s1", SourceKind.OBD, 1L)).use { it.recordDiagnostic("{}") }
            assertEquals(listOf("s1" to "{}"), queue.diagnostics.map { it.sessionId to it.json })
            Uploader(queue, FakeClient(), configured).runOnce()
            assertTrue(queue.diagnostics.isEmpty())
            assertEquals("{}\n", directory.listFiles()!!.single { it.name.endsWith("-s1.diagnostics.jsonl") }.readText())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun `a queue that fails on a full phone does not stop the uploader`() = runTest {
        val queue = queueWith(1)
        var failures = 0
        val full = object : UploadQueue by queue {
            override fun remove(ids: List<Long>) = if (failures++ < 2) error("database or disk is full") else queue.remove(ids)
        }
        val uploader = Uploader(full, FakeClient(), configured)
        val job = launch { uploader.run() }
        advanceTimeBy(1_000)
        assertTrue(uploader.status.value.lastError!!.contains("disk is full"))
        advanceTimeBy(10_000)
        assertTrue(queue.samples.isEmpty())
        assertEquals(null, uploader.status.value.lastError)
        job.cancel()
    }

    @Test fun `idle uploader opens ingest for commands without waiting for a sample`() {
        val client = FakeClient()
        val uploader = Uploader(queueWith(0), client, configured)
        assertEquals(UploadOutcome.IDLE, uploader.runOnce())
        assertEquals(1, client.connections)
    }

    @Test fun `removing server configuration closes the command socket`() {
        val client = FakeClient()
        val uploader = Uploader(queueWith(0), client, FixedConfig(ServerConfig("https://example.test", "")))
        assertEquals(UploadOutcome.NOT_CONFIGURED, uploader.runOnce())
        assertEquals(1, client.disconnects)
        assertEquals(0, client.connections)
    }

    @Test fun `stopping closes the connection and keeps what was not sent`() = runBlocking {
        val client = FakeClient(samplesResult = ApiResult.Failed(null, "sem rede"), live = true)
        val queue = queueWith(3)
        val uploader = Uploader(queue, client, configured)
        val job = launch(Dispatchers.IO) { uploader.run() }
        withTimeout(5_000) { uploader.status.first { it.lastError != null } }
        job.cancelAndJoin()
        assertEquals(1, client.disconnects)
        assertFalse(uploader.status.value.live)
        assertEquals(3L, queue.pendingCount())
    }
}
