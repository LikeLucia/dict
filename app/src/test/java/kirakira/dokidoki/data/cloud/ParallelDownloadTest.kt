package kirakira.dokidoki.data.cloud

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Real client/file IO and concurrent workers; deterministic HTTPS replies, no live service. */
class ParallelDownloadTest {
    @get:Rule val temporary = TemporaryFolder()
    private val body = ByteArray(4 * 1024 * 1024 + 127) { (it * 31).toByte() }
    private fun digest() = CloudChecks.hex(MessageDigest.getInstance("SHA-256").digest(body))
    private fun target() = File(temporary.newFolder(), "payload")

    private class Fixture(val body: ByteArray, val mode: String = "ok", val etag: String? = "\"version-1\"",
        val barrier: Boolean = false, val redirects: Boolean = false) {
        val requests = CopyOnWriteArrayList<Reply>()
        val workers = ConcurrentHashMap.newKeySet<Thread>()
        val streams = AtomicInteger()
        val maximumStreams = AtomicInteger()
        val releasedByDisconnect = AtomicInteger()
        val workerCount = ParallelDownload.workerCountFor(body.size.toLong())
        private val gate = CountDownLatch(workerCount)
        private val blockedReaders = CountDownLatch(workerCount - 1)
        private data class Response(val code: Int, val bytes: ByteArray, val headers: Map<String, String>,
            val length: Long = bytes.size.toLong(), val type: String = "application/octet-stream")
        fun range(connection: HttpURLConnection): LongRange? = connection.getRequestProperty("Range")?.let {
            val match = requireNotNull(Regex("bytes=([0-9]+)-([0-9]+)").matchEntire(it))
            match.groupValues[1].toLong()..match.groupValues[2].toLong()
        }
        fun open(url: URL): HttpURLConnection = Reply(url).also { requests += it }
        private fun respond(connection: Reply): Response {
            val range = range(connection)
            if (redirects) {
                val location = when {
                    connection.url.path.endsWith("/assets/17") -> "https://cdn.example.com/plain"
                    connection.url.path == "/plain" && range != null -> "https://api.github.com/repos/a/b/releases/assets/18"
                    connection.url.path.endsWith("/assets/18") -> "https://cdn.example.com/ranged"
                    else -> null
                }
                if (location != null) return Response(302, byteArrayOf(), mapOf("Location" to location))
            }
            val headers = mutableMapOf("Accept-Ranges" to "bytes")
            etag?.let { headers["ETag"] = it }
            if (mode == "no-range") headers.remove("Accept-Ranges")
            if (range == null || mode == "ignore") {
                return Response(200, body, headers, if (mode == "unknown") -1L else body.size.toLong())
            }
            headers["Content-Range"] = "bytes ${range.first}-${range.last}/${body.size}"
            val bytes = body.copyOfRange(range.first.toInt(), range.last.toInt() + 1)
            if (range.first == range.last) return Response(206, bytes, headers)
            return when (mode) {
                "range" -> Response(206, bytes, headers + ("Content-Range" to "bytes ${range.first + 1}-${range.last}/${body.size}"))
                "total" -> Response(206, bytes, headers + ("Content-Range" to "bytes ${range.first}-${range.last}/${body.size + 1}"))
                "length" -> Response(206, bytes, headers, bytes.size.toLong() + 1)
                "etag" -> Response(206, bytes, headers + ("ETag" to "\"changed\""))
                "short" -> Response(206, bytes.copyOf(bytes.size - 1), headers, bytes.size.toLong())
                "long" -> Response(206, bytes.copyOf(bytes.size + 1), headers, bytes.size.toLong())
                "changed" -> Response(200, bytes, headers)
                "status" -> Response(416, byteArrayOf(), headers)
                "encoding" -> Response(206, bytes, headers + ("Content-Encoding" to "gzip"))
                "html" -> Response(206, bytes, headers, type = "text/html")
                "json" -> Response(206, bytes, headers, type = "application/json")
                else -> Response(206, bytes, headers)
            }
        }
        inner class Reply(url: URL) : HttpURLConnection(url) {
            val disconnected = AtomicBoolean()
            val requested = AtomicBoolean()
            private val disconnectSignal = CountDownLatch(1)
            private val response by lazy { respond(this) }
            override fun connect() {}
            override fun usingProxy() = false
            override fun disconnect() { disconnected.set(true); disconnectSignal.countDown() }
            override fun getResponseCode(): Int { requested.set(true); return response.code }
            override fun getContentLengthLong() = response.length
            override fun getContentType() = response.type
            override fun getContentEncoding(): String? = getHeaderField("Content-Encoding")
            override fun getHeaderField(name: String): String? = response.headers.entries.firstOrNull { it.key.equals(name, true) }?.value
            override fun getInputStream(): InputStream {
                val range = range(this)
                val worker = range != null && range.first != range.last
                if (worker) workers += Thread.currentThread()
                val active = streams.incrementAndGet()
                maximumStreams.updateAndGet { maxOf(it, active) }
                return object : ByteArrayInputStream(response.bytes) {
                    private var started = false
                    private var closed = false
                    private fun beforeRead() {
                        if (started) return
                        started = true
                        if (!worker) return
                        if (barrier) {
                            gate.countDown()
                            assertTrue("All selected workers must enter their streams concurrently", gate.await(5, TimeUnit.SECONDS))
                        }
                        if (mode == "blocked") {
                            if (range!!.first == 0L) {
                                assertTrue("Other readers must be waiting before the failure", blockedReaders.await(5, TimeUnit.SECONDS))
                                throw IOException("fixture worker failure")
                            }
                            blockedReaders.countDown()
                            // Deliberately ignore interruption. Only disconnect may release these readers.
                            while (!disconnected.get()) {
                                try {
                                    if (!disconnectSignal.await(5, TimeUnit.SECONDS)) throw IOException("fixture abort timed out")
                                } catch (_: InterruptedException) { }
                            }
                            releasedByDisconnect.incrementAndGet()
                            throw IOException("fixture disconnected")
                        }
                        if (mode == "io") throw IOException("https://example.com/private?signature=must-not-leak")
                    }
                    override fun read(): Int { beforeRead(); return super.read() }
                    override fun read(bytes: ByteArray, offset: Int, count: Int): Int { beforeRead(); return super.read(bytes, offset, count) }
                    override fun close() {
                        if (!closed) { closed = true; streams.decrementAndGet() }
                        super.close()
                    }
                }
            }
        }
        fun client(check: () -> Unit = {}, progress: (Long, Long?) -> Unit = { _, _ -> }) =
            GitHubCloudClient("sample-token", checkCancelled = check, onDownloadProgress = progress).apply { connectionFactory = ::open }
        fun assertClosed() {
            assertEquals(0, streams.get())
            assertTrue(requests.all { it.disconnected.get() })
            assertTrue("Workers must terminate before the client returns", workers.all { !it.isAlive })
        }
    }

    private fun assertUnpublished(target: File, server: Fixture) {
        assertFalse(target.exists())
        assertFalse(target.parentFile!!.listFiles().orEmpty().any { it.name.endsWith(".part") })
        server.assertClosed()
    }

    @Test fun adaptiveConcurrentRangesProduceExactBytesAndMonotonicAggregatedProgress() {
        val server = Fixture(body, barrier = true)
        val events = CopyOnWriteArrayList<Pair<Long, Long?>>()
        val target = target()
        val asset = RemoteAsset("large.gram", "https://example.com/data", body.size.toLong(), digest())
        assertArrayEquals(body, server.client(progress = { bytes, total -> events += bytes to total }).download(asset, target).readBytes())
        assertEquals(server.workerCount, server.maximumStreams.get())
        val ranges = server.requests.mapNotNull { server.range(it) }.drop(1)
        assertTrue(ranges.size > server.workerCount)
        assertTrue(ranges.all { it.last - it.first + 1 <= 4L * 1024 * 1024 })
        assertTrue(ranges.map { it.last - it.first + 1 }.distinct().size > 1)
        assertEquals(0L to body.size.toLong(), events.first())
        assertEquals(body.size.toLong() to body.size.toLong(), events.last())
        assertTrue(events.size > 4)
        assertTrue(events.zipWithNext().all { (a, b) -> a.first <= b.first })
        assertTrue(events.all { it.second == body.size.toLong() && it.first <= body.size })
        assertTrue(server.requests.filter { server.range(it) != null }.all { it.getRequestProperty("If-Range") == "\"version-1\"" })
        assertTrue(server.requests.all { it.connectTimeout == 30_000 && it.readTimeout == 120_000 })
        server.assertClosed()
    }

    @Test fun trustedDigestAllowsParallelTransferWithoutAnEtag() {
        val server = Fixture(body, etag = null, barrier = true)
        val result = server.client().download(RemoteAsset("a", "https://example.com/data", body.size.toLong(), digest()), target())
        assertArrayEquals(body, result.readBytes())
        assertEquals(server.workerCount, server.maximumStreams.get())
        assertTrue(server.requests.all { it.getRequestProperty("If-Range") == null })
        server.assertClosed()
    }

    @Test fun workerPolicyCapsAtSixteenAndAdaptsRangeSize() {
        assertEquals(1, ParallelDownload.workerCountFor(256L * 1024))
        assertEquals(4, ParallelDownload.workerCountFor(4L * 1024 * 1024))
        assertEquals(16, ParallelDownload.workerCountFor(16L * 1024 * 1024))
        assertEquals(16, ParallelDownload.workerCountFor(512L * 1024 * 1024))
        assertTrue(ParallelDownload.chunkBytesFor(64L * 1024 * 1024, 16) > ParallelDownload.chunkBytesFor(8L * 1024 * 1024, 16))
    }

    @Test fun weakOrMalformedValidatorsAndMissingRangeAdvertisementStaySingleStream() {
        for ((mode, etag) in listOf("ok" to "W/\"weak\"", "ok" to "invalid", "ok" to "\"bad\"quote\"", "no-range" to "\"valid\"")) {
            val server = Fixture(body, mode, etag)
            assertArrayEquals(body, server.client().downloadUrl("https://example.com/data", target()).readBytes())
            assertEquals(1, server.requests.size)
            server.assertClosed()
        }
    }

    @Test fun ignoredRangeUsesTheOriginalUnconsumedResponseWithoutAReplay() {
        val server = Fixture(body, "ignore")
        assertArrayEquals(body, server.client().downloadUrl("https://example.com/data", target()).readBytes())
        assertEquals(2, server.requests.size)
        assertNull(server.range(server.requests.first()))
        assertEquals(0L..0L, server.range(server.requests.last()))
        server.assertClosed()
    }

    @Test fun unknownTotalStaysSingleStreamAndKeepsProgressTotalUnknown() {
        val server = Fixture(body, "unknown")
        val totals = mutableListOf<Long?>()
        assertArrayEquals(body, server.client(progress = { _, total -> totals += total }).downloadUrl("https://example.com/data", target()).readBytes())
        assertEquals(1, server.requests.size)
        assertTrue(totals.isNotEmpty() && totals.all { it == null })
        server.assertClosed()
    }

    @Test fun invalidSegmentsStopWithoutFallbackPublicationOrLeakedHandles() {
        for (mode in listOf("range", "total", "length", "etag", "short", "long", "changed", "status", "encoding", "html", "json", "io")) {
            val server = Fixture(body, mode)
            val target = target()
            val failure = assertThrows(CloudException::class.java) {
                server.client().download(RemoteAsset("large.gram", "https://api.github.com/repos/a/b/releases/assets/17", body.size.toLong(), digest()), target)
            }
            assertFalse(failure.message.orEmpty().contains("must-not-leak"))
            assertFalse(failure.message.orEmpty().contains("sample-token"))
            // A connection cancelled before Range is configured has not dispatched any request.
            assertEquals("No full-stream retry after workers start", 1, server.requests.count { it.requested.get() && server.range(it) == null })
            assertUnpublished(target, server)
        }
    }

    @Test fun wrongFinalShaNeverPublishesTheAssembledFile() {
        val server = Fixture(body)
        val target = target()
        val error = assertThrows(CloudException::class.java) {
            server.client().download(RemoteAsset("a", "https://example.com/data", body.size.toLong(), "0".repeat(64)), target)
        }
        assertTrue(error.message.orEmpty().contains("SHA-256"))
        assertUnpublished(target, server)
    }

    @Test fun cancellationAbortsAllWorkersAndCleansOnlyAfterTheirStreamsClose() {
        val server = Fixture(body, barrier = true)
        val cancelled = AtomicBoolean()
        val target = target()
        val client = server.client(check = { if (cancelled.get()) throw CancellationException() },
            progress = { bytes, _ -> if (bytes > 0) cancelled.set(true) })
        assertThrows(CancellationException::class.java) { client.downloadUrl("https://example.com/data", target) }
        assertEquals(server.workerCount, server.maximumStreams.get())
        assertUnpublished(target, server)
    }

    @Test fun workerFailureDisconnectsAndJoinsReadersThatIgnoreInterruption() {
        val server = Fixture(body, "blocked", barrier = true)
        val target = target()
        assertThrows(CloudException::class.java) { server.client().downloadUrl("https://example.com/data", target) }
        assertEquals(server.workerCount - 1, server.releasedByDisconnect.get())
        assertUnpublished(target, server)
    }

    @Test fun cancellationDuringConnectionRegistrationClosesTheNewProbe() {
        val server = Fixture(body)
        val cancelled = AtomicBoolean()
        val target = target()
        val client = server.client(check = { if (cancelled.get()) throw CancellationException() }).apply {
            connectionFactory = { url -> server.open(url).also { if (server.requests.size == 2) cancelled.set(true) } }
        }
        assertThrows(CancellationException::class.java) { client.downloadUrl("https://example.com/data", target) }
        assertEquals(2, server.requests.size)
        assertUnpublished(target, server)
    }

    @Test fun cancellationAfterWorkersJoinStillPreventsHashAndPublication() {
        val server = Fixture(body, barrier = true)
        val target = target()
        val client = server.client(check = {
            if (server.workers.size == server.workerCount && server.workers.all { !it.isAlive }) throw CancellationException()
        })
        assertThrows(CancellationException::class.java) { client.downloadUrl("https://example.com/data", target) }
        assertUnpublished(target, server)
    }

    @Test fun rangeRedirectsNeverRestoreAuthorizationAfterLeavingTheApi() {
        val server = Fixture(body, redirects = true)
        val result = server.client().download(RemoteAsset("a", "https://api.github.com/repos/a/b/releases/assets/17", body.size.toLong(), digest()), target())
        assertArrayEquals(body, result.readBytes())
        assertEquals("Bearer sample-token", server.requests.first().getRequestProperty("Authorization"))
        assertTrue(server.requests.drop(1).all { it.getRequestProperty("Authorization") == null })
        assertTrue(server.requests.any { it.url.path.endsWith("/assets/18") })
        assertTrue(server.requests.all { !it.instanceFollowRedirects && it.getRequestProperty("Accept-Encoding") == "identity" })
        server.assertClosed()
    }

    @Test fun downloadFailuresHaveSpecificSanitizedMessagesInsteadOfUploadAdvice() {
        for (failure in listOf(SocketTimeoutException("must-not-leak"), UnknownHostException("must-not-leak"),
            SSLException("must-not-leak"), IOException("must-not-leak"))) {
            val client = GitHubCloudClient().apply { connectionFactory = { throw failure } }
            val target = target()
            val error = assertThrows(CloudException::class.java) { client.downloadUrl("https://example.com/data", target) }
            assertTrue(error.message.orEmpty().contains("下载"))
            assertFalse(error.message.orEmpty().contains("上传"))
            assertFalse(error.message.orEmpty().contains("must-not-leak"))
            assertFalse(target.exists())
            assertTrue(target.parentFile!!.listFiles().orEmpty().isEmpty())
        }
    }
}
