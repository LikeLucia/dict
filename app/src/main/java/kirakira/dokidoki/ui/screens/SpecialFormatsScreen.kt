package kirakira.dokidoki.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kirakira.dokidoki.data.DictUiState
import kirakira.dokidoki.data.SpecialDictionaryFormat
import kirakira.dokidoki.ui.components.DictCard
import kirakira.dokidoki.ui.components.DictTopBar
import kirakira.dokidoki.ui.components.FixedTopScrollPage
import kirakira.dokidoki.ui.components.SectionHeader
import kirakira.dokidoki.ui.theme.DictTheme
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.overlay.OverlayDialog

@Composable
fun SpecialFormatsScreen(state: DictUiState, onBack: () -> Unit, onAdd: () -> Unit, onEdit: (SpecialDictionaryFormat) -> Unit, onDelete: (String) -> Unit, bottomPadding: Dp = 150.dp) {
    var deleteTarget by remember { mutableStateOf<SpecialDictionaryFormat?>(null) }
    FixedTopScrollPage(bottomPadding = bottomPadding, topBar = { DictTopBar("自定义特殊格式", onBack = onBack) }) {
        Spacer(Modifier.height(16.dp))
        SectionHeader("格式列表", action = "新增", onAction = onAdd)
        if (state.specialProfiles.isEmpty()) {
            DictCard(Modifier.fillMaxWidth().padding(horizontal = 24.dp).height(140.dp)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text("暂无自定义格式", fontSize = 16.sp, color = DictTheme.palette.text2)
                    Spacer(Modifier.height(6.dp))
                    Text("点击右上角新增，分别填写文件名和头部名", fontSize = 12.sp, color = DictTheme.palette.text3)
                }
            }
        } else {
            state.specialProfiles.forEach { format ->
                SpecialFormatItem(format, { onEdit(format) }, { deleteTarget = format })
                Spacer(Modifier.height(12.dp))
            }
        }
    }
    deleteTarget?.let { format ->
        OverlayDialog(show = true, title = "删除自定义格式", summary = "确定删除“${format.name}”？已导入文件的格式快照不受影响。", onDismissRequest = { deleteTarget = null }) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TextButton(text = "取消", onClick = { deleteTarget = null }, modifier = Modifier.weight(1f))
                TextButton(text = "删除", onClick = { deleteTarget = null; onDelete(format.id) }, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun SpecialFormatItem(format: SpecialDictionaryFormat, onEdit: () -> Unit, onDelete: () -> Unit) {
    val p = DictTheme.palette
    DictCard(Modifier.fillMaxWidth().padding(horizontal = 24.dp).clickable(onClick = onEdit)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(format.name, fontSize = 17.sp, color = p.text)
            Spacer(Modifier.height(4.dp))
            Text("文件名：${format.fileNameMatch}", fontSize = 12.sp, color = p.text2, maxLines = 1)
            Text("头部名：${format.headerName}", fontSize = 12.sp, color = p.text2, maxLines = 1)
            Text("列 ${format.wordColumn}/${format.codeColumn} · 音节 ${format.pinyinSeparator} · 权重 ${format.weight.ifBlank { "不写" }}", fontSize = 12.sp, color = p.text3, maxLines = 1)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(text = "编辑", onClick = onEdit)
                Spacer(Modifier.width(8.dp))
                TextButton(text = "删除", onClick = onDelete)
            }
        }
    }
}

@Composable
fun SpecialFormatEditScreen(format: SpecialDictionaryFormat, onBack: () -> Unit, onSave: (SpecialDictionaryFormat) -> Unit, bottomPadding: Dp = 150.dp) {
    val nameState = rememberTextFieldState(initialText = format.name)
    val fileNameState = rememberTextFieldState(initialText = format.fileNameMatch)
    val headerState = rememberTextFieldState(initialText = format.headerName)
    val wordState = rememberTextFieldState(initialText = format.wordColumn.toString())
    val codeState = rememberTextFieldState(initialText = format.codeColumn.toString())
    val pinyinState = rememberTextFieldState(initialText = format.pinyinSeparator)
    val auxiliaryState = rememberTextFieldState(initialText = format.auxiliarySeparator)
    val weightState = rememberTextFieldState(initialText = format.weight)
    val draft = format.copy(name = nameState.text.toString().trim(), fileNameMatch = fileNameState.text.toString().trim(), headerName = headerState.text.toString().trim(), wordColumn = wordState.text.toString().toIntOrNull() ?: 0, codeColumn = codeState.text.toString().toIntOrNull() ?: 0, pinyinSeparator = pinyinState.text.toString(), auxiliarySeparator = auxiliaryState.text.toString(), weight = weightState.text.toString().trim())
    val valid = draft.isValid()
    FixedTopScrollPage(bottomPadding = bottomPadding, topBar = { DictTopBar("编辑文件格式", onBack = onBack) }) {
        Spacer(Modifier.height(16.dp))
        SectionHeader("匹配条件")
        MiuixField("格式名称", nameState)
        MiuixField("文件名包含（必填）", fileNameState)
        MiuixField("文件头部名 name（必填）", headerState)
        Spacer(Modifier.height(8.dp))
        SectionHeader("词库字段")
        DictCard(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)) {
                Text("列分隔符固定使用 Tab，不再单独配置", fontSize = 12.sp, color = DictTheme.palette.text3)
                MiuixField("词语列（1-128）", wordState)
                MiuixField("编码列（1-128）", codeState)
                MiuixField("音节分隔符", pinyinState)
                MiuixField("辅助码分隔符（可留空）", auxiliaryState)
                MiuixField("补充权重（0 或留空=不写）", weightState)
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("文件名和头部名必须同时匹配才会使用此格式；未匹配文件继续使用常规处理。", modifier = Modifier.padding(horizontal = 28.dp), fontSize = 12.sp, color = DictTheme.palette.text3)
        if (!valid) {
            Spacer(Modifier.height(6.dp))
            Text("请填写名称、文件名、头部名、音节分隔符，并确认列号不同。", modifier = Modifier.padding(horizontal = 28.dp), fontSize = 12.sp, color = DictTheme.palette.accent)
        }
        Spacer(Modifier.height(12.dp))
        TextButton(text = "保存", onClick = { onSave(draft) }, enabled = valid, modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp))
    }
}

@Composable
private fun MiuixField(label: String, state: androidx.compose.foundation.text.input.TextFieldState) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text(label, fontSize = 11.sp, color = DictTheme.palette.text2)
        TextField(state = state, modifier = Modifier.fillMaxWidth().padding(top = 3.dp))
    }
}
