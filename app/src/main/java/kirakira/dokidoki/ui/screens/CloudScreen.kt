package kirakira.dokidoki.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kirakira.dokidoki.data.cloud.CloudUiState
import kirakira.dokidoki.data.cloud.CloudViewModel
import kirakira.dokidoki.data.cloud.DownloadTask
import kirakira.dokidoki.ui.components.DictCard
import kirakira.dokidoki.ui.components.DictTopBar
import kirakira.dokidoki.ui.components.FixedTopScrollPage
import kirakira.dokidoki.ui.components.LocalBarBackdrop
import kirakira.dokidoki.ui.theme.DictTheme
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassSegmentedTabRow
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Add
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.icon.symbol.Edit
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.symbol.toImageVector

@Composable
fun CloudScreen(
    state: CloudUiState,
    viewModel: CloudViewModel,
    onEditTask: (String) -> Unit,
    onPickDirectory: (Boolean) -> Unit,
    onExportPackage: () -> Unit,
    bottomPadding: Dp,
) {
    var page by rememberSaveable { mutableIntStateOf(0) }
    val backdrop = LocalBarBackdrop.current?.rawBackdrop
    val restingBackdrop = rememberLayerBackdrop()
    var draft by remember(state.profile.repository, state.profile.branch, state.profile.directory) { mutableStateOf(state.profile) }
    var token by remember { mutableStateOf("") }
    var batch by remember { mutableStateOf(false) }
    var batchText by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<DownloadTask?>(null) }
    var installConfirm by remember { mutableStateOf(false) }
    var conflictConfirmed by remember(state.upload) { mutableStateOf(false) }
    val enabled = state.configurationReady && !state.loading && !state.busy
    val dirty = draft.repository != state.profile.repository || draft.branch != state.profile.branch || draft.directory != state.profile.directory
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) viewModel.flushConfigurationNow()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer); viewModel.flushConfigurationNow() }
    }
    // Loading/recomposition only populates a masked field; it must never be treated as a token edit.
    LaunchedEffect(state.configurationLoaded) { if (state.configurationLoaded) token = viewModel.tokenInputValue() }
    LaunchedEffect(state.notice) {
        state.notice?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).show(); viewModel.dismissNotice() }
    }
    FixedTopScrollPage(
        modifier = Modifier.imePadding(),
        bottomPadding = bottomPadding,
        topBar = {
            DictTopBar("云端", trailingAction = {
                if (page == 0) GlassIconButton(onClick = {
                    if (enabled) viewModel.addDownloadTask()?.let(onEditTask)
                }, size = 44.dp) {
                    Icon(MiuixIcons.Symbol.Add.toImageVector(), "新增任务", Modifier.size(28.dp), tint = DictTheme.palette.text)
                }
            }, bottomContent = {
                Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp)) {
                    GlassSegmentedTabRow(
                        tabs = listOf("下载", "上传", "连接"), selectedIndex = page, onSelect = { page = it },
                        backdrop = backdrop ?: restingBackdrop, surfaceAlpha = if (backdrop != null) 1f else 0f,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            })
        },
    ) {
        Spacer(Modifier.height(12.dp))
        CloudBusyLine(state, viewModel)
        if (!state.configurationLoaded && !state.loading) {
            CloudAction("重试读取配置", !state.busy, viewModel::reloadConfiguration)
        }
        when (page) {
            0 -> {
                Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("下载任务", color = DictTheme.palette.text2, modifier = Modifier.weight(1f))
                    TextButton("批量添加", enabled = enabled, onClick = { batch = true })
                }
                if (state.profile.downloadTasks.isEmpty()) {
                    CloudHint("点击右上角＋创建任务", Modifier.padding(horizontal = 24.dp, vertical = 12.dp))
                }
                state.profile.downloadTasks.forEach { task ->
                    key(task.id) {
                        DownloadTaskRow(task, enabled, { onEditTask(task.id) }, { deleteTarget = task }, { viewModel.downloadTask(task.id) })
                        Spacer(Modifier.height(12.dp))
                    }
                }
                if (state.profile.legacyDownload.isNotEmpty()) {
                    CloudHint("旧下载参数已保留，请在新任务中填写完整链接。", Modifier.padding(horizontal = 24.dp))
                }
                if (state.assets.isNotEmpty()) {
                    CloudPanel("选择附件") {
                        state.assets.forEach { asset -> CloudAction(asset.name, enabled) { viewModel.downloadAsset(asset) } }
                    }
                }
                if (state.packagePaths.isNotEmpty()) {
                    CloudPanel("已下载 ${state.packagePaths.size} 个文件") {
                        CloudPaths(state.packagePaths)
                        CloudAction("移除外层目录", enabled, viewModel::stripOuterDirectory)
                        CloudAction("导出ZIP", enabled, onExportPackage)
                        CloudAction("选择目标文件夹", enabled) { onPickDirectory(false) }
                        CloudAction(if (state.protectCustom) "保护个人补丁：开" else "保护个人补丁：关", enabled) {
                            viewModel.setProtectCustom(!state.protectCustom)
                        }
                        CloudAction("写入文件夹", enabled, viewModel::previewInstall)
                    }
                }
                if (state.installReady) {
                    CloudPanel("确认写入") {
                        CloudHint("新增 ${state.installAdded.size} · 覆盖 ${state.installOverwritten.size} · 跳过 ${state.installProtected.size}")
                        CloudPaths(state.installOverwritten)
                        CloudAction("写入", enabled && (state.installAdded.isNotEmpty() || state.installOverwritten.isNotEmpty())) { installConfirm = true }
                    }
                }
            }
            1 -> CloudPanel("上传") {
                CloudField("仓库（owner/repo）", draft.repository, enabled) { draft = draft.copy(repository = it) }
                CloudField("分支（留空使用默认）", draft.branch, enabled) { draft = draft.copy(branch = it) }
                CloudField("仓库目录", draft.directory, enabled) { draft = draft.copy(directory = it) }
                CloudAction("选择本地文件夹", enabled) { onPickDirectory(true) }
                if (state.profile.sourceTree.isNotEmpty()) CloudHint("已选择本地文件夹")
                if (dirty) CloudAction("保存上传配置", enabled) { viewModel.saveProfile(draft) }
                CloudAction("上传", enabled && !dirty && state.tokenSaved, viewModel::prepareUpload)
                if (!state.tokenSaved) CloudHint("请先在连接中填写有写权限的Token")
            }
            else -> CloudPanel("GitHub连接") {
                CloudField("Token", token, state.configurationLoaded && !state.busy, secret = true) {
                    token = it; viewModel.updateToken(it)
                }
                CloudHint(if (state.saving) "正在保存…" else if (state.tokenSaved) "已加密保存 · 清空输入可移除" else "公开下载可留空")
            }
        }
    }
    OverlayDialog(show = batch, title = "批量添加", onDismissRequest = { batch = false }) {
        CloudField("链接（一行一条）", batchText, enabled, singleLine = false) { batchText = it }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton("取消", onClick = { batch = false }, modifier = Modifier.weight(1f))
            TextButton("添加", enabled = enabled && batchText.isNotBlank(), onClick = {
                if (viewModel.addDownloadTasks(batchText)) { batchText = ""; batch = false }
            }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
        }
    }
    deleteTarget?.let { task ->
        OverlayDialog(show = true, title = "删除任务", summary = "删除“${task.displayName}”？", onDismissRequest = { deleteTarget = null }) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton("取消", onClick = { deleteTarget = null }, modifier = Modifier.weight(1f))
                TextButton("删除", enabled = enabled, onClick = { deleteTarget = null; viewModel.deleteDownloadTask(task.id) }, modifier = Modifier.weight(1f))
            }
        }
    }
    state.upload?.let { preview ->
        OverlayDialog(show = true, title = "确认上传", summary =
            "${if (preview.privateRepository) "私有" else "公开"}仓库 ${state.profile.repository}\n新增 ${preview.added.size} · 修改 ${preview.changed.size}",
            onDismissRequest = { if (!state.busy) viewModel.dismissUpload() }) {
            if (!preview.privateRepository) CloudHint("上传后所有人可见")
            CloudHint("仅提交方案文件；提交可能触发目标仓库工作流。")
            if (preview.conflicts.isNotEmpty()) {
                CloudPaths(preview.conflicts)
                CloudAction(if (conflictConfirmed) "已确认覆盖差异" else "允许覆盖以上差异", !state.busy) { conflictConfirmed = !conflictConfirmed }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton("取消", enabled = !state.busy, onClick = viewModel::dismissUpload, modifier = Modifier.weight(1f))
                TextButton("上传", enabled = !state.busy && (preview.conflicts.isEmpty() || conflictConfirmed),
                    onClick = { viewModel.confirmUpload(conflictConfirmed) }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
            }
        }
    }
    OverlayDialog(show = installConfirm, title = "写入文件", summary = "同名文件先备份。请确认第三方方案来源可信。", onDismissRequest = { installConfirm = false }) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton("取消", onClick = { installConfirm = false }, modifier = Modifier.weight(1f))
            TextButton("写入", enabled = enabled, onClick = { installConfirm = false; viewModel.confirmInstall() }, modifier = Modifier.weight(1f))
        }
    }
    state.error?.let { message ->
        OverlayDialog(show = true, title = "操作失败", summary = message, onDismissRequest = viewModel::dismissError) {
            TextButton("知道了", onClick = viewModel::dismissError, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
fun DownloadTaskEditScreen(
    task: DownloadTask,
    state: CloudUiState,
    viewModel: CloudViewModel,
    onBack: () -> Unit,
    bottomPadding: Dp,
) {
    val enabled = state.configurationReady && !state.busy
    FixedTopScrollPage(modifier = Modifier.imePadding(), bottomPadding = bottomPadding,
        topBar = { DictTopBar("编辑下载任务", onBack = { viewModel.flushConfigurationNow(); onBack() }) }) {
        Spacer(Modifier.height(12.dp))
        CloudBusyLine(state, viewModel)
        CloudPanel("任务") {
            CloudField("名称", task.name, enabled) { value -> viewModel.updateDownloadTask(task.id) { it.copy(name = value) } }
            CloudField("下载链接", task.url, enabled) { value -> viewModel.updateDownloadTask(task.id) { it.copy(url = value) } }
            CloudField("保存文件名（可留空）", task.fileName, enabled) { value -> viewModel.updateDownloadTask(task.id) { it.copy(fileName = value) } }
            CloudHint(if (state.saving) "正在保存…" else "自动保存")
            CloudAction("下载", enabled && task.url.isNotBlank()) { viewModel.downloadTask(task.id); onBack() }
        }
    }
}

@Composable
private fun DownloadTaskRow(task: DownloadTask, enabled: Boolean, onEdit: () -> Unit, onDelete: () -> Unit, onDownload: () -> Unit) {
    val p = DictTheme.palette
    DictCard(Modifier.fillMaxWidth().padding(horizontal = 24.dp).clickable(enabled = enabled, onClick = onEdit)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text(task.displayName, fontSize = 17.sp, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (task.url.isNotEmpty()) Text(task.url.substringBefore('?'), fontSize = 11.sp, color = p.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            TextButton("下载", enabled = enabled && task.url.isNotBlank(), onClick = onDownload)
            IconButton(onClick = { if (enabled) onEdit() }) {
                Icon(MiuixIcons.Symbol.Edit.toImageVector(), "编辑任务", Modifier.size(20.dp), tint = p.text)
            }
            IconButton(onClick = { if (enabled) onDelete() }) {
                Icon(MiuixIcons.Symbol.Delete.toImageVector(), "删除任务", Modifier.size(20.dp), tint = p.text)
            }
        }
    }
}

@Composable
private fun CloudBusyLine(state: CloudUiState, viewModel: CloudViewModel) {
    if (state.busy && !state.loading) Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(state.progress, color = DictTheme.palette.text2, fontSize = 12.sp, modifier = Modifier.weight(1f))
        if (state.cancellable) TextButton("取消", onClick = viewModel::cancel)
    }
}

@Composable
private fun CloudPanel(title: String, content: @Composable ColumnScope.() -> Unit) {
    DictCard(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, color = DictTheme.palette.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
private fun CloudHint(text: String, modifier: Modifier = Modifier) { Text(text, modifier = modifier, fontSize = 12.5.sp, color = DictTheme.palette.text2) }

@Composable
private fun CloudPaths(paths: List<String>) {
    paths.take(10).forEach { CloudHint(it) }
    if (paths.size > 10) CloudHint("另有 ${paths.size - 10} 项")
}

@Composable
private fun CloudAction(text: String, enabled: Boolean, onClick: () -> Unit) {
    TextButton(text = text, onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun CloudField(label: String, value: String, enabled: Boolean, secret: Boolean = false, singleLine: Boolean = true, onChange: (String) -> Unit) {
    val p = DictTheme.palette
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        CloudHint(label)
        BasicTextField(value = value, onValueChange = onChange, enabled = enabled, singleLine = singleLine,
            minLines = if (singleLine) 1 else 5, maxLines = if (singleLine) 1 else 8,
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else KeyboardType.Text, autoCorrectEnabled = false),
            textStyle = TextStyle(color = p.text, fontSize = 14.sp), cursorBrush = SolidColor(p.accent),
            modifier = Modifier.fillMaxWidth().background(p.card2, RoundedCornerShape(12.dp)).padding(12.dp))
    }
}
