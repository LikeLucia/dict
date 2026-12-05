package kirakira.dokidoki.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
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
import kirakira.dokidoki.data.cloud.CloudUiState
import kirakira.dokidoki.data.cloud.CloudViewModel
import kirakira.dokidoki.ui.components.DictCard
import kirakira.dokidoki.ui.components.DictTopBar
import kirakira.dokidoki.ui.components.FixedTopScrollPage
import kirakira.dokidoki.ui.components.SegmentSlider
import kirakira.dokidoki.ui.theme.DictTheme
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog

@Composable
fun CloudScreen(
    state: CloudUiState,
    viewModel: CloudViewModel,
    onPickDirectory: (Boolean) -> Unit,
    onExportPackage: () -> Unit,
    onExportBackups: () -> Unit,
    onExportWorkflow: () -> Unit,
    bottomPadding: Dp,
) {
    var page by remember { mutableIntStateOf(0) }
    var source by remember { mutableIntStateOf(0) }
    var draft by remember(state.profile) { mutableStateOf(state.profile) }
    var token by remember { mutableStateOf("") }
    var conflictConfirmed by remember(state.upload) { mutableStateOf(false) }
    var dialog by remember { mutableIntStateOf(0) }
    val enabled = state.configurationReady && !state.loading && !state.busy
    val dirty = draft != state.profile
    FixedTopScrollPage(
        modifier = Modifier.imePadding(),
        bottomPadding = bottomPadding,
        topBar = { DictTopBar("云端", subtitle = "方案同步 · 词库与方案下载") },
    ) {
        Spacer(Modifier.height(12.dp))
        SegmentSlider(listOf("下载", "上传", "连接"), page, { page = it }, Modifier.padding(horizontal = 24.dp))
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
                CloudPanel("下载来源") {
                    SegmentSlider(listOf("Release", "仓库", "链接"), source, { source = it })
                    Spacer(Modifier.height(8.dp))
                    if (source < 2) {
                        CloudField("下载仓库（owner/repo）", draft.downloadRepository, enabled) { draft = draft.copy(downloadRepository = it) }
                    }
                    when (source) {
                        0 -> {
                            CloudField("Release标签；latest表示最新发行版", draft.releaseTag, enabled) { draft = draft.copy(releaseTag = it) }
                            CloudAction("读取发行附件", enabled && !dirty, viewModel::loadAssets)
                            state.assets.forEach { asset ->
                                CloudAction("${if (asset.currentPackage) "当前版本 · " else "下载 "}${asset.name}（${asset.size / 1024} KiB）", enabled && !dirty) { viewModel.downloadAsset(asset) }
                            }
                        }
                        1 -> {
                            CloudField("分支／标签／完整提交", draft.downloadRef, enabled) { draft = draft.copy(downloadRef = it) }
                            CloudField("仓库内文件或目录；目录留空下载全仓", draft.downloadPath, enabled) { draft = draft.copy(downloadPath = it) }
                            CloudAction("下载单个文件／ZIP", enabled && !dirty) { viewModel.downloadRepository(false) }
                            CloudAction("下载此目录（保留相对路径）", enabled && !dirty) { viewModel.downloadRepository(true) }
                            CloudHint("元数据和文件均固定到同一提交，并校验Git blob；大目录超过限制会停止，不取不完整目录树。")
                        }
                        else -> {
                            CloudField("自定义公开HTTPS直链", draft.customUrl, enabled) { draft = draft.copy(customUrl = it) }
                            CloudField("非ZIP内容保存文件名", draft.fileName, enabled) { draft = draft.copy(fileName = it) }
                            CloudAction("下载链接（不发送GitHub Token）", enabled && !dirty, viewModel::downloadCustom)
                            CloudHint("首版只支持HTTPS，不解析网盘、网页验证码或登录下载；ZIP按实际内容识别并自动解压。")
                        }
                    }
                    CloudAction("保存下载与连接配置", enabled && dirty) { viewModel.saveProfile(draft) }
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
                    if (state.profile.lastCommit.isNotEmpty()) CloudHint("上次本机记录的仓库提交：${state.profile.lastCommit.take(12)}；不等于Release版本。")
                    CloudAction("拉取该仓库方案到暂存区", enabled && !dirty, viewModel::pullScheme)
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
                CloudPanel("Actions与Release") {
                    CloudHint("上传只提交方案；Action必须由你先放进私有方案仓库。上传后自动触发打包，默认main分支、scheme目录、固定scheme-latest发行入口。文件名含提交SHA；仓库同步成功不等于云端包已发布。")
                    CloudAction("导出方案Release Action模板", enabled, onExportWorkflow)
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
