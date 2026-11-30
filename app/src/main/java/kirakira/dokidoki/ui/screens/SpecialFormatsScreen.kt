package kirakira.dokidoki.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kirakira.dokidoki.data.DictUiState
import kirakira.dokidoki.data.SpecialDictionaryFormat
import kirakira.dokidoki.ui.components.DictCard
import kirakira.dokidoki.ui.components.DictTopBar
import kirakira.dokidoki.ui.components.FixedTopScrollPage
import kirakira.dokidoki.ui.theme.DictTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.Add
import top.yukonga.miuix.kmp.icon.extended.Delete
import top.yukonga.miuix.kmp.icon.extended.Edit
import top.yukonga.miuix.kmp.overlay.OverlayDialog

@Composable
fun SpecialFormatsScreen(
    state: DictUiState,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onEdit: (SpecialDictionaryFormat) -> Unit,
    onDelete: (String) -> Unit,
    bottomPadding: Dp = 150.dp,
) {
    var deleteTarget by remember { mutableStateOf<SpecialDictionaryFormat?>(null) }
    FixedTopScrollPage(
        bottomPadding = bottomPadding,
        topBar = {
            DictTopBar(
                title = "词库格式管理",
                onBack = onBack,
                trailingAction = {
                    GlassIconButton(onClick = onAdd, size = 44.dp) {
                        Icon(
                            MiuixIcons.Glass.Add,
                            contentDescription = "新增格式",
                            modifier = Modifier.size(28.dp),
                            tint = DictTheme.palette.text,
                        )
                    }
                },
            )
        },
    ) {
        if (state.specialProfiles.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            state.specialProfiles.forEach { format ->
                SpecialFormatItem(format, { onEdit(format) }, { deleteTarget = format })
                Spacer(Modifier.height(12.dp))
            }
        }
    }
    deleteTarget?.let { format ->
        OverlayDialog(
            show = true,
            title = "删除自定义格式",
            summary = "确定删除“${format.name}”？已导入文件的格式快照不受影响。",
            onDismissRequest = { deleteTarget = null },
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TextButton(text = "取消", onClick = { deleteTarget = null }, modifier = Modifier.weight(1f))
                TextButton(text = "删除", onClick = { deleteTarget = null; onDelete(format.id) }, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun SpecialFormatItem(
    format: SpecialDictionaryFormat,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val p = DictTheme.palette
    DictCard(Modifier.fillMaxWidth().padding(horizontal = 24.dp).clickable(onClick = onEdit)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = format.name,
                fontSize = 17.sp,
                color = p.text,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onEdit) {
                Icon(
                    imageVector = MiuixIcons.Edit,
                    contentDescription = "编辑配置",
                    modifier = Modifier.size(20.dp),
                    tint = p.text2,
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = MiuixIcons.Delete,
                    contentDescription = "删除配置",
                    modifier = Modifier.size(20.dp),
                    tint = p.text2,
                )
            }
        }
    }
}

@Composable
fun SpecialFormatEditScreen(
    format: SpecialDictionaryFormat,
    onBack: () -> Unit,
    onSave: (SpecialDictionaryFormat) -> Unit,
    onDetectColumns: suspend (String, String, String, Boolean) -> Pair<Int, Int>?,
    bottomPadding: Dp = 150.dp,
) {
    val nameState = rememberTextFieldState(initialText = format.name)
    val fileNameState = rememberTextFieldState(initialText = format.fileNameMatch)
    val headerState = rememberTextFieldState(initialText = format.headerName)
    val wordState = rememberTextFieldState(initialText = format.wordColumn.toString())
    val codeState = rememberTextFieldState(initialText = format.codeColumn.toString())
    val pinyinState = rememberTextFieldState(initialText = format.pinyinSeparator)
    val auxiliaryState = rememberTextFieldState(initialText = format.auxiliarySeparator)
    val weightState = rememberTextFieldState(initialText = format.weight)
    var alignFlypy by remember { mutableStateOf(format.alignFlypy) }
    val exampleState = rememberTextFieldState()
    var exampleMessage by remember { mutableStateOf<String?>(null) }
    val exampleText = exampleState.text.toString()
    val examplePinyinSeparator = pinyinState.text.toString()
    val exampleAuxiliarySeparator = auxiliaryState.text.toString()
    val draft = format.copy(
        name = nameState.text.toString().trim(),
        fileNameMatch = fileNameState.text.toString().trim(),
        headerName = headerState.text.toString().trim(),
        wordColumn = wordState.text.toString().toIntOrNull() ?: 0,
        codeColumn = codeState.text.toString().toIntOrNull() ?: 0,
        pinyinSeparator = pinyinState.text.toString(),
        auxiliarySeparator = auxiliaryState.text.toString(),
        weight = weightState.text.toString().trim(),
        alignFlypy = alignFlypy,
    )
    val valid = draft.isValid()
    val blankSpace = LocalConfiguration.current.screenHeightDp.dp * 0.2f

    LaunchedEffect(exampleText, examplePinyinSeparator, exampleAuxiliarySeparator, alignFlypy) {
        exampleMessage = null
        if (exampleText.isBlank()) return@LaunchedEffect
        // 识别期间若手动改过列号，不用较晚返回的识别结果覆盖它。
        val previousWord = wordState.text.toString()
        val previousCode = codeState.text.toString()
        delay(250)
        if (exampleText.isNotBlank()) exampleMessage = "正在识别列号…"
        try {
            val columns = onDetectColumns(
                exampleText.takeIf { it.length <= 4096 } ?: "",
                examplePinyinSeparator,
                exampleAuxiliarySeparator,
                alignFlypy,
            )
            if (exampleText.isBlank()) return@LaunchedEffect
            exampleMessage = when {
                exampleText.length > 4096 -> "例句最多 4096 个字符，请只粘贴一行词条"
                wordState.text.toString() != previousWord || codeState.text.toString() != previousCode ->
                    "已保留手动列号；修改例句可重新识别"
                columns == null -> "无法唯一识别，请检查 Tab 分列、音节分隔符或编码，或手动填写列号"
                else -> {
                    wordState.setTextAndPlaceCursorAtEnd(columns.first.toString())
                    codeState.setTextAndPlaceCursorAtEnd(columns.second.toString())
                    "已识别：词语第 ${columns.first} 列，拼音第 ${columns.second} 列"
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            exampleMessage = "暂时无法识别，请手动填写列号"
        }
    }

    FixedTopScrollPage(
        bottomPadding = bottomPadding,
        topBar = { DictTopBar("编辑配置", onBack = onBack) },
    ) {
        MiuixField("格式名称", nameState, "请输入配置名称")
        MiuixField("文件名包含（必填）", fileNameState, "输入需要匹配的文件名关键字")
        MiuixField("文件头部名 name（必填）", headerState, "输入词库头部 name 值")

        MiuixField(
            "词条例句（可选）",
            exampleState,
            "粘贴一行词条，列间用 Tab 或 \\t 分隔",
            lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 3),
        )
        exampleMessage?.let { message ->
            Text(
                text = message,
                fontSize = 12.sp,
                color = DictTheme.palette.text2,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
        MiuixField("词语列（1-128）", wordState, "输入词语所在列号")
        MiuixField("编码列（1-128）", codeState, "输入编码所在列号")
        MiuixField("音节分隔符", pinyinState, "输入音节分隔符")
        MiuixField("辅助码分隔符（可留空）", auxiliaryState, "输入辅助码分隔符")
        DictCard(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            SettingsRow(
                title = "小鹤双拼逐段对齐识别",
                switchOn = alignFlypy,
                onSwitch = { alignFlypy = it },
                last = true,
            )
        }
        Text(
            text = "逐字核对汉字的候选读音与小鹤两码，英文、数字按原文对应；支持连写或配置的音节分隔符。" +
                "完整匹配保留编码；有歧义、缺读音或超限时跳过替换。简码、辅码扩展不作推断。",
            fontSize = 12.sp,
            color = DictTheme.palette.text2,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        )
        MiuixField("权重（可留空）", weightState, "输入权重，可留空")

        TextButton(
            text = "保存",
            onClick = { onSave(draft) },
            enabled = valid,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
        )
        Spacer(Modifier.height(blankSpace))
    }
}

@Composable
private fun MiuixField(
    subtitle: String,
    state: androidx.compose.foundation.text.input.TextFieldState,
    placeholder: String,
    lineLimits: TextFieldLineLimits = TextFieldLineLimits.SingleLine,
) {
    SmallTitle(
        text = subtitle,
        insideMargin = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
    )
    TextField(
        state = state,
        label = placeholder,
        useLabelAsPlaceholder = true,
        lineLimits = lineLimits,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .padding(bottom = 6.dp),
    )
}
