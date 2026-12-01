package cumulus.battery.stats.widgets

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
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
import cumulus.battery.stats.ui.theme.cumulusColor
import cumulus.battery.stats.utils.HistoryFilterSpec
import cumulus.battery.stats.utils.HistoryFilterTier

private val FilterMenuShape = RoundedCornerShape(16.dp)
private val FilterMenuShadowPadding = 24.dp
private val FilterMenuHorizontalMargin = 12.dp
private val FilterMenuVerticalMargin = 8.dp
private val FilterMenuEnterSpec = tween<Float>(durationMillis = 160, easing = FastOutSlowInEasing)
private val FilterMenuExitSpec = tween<Float>(durationMillis = 110, easing = FastOutSlowInEasing)

private enum class FilterMenuItemKind {
    RADIO,
    CHECKBOX
}

private class HistoryFilterPopupPositionProvider(
    private val shadowPaddingPx: Int,
    private val horizontalMarginPx: Int,
    private val verticalMarginPx: Int,
    private val onPositionCalculated: (TransformOrigin) -> Unit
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
        val placedBelow = when {
            fitsBelow -> true
            fitsAbove -> false
            else -> windowSize.height - anchorBounds.bottom >= anchorBounds.top
        }
        val desiredCardY = if (placedBelow) belowY else aboveY
        val cardY = desiredCardY.coerceIn(minCardY, maxCardY)

        val pivotX = if (popupContentSize.width > 0) {
            if (layoutDirection == LayoutDirection.Ltr) {
                (popupContentSize.width - shadowPaddingPx).toFloat() / popupContentSize.width
            } else {
                shadowPaddingPx.toFloat() / popupContentSize.width
            }
        } else if (layoutDirection == LayoutDirection.Ltr) {
            1f
        } else {
            0f
        }
        val pivotY = if (popupContentSize.height > 0) {
            if (placedBelow) {
                shadowPaddingPx.toFloat() / popupContentSize.height
            } else {
                (popupContentSize.height - shadowPaddingPx).toFloat() / popupContentSize.height
            }
        } else if (placedBelow) {
            0f
        } else {
            1f
        }
        onPositionCalculated(TransformOrigin(pivotX, pivotY))

        return IntOffset(x = cardX - shadowPaddingPx, y = cardY - shadowPaddingPx)
    }
}

@Composable
private fun HistoryFilterMenuItem(
    label: String,
    checked: Boolean,
    kind: FilterMenuItemKind,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val colors = cumulusColor()
    val interactionModifier = when (kind) {
        FilterMenuItemKind.RADIO -> Modifier.selectable(
            selected = checked,
            enabled = enabled,
            role = Role.RadioButton,
            onClick = onClick
        )
        FilterMenuItemKind.CHECKBOX -> Modifier.toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Checkbox,
            onValueChange = { onClick() }
        )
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
            softWrap = false,
            overflow = TextOverflow.Ellipsis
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
internal fun HistoryFilterButton(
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
            val progress = transition.animateFloat(
                transitionSpec = {
                    if (false isTransitioningTo true) FilterMenuEnterSpec else FilterMenuExitSpec
                },
                label = "HistoryFilterMenuProgress"
            ) { visible -> if (visible) 1f else 0f }

            val density = LocalDensity.current
            val layoutDirection = LocalLayoutDirection.current
            val defaultOrigin = if (layoutDirection == LayoutDirection.Ltr) {
                TransformOrigin(1f, 0f)
            } else {
                TransformOrigin(0f, 0f)
            }
            val transformOriginState = remember(layoutDirection) { mutableStateOf(defaultOrigin) }
            val positionProvider = remember(density, transformOriginState) {
                with(density) {
                    HistoryFilterPopupPositionProvider(
                        shadowPaddingPx = FilterMenuShadowPadding.roundToPx(),
                        horizontalMarginPx = FilterMenuHorizontalMargin.roundToPx(),
                        verticalMarginPx = FilterMenuVerticalMargin.roundToPx(),
                        onPositionCalculated = { origin ->
                            if (transformOriginState.value != origin) {
                                transformOriginState.value = origin
                            }
                        }
                    )
                }
            }
            val itemsEnabled = enabled && expanded

            Popup(
                popupPositionProvider = positionProvider,
                onDismissRequest = { expanded = false },
                properties = PopupProperties(focusable = true, clippingEnabled = false)
            ) {
                Box(
                    modifier = Modifier
                        .graphicsLayer {
                            val p = progress.value
                            val s = 0.90f + 0.10f * p
                            scaleX = s
                            scaleY = s
                            alpha = p
                            transformOrigin = transformOriginState.value
                        }
                        .pointerInput(Unit) {
                            detectTapGestures { expanded = false }
                        }
                        .padding(FilterMenuShadowPadding)
                ) {
                    Column(
                        modifier = Modifier
                            .dropShadow(
                                shape = FilterMenuShape,
                                shadow = Shadow(
                                    radius = 14.dp,
                                    color = colors.popupShadow,
                                    offset = DpOffset(0.dp, 6.dp)
                                )
                            )
                            .background(MaterialTheme.colorScheme.surface, FilterMenuShape)
                            .border(width = 0.5.dp, color = colors.popupBorder, shape = FilterMenuShape)
                            .clip(FilterMenuShape)
                            .pointerInput(Unit) {
                                detectTapGestures {}
                            }
                            .width(IntrinsicSize.Max)
                            .widthIn(min = 212.dp)
                            .verticalScroll(rememberScrollState())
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
                                kind = FilterMenuItemKind.RADIO,
                                enabled = itemsEnabled,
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
                            kind = FilterMenuItemKind.CHECKBOX,
                            enabled = itemsEnabled,
                            onClick = { onToggleWireless(!filter.showWirelessCharging) }
                        )
                    }
                }
            }
        }
    }
}
