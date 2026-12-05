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
    private var token = ""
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
        launchOperation("读取云端配置") {
            try {
                val saved = preferences.load()
                token = saved.token
                _state.update { it.copy(profile = saved.profile, tokenSaved = token.isNotEmpty(), error = saved.error, configurationReady = true) }
            } finally {
                _state.update { it.copy(loading = false, backups = backups.listFiles()?.count { File(it, "READY").isFile && File(it, "restore.json").isFile } ?: 0) }
            }
            status("仅手动联网；方案文件不会自动上传或加工")
        }
    }

    private fun check() { worker?.ensureActive() }
    private fun status(value: String) { _state.update { it.copy(progress = value) } }
    private fun client() = GitHubCloudClient(token, ::status, ::check)
    private fun stage(): File = Files.createTempDirectory(stages.toPath(), "task-").toFile()

    private fun launchOperation(label: String, cancellable: Boolean = true, action: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, cancellable = cancellable, progress = label, error = null) }
        job = viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    worker = currentCoroutineContext()[Job]
                    action()
                }
            } catch (_: CancellationException) {
                status("操作已取消；如曾开始上传，请刷新远端重新预览，不要假定未写入")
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
        // An active operation cleans after its streams close; otherwise there is no IO to race.
        if (!_state.value.busy) pruneStages()
        super.onCleared()
    }

    fun cancel() { if (_state.value.cancellable) job?.cancel() }
    fun dismissError() { _state.update { it.copy(error = null) } }

    fun saveProfile(profile: CloudProfile) {
        launchOperation("保存云端配置") {
            val saved = profile.copy(legacyDownload = DownloadProfileMigration.afterEditing(profile.legacyDownload, profile.downloadUrl))
            preferences.save(saved, token)
            uploadClient = null; uploadFiles = emptyMap(); install = null
            _state.update { it.copy(profile = saved, upload = null, assets = emptyList(), installReady = false) }
            status("配置已保存；GitHub API固定为 api.github.com")
        }
    }

    fun saveToken(value: String) {
        launchOperation("安全保存Token") {
            val next = value.trim()
            GitHubCloudClient(next) // Validate before writing; the value is never logged/exported.
            preferences.save(_state.value.profile, next)
            if (next.isEmpty()) preferences.clearTokenKey()
            token = next; uploadClient = null
            _state.update { it.copy(tokenSaved = next.isNotEmpty(), upload = null) }
            status(if (next.isEmpty()) "Token已清除；公开下载仍可匿名使用" else "Token已由Android Keystore加密保存")
        }
    }

    fun verifyToken() = launchOperation("验证GitHub Token") {
        val login = client().verifyToken()
        status("Token验证成功：$login；私有仓库还需对应仓库权限")
    }

    fun setDirectory(uri: Uri, source: Boolean) {
        launchOperation("保存文件夹授权") {
            resolver.takePersistableUriPermission(uri, if (source) Intent.FLAG_GRANT_READ_URI_PERMISSION else
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            val old = _state.value.profile
            val next = if (source) old.copy(sourceTree = uri.toString(), lastCommit = "", lastTarget = "") else old.copy(targetTree = uri.toString())
            preferences.save(next, token)
            uploadClient = null; uploadFiles = emptyMap(); install = null
            _state.update { it.copy(profile = next, upload = null, installReady = false) }
            status(if (source) "已绑定方案来源目录；修改文件后需重新预览" else "已绑定下载目标目录；不会自动覆盖")
        }
    }

    fun previewUpload() = launchOperation("扫描方案源文件并核对远端") {
        uploadClient = null; uploadFiles = emptyMap()
        _state.update { it.copy(upload = null) }
        val profile = _state.value.profile
        if (profile.sourceTree.isEmpty()) throw CloudException("请先选择本地方案目录")
        val files = directories.snapshot(Uri.parse(profile.sourceTree), stage(), ::check)
        val connection = client()
        val last = profile.lastCommit.takeIf { profile.lastTarget == profile.targetKey() && it.isNotEmpty() }
        val preview = connection.previewUpload(profile.location(), files, last)
        uploadFiles = files; uploadClient = connection
        _state.update { it.copy(upload = preview) }
        status("上传预览已就绪；远端独有文件保留，不传播删除")
    }

    fun confirmUpload(allowConflicts: Boolean) = launchOperation("核对快照并上传", cancellable = false) {
        val profile = _state.value.profile
        val preview = _state.value.upload ?: throw CloudException("请先重新预览")
        if (preview.conflicts.isNotEmpty() && !allowConflicts) throw CloudException("存在远端差异，请先拉取或明确确认使用本地版本")
        val connection = uploadClient ?: throw CloudException("上传预览已失效")
        uploadClient = null
        _state.update { it.copy(upload = null) }
        val files = uploadFiles
        uploadFiles = emptyMap() // This one-shot plan is invalidated even if verification or publication fails.
        directories.verifySnapshot(Uri.parse(profile.sourceTree), files, ::check)
        val result = connection.upload(profile.location(), files, preview)
        val saved = profile.copy(lastTarget = profile.targetKey(), lastCommit = result.commit)
        _state.update { it.copy(profile = saved) }
        try {
            preferences.save(saved, token)
        } catch (_: Exception) {
            throw CloudException("远端已发布提交 ${result.commit.take(12)}，但本地基线保存失败；请刷新重新预览，不要盲目重传")
        }
        status("上传完成：${result.changedFiles} 个文件已提交到仓库（${result.commit.take(12)}）")
    }

    private fun clearDownload() {
        downloaded = emptyMap(); install = null
        _state.update { it.copy(packagePaths = emptyList(), installReady = false, protectCustom = true, installAdded = emptyList(), installOverwritten = emptyList(), installProtected = emptyList()) }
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
        status("下载暂存完成：${files.size}个文件；未写入目标、未加工、未执行脚本")
    }

    fun downloadAsset(asset: RemoteAsset) = launchOperation("下载Release附件") {
        clearDownload()
        val file = client().download(asset, File(stage(), "payload"))
        stagePackage(file, asset.name)
    }

    fun downloadLink() = launchOperation("识别下载链接") {
        clearDownload()
        _state.update { it.copy(assets = emptyList()) }
        val profile = _state.value.profile
        val connection = client()
        when (val link = DownloadLinks.parse(profile.downloadUrl)) {
            is DownloadLink.Release -> {
                val assets = connection.releaseAssets(link.repository, link.tag, link.latest)
                if (link.assetName == null) {
                    _state.update { it.copy(assets = assets) }
                    status(if (assets.isEmpty()) "已识别为Release；该发行版没有可下载附件" else "已识别为Release；请选择要下载的附件")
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
                    status("仓库目录已暂存（${location.branch.take(12)}），全部来自同一提交；未写入目标目录")
                }
            }
            is DownloadLink.Direct -> {
                val name = SafePackage.safeRelativePath(profile.fileName.trim().ifEmpty { link.fileName })
                if ('/' in name) throw CloudException("保存文件名不能含目录")
                status("已识别为HTTPS直链；不发送GitHub Token")
                stagePackage(connection.downloadUrl(link.url, File(stage(), "payload")), name)
            }
        }
    }

    fun pullScheme() = launchOperation("拉取私有仓库方案到暂存区") {
        clearDownload()
        val profile = _state.value.profile
        val connection = client()
        val assets = connection.repositoryFiles(profile.repository.trim(), profile.branch.trim().ifEmpty { "HEAD" }, profile.directory.trim())
        val root = stage()
        val files = linkedMapOf<String, File>()
        for ((path, asset) in assets) {
            check()
            val file = File(root, path)
            if (!file.parentFile!!.isDirectory && !file.parentFile!!.mkdirs()) throw CloudException("无法创建拉取暂存目录")
            files[path] = connection.download(asset, file)
        }
        downloaded = files
        _state.update { it.copy(packagePaths = files.keys.sorted()) }
        status("方案已拉取到暂存区；请在下载页选择目标目录并预览，不会直接覆盖本地")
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
        status("文件写入完成：$count 项；恢复备份保留。未执行词库加工或输入法部署")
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
        status("ZIP已导出；取消或失败的导出可能留下不完整文件，请勿使用")
    }


}
