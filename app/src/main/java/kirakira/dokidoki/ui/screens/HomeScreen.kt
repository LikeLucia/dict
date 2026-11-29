package kirakira.dokidoki.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kirakira.dokidoki.data.DictFile
import kirakira.dokidoki.data.DictUiState
import kirakira.dokidoki.data.FileStatus
import kirakira.dokidoki.data.ProcessMode
import kirakira.dokidoki.data.ProcessResult
import kirakira.dokidoki.data.SpecialDictionaryFormat
import kirakira.dokidoki.data.SpecialFormatMatchMode
import kirakira.dokidoki.data.QueueFile
import kirakira.dokidoki.ui.components.DictCard
import kirakira.dokidoki.ui.components.DialogAction
import kirakira.dokidoki.ui.components.DictTopBar
import kirakira.dokidoki.ui.components.FixedTopScrollPage
import kirakira.dokidoki.ui.components.SectionHeader
import kirakira.dokidoki.ui.components.SegmentSlider
import kirakira.dokidoki.ui.components.StatusBadge
import kirakira.dokidoki.ui.components.dashedBorder
import kirakira.dokidoki.ui.components.rememberMiuixIndication
import kirakira.dokidoki.ui.theme.DictTheme
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.basic.ArrowRight
import top.yukonga.miuix.kmp.icon.basic.Check
import top.yukonga.miuix.kmp.icon.glass.Add
import top.yukonga.miuix.kmp.icon.glass.StarOutline
import top.yukonga.miuix.kmp.icon.glass.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

@Composable
fun HomeScreen(
    state: DictUiState,
    onSelectMode: (ProcessMode) -> Unit,
    onSaveSpecialFormat: (SpecialDictionaryFormat) -> Unit,
    onRemoveSpecialFormat: (String) -> Unit,
    onStart: () -> Unit,
    onImport: () -> Unit,
    onOpenFile: (String) -> Unit,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 190.dp,
) {
    var showAllQueue by rememberSaveable { mutableStateOf(false) }
    var editingSpecialFormat by remember { mutableStateOf<SpecialDictionaryFormat?>(null) }
    FixedTopScrollPage(modifier = modifier, bottomPadding = bottomPadding, topBar = { HomeHeader() }) {
        Spacer(Modifier.height(12.dp))
        HomeStats(state)
        Spacer(Modifier.height(14.dp))
        ImportCard(onImport)
        Spacer(Modifier.height(14.dp))
        HomeStatusCard(state)
        val showQueueBlock = state.showQueue && state.queueFiles.isNotEmpty()
        AnimatedVisibility(
            visible = showQueueBlock,
            enter = fadeIn(tween(180)) + expandVertically(
                animationSpec = tween(220),
                expandFrom = Alignment.Top,
            ),
            exit = fadeOut(tween(120)) + shrinkVertically(
                animationSpec = tween(180),
                shrinkTowards = Alignment.Top,
            ),
        ) {
            Column {
                val queueAction = when {
                    state.queueFiles.size <= 3 -> null
                    showAllQueue -> "收起"
                    else -> "显示全部"
                }
                SectionHeader(
                    "排队中",
                    action = queueAction,
                    onAction = if (queueAction == null) null else ({ showAllQueue = !showAllQueue }),
                )
                QueueCard(
                    queue = state.queueFiles,
                    showAll = showAllQueue,
                )
            }
        }
        SectionHeader("处理方式")
        ModeSegments(state.processMode, onSelectMode)
        Spacer(Modifier.height(16.dp))
        AuxQuickRow(state.auxType.label)

        Spacer(Modifier.height(8.dp))
        SectionHeader(
            "自定义特殊格式",
            action = "新增",
            onAction = {
                editingSpecialFormat = SpecialDictionaryFormat(
                    id = UUID.randomUUID().toString(),
                    name = "",
                    matchMode = SpecialFormatMatchMode.FILE_NAME,
                    matchText = "",
                    fieldDelimiter = "",
                    wordColumn = 1,
                    codeColumn = 2,
                    pinyinSeparator = "",
                    auxiliarySeparator = "",
                )
            },
        )
        if (state.specialProfiles.isEmpty()) {
            Text(
                "添加识别标记和分隔规则；未匹配的文件继续按常规处理。",
                modifier = Modifier.padding(horizontal = 28.dp, vertical = 4.dp),
                fontSize = 11.sp,
                color = DictTheme.palette.text3,
            )
        } else {
            state.specialProfiles.forEach { format ->
                key(format.id) {
                    Spacer(Modifier.height(8.dp))
                    SpecialFormatCard(format) { editingSpecialFormat = format }
                }
            }
        }
        SectionHeader("最近使用")
        val recent = remember(state.files) {
            state.files.asSequence().filter { it.status != FileStatus.PENDING }.take(3).toList()
        }
        RecentCard(recent, onOpenFile)
    }
    editingSpecialFormat?.let { format ->
        SpecialFormatDialog(
            format = format,
            canDelete = state.specialProfiles.any { it.id == format.id },
            onDismiss = { editingSpecialFormat = null },
            onSave = { updated ->
                onSaveSpecialFormat(updated)
                editingSpecialFormat = null
            },
            onDelete = {
                onRemoveSpecialFormat(format.id)
                editingSpecialFormat = null
            },
        )
    }
}

@Composable
private fun SpecialFormatCard(format: SpecialDictionaryFormat, onEdit: () -> Unit) {
    val p = DictTheme.palette
    val matchLabel = when (format.matchMode) {
        SpecialFormatMatchMode.FILE_NAME -> "文件名含"
        SpecialFormatMatchMode.HEADER -> "头部含"
    }
    DictCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .clickable(onClick = onEdit),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(format.name, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = p.text)
            Spacer(Modifier.height(4.dp))
            Text(
                "$matchLabel：${format.matchText} · 词语列 ${format.wordColumn} · 编码列 ${format.codeColumn}",
                fontSize = 11.sp, color = p.text2, maxLines = 2,
            )
            Text(
                "列 ${displaySeparator(format.fieldDelimiter)} · 音节 ${displaySeparator(format.pinyinSeparator)} · 辅助码界 ${displaySeparator(format.auxiliarySeparator)}",
                fontSize = 11.sp, color = p.text2, maxLines = 1,
            )
        }
    }
}

private fun displaySeparator(value: String): String = when (value) {
    "\t" -> "\\t"
    " " -> "␠"
    "" -> "无"
    else -> value
}

private fun parseSeparatorInput(value: String): String = when (value) {
    "\\t" -> "\t"
    "␠" -> " "
    else -> value
}

@Composable
private fun SpecialFormatDialog(
    format: SpecialDictionaryFormat,
    canDelete: Boolean,
    onDismiss: () -> Unit,
    onSave: (SpecialDictionaryFormat) -> Unit,
    onDelete: () -> Unit,
) {
    val p = DictTheme.palette
    var name by remember(format.id) { mutableStateOf(format.name) }
    var matchMode by remember(format.id) { mutableStateOf(format.matchMode) }
    var matchText by remember(format.id) { mutableStateOf(format.matchText) }
    var fieldDelimiter by remember(format.id) { mutableStateOf(displaySeparator(format.fieldDelimiter)) }
    var wordColumn by remember(format.id) { mutableStateOf(format.wordColumn.toString()) }
    var codeColumn by remember(format.id) { mutableStateOf(format.codeColumn.toString()) }
    var pinyinSeparator by remember(format.id) { mutableStateOf(displaySeparator(format.pinyinSeparator)) }
    var auxiliarySeparator by remember(format.id) { mutableStateOf(displaySeparator(format.auxiliarySeparator)) }
    val word = wordColumn.toIntOrNull()
    val code = codeColumn.toIntOrNull()
    val fieldValue = parseSeparatorInput(fieldDelimiter)
    val pinyinValue = parseSeparatorInput(pinyinSeparator)
    val auxiliaryValue = parseSeparatorInput(auxiliarySeparator)
    val valid = name.isNotBlank() && matchText.isNotBlank() &&
        word != null && code != null && word in 1..128 && code in 1..128 && word != code &&
        fieldValue.isNotEmpty() && pinyinValue.isNotEmpty() &&
        listOf(name, matchText).all { it.length <= 256 && '\n' !in it && '\r' !in it } &&
        listOf(fieldValue, pinyinValue, auxiliaryValue).all { it.length <= 16 && '\n' !in it && '\r' !in it }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(320.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(p.popup)
                .padding(18.dp),
        ) {
            Text("自定义特殊格式", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = p.text)
            Spacer(Modifier.height(8.dp))
            SpecialFormatInput("格式名称", name) { name = it }
            Text("文件名规则匹配 ZIP 时整包使用该格式；头部标记匹配 Rime YAML 文本。ZIP 内混有多种格式时请分别导入。", fontSize = 10.5.sp, color = p.text2)
            Spacer(Modifier.height(8.dp))
            SegmentSlider(
                items = SpecialFormatMatchMode.entries.map { it.label },
                selectedIndex = matchMode.ordinal,
                onSelect = { index -> SpecialFormatMatchMode.entries.getOrNull(index)?.let { matchMode = it } },
            )
            SpecialFormatInput(
                if (matchMode == SpecialFormatMatchMode.FILE_NAME) "文件名需包含" else "头部需包含",
                matchText,
            ) { matchText = it }
            SpecialFormatInput("列分隔符（\\t 表示 Tab）", fieldDelimiter) { fieldDelimiter = it }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SpecialFormatInput("词语列", wordColumn, modifier = Modifier.weight(1f), numbersOnly = true) { wordColumn = it }
                SpecialFormatInput("编码列", codeColumn, modifier = Modifier.weight(1f), numbersOnly = true) { codeColumn = it }
            }
            SpecialFormatInput("音节 / 编码项分隔符", pinyinSeparator) { pinyinSeparator = it }
            SpecialFormatInput("拼音与辅助码分隔符（可留空）", auxiliarySeparator) { auxiliarySeparator = it }
            Spacer(Modifier.height(7.dp))
            Text("特殊词库只补拼音；不加辅助码、不补权重，其他列保留。", fontSize = 10.5.sp, color = p.text2)
            if (!valid) {
                Spacer(Modifier.height(6.dp))
                Text("请填写名称、识别标记、有效分隔符和不同的 1–128 列号。", fontSize = 10.5.sp, color = p.accent)
            }
            if (canDelete) {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                    DialogAction("删除此格式", p.accent, onClick = onDelete)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                DialogAction("取消", p.text2, onClick = onDismiss)
                Spacer(Modifier.width(10.dp))
                DialogAction(
                    label = "保存",
                    color = if (valid) p.accent else p.text3,
                    enabled = valid,
                    bold = true,
                ) {
                    onSave(format.copy(
                        name = name.trim(),
                        matchMode = matchMode,
                        matchText = matchText.trim(),
                        fieldDelimiter = fieldValue,
                        wordColumn = word!!,
                        codeColumn = code!!,
                        pinyinSeparator = pinyinValue,
                        auxiliarySeparator = auxiliaryValue,
                    ))
                }
            }
        }
    }
}

@Composable
private fun SpecialFormatInput(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    numbersOnly: Boolean = false,
    onChange: (String) -> Unit,
) {
    val p = DictTheme.palette
    Column(modifier.padding(top = 8.dp)) {
        Text(label, fontSize = 10.5.sp, color = p.text2)
        Spacer(Modifier.height(4.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(36.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(p.card2)
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            BasicTextField(
                value = value,
                onValueChange = { text ->
                    if (!numbersOnly || (text.all { it.isDigit() } && text.length <= 3)) onChange(text)
                },
                singleLine = true,
                textStyle = TextStyle(fontSize = 13.sp, color = p.text),
                cursorBrush = SolidColor(p.accent),
            )
        }
    }
}

@Composable
private fun HomeHeader() {
    DictTopBar(
        title = "kirakira",
        subtitle = "词库离线处理",
    )
}

@Composable
private fun HomeStats(state: DictUiState) {
    val p = DictTheme.palette
    val processedCount = remember(state.files) { state.files.count { it.hasOutput } }
    val stats = listOf(
        "${state.files.size} 个" to "词库总数",
        "$processedCount 个" to "已处理",
        formatNumber(state.processedPinyin) to "累计补拼音",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        stats.forEach { (value, label) ->
            DictCard(
                modifier = Modifier
                    .weight(1f)
                    .height(64.dp),
                color = p.card2,
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(value, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = p.text)
                    Spacer(Modifier.height(2.dp))
                    Text(label, fontSize = 10.sp, color = p.text2)
                }
            }
        }
    }
}

@Composable
private fun ImportCard(onImport: () -> Unit) {
    val p = DictTheme.palette
    val indication = rememberMiuixIndication()
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .height(96.dp)
            .clip(RoundedCornerShape(20.dp))
            .dashedBorder(p.dash, 1.3.dp, 20.dp)
            .clickable(
                interactionSource = interaction,
                indication = indication,
            ) { onImport() },
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 22.dp, end = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(p.tint),
                contentAlignment = Alignment.Center,
            ) {
                Icon(MiuixIcons.Glass.Add, contentDescription = null, modifier = Modifier.size(17.dp), tint = p.onTint)
            }
            Spacer(Modifier.width(14.dp))
            Column {
                Text("导入词库", fontSize = 15.5.sp, fontWeight = FontWeight.Bold, color = p.text)
                Spacer(Modifier.height(4.dp))
                Text("YAML · TXT · ZIP", fontSize = 11.sp, color = p.text2)
            }
        }
    }
}

@Composable
private fun HomeStatusCard(state: DictUiState) {
    val p = DictTheme.palette
    val result = state.result
    val active = state.processing
    val progress = if (active) state.progress.coerceIn(0f, 1f) else 0f
    val percent = (progress * 100).toInt()
    val animatedProgress by animateFloatAsState(
        targetValue = progress,
        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
        label = "processing-progress",
    )
    DictCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .height(96.dp),
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(p.tint),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (active) MiuixIcons.Glass.File else MiuixIcons.Glass.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = p.onTint,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Text(if (active) "正在处理" else "待导入词库", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = p.text)
                Spacer(Modifier.weight(1f))
                Text("${formatNumber(if (active) result.totalLines else 0)} 行", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = p.accent)
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(p.card2),
            ) {
                if (animatedProgress > 0.001f) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        progress = animatedProgress,
                        colors = ProgressIndicatorDefaults.progressIndicatorColors(
                            foregroundColor = p.accent,
                            backgroundColor = p.card2,
                        ),
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(30.dp)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (active) {
                        if (state.estimatedSeconds > 0) "当前文件预计用时 ${formatEstimatedDuration(state.estimatedSeconds)}" else "当前文件预计用时计算中…"
                    } else "导入词库后自动排队处理",
                    fontSize = 10.5.sp,
                    color = p.text2,
                )
                Spacer(Modifier.weight(1f))
                Text("$percent%", fontSize = 10.5.sp, color = p.accent)
            }
        }
    }
}

@Composable
private fun ModeSegments(selected: ProcessMode, onSelect: (ProcessMode) -> Unit) {
    val modes = ProcessMode.entries
    SegmentSlider(
        items = modes.map { it.title },
        selectedIndex = modes.indexOf(selected).coerceAtLeast(0),
        onSelect = { index -> onSelect(modes[index]) },
        modifier = Modifier.padding(horizontal = 24.dp),
    )
}

@Composable
private fun AuxQuickRow(value: String) {
    val p = DictTheme.palette
    DictCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .height(54.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 13.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(p.tint),
                contentAlignment = Alignment.Center,
            ) {
                Icon(MiuixIcons.Glass.StarOutline, contentDescription = null, modifier = Modifier.size(18.dp), tint = p.onTint)
            }
            Spacer(Modifier.width(11.dp))
            Text("辅助码", fontSize = 14.5.sp, color = p.text)
            Spacer(Modifier.weight(1f))
            Text(value, fontSize = 13.sp, color = p.accent)
        }
    }
}

@Composable
private fun QueueCard(queue: List<QueueFile>, showAll: Boolean) {
    val visible = if (showAll) queue else queue.take(3)
    DictCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .height((maxOf(visible.size, 1) * 52).dp)
                ) {
        Column(Modifier.fillMaxSize()) {
            visible.forEachIndexed { index, file ->
                key(file.id) {
                    QueueRow(file.name, index + 1, file.processing, index == visible.lastIndex)
                }
            }
        }
    }
}

@Composable
private fun QueueRow(name: String, position: Int, processing: Boolean, last: Boolean) {
    val p = DictTheme.palette
    Box(Modifier.fillMaxWidth().height(52.dp)) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 8.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(p.tint),
                contentAlignment = Alignment.Center,
            ) {
                Text(position.toString(), fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = p.onTint)
            }
            Spacer(Modifier.width(10.dp))
            Text(
                name,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = p.text,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .height(21.dp)
                    .clip(RoundedCornerShape(10.5.dp))
                    .background(p.card2)
                    .padding(horizontal = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(if (processing) "处理中" else "排队中", fontSize = 10.5.sp, color = p.text2)
            }
        }
    }
}

@Composable
private fun RecentCard(files: List<DictFile>, onOpenFile: (String) -> Unit) {
    val p = DictTheme.palette
    DictCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .height((maxOf(files.size, 1) * 54).dp)
                ) {
        if (files.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("暂无处理记录", fontSize = 12.5.sp, color = p.text3)
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                files.forEachIndexed { index, file ->
                    key(file.id ?: index) {
                        RecentRow(
                            name = file.name,
                            meta = file.meta,
                            // 只显示处理时间：未处理过的文件不回退到源文件修改时间。
                            processedAt = file.processedAt.takeIf { it > 0L },
                            status = file.status,
                            last = index == files.lastIndex,
                            onClick = { file.id?.let(onOpenFile) },
                        )
                    }
                }
            }
        }
    }
}

private fun recentBadge(status: FileStatus): Pair<String, Boolean>? = when (status) {
    FileStatus.CANCELLED -> "取消" to false
    FileStatus.EXPORTED, FileStatus.PINYIN_AUX_DONE, FileStatus.AUX_DONE, FileStatus.AUX_STRIPPED, FileStatus.PINYIN_DONE -> "处理完成" to true
    FileStatus.FAILED -> "处理失败" to false
    FileStatus.PENDING -> null
}

@Composable
private fun RecentRow(
    name: String,
    meta: String,
    processedAt: Long?,
    status: FileStatus,
    last: Boolean,
    onClick: () -> Unit,
) {
    val p = DictTheme.palette
    val indication = rememberMiuixIndication()
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp)
            .clickable(
                interactionSource = interaction,
                indication = indication,
            ) { onClick() },
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 8.dp, end = 17.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(p.tint),
                contentAlignment = Alignment.Center,
            ) {
                Icon(MiuixIcons.Glass.File, contentDescription = null, modifier = Modifier.size(18.dp), tint = p.onTint)
            }
            Spacer(Modifier.width(12.dp))
            Column {
                Text(name, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = p.text)
                Spacer(Modifier.height(4.dp))
                // 时间放在状态文案前面，与词库页同格式 yy-MM-dd HH:mm:ss；未知时不显示。
                Row(verticalAlignment = Alignment.CenterVertically) {
                    formatModifiedTime(processedAt)?.let { time ->
                        Text(time, fontSize = 11.sp, color = p.text2)
                        Text(" · ", fontSize = 11.sp, color = p.text2)
                    }
                    Text(meta, fontSize = 11.sp, color = p.text2)
                }
            }
            Spacer(Modifier.weight(1f))
            recentBadge(status)?.let { (label, highlighted) ->
                StatusBadge(label, highlighted)
                Spacer(Modifier.width(8.dp))
            }
            Icon(
                MiuixIcons.Basic.ArrowRight,
                contentDescription = null,
                modifier = Modifier.size(width = 9.dp, height = 15.dp),
                tint = p.text3,
            )
        }
    }
}

/** 首页最近使用的时间：与词库页同一格式 yy-MM-dd HH:mm:ss；null 表示还没处理过，不显示。 */
private fun formatModifiedTime(millis: Long?): String? {
    if (millis == null || millis <= 0L) return null
    return SimpleDateFormat("yy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(millis))
}

internal fun formatEstimatedDuration(seconds: Int): String = when {
    seconds <= 0 -> "0s"
    seconds < 60 -> "${seconds}s"
    else -> "${seconds / 60}m${seconds % 60}s"
}

fun formatNumber(value: Int): String {
    val s = value.toString()
    val sb = StringBuilder()
    s.forEachIndexed { index, c ->
        if (index > 0 && (s.length - index) % 3 == 0) sb.append(',')
        sb.append(c)
    }
    return sb.toString()
}