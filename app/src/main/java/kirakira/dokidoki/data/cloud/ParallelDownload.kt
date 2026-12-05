package kirakira.dokidoki.data.cloud

import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Single-file transfer only. The caller retains the original, unread 200 response for fallback. */
internal object ParallelDownload {
    internal const val MAX_WORKERS = 16
    internal const val MIN_TRANSFER_BYTES = 4L * 1024 * 1024
    private const val WORKER_TARGET_BYTES = 1024L * 1024
    private const val MIN_CHUNK_BYTES = 256L * 1024
    private const val MAX_CHUNK_BYTES = 4L * 1024 * 1024
    private const val MAX_REDIRECTS = 5
    private val contentRange = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)", RegexOption.IGNORE_CASE)

    internal fun workerCountFor(size: Long): Int = if (size <= 0L) 1 else
        (((size - 1) / WORKER_TARGET_BYTES + 1).coerceIn(1L, MAX_WORKERS.toLong())).toInt()

    internal fun chunkBytesFor(remaining: Long, workers: Int): Long {
        require(remaining > 0L && workers in 1..MAX_WORKERS)
        val slices = workers.toLong() * 4
        return ((remaining + slices - 1) / slices).coerceIn(MIN_CHUNK_BYTES, MAX_CHUNK_BYTES).coerceAtMost(remaining)
    }

    fun transfer(
        original: URL, authorize: Boolean, destination: File, size: Long, initialEtag: String?, hasDigest: Boolean,
        connect: (URL, Boolean) -> HttpURLConnection, checkCancelled: () -> Unit,
        onSupported: (Int) -> Unit, onBytes: (Long) -> Unit,
    ): Boolean {
        val etag = strongEtag(initialEtag)
        if (size < MIN_TRANSFER_BYTES || size > CloudChecks.MAX_DOWNLOAD_BYTES || (etag == null && !hasDigest)) return false
        val stopped = AtomicBoolean(false)
        val connections = ConcurrentHashMap.newKeySet<HttpURLConnection>()
        fun checkActive() {
            checkCancelled()
            if (stopped.get() || Thread.currentThread().isInterrupted) throw CancellationException()
        }
        fun close(connection: HttpURLConnection) {
            connections.remove(connection)
            runCatching { connection.disconnect() }
        }
        fun open(start: Long, end: Long): HttpURLConnection {
            var url = original
            var sendAuthorization = authorize
            val visited = hashSetOf<String>()
            for (redirects in 0..MAX_REDIRECTS) {
                checkActive()
                if (!visited.add(url.toExternalForm())) throw CloudException("分段下载重定向循环")
                val connection = connect(url, sendAuthorization)
                var retained = false
                try {
                    connections.add(connection)
                    checkActive() // Also closes a connection registered concurrently with cancellation.
                    connection.setRequestProperty("Range", "bytes=$start-$end")
                    if (etag != null) connection.setRequestProperty("If-Range", etag)
                    val status = connection.responseCode
                    if (status in listOf(301, 302, 303, 307, 308)) {
                        if (redirects == MAX_REDIRECTS) throw CloudException("分段下载重定向次数过多")
                        val location = connection.getHeaderField("Location") ?: throw CloudException("分段下载重定向缺少目标")
                        val next = CloudChecks.httpsUrl(URL(url, location).toExternalForm())
                        sendAuthorization = sendAuthorization && CloudChecks.retainAuthorization(url, next)
                        url = next
                    } else {
                        retained = true
                        return connection
                    }
                } finally {
                    if (!retained) close(connection)
                }
            }
            throw CloudException("分段下载重定向次数过多")
        }
        fun validate(connection: HttpURLConnection, start: Long, end: Long) {
            checkActive()
            val status = connection.responseCode
            if (status != 206) throw CloudException("分段下载失败（HTTP $status），已停止；不会自动重试")
            val range = contentRange.matchEntire(connection.getHeaderField("Content-Range").orEmpty().trim())
            if (range == null || range.groupValues[1].toLongOrNull() != start ||
                range.groupValues[2].toLongOrNull() != end || range.groupValues[3].toLongOrNull() != size) {
                throw CloudException("分段下载范围或资源总大小不一致，已拒绝保存")
            }
            val length = connection.contentLengthLong
            if (length >= 0 && length != end - start + 1) throw CloudException("分段下载长度不一致，已拒绝保存")
            if (etag != null && connection.getHeaderField("ETag")?.trim() != etag) {
                throw CloudException("下载资源在传输时变化，请重新发起下载")
            }
            val encoding = connection.contentEncoding
            if (!encoding.isNullOrBlank() && !encoding.equals("identity", true)) throw CloudException("分段下载返回不支持的内容编码")
            val type = connection.contentType.orEmpty().substringBefore(';').trim().lowercase(Locale.ROOT)
            if (type == "text/html" || type == "application/xhtml+xml" || type.startsWith("multipart/")) {
                throw CloudException("分段下载返回网页或无效的多段响应，已拒绝保存")
            }
            if (CloudChecks.isApi(connection.url) && "/releases/assets/" in connection.url.path && type.contains("json")) {
                throw CloudException("GitHub未返回资源文件，请刷新发行资源后重试")
            }
        }

        val probe = open(0, 0)
        try {
            // No transferred bytes or worker threads yet: a server ignoring Range uses the original 200.
            if (probe.responseCode == 200) return false
            validate(probe, 0, 0)
            probe.inputStream.use { input ->
                checkActive()
                if (input.read() < 0 || input.read() != -1) throw CloudException("分段下载探测不完整，已停止")
            }
            checkActive()
        } finally {
            close(probe)
        }
        val workerCount = workerCountFor(size)
        onSupported(workerCount)
        checkActive()
        RandomAccessFile(destination, "rw").use { it.setLength(size) }
        val threads = CopyOnWriteArrayList<Thread>()
        val pool = Executors.newFixedThreadPool(workerCount) { task ->
            Thread(task, "cloud-range-download").also { threads += it }
        }
        val completed = ExecutorCompletionService<Unit>(pool)
        val futures = mutableListOf<Future<Unit>>()
        val progressLock = Any()
        val rangeLock = Any()
        var nextStart = 0L
        fun claimRange(): LongRange? = synchronized(rangeLock) {
            val remaining = size - nextStart
            if (remaining <= 0L) null else {
                val length = chunkBytesFor(remaining, workerCount)
                val start = nextStart
                val end = start + length - 1
                nextStart = end + 1
                start..end
            }
        }
        var total = 0L
        try {
            repeat(workerCount) {
                futures += completed.submit(Callable {
                    while (true) {
                        checkActive()
                        val range = claimRange() ?: break
                        val start = range.first
                        val end = range.last
                        val connection = open(start, end)
                        try {
                            validate(connection, start, end)
                            RandomAccessFile(destination, "rw").use { output ->
                                output.seek(start)
                                connection.inputStream.buffered().use { input ->
                                    val buffer = ByteArray(64 * 1024)
                                    var remaining = end - start + 1
                                    while (true) {
                                        checkActive()
                                        val count = input.read(buffer)
                                        if (count < 0) break
                                        if (count == 0) continue
                                        if (count.toLong() > remaining) throw CloudException("分段下载超出请求范围，已拒绝保存")
                                        output.write(buffer, 0, count)
                                        remaining -= count
                                        synchronized(progressLock) {
                                            checkActive()
                                            total += count
                                            onBytes(total)
                                        }
                                    }
                                    if (remaining != 0L) throw CloudException("分段下载不完整，已拒绝保存")
                                }
                            }
                        } finally {
                            close(connection)
                        }
                    }
                    Unit
                })
            }
            repeat(workerCount) {
                while (true) {
                    checkActive()
                    val result = completed.poll(100, TimeUnit.MILLISECONDS) ?: continue
                    result.get()
                    break
                }
            }
            checkActive()
            return true
        } catch (error: ExecutionException) {
            throw (error.cause ?: error)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            throw CancellationException()
        } finally {
            stopped.set(true)
            futures.forEach { it.cancel(true) }
            connections.forEach { close(it) }
            pool.shutdownNow()
            // Future cancellation is not a closed socket/file handle. Join before the caller removes .part.
            var interrupted = Thread.interrupted()
            while (!pool.isTerminated) {
                try { pool.awaitTermination(100, TimeUnit.MILLISECONDS) }
                catch (_: InterruptedException) { interrupted = true }
            }
            threads.forEach { thread ->
                while (thread.isAlive) {
                    try { thread.join() }
                    catch (_: InterruptedException) { interrupted = true }
                }
            }
            if (interrupted) Thread.currentThread().interrupt()
        }
    }

    private fun strongEtag(value: String?): String? = value?.trim()?.takeIf { tag ->
        tag.length in 2..1024 && tag.first() == '"' && tag.last() == '"' &&
            tag.substring(1, tag.lastIndex).all { it == '\u0021' || it in '\u0023'..'\u007e' || it in '\u0080'..'\u00ff' }
    }
}
