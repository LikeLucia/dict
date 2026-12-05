package kirakira.dokidoki.data.cloud

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Upload/download state is intentionally separate from the offline dictionary-processing queue. */
data class CloudUiState(
    val profile: CloudProfile = CloudProfile(),
    val loading: Boolean = true,
    val configurationReady: Boolean = false,
    val configurationLoaded: Boolean = false,
    val saving: Boolean = false,
    val notice: String? = null,
    val assetTaskId: String? = null,
    val packageTaskId: String? = null,
    val busy: Boolean = false,
    val cancellable: Boolean = true,
    val progress: String = "",
    val error: String? = null,
    val tokenSaved: Boolean = false,
    val assets: List<RemoteAsset> = emptyList(),
    val upload: UploadPreview? = null,
    val packagePaths: List<String> = emptyList(),
    val installAdded: List<String> = emptyList(),
    val installOverwritten: List<String> = emptyList(),
    val installProtected: List<String> = emptyList(),
    val installReady: Boolean = false,
    val protectCustom: Boolean = true,
    val backups: Int = 0,
)

class CloudViewModel(context: Context) : ViewModel() {
    private val context = context.applicationContext
    private val resolver = context.contentResolver
    private val preferences = CloudPreferences(context)
    private val directories = CloudDirectoryStore(resolver)
    private val _state = MutableStateFlow(CloudUiState())
    val state = _state.asStateFlow()
    private data class Configuration(val profile: CloudProfile, val token: String) {
        override fun toString(): String = "CloudConfiguration(redacted)"
    }
    @Volatile private var credentialWritable = false
    private val configuration = LatestConfigurationWriter(Configuration(CloudProfile(), "")) { value ->
        if (!credentialWritable) throw CloudException("请先重新输入Token，原凭据不会被自动覆盖")
        preferences.save(value.profile, value.token)
        if (value.token.isEmpty()) preferences.clearTokenKey()
    }
    private var autoSave: Job? = null
    private var uploadProfile: CloudProfile? = null
    private var job: Job? = null
    @Volatile private var worker: Job? = null
    @Volatile private var cleared = false
    private var uploadClient: GitHubCloudClient? = null
    private var uploadFiles = emptyMap<String, File>()
    private var downloaded = emptyMap<String, File>()
    private var install: CloudDirectoryStore.InstallPlan? = null
    private val stages = File(context.cacheDir, "cloud-staging").apply { mkdirs() }
    private val backups = File(context.noBackupFilesDir, "cloud-recovery").apply { mkdirs() }

    init { reloadConfiguration() }

    fun reloadConfiguration() {
        launchOperation("读取配置", requiresConfiguration = false) {
            try {
                val saved = preferences.load()
                configuration.replaceLoaded(Configuration(saved.profile, saved.token))
                credentialWritable = saved.error == null
                _state.update { it.copy(profile = saved.profile, tokenSaved = saved.token.isNotEmpty(),
                    error = saved.error, configurationLoaded = true, configurationReady = saved.error == null) }
            } finally { _state.update { it.copy(loading = false) } }
        }
    }

    private fun persistConfiguration() {
        try { configuration.flush() }
        catch (error: CloudException) { throw error }
        catch (_: Exception) { throw CloudException("自动保存失败，请检查应用存储后重试") }
        finally { _state.update { it.copy(saving = configuration.hasPending()) } }
    }

    private fun scheduleSave() {
        _state.update { it.copy(saving = configuration.hasPending()) }
        autoSave?.cancel()
        autoSave = viewModelScope.launch {
            delay(350)
            try { withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { persistConfiguration() } }
            catch (error: CancellationException) { throw error }
            catch (error: Exception) { _state.update { it.copy(error = error.message ?: "自动保存失败") } }
        }
    }

    fun flushConfigurationNow() {
        autoSave?.cancel()
        autoSave = viewModelScope.launch {
            try { withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { persistConfiguration() } }
            catch (error: CancellationException) { throw error }
            catch (error: Exception) { _state.update { it.copy(error = error.message ?: "自动保存失败") } }
        }
    }

    private fun changeProfile(schedule: Boolean = true, change: (CloudProfile) -> CloudProfile) {
        val next = configuration.update { it.copy(profile = change(it.profile)) }
        _state.update { it.copy(profile = next.profile, saving = configuration.hasPending()) }
        if (schedule) scheduleSave()
    }

    fun tokenInputValue(): String = if (_state.value.configurationLoaded) configuration.current().token else ""

    fun updateToken(value: String) {
        if (!_state.value.configurationLoaded || _state.value.busy) return
        val next = value.trim()
        try { GitHubCloudClient(next) }
        catch (_: IllegalArgumentException) { _state.update { it.copy(error = "Token格式无效", configurationReady = false) }; return }
        credentialWritable = true // Only an actual edit can replace an unreadable saved credential.
        configuration.update { it.copy(token = next) }
        dismissUpload()
        _state.update { it.copy(tokenSaved = next.isNotEmpty(), configurationReady = true) }
        scheduleSave()
    }

    private fun notice(value: String) { _state.update { it.copy(progress = value, notice = value) } }
    fun dismissNotice() { _state.update { it.copy(notice = null) } }

    private fun check() { worker?.ensureActive() }
    private fun status(value: String) { _state.update { it.copy(progress = value) } }
    private fun client() = GitHubCloudClient(configuration.current().token, ::status, ::check)
    private fun stage(): File = Files.createTempDirectory(stages.toPath(), "task-").toFile()

    private fun launchOperation(label: String, cancellable: Boolean = true, requiresConfiguration: Boolean = true, action: suspend () -> Unit) {
        if (_state.value.busy) return
        if (requiresConfiguration && !_state.value.configurationReady) {
            _state.update { it.copy(error = "请先完成配置读取或重新输入Token") }; return
        }
        _state.update { it.copy(busy = true, cancellable = cancellable, progress = label, error = null) }
        job = viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    worker = currentCoroutineContext()[Job]
                    if (requiresConfiguration) persistConfiguration()
                    action()
                }
            } catch (_: CancellationException) {
                notice("已取消；上传中断时请检查远端后重新操作")
            } catch (error: Exception) {
                val message = if (error is CloudException || error is IllegalArgumentException) error.message else null
                _state.update { it.copy(error = message ?: "云端操作失败，请检查网络、目录授权和剩余空间") }
            } finally {
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { pruneStages() }
                worker = null
                _state.update { it.copy(busy = false, cancellable = true, backups = backups.listFiles()?.count { file -> File(file, "READY").isFile && File(file, "restore.json").isFile } ?: 0) }
            }
        }
    }

    /** Only unreferenced task-* directories directly inside this app-owned cache root are removed. */
    private fun pruneStages() {
        runCatching {
            val root = stages.toPath().toRealPath()
            val keep = if (cleared) emptyList() else (uploadFiles.values + downloaded.values).map { it.toPath().toAbsolutePath().normalize() }
            java.nio.file.Files.newDirectoryStream(root).use { entries ->
                for (entry in entries) {
                    val checked = entry.toAbsolutePath().normalize()
                    if (checked.parent != root || !checked.fileName.toString().startsWith("task-") ||
                        java.nio.file.Files.isSymbolicLink(checked) || keep.any { it.startsWith(checked) }) continue
                    java.nio.file.Files.walkFileTree(checked, object : java.nio.file.SimpleFileVisitor<java.nio.file.Path>() {
                        override fun visitFile(file: java.nio.file.Path, attrs: java.nio.file.attribute.BasicFileAttributes): java.nio.file.FileVisitResult {
                            java.nio.file.Files.deleteIfExists(file)
                            return java.nio.file.FileVisitResult.CONTINUE
                        }
                        override fun postVisitDirectory(dir: java.nio.file.Path, error: java.io.IOException?): java.nio.file.FileVisitResult {
                            if (error != null) throw error
                            java.nio.file.Files.deleteIfExists(dir)
                            return java.nio.file.FileVisitResult.CONTINUE
                        }
                    })
                }
            }
        }
    }

    override fun onCleared() {
        cleared = true
        job?.cancel()
        autoSave?.cancel()
        // An active operation cleans after its streams close; otherwise there is no IO to race.
        if (!_state.value.busy) pruneStages()
        super.onCleared()
    }

    fun cancel() { if (_state.value.cancellable) job?.cancel() }
    fun dismissError() { _state.update { it.copy(error = null) } }

    fun saveProfile(profile: CloudProfile) {
        if (!_state.value.configurationReady || _state.value.busy) return
        dismissUpload()
        changeProfile { it.copy(repository = profile.repository, branch = profile.branch, directory = profile.directory) }
    }

    fun addDownloadTask(): String? {
        if (!_state.value.configurationReady || _state.value.busy) return null
        return try {
            val task = DownloadTasks.blank(_state.value.profile.downloadTasks)
            changeProfile { it.copy(downloadTasks = it.downloadTasks + task) }
            task.id
        } catch (error: Exception) { _state.update { it.copy(error = error.message ?: "无法新增任务") }; null }
    }

    fun addDownloadTasks(text: String): Boolean {
        if (!_state.value.configurationReady || _state.value.busy) return false
        return try {
            changeProfile { it.copy(downloadTasks = DownloadTasks.addBatch(it.downloadTasks, text)) }
            true
        } catch (error: Exception) { _state.update { it.copy(error = error.message ?: "无法添加任务") }; false }
    }

    fun updateDownloadTask(task: DownloadTask) {
        if (!_state.value.configurationReady || _state.value.busy) return
        try {
            DownloadTasks.checked(task)
            val old = _state.value.profile.downloadTasks.singleOrNull { it.id == task.id } ?: return
            if (old.url != task.url || old.fileName != task.fileName) {
                if (_state.value.assetTaskId == task.id) _state.update { it.copy(assets = emptyList(), assetTaskId = null) }
                if (_state.value.packageTaskId == task.id) clearDownload()
            }
            changeProfile { profile -> profile.copy(
                downloadTasks = profile.downloadTasks.map { if (it.id == task.id) task else it },
                legacyDownload = DownloadProfileMigration.afterEditing(profile.legacyDownload, task.url),
            ) }
        } catch (error: Exception) { _state.update { it.copy(error = error.message ?: "任务修改失败") } }
    }

    fun deleteDownloadTask(id: String) {
        if (!_state.value.configurationReady || _state.value.busy) return
        if (_state.value.assetTaskId == id) _state.update { it.copy(assets = emptyList(), assetTaskId = null) }
        if (_state.value.packageTaskId == id) clearDownload()
        changeProfile { it.copy(downloadTasks = it.downloadTasks.filterNot { task -> task.id == id }) }
    }

    fun setDirectory(uri: Uri, source: Boolean) {
        launchOperation("保存文件夹授权") {
            resolver.takePersistableUriPermission(uri, if (source) Intent.FLAG_GRANT_READ_URI_PERMISSION else
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            dismissUpload()
            install = null
            changeProfile(schedule = false) { old ->
                if (source) old.copy(sourceTree = uri.toString(), lastCommit = "", lastTarget = "")
                else old.copy(targetTree = uri.toString())
            }
            persistConfiguration()
            _state.update { it.copy(installReady = false) }
            notice("文件夹已选择")
        }
    }

    fun dismissUpload() {
        uploadClient = null; uploadFiles = emptyMap(); uploadProfile = null
        _state.update { it.copy(upload = null) }
    }

    /** The Upload button performs its scan internally; no separate preview action is exposed. */
    fun prepareUpload() = launchOperation("检查上传文件") {
        dismissUpload()
        val profile = _state.value.profile
        if (profile.sourceTree.isEmpty()) throw CloudException("请先选择本地文件夹")
        val files = directories.snapshot(Uri.parse(profile.sourceTree), stage(), ::check)
        val connection = client()
        val last = profile.lastCommit.takeIf { profile.lastTarget == profile.targetKey() && it.isNotEmpty() }
        val preview = connection.previewUpload(profile.location(), files, last)
        if (preview.remoteAhead.isNotEmpty()) throw CloudException("远端已有更新，请先下载对齐：\n" + preview.remoteAhead.take(10).joinToString("\n"))
        if (!preview.hasChanges) { notice("没有需要上传的更改"); return@launchOperation }
        uploadFiles = files; uploadClient = connection; uploadProfile = profile
        _state.update { it.copy(upload = preview) }
    }

    fun confirmUpload(allowConflicts: Boolean) = launchOperation("上传中", cancellable = false) {
        val profile = uploadProfile ?: throw CloudException("请重新点击上传")
        val preview = _state.value.upload ?: throw CloudException("请重新点击上传")
        if (profile.targetKey() != _state.value.profile.targetKey()) throw CloudException("上传目标已变化，请重新操作")
        if (preview.conflicts.isNotEmpty() && !allowConflicts) throw CloudException("请确认覆盖差异")
        val connection = uploadClient ?: throw CloudException("上传检查已失效")
        val files = uploadFiles
        dismissUpload() // Consume the plan even when a later verification/write fails.
        directories.verifySnapshot(Uri.parse(profile.sourceTree), files, ::check)
        val result = connection.upload(profile.location(), files, preview)
        changeProfile(schedule = false) { latest ->
            if (latest.targetKey() == profile.targetKey()) latest.copy(lastTarget = profile.targetKey(), lastCommit = result.commit)
            else latest
        }
        try { persistConfiguration() }
        catch (_: Exception) { throw CloudException("提交 ${result.commit.take(12)} 已上传，但本地记录保存失败；请检查远端，勿盲目重传") }
        notice("已上传 ${result.changedFiles} 个文件 · ${result.commit.take(12)}")
    }

    private fun clearDownload() {
        downloaded = emptyMap(); install = null
        _state.update { it.copy(packagePaths = emptyList(), packageTaskId = null, installReady = false, protectCustom = true, installAdded = emptyList(), installOverwritten = emptyList(), installProtected = emptyList()) }
    }

    private fun stagePackage(file: File, name: String) {
        val files = if (SafePackage.isZip(file)) {
            status("自动安全解压ZIP，保留包内目录")
            val target = File(file.parentFile, "extracted")
            SafePackage.extractZip(file, target, ::check).associateWith { File(target, it) }
        } else {
            if (name.endsWith(".zip", true)) throw CloudException("返回内容不是ZIP，已拒绝作为方案包安装")
            mapOf(SafePackage.safeRelativePath(name) to file)
        }
        if (files.isEmpty()) throw CloudException("下载包没有文件")
        downloaded = files
        _state.update { it.copy(packagePaths = files.keys.sorted()) }
        notice("已下载 ${files.size} 个文件")
    }

    fun downloadAsset(asset: RemoteAsset) = launchOperation("下载中") {
        val taskId = _state.value.assetTaskId ?: throw CloudException("请重新点击任务下载")
        if (asset !in _state.value.assets) throw CloudException("附件列表已变化，请重新下载")
        clearDownload()
        _state.update { it.copy(packageTaskId = taskId) }
        val file = client().download(asset, File(stage(), "payload"))
        stagePackage(file, asset.name)
    }

    fun downloadTask(id: String) = launchOperation("下载中") {
        val task = _state.value.profile.downloadTasks.singleOrNull { it.id == id } ?: throw CloudException("任务已不存在")
        clearDownload()
        _state.update { it.copy(assets = emptyList(), assetTaskId = null, packageTaskId = id) }
        val connection = client()
        when (val link = DownloadLinks.parse(task.url)) {
            is DownloadLink.Release -> {
                val assets = connection.releaseAssets(link.repository, link.tag, link.latest)
                if (link.assetName == null) {
                    _state.update { it.copy(assets = assets, assetTaskId = id) }
                    notice(if (assets.isEmpty()) "该发行版没有附件" else "请选择下载附件")
                } else {
                    val asset = assets.singleOrNull { it.name == link.assetName }
                        ?: throw CloudException("该Release没有链接指定的附件，请核对链接")
                    stagePackage(connection.download(asset, File(stage(), "payload")), asset.name)
                }
            }
            is DownloadLink.Repository -> {
                status("已识别为仓库内容；解析分支并固定提交")
                val location = connection.resolveRepositoryLink(link)
                val root = stage()
                if (!link.directory) {
                    val asset = connection.repositoryFile(location.repository, location.branch, location.directory)
                    stagePackage(connection.download(asset, File(root, "payload")), asset.name)
                } else {
                    val assets = connection.repositoryFiles(location.repository, location.branch, location.directory)
                    val files = linkedMapOf<String, File>()
                    for ((path, asset) in assets) {
                        check()
                        val file = File(root, path)
                        if (!file.parentFile!!.isDirectory && !file.parentFile!!.mkdirs()) throw CloudException("无法创建下载目录")
                        files[path] = connection.download(asset, file)
                    }
                    downloaded = files
                    _state.update { it.copy(packagePaths = files.keys.sorted()) }
                    notice("已下载 ${files.size} 个文件 · ${location.branch.take(12)}")
                }
            }
            is DownloadLink.Direct -> {
                val name = SafePackage.safeRelativePath(task.fileName.trim().ifEmpty { link.fileName })
                if ('/' in name) throw CloudException("保存文件名不能含目录")
                status("已识别为HTTPS直链；不发送GitHub Token")
                stagePackage(connection.downloadUrl(link.url, File(stage(), "payload")), name)
            }
        }
    }

    fun stripOuterDirectory() {
        if (_state.value.busy || downloaded.isEmpty()) return
        val prefixes = downloaded.keys.map { it.substringBefore('/', "") }.toSet()
        if (prefixes.size != 1 || prefixes.single().isEmpty()) {
            _state.update { it.copy(error = "不是统一的单层外目录，不能移除") }; return
        }
        downloaded = downloaded.mapKeys { it.key.substringAfter('/') }
        install = null
        _state.update { it.copy(packagePaths = downloaded.keys.sorted(), installReady = false) }
    }

    fun setProtectCustom(value: Boolean) {
        if (_state.value.busy) return
        install = null
        _state.update { it.copy(protectCustom = value, installReady = false) }
    }

    fun previewInstall() = launchOperation("检查目标新增、覆盖及保护文件") {
        install = null
        _state.update { it.copy(installReady = false) }
        val target = _state.value.profile.targetTree
        if (target.isEmpty()) throw CloudException("请先选择下载目标目录")
        val plan = directories.preview(Uri.parse(target), downloaded, ::check, _state.value.protectCustom)
        install = plan
        _state.update { it.copy(installReady = true, installAdded = plan.added, installOverwritten = plan.overwritten, installProtected = plan.protected) }
        status("写入预览就绪：不删除额外文件，覆盖前先备份；请核对个人补丁保护设置")
    }

    fun confirmInstall() = launchOperation("备份并写入文件", cancellable = false) {
        val plan = install ?: throw CloudException("请先重新预览目标目录")
        install = null
        _state.update { it.copy(installReady = false) }
        val count = directories.install(plan, File(backups, UUID.randomUUID().toString()), ::check)
        notice("已写入 $count 个文件")
    }

    /** User-triggered SAF export only; credentials are never part of this archive. */
    fun exportTo(uri: Uri, recovery: Boolean = false) = launchOperation("导出ZIP") {
        val files = if (recovery) backups.listFiles().orEmpty().filter { File(it, "restore.json").isFile }
            .flatMap { root -> root.walkTopDown().filter { it.isFile }.toList() }
            .associateBy { it.relativeTo(backups).invariantSeparatorsPath } else downloaded
        if (files.isEmpty()) throw CloudException("没有可导出的暂存文件或恢复备份")
        val output = resolver.openOutputStream(uri, "wt") ?: throw CloudException("导出目标不可写")
        ZipOutputStream(output.buffered()).use { zip ->
            for ((path, file) in files) {
                check()
                zip.putNextEntry(ZipEntry(SafePackage.safeRelativePath(path)))
                file.inputStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) { check(); val count = input.read(buffer); if (count < 0) break; if (count > 0) zip.write(buffer, 0, count) }
                }
                zip.closeEntry()
            }
        }
        notice("ZIP已导出")
    }


}
