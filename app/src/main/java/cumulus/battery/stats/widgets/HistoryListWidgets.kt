package cumulus.battery.stats.widgets

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cumulus.battery.stats.R
import cumulus.battery.stats.ui.theme.cumulusColor
import cumulus.battery.stats.utils.SessionKind

private val HistoryCardShape = RoundedCornerShape(10.dp)
private val SelectionProgressSpec = spring<Float>(
    dampingRatio = Spring.DampingRatioNoBouncy,
    stiffness = Spring.StiffnessMediumLow
)

private val HistoryDayHeaderTextStyle = HistoryMetricTextBase.copy(
    fontSize = 13.sp,
    lineHeight = 18.sp,
    fontWeight = FontWeight.Medium
)

private val HistoryGroupSelectTextStyle = HistoryMetricTextBase.copy(
    fontSize = 12.sp,
    lineHeight = 16.sp,
    fontWeight = FontWeight.Medium
)

private val HistoryRowTitleTextStyle = HistoryMetricTextBase.copy(
    fontSize = 17.sp,
    lineHeight = 22.sp,
    fontWeight = FontWeight.SemiBold
)

private val HistoryRowMetaTextStyle = HistoryMetricTextBase.copy(
    fontSize = 13.sp,
    lineHeight = 18.sp,
    fontWeight = FontWeight.Normal,
    fontFeatureSettings = "tnum"
)

@Composable
internal fun HistoryToolbarIconButton(
    onClick: () -> Unit,
    enabled: Boolean = true,
    content: @Composable () -> Unit
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(48.dp),
        content = content
    )
}

@Composable
fun HistorySelectionCloseIcon() {
    Icon(
        imageVector = HistoryCloseIcon,
        contentDescription = "退出多选",
        modifier = Modifier.size(24.dp),
        tint = MaterialTheme.colorScheme.primary
    )
}

@Composable
fun HistoryDeleteAction(enabled: Boolean, onClick: () -> Unit) {
    val danger = cumulusColor().danger
    HistoryToolbarIconButton(onClick = onClick, enabled = enabled) {
        Icon(
            imageVector = HistoryDeleteIcon,
            contentDescription = "删除",
            modifier = Modifier.size(22.dp),
            tint = if (enabled) danger else danger.copy(alpha = 0.35f)
        )
    }
}

@Composable
fun HistorySelectAllAction(allSelected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val activeTint = if (allSelected) cumulusColor().blue else MaterialTheme.colorScheme.primary
    HistoryToolbarIconButton(onClick = onClick, enabled = enabled) {
        Icon(
            imageVector = HistorySelectAllIcon,
            contentDescription = if (allSelected) "取消全选" else "全选",
            modifier = Modifier.size(22.dp),
            tint = if (enabled) activeTint else activeTint.copy(alpha = 0.35f)
        )
    }
}

@Composable
fun HistoryDayHeader(
    text: String,
    selectionMode: Boolean = false,
    allGroupSelected: Boolean = false,
    enabled: Boolean = true,
    onToggleGroup: () -> Unit = {}
) {
    val colors = cumulusColor()
    val pillTextColor = if (allGroupSelected) colors.blue else MaterialTheme.colorScheme.primary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, top = 8.dp, bottom = 2.dp)
            .defaultMinSize(minHeight = 28.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = text,
            style = HistoryDayHeaderTextStyle,
            color = MaterialTheme.colorScheme.secondary
        )
        AnimatedVisibility(
            visible = selectionMode,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface)
                    .clickable(
                        enabled = enabled,
                        role = Role.Button,
                        onClick = onToggleGroup
                    )
                    .semantics {
                        contentDescription = if (allGroupSelected) "取消全选${text}" else "全选${text}"
                    }
            ) {
                Text(
                    text = if (allGroupSelected) "取消全选" else "全选",
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    style = HistoryGroupSelectTextStyle,
                    color = if (enabled) pillTextColor else pillTextColor.copy(alpha = 0.35f),
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun HistorySelectionIndicator(selected: Boolean) {
    val colors = cumulusColor()
    if (selected) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .background(colors.blue, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = HistoryCheckIcon,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = Color.White
            )
        }
    } else {
        Box(
            modifier = Modifier
                .size(22.dp)
                .border(1.75.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f), CircleShape)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HistorySessionRow(
    title: String,
    timeRange: String,
    durationText: String,
    kind: SessionKind,
    firstPercentage: Int,
    lastPercentage: Int,
    selectionMode: Boolean,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val layoutDirection = LocalLayoutDirection.current
    val isLtr = layoutDirection == LayoutDirection.Ltr
    val selectionProgress = animateFloatAsState(
        targetValue = if (selectionMode) 1f else 0f,
        animationSpec = SelectionProgressSpec,
        label = "HistorySelectionProgress"
    )
    val selectionModeState = rememberUpdatedState(selectionMode)
    val showIndicator by remember {
        derivedStateOf { selectionModeState.value || selectionProgress.value > 0.01f }
    }

    Box(modifier = Modifier.fillMaxWidth()) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    val progress = selectionProgress.value
                    val slotPx = 36.dp.toPx()
                    val activeScale = if (size.width > slotPx) {
                        ((size.width - slotPx) / size.width).coerceAtLeast(0.75f)
                    } else {
                        0.75f
                    }
                    val cardScale = 1f - (1f - activeScale) * progress
                    scaleX = cardScale
                    scaleY = cardScale
                    transformOrigin = TransformOrigin(if (isLtr) 0f else 1f, 0.5f)
                }
                .clip(HistoryCardShape)
                .then(
                    if (selectionMode) {
                        Modifier.semantics {
                            role = Role.Checkbox
                            toggleableState = ToggleableState(selected)
                        }
                    } else {
                        Modifier
                    }
                )
                .combinedClickable(
                    enabled = enabled,
                    onClick = onClick,
                    onLongClick = {
                        if (!selectionMode) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                        onLongClick()
                    }
                ),
            shape = HistoryCardShape,
            color = MaterialTheme.colorScheme.surface
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 60.dp)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    Modifier.weight(1f),
                    verticalArrangement = Arrangement.Top
                ) {
                    FlowRow(
                        modifier = Modifier.padding(bottom = 1.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = title,
                            modifier = Modifier.align(Alignment.CenterVertically),
                            style = HistoryRowTitleTextStyle,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        HistoryLevelBadge(
                            kind = kind,
                            firstPercentage = firstPercentage,
                            lastPercentage = lastPercentage,
                            modifier = Modifier.align(Alignment.CenterVertically),
                            size = HistoryBadgeSize.COMPACT
                        )
                    }
                    Text(
                        text = timeRange,
                        style = HistoryRowMetaTextStyle,
                        color = MaterialTheme.colorScheme.secondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = durationText,
                        style = HistoryRowMetaTextStyle,
                        color = MaterialTheme.colorScheme.secondary,
                        maxLines = 1
                    )
                    Image(
                        painterResource(R.drawable.arrow_forward),
                        contentDescription = null,
                        modifier = Modifier
                            .size(14.dp)
                            .graphicsLayer {
                                alpha = (1f - selectionProgress.value).coerceIn(0f, 1f)
                            },
                        alpha = 0.55f
                    )
                }
            }
        }
        if (showIndicator) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .size(32.dp)
                    .graphicsLayer {
                        val progress = selectionProgress.value
                        alpha = progress.coerceIn(0f, 1f)
                        val s = 0.85f + 0.15f * progress
                        scaleX = s
                        scaleY = s
                        translationX = (if (isLtr) 1f else -1f) * (1f - progress) * 10.dp.toPx()
                    }
                    .clip(CircleShape)
                    .clearAndSetSemantics {}
                    .clickable(enabled = selectionMode && enabled, onClick = onClick),
                contentAlignment = Alignment.Center
            ) {
                HistorySelectionIndicator(selected = selected)
            }
        }
    }
}

@Composable
fun HistoryDeleteConfirmDialog(
    selectedCount: Int,
    deleting: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = cumulusColor()
    AlertDialog(
        onDismissRequest = { if (!deleting) onDismiss() },
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = MaterialTheme.colorScheme.primary,
        textContentColor = MaterialTheme.colorScheme.secondary,
        tonalElevation = 0.dp,
        title = {
            Text(
                text = "删除记录",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Text(text = "确定删除已选的 ${selectedCount} 条历史记录吗？删除后将不再在历史列表中显示，不影响首页 24 小时电量曲线。")
        },
        confirmButton = {
            TextButton(
                enabled = !deleting,
                onClick = onConfirm
            ) {
                Text(text = "删除", color = colors.danger)
            }
        },
        dismissButton = {
            TextButton(
                enabled = !deleting,
                onClick = onDismiss
            ) {
                Text(text = "取消", color = MaterialTheme.colorScheme.secondary)
            }
        }
    )
}
