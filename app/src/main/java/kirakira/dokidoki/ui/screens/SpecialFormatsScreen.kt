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
    onDetectColumns: suspend (String, String, String, String) -> Pair<Int, Int>?,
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
    val codePatternsState = rememberTextFieldState(initialText = format.codePatterns)
    val codePatternsText = codePatternsState.text.toString()
    var validatedCodePatterns by remember { mutableStateOf<String?>(null) }
    var codePatternsError by remember { mutableStateOf<String?>(null) }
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
        codePatterns = codePatternsText,
    )
    val valid = draft.isValid() && (codePatternsText.isBlank() ||
        (validatedCodePatterns == codePatternsText && codePatternsError == null))
    val blankSpace = LocalConfiguration.current.screenHeightDp.dp * 0.2f

    LaunchedEffect(exampleText, examplePinyinSeparator, exampleAuxiliarySeparator, codePatternsText) {
        exampleMessage = null
        codePatternsError = null
        if (!draft.hasValidCodePatternBounds()) {
            codePatternsError = "正则最多 32 条，每条不超过 512 字符，总计不超过 4096 字符"
            return@LaunchedEffect
        }
        if (exampleText.isBlank() && codePatternsText.isBlank()) return@LaunchedEffect
        // 识别期间若手动改过列号，不用较晚返回的识别结果覆盖它。
        val previousWord = wordState.text.toString()
        val previousCode = codeState.text.toString()
        delay(250)
        if (exampleText.isNotBlank()) exampleMessage = "正在识别列号…"
        try {
            // 空例句仍用同一个 JS 解析器校验正则，避免 Kotlin/QuickJS 语法差异。
            val columns = onDetectColumns(
                exampleText.takeIf { it.length <= 4096 } ?: "",
                examplePinyinSeparator,
                exampleAuxiliarySeparator,
                codePatternsText,
            )
            validatedCodePatterns = codePatternsText
            if (exampleText.isBlank()) return@LaunchedEffect
            exampleMessage = when {
                exampleText.length > 4096 -> "例句最多 4096 个字符，请只粘贴一行词条"
                wordState.text.toString() != previousWord || codeState.text.toString() != previousCode ->
                    "已保留手动列号；修改例句可重新识别"
                columns == null -> "无法唯一识别，请检查 Tab 分列、音节分隔符或正则，或手动填写列号"
                else -> {
                    wordState.setTextAndPlaceCursorAtEnd(columns.first.toString())
                    codeState.setTextAndPlaceCursorAtEnd(columns.second.toString())
                    "已识别：词语第 ${columns.first} 列，拼音第 ${columns.second} 列"
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            exampleMessage = null
            if (codePatternsText.isNotBlank()) {
                codePatternsError = error.message?.lineSequence()?.firstOrNull()?.take(180)
                    ?: "正则校验失败，请检查表达式后重试"
            } else {
                exampleMessage = "暂时无法识别，请手动填写列号"
            }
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
        MiuixField(
            "拼音列格式正则（可选，一行一条）",
            codePatternsState,
            "例如：^[a-z]{2}u$（不加 /）",
            lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 3, maxHeightInLines = 6),
        )
        Text(
            text = codePatternsError ?: if (codePatternsText.isNotBlank() && validatedCodePatterns != codePatternsText)
                "正在校验正则…" else "任意一条完整匹配即保留原编码；留空使用原规则。",
            fontSize = 12.sp,
            color = if (codePatternsError != null) DictTheme.palette.accent else DictTheme.palette.text2,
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
