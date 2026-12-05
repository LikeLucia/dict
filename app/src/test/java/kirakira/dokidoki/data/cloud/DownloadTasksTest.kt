package kirakira.dokidoki.data.cloud

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DownloadTasksTest {
    @Test fun namesLinksFilenamesAndOrderSurviveRestart() {
        val tasks = listOf(DownloadTask("first", "词库", "https://example.com/dict.yaml?signature=sample", "字典.yaml"),
            DownloadTask("second", "方案", "https://github.com/owner/repo/releases/latest"))
        val saved = JSONObject().put("downloadTasks", DownloadTasks.json(tasks)).toString()
        assertEquals(tasks, DownloadTasks.read(JSONObject(saved)))
    }

    @Test fun incompleteAndEmptyInputAreSavedWithoutStartingADownload() {
        val drafts = listOf(DownloadTask("editing", "", "https://github.com/owner/", ""), DownloadTask("blank"))
        assertEquals(drafts, DownloadTasks.read(JSONObject().put("downloadTasks", DownloadTasks.json(drafts))))
    }

    @Test fun deletingAllTasksDoesNotResurrectTheOldSingleLink() {
        assertTrue(DownloadTasks.read(JSONObject().put("downloadTasks", JSONArray()), "https://example.com/old").isEmpty())
    }

    @Test fun theOldSingleLinkMigratesOnceWithAStableIdentifier() {
        val first = DownloadTasks.read(JSONObject(), "https://example.com/a.yaml", "mine.yaml")
        val second = DownloadTasks.read(JSONObject(), "https://example.com/a.yaml", "mine.yaml")
        assertEquals(first, second)
        assertEquals("mine.yaml", first.single().fileName)
    }

    @Test fun batchesAreAtomicAndDeduplicateWithoutOverwritingExistingSettings() {
        val old = DownloadTask("old", "我的任务", "https://example.com/a", "mine.yaml")
        var sequence = 0
        val result = DownloadTasks.addBatch(listOf(old), "https://example.com/a\nhttps://example.com/b\r\nhttps://example.com/b\nhttps://github.com/owner/repo") { "id-${++sequence}" }
        assertEquals(old, result.first())
        assertEquals(3, result.size)
        assertEquals("https://example.com/b", result[1].url)
        assertThrows(CloudException::class.java) {
            DownloadTasks.addBatch(listOf(old), "https://example.com/good\nhttp://example.com/bad")
        }
        assertEquals("mine.yaml", old.fileName)
    }

    @Test fun duplicateIdentifiersOrOversizedBatchesAreRejected() {
        val item = JSONObject().put("id", "same").put("url", "https://example.com/a")
        assertThrows(IllegalArgumentException::class.java) {
            DownloadTasks.read(JSONObject().put("downloadTasks", JSONArray().put(item).put(item)))
        }
        val full = List(DownloadTasks.MAX_TASKS) { DownloadTask("id-$it", url = "https://example.com/$it") }
        assertThrows(IllegalArgumentException::class.java) { DownloadTasks.blank(full) }
        assertThrows(IllegalArgumentException::class.java) { DownloadTasks.addBatch(full, "https://example.com/new") }
    }

    @Test fun editingOneTaskDoesNotChangeOtherTaskDefinitions() {
        val tasks = listOf(DownloadTask("a", "one", "https://example.com/a"), DownloadTask("b", "two", "https://example.com/b"))
        val updated = tasks.map { if (it.id == "a") it.copy(url = "https://example.com/new") else it }
        assertEquals(tasks[1], DownloadTasks.read(JSONObject().put("downloadTasks", DownloadTasks.json(updated)))[1])
    }
}
