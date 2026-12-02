/*
 * SPDX-License-Identifier: GPL-3.0-only
 * Adapted from QxTeak/bdFun's TeakBatchActionBar.kt (GPL-3.0), source commit:
 * https://github.com/QxTeak/bdFun/blob/ba8f58107bdc0b8c7cee1a3ee192de11b32ff064/TeakUI/src/main/kotlin/com/aritxonly/teak/common/navigation/TeakBatchActionBar.kt
 * Modified 2026-12-02: TeakUI glass/material/motion dependencies are mapped to this app's
 * Miuix GlassFloatingToolbar, Compose spring animation and Miuix TextButton APIs.
 * See app/src/main/assets/THIRD_PARTY_NOTICES.md and licenses/GPL-3.0.txt.
 */
package kirakira.dokidoki.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kirakira.dokidoki.ui.components.LocalBottomBarBackdrop
import kirakira.dokidoki.ui.theme.DictTheme
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassFloatingToolbar
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Immutable
internal data class LibraryBatchAction(
    val key: String,
    val label: String,
    val enabled: Boolean = true,
    val danger: Boolean = false,
)

/** GPL-derived action row hosted by the outer Scaffold, outside the pager backdrop recorder. */
@Composable
internal fun LibraryBatchActionBar(
    visible: Boolean,
    actions: List<LibraryBatchAction>,
    onAction: (LibraryBatchAction) -> Unit,
    modifier: Modifier = Modifier,
    selectedCount: Int = 0,
    backdrop: Backdrop? = LocalBottomBarBackdrop.current?.rawBackdrop,
) {
    val progress by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.86f, stiffness = 420f),
        label = "library-batch-action-bar",
    )
    if (progress <= 0.005f && !visible) return

    val colors = MiuixTheme.colorScheme
    val p = DictTheme.palette
    val fraction = progress.coerceIn(0f, 1f)
    Box(
        modifier = modifier.fillMaxWidth().navigationBarsPadding(),
        contentAlignment = Alignment.BottomEnd,
    ) {
        GlassFloatingToolbar(
            modifier = Modifier
                .graphicsLayer {
                    alpha = fraction
                    translationY = (1f - fraction) * 40.dp.toPx()
                    scaleX = 0.92f + 0.08f * fraction
                    scaleY = 0.92f + 0.08f * fraction
                }
                .height(46.dp),
            backdrop = backdrop,
            outSidePadding = PaddingValues(0.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxHeight().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (selectedCount >= 0) {
                    Text(
                        text = "已选 $selectedCount",
                        color = colors.onBackgroundVariant,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(end = 4.dp),
                    )
                }
                actions.forEach { action ->
                    TextButton(
                        text = action.label,
                        onClick = { onAction(action) },
                        enabled = visible && action.enabled,
                        minWidth = 0.dp,
                        minHeight = 0.dp,
                        insideMargin = PaddingValues(horizontal = 9.dp, vertical = 7.dp),
                        colors = ButtonDefaults.textButtonColors(
                            color = Color.Transparent,
                            disabledColor = Color.Transparent,
                            textColor = if (action.danger) Color(0xFFE5484D) else p.text,
                            disabledTextColor = colors.onBackgroundVariant.copy(alpha = 0.35f),
                        ),
                        textStyle = MiuixTheme.textStyles.main.copy(fontSize = 12.5.sp),
                    )
                }
                Spacer(Modifier.width(2.dp))
            }
        }
    }
}
