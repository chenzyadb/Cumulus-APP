package cumulus.battery.stats.widgets

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import cumulus.battery.stats.R
import cumulus.battery.stats.ui.theme.cumulusColor
import cumulus.battery.stats.utils.HistoryFilterSpec
import cumulus.battery.stats.utils.HistoryFilterTier
import cumulus.battery.stats.utils.SessionKind

private val HistoryCardShape = RoundedCornerShape(10.dp)
private val FilterMenuShape = RoundedCornerShape(16.dp)
private val FilterMenuShadowPadding = 24.dp
private val FilterMenuHorizontalMargin = 12.dp
private val FilterMenuVerticalMargin = 8.dp
private val FilterMenuEnterSpec = tween<Float>(durationMillis = 160, easing = FastOutSlowInEasing)
private val FilterMenuExitSpec = tween<Float>(durationMillis = 110, easing = FastOutSlowInEasing)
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
private fun HistoryToolbarIconButton(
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

private class HistoryFilterPopupPositionProvider(
    private val shadowPaddingPx: Int,
    private val horizontalMarginPx: Int,
    private val verticalMarginPx: Int
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize
    ): IntOffset {
        val cardWidth = (popupContentSize.width - shadowPaddingPx * 2).coerceAtLeast(0)
        val cardHeight = (popupContentSize.height - shadowPaddingPx * 2).coerceAtLeast(0)

        val desiredCardX = if (layoutDirection == LayoutDirection.Ltr) {
            anchorBounds.right - cardWidth
        } else {
            anchorBounds.left
        }
        val minCardX = horizontalMarginPx
        val maxCardX = (windowSize.width - horizontalMarginPx - cardWidth).coerceAtLeast(minCardX)
        val cardX = desiredCardX.coerceIn(minCardX, maxCardX)

        val belowY = anchorBounds.bottom
        val aboveY = anchorBounds.top - cardHeight
        val minCardY = verticalMarginPx
        val maxCardY = (windowSize.height - verticalMarginPx - cardHeight).coerceAtLeast(minCardY)
        val fitsBelow = belowY + cardHeight <= windowSize.height - verticalMarginPx
        val fitsAbove = aboveY >= verticalMarginPx
        val desiredCardY = when {
            fitsBelow -> belowY
            fitsAbove -> aboveY
            windowSize.height - anchorBounds.bottom >= anchorBounds.top -> belowY
            else -> aboveY
        }
        val cardY = desiredCardY.coerceIn(minCardY, maxCardY)

        return IntOffset(x = cardX - shadowPaddingPx, y = cardY - shadowPaddingPx)
    }
}

@Composable
private fun HistoryFilterMenuItem(
    label: String,
    checked: Boolean,
    role: Role,
    onClick: () -> Unit
) {
    val colors = cumulusColor()
    val interactionModifier = if (role == Role.RadioButton) {
        Modifier.selectable(selected = checked, role = Role.RadioButton, onClick = onClick)
    } else {
        Modifier.toggleable(value = checked, role = Role.Checkbox, onValueChange = { onClick() })
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(interactionModifier)
            .defaultMinSize(minHeight = 48.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            fontSize = 15.sp,
            fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Medium,
            color = if (checked) colors.blue else MaterialTheme.colorScheme.primary,
            maxLines = 1,
            softWrap = false
        )
        Box(
            modifier = Modifier.size(18.dp),
            contentAlignment = Alignment.Center
        ) {
            if (checked) {
                Icon(
                    imageVector = HistoryCheckIcon,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = colors.blue
                )
            }
        }
    }
}

@Composable
fun HistoryFilterButton(
    filter: HistoryFilterSpec,
    enabled: Boolean = true,
    onSelectTier: (HistoryFilterTier) -> Unit,
    onToggleWireless: (Boolean) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    LaunchedEffect(enabled) {
        if (!enabled) expanded = false
    }
    val expandedState = remember { MutableTransitionState(false) }
    expandedState.targetState = expanded && enabled

    val colors = cumulusColor()
    val iconTint = if (filter.isFilteringActive) colors.blue else MaterialTheme.colorScheme.primary

    Box {
        HistoryToolbarIconButton(
            onClick = { expanded = true },
            enabled = enabled
        ) {
            Icon(
                imageVector = HistoryFilterIcon,
                contentDescription = "筛选",
                modifier = Modifier.size(24.dp),
                tint = if (enabled) iconTint else iconTint.copy(alpha = 0.35f)
            )
        }
        if (expandedState.currentState || expandedState.targetState) {
            val transition = rememberTransition(expandedState, label = "HistoryFilterMenu")
            val scale by transition.animateFloat(
                transitionSpec = {
                    if (false isTransitioningTo true) FilterMenuEnterSpec else FilterMenuExitSpec
                },
                label = "HistoryFilterMenuScale"
            ) { visible -> if (visible) 1f else 0.90f }
            val alpha by transition.animateFloat(
                transitionSpec = {
                    if (false isTransitioningTo true) FilterMenuEnterSpec else FilterMenuExitSpec
                },
                label = "HistoryFilterMenuAlpha"
            ) { visible -> if (visible) 1f else 0f }

            val density = LocalDensity.current
            val layoutDirection = LocalLayoutDirection.current
            val darkTheme = isSystemInDarkTheme()
            val shadowColor = Color.Black.copy(alpha = if (darkTheme) 0.48f else 0.14f)
            val borderColor = MaterialTheme.colorScheme.tertiary.copy(alpha = if (darkTheme) 0.7f else 0.35f)
            val positionProvider = remember(density) {
                with(density) {
                    HistoryFilterPopupPositionProvider(
                        shadowPaddingPx = FilterMenuShadowPadding.roundToPx(),
                        horizontalMarginPx = FilterMenuHorizontalMargin.roundToPx(),
                        verticalMarginPx = FilterMenuVerticalMargin.roundToPx()
                    )
                }
            }

            Popup(
                popupPositionProvider = positionProvider,
                onDismissRequest = { expanded = false },
                properties = PopupProperties(focusable = true)
            ) {
                Box(
                    modifier = Modifier
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            this.alpha = alpha
                            val padPx = FilterMenuShadowPadding.toPx()
                            val pivotX = if (size.width > 0f) {
                                if (layoutDirection == LayoutDirection.Ltr) {
                                    (size.width - padPx) / size.width
                                } else {
                                    padPx / size.width
                                }
                            } else if (layoutDirection == LayoutDirection.Ltr) {
                                1f
                            } else {
                                0f
                            }
                            val pivotY = if (size.height > 0f) padPx / size.height else 0f
                            transformOrigin = TransformOrigin(pivotX, pivotY)
                        }
                        .padding(FilterMenuShadowPadding)
                ) {
                    Column(
                        modifier = Modifier
                            .dropShadow(
                                shape = FilterMenuShape,
                                shadow = Shadow(
                                    radius = 14.dp,
                                    color = shadowColor,
                                    offset = DpOffset(0.dp, 6.dp)
                                )
                            )
                            .background(MaterialTheme.colorScheme.surface, FilterMenuShape)
                            .border(width = 0.5.dp, color = borderColor, shape = FilterMenuShape)
                            .clip(FilterMenuShape)
                            .width(IntrinsicSize.Max)
                            .widthIn(min = 212.dp)
                            .padding(vertical = 8.dp)
                    ) {
                        Text(
                            text = "琐碎记录过滤",
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 4.dp),
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        HistoryFilterTier.entries.forEach { tier ->
                            HistoryFilterMenuItem(
                                label = tier.label,
                                checked = filter.tier == tier,
                                role = Role.RadioButton,
                                onClick = { onSelectTier(tier) }
                            )
                        }
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                        HistoryFilterMenuItem(
                            label = "显示无线充电记录",
                            checked = filter.showWirelessCharging,
                            role = Role.Checkbox,
                            onClick = { onToggleWireless(!filter.showWirelessCharging) }
                        )
                    }
                }
            }
        }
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
    val selectionProgress by animateFloatAsState(
        targetValue = if (selectionMode) 1f else 0f,
        animationSpec = SelectionProgressSpec,
        label = "HistorySelectionProgress"
    )
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val activeScale = if (maxWidth > 0.dp) {
            ((maxWidth - 36.dp) / maxWidth).coerceIn(0.84f, 0.92f)
        } else {
            0.89f
        }
        val cardScale = 1f - (1f - activeScale) * selectionProgress

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = cardScale
                    scaleY = cardScale
                    transformOrigin = TransformOrigin(0f, 0.5f)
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
                                alpha = (1f - selectionProgress).coerceIn(0f, 1f)
                            },
                        alpha = 0.55f
                    )
                }
            }
        }
        if (selectionMode || selectionProgress > 0.01f) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .size(32.dp)
                    .graphicsLayer {
                        alpha = selectionProgress.coerceIn(0f, 1f)
                        val s = 0.85f + 0.15f * selectionProgress
                        scaleX = s
                        scaleY = s
                        translationX = (1f - selectionProgress) * 10.dp.toPx()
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
