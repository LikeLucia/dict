package kirakira.dokidoki.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kirakira.dokidoki.data.cloud.CloudProfile
import kirakira.dokidoki.data.cloud.DownloadProfileMigration
import kirakira.dokidoki.data.cloud.CloudUiState
import kirakira.dokidoki.data.cloud.CloudViewModel
import kirakira.dokidoki.ui.components.DictCard
import kirakira.dokidoki.ui.components.DictTopBar
import kirakira.dokidoki.ui.components.FixedTopScrollPage
import kirakira.dokidoki.ui.components.LocalBarBackdrop
import kirakira.dokidoki.ui.theme.DictTheme
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassSegmentedTabRow

@Composable
fun CloudScreen(
    state: CloudUiState,
    viewModel: CloudViewModel,
    onPickDirectory: (Boolean) -> Unit,
    onExportPackage: () -> Unit,
    onExportBackups: () -> Unit,
    bottomPadding: Dp,
) {
    var page by rememberSaveable { mutableIntStateOf(0) }
    val backdrop = LocalBarBackdrop.current?.rawBackdrop
    // The official rc04 component keeps its springs, press deformation and drag indicator.
    // A non-recorded fallback only satisfies its non-null API; surfaceAlpha=0 disables sampling.
    val restingBackdrop = rememberLayerBackdrop()
    var draft by remember(state.profile) { mutableStateOf(state.profile) }
    var token by remember { mutableStateOf("") }
    var conflictConfirmed by remember(state.upload) { mutableStateOf(false) }
    var dialog by remember { mutableIntStateOf(0) }
    val enabled = state.configurationReady && !state.loading && !state.busy
    val dirty = draft != state.profile
    FixedTopScrollPage(
        modifier = Modifier.imePadding(),
        bottomPadding = bottomPadding,
        topBar = {
            DictTopBar("云端", subtitle = "方案同步 · 词库与方案下载", bottomContent = {
                Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp)) {
                    GlassSegmentedTabRow(
                        tabs = listOf("下载", "上传", "连接"),
                        selectedIndex = page,
                        onSelect = { page = it },
                        backdrop = backdrop ?: restingBackdrop,
                        surfaceAlpha = if (backdrop != null) 1f else 0f,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            })
        },
    ) {
        Spacer(Modifier.height(12.dp))
        CloudPanel("操作状态") {
            if (!state.configurationReady && !state.loading) {
                CloudHint("云端配置无法读取，已禁止覆盖保存；方案目录未修改。请重试读取或检查应用存储。")
                CloudAction("重试读取配置", !state.busy, viewModel::reloadConfiguration)
            }
            CloudHint(state.progress.ifEmpty { "等待手动操作" })
            if (state.busy) {
                CloudAction(if (state.cancellable) "取消任务" else "正在写入，请等待结果", state.cancellable, viewModel::cancel)
            }
            state.error?.let {
                Text(it, color = DictTheme.palette.accent, fontSize = 13.sp)
                CloudAction("收起提示", true, viewModel::dismissError)
            }
            if (dirty) CloudHint("表单有未保存修改：先保存配置，再联网操作。")
        }
        when (page) {
            0 -> {
                CloudPanel("下载链接") {
                    if (draft.legacyDownload.isNotEmpty()) {
                        CloudHint("旧版未保存来源选择，已保留参数：${DownloadProfileMigration.description(draft.legacyDownload)}。请粘贴完整链接后保存，不会自动猜成其他来源。")
                    }
                    CloudField("粘贴GitHub或公开HTTPS下载链接", draft.downloadUrl, enabled) { draft = draft.copy(downloadUrl = it) }
                    CloudField("直链保存文件名（选填，默认沿用链接文件名）", draft.fileName, enabled) { draft = draft.copy(fileName = it) }
                    CloudHint("无需选择来源：自动识别Release页面／附件、仓库文件／目录、raw、ZIP或其他HTTPS直链。Release页面读取附件供选择，ZIP按实际内容自动安全解压。")
                    CloudAction("保存下载链接", enabled && dirty) { viewModel.saveProfile(draft) }
                    CloudAction("识别链接并下载", enabled && !dirty && draft.downloadUrl.isNotBlank(), viewModel::downloadLink)
                    CloudHint("仓库内容固定到同一提交并校验Git blob；其他网站的直链不发送Token。不解析网盘、登录页或验证码。")
                    state.assets.forEach { asset ->
                        CloudAction("下载 ${asset.name}（${asset.size / 1024} KiB）", enabled && !dirty) { viewModel.downloadAsset(asset) }
                    }
                }
                if (state.packagePaths.isNotEmpty()) {
                    CloudPanel("已暂存 ${state.packagePaths.size} 个文件") {
                        CloudHint("方案与词库均原样保存，不执行Lua或安装脚本，不自动刷拼音／辅助码。词库如需加工，可导出后在首页明确导入。")
                        CloudPaths(state.packagePaths)
                        CloudAction("移除统一的一层外目录", enabled, viewModel::stripOuterDirectory)
                        CloudAction("导出已解压内容为ZIP", enabled, onExportPackage)
                        CloudAction("选择下载目标文件夹", enabled) { onPickDirectory(false) }
                        CloudHint(if (state.profile.targetTree.isEmpty()) "尚未选择目标文件夹" else "目标：${state.profile.targetTree}")
                        CloudAction(if (state.protectCustom) "已有custom补丁：保护中（点此允许覆盖）" else "警告：允许覆盖已有custom补丁（点此恢复保护）", enabled) {
                            viewModel.setProtectCustom(!state.protectCustom)
                        }
                        CloudAction("预览新增与覆盖", enabled && !dirty, viewModel::previewInstall)
                    }
                }
                if (state.installReady) {
                    CloudPanel("目标目录写入预览") {
                        CloudHint("新增 ${state.installAdded.size} · 覆盖 ${state.installOverwritten.size} · 保护／跳过 ${state.installProtected.size}")
                        CloudPaths(state.installAdded.map { "新增 $it" } + state.installOverwritten.map { "覆盖 $it" } + state.installProtected.map { "保护 $it" })
                        CloudHint("运行数据始终受保护；已有*.custom.yaml默认跳过，仅明确关闭个人补丁保护后可列入覆盖。先完整备份，再写入并校验；不删除目录里的额外文件。不代表输入法部署成功。第三方包可能包含会由输入法执行的Lua代码，请确认来源。")
                        CloudAction("确认备份并写入", enabled && (state.installAdded.isNotEmpty() || state.installOverwritten.isNotEmpty())) { dialog = 2 }
                    }
                }
            }
            1 -> {
                CloudPanel("私有仓库方案同步") {
                    CloudHint("只同步方案源文件及依赖，排除build、日志、运行数据库、.git和.github；保留相对路径。首次差异和远端变化须确认，不按时间静默覆盖、不传播删除。")
                    CloudField("上传仓库（必须为私有 owner/repo）", draft.repository, enabled) { draft = draft.copy(repository = it) }
                    CloudField("分支；留空使用默认分支", draft.branch, enabled) { draft = draft.copy(branch = it) }
                    CloudField("仓库内方案目录", draft.directory, enabled) { draft = draft.copy(directory = it) }
                    CloudAction("选择本地方案文件夹", enabled) { onPickDirectory(true) }
                    CloudHint(if (state.profile.sourceTree.isEmpty()) "尚未绑定本地方案目录" else "来源：${state.profile.sourceTree}")
                    CloudAction("保存上传与连接配置", enabled && dirty) { viewModel.saveProfile(draft) }
                    CloudAction("扫描并预览上传", enabled && !dirty && state.tokenSaved, viewModel::previewUpload)
                    if (!state.tokenSaved) CloudHint("私有仓库上传必须先在连接页设置Token。公开下载不强制配置。")
                    if (state.profile.lastCommit.isNotEmpty()) CloudHint("上次本机记录的仓库提交：${state.profile.lastCommit.take(12)}")
                    CloudAction("拉取该仓库方案到暂存区", enabled && !dirty, viewModel::pullScheme)
                    CloudHint("App只负责上传／下载文件。是否运行Actions、如何打包和发布Release，均由你在GitHub仓库管理；App不配置、不主动调用工作流，也不等待发布。")
                }
                state.upload?.let { preview ->
                    CloudPanel("上传预览 · ${preview.branch}") {
                        CloudHint("新增 ${preview.added.size} · 修改 ${preview.changed.size} · 相同 ${preview.unchanged} · 远端独有保留 ${preview.remoteOnly.size} · 待确认差异 ${preview.conflicts.size}")
                        if (preview.remoteAhead.isNotEmpty()) {
                            CloudHint("以下文件只有远端变化，请先拉取到本地；为防止旧本地内容回推，当前禁止上传。远端删除的文件需在本地明确对齐，不会自动删除。")
                            CloudPaths(preview.remoteAhead)
                        }
                        CloudPaths(preview.added.map { "新增 $it" } + preview.changed.map { "修改 $it" } + preview.remoteOnly.map { "远端保留 $it" })
                        if (preview.head == null) CloudHint("空仓首次同步会先创建安全README，再一次提交整套方案；初始化中断可能只留下README。")
                        if (preview.conflicts.isNotEmpty()) {
                            CloudHint("首次存在同名差异或远端已变化。建议先拉取比较；继续上传将明确以本地所列文件为准。")
                            CloudPaths(preview.conflicts)
                            CloudAction(if (conflictConfirmed) "已确认以本地覆盖所列差异（点此撤销）" else "我已核对，使用本地版本覆盖所列差异", enabled) { conflictConfirmed = !conflictConfirmed }
                        }
                        CloudAction("确认上传到私有仓库", enabled && !dirty && preview.hasChanges && preview.remoteAhead.isEmpty() && (preview.conflicts.isEmpty() || conflictConfirmed)) { dialog = 1 }
                    }
                }
            }
            else -> {
                CloudPanel("GitHub连接") {
                    CloudHint("API固定为https://api.github.com，不能自定义。Token只发给该API主机；自定义下载链接不带Token，跨域重定向不转发凭据。")
                    CloudHint(if (state.tokenSaved) "已有加密保存的Token（不回显）" else "未保存Token；公开下载可匿名使用，额度较低")
                    CloudField("输入新Token（不回显）", token, enabled, secret = true) { token = it }
                    CloudAction("加密保存Token", enabled && token.isNotBlank()) { viewModel.saveToken(token); token = "" }
                    CloudAction("验证已保存的Token", enabled && state.tokenSaved, viewModel::verifyToken)
                    CloudAction("清除Token", enabled) { dialog = 3 }
                    CloudHint("公开下载：Token可选，用于提高额度。私有下载需Contents读取权限；同步需目标私有仓库Contents读写权限。建议使用仅选该仓库的fine-grained Token；App不上传工作流，不需要工作流写权限。Token及云端配置不进入普通导出或系统备份。")
                }
                CloudPanel("恢复与范围") {
                    CloudHint("恢复备份 ${state.backups} 组，保存在本应用内，不随缓存清理；卸载预览版前请先导出。写入失败会尝试回滚，目录提供方不保证整套原子替换；请以错误报告为准。")
                    CloudAction("导出全部恢复备份ZIP", enabled && state.backups > 0, onExportBackups)
                    CloudHint("本页任务不在后台自动运行，不自动创建仓库、不监控本地编辑、不自动删云端文件、不部署输入法。私有仓库是访问控制，不是端到端加密。")
                }
            }
        }
    }
    OverlayDialog(
        show = dialog != 0,
        title = when (dialog) { 1 -> "确认上传"; 2 -> "确认写入"; else -> "清除Token" },
        summary = when (dialog) {
            1 -> "将所列方案文件提交到 ${state.profile.repository}。此操作会联网并可能触发仓库Action；不能撤回已经成功的提交。"
            2 -> "将暂存文件写入所选目标；已有同名文件先备份。第三方方案可能含Lua，请确认来源可信。"
            else -> "仅清除此应用保存的Token，不会撤销GitHub端Token，也不会删除方案。"
        },
        onDismissRequest = { dialog = 0 },
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton("取消", onClick = { dialog = 0 }, modifier = Modifier.weight(1f))
            TextButton("确认", onClick = {
                val action = dialog; dialog = 0
                when (action) { 1 -> viewModel.confirmUpload(conflictConfirmed); 2 -> viewModel.confirmInstall(); 3 -> viewModel.saveToken("") }
            }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
        }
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
private fun CloudHint(text: String) {
    Text(text, fontSize = 12.5.sp, color = DictTheme.palette.text2)
}

@Composable
private fun CloudPaths(paths: List<String>) {
    paths.take(60).forEach { CloudHint(it) }
    if (paths.size > 60) CloudHint("另有${paths.size - 60}项；导出暂存包可查看完整内容。")
}

@Composable
private fun CloudAction(text: String, enabled: Boolean, onClick: () -> Unit) {
    TextButton(text = text, onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun CloudField(label: String, value: String, enabled: Boolean, secret: Boolean = false, onChange: (String) -> Unit) {
    val p = DictTheme.palette
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        CloudHint(label)
        BasicTextField(
            value = value,
            onValueChange = onChange,
            enabled = enabled,
            singleLine = true,
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else KeyboardType.Text, autoCorrectEnabled = false),
            textStyle = TextStyle(color = p.text, fontSize = 14.sp),
            cursorBrush = SolidColor(p.accent),
            modifier = Modifier.fillMaxWidth().background(p.card2).padding(12.dp),
        )
    }
}
