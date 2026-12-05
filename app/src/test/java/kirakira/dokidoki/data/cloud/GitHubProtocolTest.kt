package kirakira.dokidoki.data.cloud

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Actual client methods, fake connections: no network, token, repository mutation, or Android runtime. */
class GitHubProtocolTest {
    @get:Rule val temporary = TemporaryFolder()
    private val seed = "1".repeat(40)
    private val tree = "2".repeat(40)
    private val commit = "3".repeat(40)

    private class Reply(url: URL, private val code: Int, private val bytes: ByteArray,
        private val mime: String = "application/json", private val headers: Map<String, String> = emptyMap(),
        private val response: () -> Unit = {}) : HttpURLConnection(url) {
        val sent = ByteArrayOutputStream()
        override fun connect() {}
        override fun disconnect() {}
        override fun usingProxy() = false
        override fun setRequestMethod(value: String) { method = value }
        override fun getResponseCode(): Int { response(); return code }
        override fun getInputStream(): InputStream = ByteArrayInputStream(bytes)
        override fun getErrorStream(): InputStream = ByteArrayInputStream(bytes)
        override fun getOutputStream(): OutputStream = sent
        override fun getContentType(): String = mime
        override fun getContentLengthLong(): Long = bytes.size.toLong()
        override fun getHeaderField(name: String): String? = headers[name]
    }

    @Test fun movingRefIsResolvedOnceAndMetadataAndBytesUseFullCommit() {
        val file = temporary.newFile().apply { writeText("old") }
        val blob = CloudChecks.gitBlobSha(file)
        val requests = mutableListOf<String>()
        val client = GitHubCloudClient("sample-token").apply {
            connectionFactory = { url ->
                requests += url.file
                val body = when {
                    "/commits/main" in url.path -> "{\"sha\":\"$seed\"}"
                    url.query == "ref=$seed" && requests.size == 2 -> "{\"type\":\"file\",\"size\":3,\"sha\":\"$blob\"}"
                    url.query == "ref=$seed" -> "old"
                    else -> error("Unpinned or unexpected request: ${url.file}")
                }
                Reply(url, 200, body.toByteArray(), if (requests.size == 3) "application/octet-stream" else "application/json")
            }
        }
        val asset = client.repositoryFile("owner/repo", "main", "a.yaml")
        assertTrue(asset.url.endsWith("?ref=$seed"))
        val downloaded = client.download(asset, File(temporary.root, "downloaded"))
        assertEquals("old", downloaded.readText())
        assertEquals(3, requests.size)
    }

    @Test fun matchingLengthWithWrongBlobIsNotAccepted() {
        val source = temporary.newFile().apply { writeText("old") }
        val asset = RemoteAsset("a.yaml", "https://api.github.com/repos/a/b/contents/a?ref=$seed", 3, gitBlob = CloudChecks.gitBlobSha(source))
        val client = GitHubCloudClient().apply { connectionFactory = { Reply(it, 200, "new".toByteArray(), "application/octet-stream") } }
        val target = File(temporary.root, "rejected")
        assertThrows(CloudException::class.java) { client.download(asset, target) }
        assertFalse(target.exists())
    }

    @Test fun customLinksNeverSendTokenAndCrossHostRedirectDropsIt() {
        val observed = mutableListOf<Reply>()
        val client = GitHubCloudClient("sample-token").apply {
            connectionFactory = { url ->
                Reply(url, if (url.host == "api.github.com") 302 else 200, "x".toByteArray(),
                    "application/octet-stream", mapOf("Location" to "https://example.com/asset")).also { observed += it }
            }
        }
        client.downloadUrl("https://api.github.com/repos/a/b/releases/assets/1", File(temporary.root, "anonymous"))
        assertTrue(observed.all { it.getRequestProperty("Authorization") == null })
        observed.clear()
        client.download(RemoteAsset("asset", "https://api.github.com/repos/a/b/releases/assets/1"), File(temporary.root, "private"))
        assertEquals("Bearer sample-token", observed.first().getRequestProperty("Authorization"))
        assertNull(observed.last().getRequestProperty("Authorization"))
    }

    private fun emptyClient(file: File, cancellationAfterWrite: Boolean = false, branch: String = "main"): Pair<GitHubCloudClient, MutableList<Reply>> {
        var initialized = false
        var published = false
        var cancelled = false
        val replies = mutableListOf<Reply>()
        val client = GitHubCloudClient("sample-token", checkCancelled = { if (cancelled) throw CancellationException() })
        val blob = CloudChecks.gitBlobSha(file)
        client.connectionFactory = { url ->
            val path = url.path
            val code: Int
            val body: String
            when {
                path.endsWith("/git/ref/heads/$branch") -> {
                    code = if (initialized) 200 else 409
                    body = if (initialized) "{\"object\":{\"type\":\"commit\",\"sha\":\"${if (published) commit else seed}\"}}" else "{\"message\":\"Git Repository is empty.\"}"
                }
                path == "/repos/owner/repo/commits" -> { code = 409; body = "{\"message\":\"Git Repository is empty.\"}" }
                path.endsWith("/contents/README.md") -> {
                    initialized = true; code = 201
                    // Contents API is allowed to omit commit.parents; the client must read the Git commit.
                    body = "{\"commit\":{\"sha\":\"$seed\"}}"
                }
                path.endsWith("/git/commits/$seed") -> { code = 200; body = "{\"sha\":\"$seed\",\"parents\":[],\"tree\":{\"sha\":\"$tree\"}}" }
                path.endsWith("/git/blobs") -> { code = 201; body = "{\"sha\":\"$blob\"}" }
                path.endsWith("/git/trees") -> { code = 201; body = "{\"sha\":\"$tree\"}" }
                path.endsWith("/git/commits") -> { code = 201; body = "{\"sha\":\"$commit\"}" }
                path.endsWith("/git/refs/heads/$branch") -> { published = true; code = 200; body = "{\"object\":{\"sha\":\"$commit\"}}" }
                path.endsWith("/repos/owner/repo") -> { code = 200; body = "{\"private\":true,\"default_branch\":\"main\"}" }
                else -> error("Unexpected protocol path: $path")
            }
            Reply(url, code, body.toByteArray(), response = {
                if (path.endsWith("/git/refs/heads/$branch") && cancellationAfterWrite) cancelled = true
            }).also { replies += it }
        }
        return client to replies
    }

    @Test fun emptyRepositoryReadsSeedCommitBeforePublishingOneCompleteSchemeCommit() {
        val file = temporary.newFile().apply { writeText("patch: {}\n") }
        val (client, requests) = emptyClient(file)
        val files = mapOf("default.custom.yaml" to file)
        val location = GitHubLocation("owner/repo")
        val preview = client.previewUpload(location, files, null)
        assertNull(preview.head)
        val result = client.upload(location, files, preview)
        assertEquals(commit, result.commit)
        assertTrue(requests.any { it.url.path.endsWith("/git/commits/$seed") })
        assertEquals(1, requests.count { it.requestMethod == "PATCH" })
        val payload = JSONObject(requests.single { it.url.path.endsWith("/git/trees") }.sent.toString("UTF-8"))
        assertEquals(tree, payload.getString("base_tree"))
        assertEquals("scheme/default.custom.yaml", payload.getJSONArray("tree").getJSONObject(0).getString("path"))
    }

    @Test fun finalWriteCancellationReportsUnknownAndCannotReplayOldPlan() {
        val file = temporary.newFile().apply { writeText("a") }
        val (client, requests) = emptyClient(file, cancellationAfterWrite = true)
        val files = mapOf("a.yaml" to file)
        val location = GitHubLocation("owner/repo")
        val preview = client.previewUpload(location, files, null)
        val error = assertThrows(CloudException::class.java) { client.upload(location, files, preview) }
        assertTrue(error.message.orEmpty().contains("结果未知"))
        assertThrows(CloudException::class.java) { client.upload(location, files, preview) }
        assertEquals(1, requests.count { it.requestMethod == "PATCH" })
    }

    @Test fun missingBranchOfNonemptyRepositoryCannotInitializeReadme() {
        val file = temporary.newFile().apply { writeText("a") }
        val requests = mutableListOf<Reply>()
        val client = GitHubCloudClient("sample-token").apply {
            connectionFactory = { url ->
                val pair = when {
                    "/git/ref/" in url.path -> 404 to "{}"
                    url.path.endsWith("/commits") -> 200 to "[{\"sha\":\"$seed\"}]"
                    else -> 200 to "{\"private\":true,\"default_branch\":\"main\"}"
                }
                Reply(url, pair.first, pair.second.toByteArray()).also { requests += it }
            }
        }
        assertThrows(CloudException::class.java) { client.previewUpload(GitHubLocation("owner/repo", "missing"), mapOf("a" to file), null) }
        assertTrue(requests.all { it.requestMethod == "GET" })
    }
}
