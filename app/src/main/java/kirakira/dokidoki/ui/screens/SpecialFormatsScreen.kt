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
import androidx.compose.runtime.Composable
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
    val draft = format.copy(
        name = nameState.text.toString().trim(),
        fileNameMatch = fileNameState.text.toString().trim(),
        headerName = headerState.text.toString().trim(),
        wordColumn = wordState.text.toString().toIntOrNull() ?: 0,
        codeColumn = codeState.text.toString().toIntOrNull() ?: 0,
        pinyinSeparator = pinyinState.text.toString(),
        auxiliarySeparator = auxiliaryState.text.toString(),
        weight = weightState.text.toString().trim(),
    )
    val valid = draft.isValid()
    val blankSpace = LocalConfiguration.current.screenHeightDp.dp * 0.2f

    FixedTopScrollPage(
        bottomPadding = bottomPadding,
        topBar = { DictTopBar("编辑配置", onBack = onBack) },
    ) {
        SmallTitle(
            text = "匹配条件",
            insideMargin = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        )
        MiuixField("格式名称", nameState)
        MiuixField("文件名包含（必填）", fileNameState)
        MiuixField("文件头部名 name（必填）", headerState)

        SmallTitle(
            text = "词库字段",
            insideMargin = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        )
        MiuixField("词语列（1-128）", wordState)
        MiuixField("编码列（1-128）", codeState)
        MiuixField("音节分隔符", pinyinState)
        MiuixField("辅助码分隔符（可留空）", auxiliaryState)
        MiuixField("权重（可留空）", weightState)

        Text(
            "文件名和头部名必须同时匹配才会使用此格式；未匹配文件继续使用常规处理。",
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            fontSize = 12.sp,
            color = DictTheme.palette.text3,
        )
        if (!valid) {
            Text(
                "请填写名称、文件名、头部名、音节分隔符，并确认列号不同。",
                modifier = Modifier.padding(horizontal = 12.dp),
                fontSize = 12.sp,
                color = DictTheme.palette.accent,
            )
        }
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
    label: String,
    state: androidx.compose.foundation.text.input.TextFieldState,
) {
    TextField(
        state = state,
        label = label,
        useLabelAsPlaceholder = true,
        lineLimits = TextFieldLineLimits.SingleLine,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .padding(bottom = 6.dp),
    )
}
