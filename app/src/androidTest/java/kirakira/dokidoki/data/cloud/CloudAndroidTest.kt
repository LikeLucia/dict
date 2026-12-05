package kirakira.dokidoki.data.cloud

import android.graphics.Color
import android.os.SystemClock
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.File
import java.security.KeyStore
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kirakira.dokidoki.MainActivity
import kirakira.dokidoki.data.MainViewModel
import kirakira.dokidoki.data.ThemeMode
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Isolated CI preview only. Sample credentials, no network operations or user scheme files. */
@RunWith(AndroidJUnit4::class)
class CloudAndroidTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val file get() = File(context.noBackupFilesDir, "cloud-profile-v1.json")
    private val models = mutableListOf<CloudViewModel>()
    private val owners = mutableListOf<ViewModelStore>()
    private val token = "sample-android-test-credential"

    @Before fun resetProfile() {
        check(context.packageName == "kirakira.dokidoki.cloudpreview") { "Never run against production" }
        listOf("cloud-profile-v1.json", "cloud-profile-v1.json.bak", "cloud-profile-v1.json.new").forEach {
            val target = File(context.noBackupFilesDir, it)
            check(!target.exists() || target.delete())
        }
        KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry("kirakira.cloud.token.v1") }
    }
    @After fun finishWrites() {
        File(context.noBackupFilesDir, "cloud-profile-v1.json.new").let { if (it.isDirectory) it.delete() }
        main { owners.forEach { it.clear() } }
        await("final saves") { models.none { it.state.value.saving } }
    }
    private fun main(action: () -> Unit) = instrumentation.runOnMainSync(action)
    private fun saved() = CloudPreferences(context).load()
    private fun model(): CloudViewModel {
        lateinit var vm: CloudViewModel
        main { vm = CloudViewModel(context); ViewModelStore().also { it.put("test", vm); owners += it }; models += vm }
        await("configuration load") { vm.state.value.configurationLoaded && !vm.state.value.busy }
        return vm
    }
    private fun await(label: String, condition: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 15_000
        while (SystemClock.elapsedRealtime() < end) { if (condition()) return; SystemClock.sleep(25) }
        assertTrue("Timed out waiting for $label", condition())
    }

    @Test fun realKeystoreAndAtomicFilePreserveTaskFieldsWithoutPlaintextToken() {
        val profile = CloudProfile(repository = "owner/repo", downloadTasks = listOf(
            DownloadTask("encrypted", "测试任务", "https://example.com/a?signature=sample", "mine.yaml")))
        CloudPreferences(context).save(profile, token)
        val json = JSONObject(file.readText())
        assertFalse(file.readText().contains(token)); assertTrue(json.getString("iv").isNotBlank())
        assertTrue(json.getString("token").isNotBlank()); assertEquals(profile, saved().profile)
        assertEquals(token, saved().token); assertNull(saved().error)
    }

    @Test fun unreadableCredentialsArePreservedUntilExplicitReplacement() {
        CloudPreferences(context).save(CloudProfile(), token)
        val corrupted = JSONObject(file.readText()).put("token", "AA==").toString(); file.writeText(corrupted)
        val vm = model()
        assertFalse(vm.state.value.configurationReady); assertNotNull(vm.state.value.error)
        main { vm.flushConfigurationNow() }; assertEquals(corrupted, file.readText())
        main { vm.dismissError(); vm.updateToken("replacement-sample-token"); vm.flushConfigurationNow() }
        await("explicit replacement") { runCatching { saved().token == "replacement-sample-token" }.getOrDefault(false) }
        assertTrue(vm.state.value.configurationReady); assertNull(saved().error)
    }

    @Test fun invalidTokenInputBlocksOperationsAndCanRecover() {
        CloudPreferences(context).save(CloudProfile(), token); val vm = model()
        main { vm.updateToken("invalid token"); vm.prepareUpload() }
        assertFalse(vm.state.value.configurationReady); assertFalse(vm.state.value.busy)
        assertTrue(vm.state.value.error.orEmpty().contains("重新输入Token")); assertEquals(token, saved().token)
        main { vm.dismissError(); vm.updateToken("valid-replacement-token"); vm.flushConfigurationNow() }
        await("valid credential save") { runCatching { saved().token == "valid-replacement-token" }.getOrDefault(false) }
        assertTrue(vm.state.value.configurationReady)
    }

    @Test fun failedStorageRetainsCiphertextAndBlocksOperationUntilRetry() {
        CloudPreferences(context).save(CloudProfile(), token); val before = file.readText(); val vm = model()
        val blocker = File(context.noBackupFilesDir, "cloud-profile-v1.json.new"); assertTrue(blocker.mkdir())
        try {
            main { vm.updateToken("new-token-after-storage-failure"); vm.prepareUpload() }
            await("pre-operation save failure") { !vm.state.value.busy && vm.state.value.error != null }
            assertTrue(vm.state.value.saving); assertEquals(before, file.readText()); assertEquals(token, saved().token)
        } finally {
            // AtomicFile.failWrite may already remove the failed .new path.
            if (blocker.exists()) assertTrue(blocker.delete())
        }
        main { vm.dismissError(); vm.flushConfigurationNow() }
        await("retry latest configuration") { runCatching { saved().token == "new-token-after-storage-failure" }.getOrDefault(false) }
        assertFalse(vm.state.value.saving)
    }

    @Test fun clearingTokenAndEditingTasksCannotResurrectTheOldCredential() {
        CloudPreferences(context).save(CloudProfile(), token)
        val vm = model()
        main {
            vm.updateToken("")
            vm.addDownloadTasks("https://example.com/after-clear")
            owners.single().clear()
        }
        await("credential clear and task save") {
            !vm.state.value.saving && runCatching { saved().token.isEmpty() && saved().profile.downloadTasks.size == 1 }.getOrDefault(false)
        }
        assertFalse(JSONObject(file.readText()).has("token"))
        assertFalse(KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias("kirakira.cloud.token.v1"))
    }

    @Test fun immediateClearPersistsTaskEditsAndEmptyListAcrossReload() {
        val vm = model()
        main {
            assertTrue(vm.addDownloadTasks("https://example.com/a\nhttps://example.com/b\nhttps://example.com/a"))
            vm.updateDownloadTask(vm.state.value.profile.downloadTasks.first().copy(name = "最后编辑", fileName = "mine.yaml"))
            owners.single().clear()
        }
        await("last edit") { runCatching { saved().profile.downloadTasks.firstOrNull()?.name == "最后编辑" }.getOrDefault(false) }
        val next = model(); assertEquals(2, next.state.value.profile.downloadTasks.size)
        assertEquals("mine.yaml", next.state.value.profile.downloadTasks.first().fileName)
        assertEquals("https://example.com/b", next.state.value.profile.downloadTasks[1].url)
        main { next.state.value.profile.downloadTasks.toList().forEach { next.deleteDownloadTask(it.id) }; owners.last().clear() }
        await("empty task array") { runCatching { JSONObject(file.readText()).getJSONArray("downloadTasks").length() == 0 }.getOrDefault(false) }
        assertTrue(model().state.value.profile.downloadTasks.isEmpty())
    }

    @Test fun concurrentPreferenceReadersCannotDiscardInFlightSaves() {
        val profile = CloudProfile(downloadTasks = List(24) { index ->
            DownloadTask("concurrent-$index", "并发任务 $index", "https://example.com/$index?padding=" + "a".repeat(4096))
        })
        CloudPreferences(context).save(profile, token)
        val pool = Executors.newFixedThreadPool(3)
        val start = CountDownLatch(1)
        try {
            val writer = pool.submit {
                start.await()
                repeat(24) { index ->
                    CloudPreferences(context).save(profile.copy(repository = "owner/repo-$index"), token)
                    Thread.yield()
                }
            }
            val readers = List(2) { pool.submit {
                start.await()
                repeat(60) {
                    val value = saved()
                    assertNull(value.error); assertEquals(token, value.token)
                    assertEquals(24, value.profile.downloadTasks.size)
                    Thread.yield()
                }
            } }
            start.countDown()
            (readers + writer).forEach { it.get(30, TimeUnit.SECONDS) }
            assertEquals("owner/repo-23", saved().profile.repository)
            assertEquals(profile.downloadTasks, saved().profile.downloadTasks)
        } finally {
            start.countDown(); pool.shutdownNow()
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS))
        }
    }

    @Test fun failedAtomicPublicationKeepsLatestConfigurationPendingUntilRetry() {
        val vm = model()
        assertTrue(file.mkdir())
        val blocker = File(file, "blocker").apply { writeText("test-owned publication blocker") }
        try {
            main { vm.updateToken(token); vm.addDownloadTasks("https://example.com/after-rename-failure"); vm.prepareUpload() }
            await("publication failure") { !vm.state.value.busy && vm.state.value.error != null }
            assertTrue(vm.state.value.error.orEmpty().contains("自动保存"))
            assertTrue(vm.state.value.saving); assertTrue(blocker.isFile)
        } finally {
            assertTrue(blocker.delete()); assertTrue(file.delete())
        }
        main { vm.dismissError(); vm.flushConfigurationNow() }
        await("retry after publication failure") {
            !vm.state.value.saving && runCatching {
                saved().let { it.token == token && it.profile.downloadTasks.single().url == "https://example.com/after-rename-failure" }
            }.getOrDefault(false)
        }
    }

    @Test fun rapidTaskFieldEditsPreserveAllValuesWithoutRecomposition() {
        val vm = model()
        main {
            val id = requireNotNull(vm.addDownloadTask())
            // One main-thread turn: no Compose frame can refresh an old task capture.
            repeat(6) { index ->
                vm.updateDownloadTask(id) { it.copy(name = "连续编辑 $index") }
                vm.updateDownloadTask(id) { it.copy(url = "https://example.com/rapid-$index") }
                vm.updateDownloadTask(id) { it.copy(fileName = "rapid-$index.yaml") }
            }
            val task = vm.state.value.profile.downloadTasks.single()
            assertEquals("连续编辑 5", task.name)
            assertEquals("https://example.com/rapid-5", task.url)
            assertEquals("rapid-5.yaml", task.fileName)
            owners.single().clear()
        }
        await("all rapid edits persisted") {
            !vm.state.value.saving && runCatching {
                saved().profile.downloadTasks.single().let {
                    it.name == "连续编辑 5" && it.url == "https://example.com/rapid-5" && it.fileName == "rapid-5.yaml"
                }
            }.getOrDefault(false)
        }
        assertEquals(vm.state.value.profile.downloadTasks, model().state.value.profile.downloadTasks)
    }

    @Test fun taskUiSupportsEditingBatchDeletionAndMaskedAutomaticTokenSave() {
        val device = UiDevice.getInstance(instrumentation)
        device.wakeUp()
        device.executeShellCommand("wm dismiss-keyguard")
        device.pressHome()
        device.waitForIdle()
        fun capture(name: String) {
            // connectedAndroidTest may uninstall the target and remove its external-files directory.
            require(name.matches(Regex("cloud-[a-z-]+\\.png")))
            val path = "/data/local/tmp/$name"
            device.executeShellCommand("screencap -p $path")
            // UiAutomation uses Runtime.exec, not an interactive shell (no && or redirection).
            val size = device.executeShellCommand("stat -c %s $path").trim().toLongOrNull() ?: 0L
            assertTrue("Missing screenshot $name", size > 0)
        }
        fun click(text: String) {
            val target = device.wait(Until.findObject(By.text(text)), 10_000) ?: run {
                capture("cloud-failure.png")
                throw IllegalArgumentException("Missing UI: $text")
            }
            target.click()
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            try {
                scenario.onActivity { models += ViewModelProvider(it)[CloudViewModel::class.java] }; click("云端")
                assertNotNull(device.wait(Until.findObject(By.text("下载任务")), 10_000))
                assertFalse(device.hasObject(By.text("操作状态"))); assertFalse(device.hasObject(By.text("恢复与范围")))
                requireNotNull(device.wait(Until.findObject(By.desc("新增任务")), 5_000)).click()
                assertNotNull(device.wait(Until.findObject(By.text("编辑下载任务")), 5_000))
                await("three task fields") { device.findObjects(By.clazz("android.widget.EditText")).size == 3 }
                device.findObjects(By.clazz("android.widget.EditText"))[0].text = "界面持久化任务"
                device.findObjects(By.clazz("android.widget.EditText"))[1].text = "https://example.com/ui.yaml"
                device.findObjects(By.clazz("android.widget.EditText"))[2].text = "ui.yaml"
                await("all task fields saved") {
                    runCatching { saved().profile.downloadTasks.single().let {
                        it.name == "界面持久化任务" && it.url == "https://example.com/ui.yaml" && it.fileName == "ui.yaml"
                    } }.getOrDefault(false)
                }
                capture("cloud-editor.png")
                device.pressBack(); if (!device.wait(Until.gone(By.text("编辑下载任务")), 1_000)) device.pressBack()
                assertTrue(device.wait(Until.gone(By.text("编辑下载任务")), 5_000))
                assertNotNull(device.wait(Until.findObject(By.text("界面持久化任务")), 5_000)); click("批量添加")
                requireNotNull(device.wait(Until.findObject(By.clazz("android.widget.EditText")), 5_000)).text =
                    "https://example.com/ui.yaml\nhttps://example.com/batch-a\nhttps://example.com/batch-b"
                click("添加")
                await("deduplicated batch") { runCatching { saved().profile.downloadTasks.size == 3 }.getOrDefault(false) }
                // Persistence completes independently of the overlay exit/recomposition.
                assertTrue(device.wait(Until.gone(By.text("链接（一行一条）")), 5_000))
                assertTrue(device.wait(Until.hasObject(By.desc("删除任务")), 5_000))
                val delete = requireNotNull(device.findObjects(By.desc("删除任务")).lastOrNull())
                delete.click(); click("删除")
                await("single deletion") { runCatching { saved().profile.downloadTasks.size == 2 }.getOrDefault(false) }
                capture("cloud-downloads.png"); click("连接")
                assertNotNull(device.wait(Until.findObject(By.text("GitHub连接")), 5_000))
                assertFalse(device.hasObject(By.textContains("验证Token"))); assertFalse(device.hasObject(By.textContains("清除Token")))
                assertFalse(device.hasObject(By.text("加密保存Token")))
                requireNotNull(device.wait(Until.findObject(By.clazz("android.widget.EditText")), 5_000)).text = token
                await("encrypted automatic save") {
                    !models.single().state.value.saving && runCatching { saved().token == token }.getOrDefault(false)
                }
                assertNotEquals(token, device.findObject(By.clazz("android.widget.EditText")).text)
                // App theme is independent of system ui-mode. Assert rendered pixels, not just a command result.
                scenario.onActivity { ViewModelProvider(it)[MainViewModel::class.java].setThemeMode(ThemeMode.DARK) }
                device.waitForIdle()
                await("dark connection rendering") {
                    instrumentation.uiAutomation.takeScreenshot()?.let { bitmap ->
                        try { Color.luminance(bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)) < 0.2f }
                        finally { bitmap.recycle() }
                    } ?: false
                }
                assertNotNull(device.wait(Until.findObject(By.text("GitHub连接")), 5_000))
                capture("cloud-connection-dark.png")
                scenario.recreate()
                assertNotNull(device.wait(Until.findObject(By.text("GitHub连接")), 5_000))
                assertEquals(2, saved().profile.downloadTasks.size)
                assertEquals("界面持久化任务", saved().profile.downloadTasks.first().name); assertEquals(token, saved().token)
            } catch (error: Throwable) {
                runCatching { capture("cloud-failure.png") }
                throw error
            }
        }
    }
}
