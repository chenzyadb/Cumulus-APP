package cumulus.battery.stats.widgets

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cumulus.battery.stats.R
import cumulus.battery.stats.ui.theme.cumulusColor
import cumulus.battery.stats.utils.*
import java.util.TimeZone

private val HistoryFilterIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "HistoryFilter",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(4f, 8f)
            lineTo(7.5f, 8f)
            moveTo(12.5f, 8f)
            lineTo(20f, 8f)
            moveTo(7.5f, 8f)
            arcTo(2.5f, 2.5f, 0f, true, true, 12.5f, 8f)
            arcTo(2.5f, 2.5f, 0f, true, true, 7.5f, 8f)
            moveTo(4f, 16f)
            lineTo(11.5f, 16f)
            moveTo(16.5f, 16f)
            lineTo(20f, 16f)
            moveTo(11.5f, 16f)
            arcTo(2.5f, 2.5f, 0f, true, true, 16.5f, 16f)
            arcTo(2.5f, 2.5f, 0f, true, true, 11.5f, 16f)
        }
    }.build()
}

private val HistoryCloseIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "HistoryClose",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round
        ) {
            moveTo(6f, 6f)
            lineTo(18f, 18f)
            moveTo(18f, 6f)
            lineTo(6f, 18f)
        }
    }.build()
}

private val HistoryDeleteIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "HistoryDelete",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(4f, 7f)
            lineTo(20f, 7f)
            moveTo(9.5f, 7f)
            lineTo(9.5f, 5f)
            curveTo(9.5f, 4.45f, 9.95f, 4f, 10.5f, 4f)
            lineTo(13.5f, 4f)
            curveTo(14.05f, 4f, 14.5f, 4.45f, 14.5f, 5f)
            lineTo(14.5f, 7f)
            moveTo(6.5f, 7f)
            lineTo(7.4f, 18.6f)
            curveTo(7.47f, 19.4f, 8.13f, 20f, 8.93f, 20f)
            lineTo(15.07f, 20f)
            curveTo(15.87f, 20f, 16.53f, 19.4f, 16.6f, 18.6f)
            lineTo(17.5f, 7f)
            moveTo(10.2f, 11f)
            lineTo(10.2f, 16.2f)
            moveTo(13.8f, 11f)
            lineTo(13.8f, 16.2f)
        }
    }.build()
}

private val HistorySelectAllIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "HistorySelectAll",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(4f, 7f)
            lineTo(5.6f, 8.6f)
            lineTo(8.5f, 5.4f)
            moveTo(11f, 7f)
            lineTo(20f, 7f)
            moveTo(4f, 12.2f)
            lineTo(5.6f, 13.8f)
            lineTo(8.5f, 10.6f)
            moveTo(11f, 12.2f)
            lineTo(20f, 12.2f)
            moveTo(4f, 17.4f)
            lineTo(5.6f, 19f)
            lineTo(8.5f, 15.8f)
            moveTo(11f, 17.4f)
            lineTo(20f, 17.4f)
        }
    }.build()
}

private val HistoryCheckIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "HistoryCheck",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2.2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(5.5f, 12.5f)
            lineTo(10f, 17f)
            lineTo(18.5f, 7.5f)
        }
    }.build()
}

private val HistoryMetricTextBase = TextStyle(
    letterSpacing = 0.sp,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.None
    )
)

private val HistoryDayHeaderTextStyle = HistoryMetricTextBase.copy(
    fontSize = 13.sp,
    lineHeight = 18.sp,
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

enum class HistoryBadgeSize(
    internal val textStyle: TextStyle,
    internal val horizontalPadding: Dp,
    internal val verticalPadding: Dp,
    internal val arrowWidth: TextUnit,
    internal val arrowHeight: TextUnit,
    internal val arrowStroke: TextUnit,
    internal val itemSpacing: Dp
) {
    COMPACT(
        textStyle = HistoryMetricTextBase.copy(
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.SemiBold,
            fontFeatureSettings = "tnum"
        ),
        horizontalPadding = 8.dp,
        verticalPadding = 2.dp,
        arrowWidth = 9.sp,
        arrowHeight = 8.sp,
        arrowStroke = 1.25.sp,
        itemSpacing = 3.dp
    ),
    PROMINENT(
        textStyle = HistoryMetricTextBase.copy(
            fontSize = 14.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.SemiBold,
            fontFeatureSettings = "tnum"
        ),
        horizontalPadding = 10.dp,
        verticalPadding = 3.dp,
        arrowWidth = 10.5.sp,
        arrowHeight = 9.5.sp,
        arrowStroke = 1.4.sp,
        itemSpacing = 4.dp
    )
}

sealed interface HistoryLoadState<out T> {
    data object Loading : HistoryLoadState<Nothing>
    data class Ready<T>(val value: T) : HistoryLoadState<T>
    data object Unavailable : HistoryLoadState<Nothing>
    data object Failed : HistoryLoadState<Nothing>
}

fun historyLabel(timestamp: Long, pattern: String = "MM-dd HH:mm"): String =
    historyTime(timestamp, Build.VERSION.SDK_INT >= Build.VERSION_CODES.P, TimeZone.getDefault(), pattern)

@Composable
fun HistoryPage(
    title: String,
    onBack: () -> Unit,
    navigationIcon: (@Composable () -> Unit)? = null,
    loadingMessage: String? = null,
    itemSpacing: Dp = 10.dp,
    topBarAction: @Composable RowScope.() -> Unit = {},
    content: LazyListScope.() -> Unit
) {
    CumulusPageScaffold(
        topBar = {
            CumulusBackTopBar(
                title = title,
                onBack = onBack,
                navigationIcon = navigationIcon,
                trailing = topBarAction
            )
        }
    ) { padding ->
        if (loadingMessage != null) {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .consumeWindowInsets(padding)
                    .padding(start = 20.dp, end = 20.dp, top = 20.dp)
            ) {
                HistoryMessage(loadingMessage)
            }
        } else {
            val layoutDirection = LocalLayoutDirection.current
            val listState = rememberLazyListState()
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = padding.calculateTopPadding())
                    .consumeWindowInsets(padding),
                state = listState,
                contentPadding = PaddingValues(
                    start = padding.calculateStartPadding(layoutDirection) + 20.dp,
                    end = padding.calculateEndPadding(layoutDirection) + 20.dp,
                    top = 20.dp,
                    bottom = padding.calculateBottomPadding() + 32.dp
                ),
                verticalArrangement = Arrangement.spacedBy(itemSpacing),
                content = content
            )
        }
    }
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
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(48.dp)
    ) {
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
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(48.dp)
    ) {
        Icon(
            imageVector = HistorySelectAllIcon,
            contentDescription = if (allSelected) "取消全选" else "全选",
            modifier = Modifier.size(22.dp),
            tint = if (enabled) activeTint else activeTint.copy(alpha = 0.35f)
        )
    }
}

@Composable
fun HistoryFilterButton(
    filter: HistoryFilterSpec,
    onSelectTier: (HistoryFilterTier) -> Unit,
    onToggleWireless: (Boolean) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val colors = cumulusColor()
    Box {
        IconButton(
            onClick = { expanded = true },
            modifier = Modifier.size(48.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = HistoryFilterIcon,
                    contentDescription = "筛选",
                    modifier = Modifier.size(24.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                if (filter.isNonDefault) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 2.dp, y = (-2).dp)
                            .size(6.dp)
                            .background(colors.blue, CircleShape)
                    )
                }
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.widthIn(min = 200.dp),
            shape = RoundedCornerShape(16.dp),
            containerColor = MaterialTheme.colorScheme.surface,
            tonalElevation = 0.dp,
            shadowElevation = 6.dp
        ) {
            HistoryFilterTier.entries.forEach { tier ->
                val isSelected = filter.tier == tier
                DropdownMenuItem(
                    text = {
                        Text(
                            text = tier.label,
                            fontSize = 15.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (isSelected) colors.blue else MaterialTheme.colorScheme.primary
                        )
                    },
                    trailingIcon = if (isSelected) {
                        {
                            Icon(
                                imageVector = HistoryCheckIcon,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = colors.blue
                            )
                        }
                    } else {
                        null
                    },
                    modifier = Modifier.semantics {
                        role = Role.RadioButton
                        selected = isSelected
                    },
                    onClick = {
                        expanded = false
                        onSelectTier(tier)
                    }
                )
            }
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.tertiary
            )
            DropdownMenuItem(
                text = {
                    Text(
                        text = "显示无线充电记录",
                        fontSize = 15.sp,
                        fontWeight = if (filter.showWirelessCharging) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (filter.showWirelessCharging) colors.blue else MaterialTheme.colorScheme.primary
                    )
                },
                trailingIcon = if (filter.showWirelessCharging) {
                    {
                        Icon(
                            imageVector = HistoryCheckIcon,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = colors.blue
                        )
                    }
                } else {
                    null
                },
                modifier = Modifier.semantics {
                    role = Role.Checkbox
                    toggleableState = ToggleableState(filter.showWirelessCharging)
                },
                onClick = {
                    expanded = false
                    onToggleWireless(!filter.showWirelessCharging)
                }
            )
        }
    }
}

@Composable
fun HistoryDayHeader(
    text: String,
    selectionMode: Boolean = false,
    allGroupSelected: Boolean = false,
    onToggleGroup: () -> Unit = {}
) {
    val colors = cumulusColor()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, top = 8.dp, bottom = 2.dp),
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
            Surface(
                onClick = onToggleGroup,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.semantics {
                    role = Role.Button
                    contentDescription = if (allGroupSelected) "取消全选${text}" else "全选${text}"
                }
            ) {
                Text(
                    text = if (allGroupSelected) "取消全选" else "全选",
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (allGroupSelected) colors.blue else MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun BadgeArrow(
    width: TextUnit,
    height: TextUnit,
    stroke: TextUnit,
    color: Color
) {
    val density = LocalDensity.current
    val widthDp = with(density) { width.toDp() }
    val heightDp = with(density) { height.toDp() }
    Canvas(modifier = Modifier.size(width = widthDp, height = heightDp)) {
        val strokePx = stroke.toPx()
        val halfStroke = strokePx / 2f
        val centerY = size.height / 2f
        val startX = halfStroke
        val tipX = size.width - halfStroke
        if (tipX <= startX) {
            return@Canvas
        }
        val headSize = (size.height * 0.325f).coerceAtMost((tipX - startX) * 0.45f)
        val headBaseX = tipX - headSize
        drawLine(
            color = color,
            start = Offset(startX, centerY),
            end = Offset(tipX, centerY),
            strokeWidth = strokePx,
            cap = StrokeCap.Round
        )
        drawLine(
            color = color,
            start = Offset(headBaseX, centerY - headSize),
            end = Offset(tipX, centerY),
            strokeWidth = strokePx,
            cap = StrokeCap.Round
        )
        drawLine(
            color = color,
            start = Offset(headBaseX, centerY + headSize),
            end = Offset(tipX, centerY),
            strokeWidth = strokePx,
            cap = StrokeCap.Round
        )
    }
}

@Composable
fun HistoryLevelBadge(
    kind: SessionKind,
    firstPercentage: Int,
    lastPercentage: Int,
    modifier: Modifier = Modifier,
    size: HistoryBadgeSize = HistoryBadgeSize.PROMINENT
) {
    val colors = cumulusColor()
    val (background, contentColor) = when (kind) {
        SessionKind.CHARGING -> colors.badgeGreenBg to colors.badgeGreenFg
        SessionKind.DISCHARGING -> colors.badgeBlueBg to colors.badgeBlueFg
    }
    Row(
        modifier = modifier
            .clearAndSetSemantics {
                text = AnnotatedString("${firstPercentage}% → ${lastPercentage}%")
            }
            .background(background, CircleShape)
            .padding(horizontal = size.horizontalPadding, vertical = size.verticalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(size.itemSpacing)
    ) {
        Text(
            text = "${firstPercentage}%",
            style = size.textStyle,
            color = contentColor,
            maxLines = 1,
            softWrap = false
        )
        BadgeArrow(
            width = size.arrowWidth,
            height = size.arrowHeight,
            stroke = size.arrowStroke,
            color = contentColor
        )
        Text(
            text = "${lastPercentage}%",
            style = size.textStyle,
            color = contentColor,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
fun HistoryDetailHeader(
    headline: String,
    kind: SessionKind,
    firstPercentage: Int,
    lastPercentage: Int
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        HistoryHeadline(headline)
        HistoryLevelBadge(
            kind = kind,
            firstPercentage = firstPercentage,
            lastPercentage = lastPercentage,
            size = HistoryBadgeSize.PROMINENT
        )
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

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun HistorySessionRow(
    session: HistorySessionSummary,
    wallClockEncoding: Boolean,
    zone: TimeZone,
    selectionMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val cardShape = RoundedCornerShape(10.dp)
    val titleText = historySessionTitle(
        session.ref.kind,
        session.firstPercentage,
        session.lastPercentage
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            modifier = Modifier
                .weight(1f)
                .clip(cardShape)
                .semantics {
                    if (selectionMode) {
                        this.selected = selected
                    }
                }
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = {
                        if (!selectionMode) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                        onLongClick()
                    }
                ),
            shape = cardShape,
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
                            text = titleText,
                            modifier = Modifier.align(Alignment.CenterVertically),
                            style = HistoryRowTitleTextStyle,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        HistoryLevelBadge(
                            kind = session.ref.kind,
                            firstPercentage = session.firstPercentage,
                            lastPercentage = session.lastPercentage,
                            modifier = Modifier.align(Alignment.CenterVertically),
                            size = HistoryBadgeSize.COMPACT
                        )
                    }
                    Text(
                        text = historySessionTimeRange(
                            session.ref.firstTimestamp,
                            session.ref.lastTimestamp,
                            wallClockEncoding,
                            zone
                        ),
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
                        text = DurationToText(session.duration),
                        style = HistoryRowMetaTextStyle,
                        color = MaterialTheme.colorScheme.secondary,
                        maxLines = 1
                    )
                    AnimatedVisibility(
                        visible = !selectionMode,
                        enter = fadeIn(),
                        exit = fadeOut()
                    ) {
                        Image(
                            painterResource(R.drawable.arrow_forward),
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            alpha = 0.55f
                        )
                    }
                }
            }
        }
        AnimatedVisibility(
            visible = selectionMode,
            enter = expandHorizontally(
                expandFrom = Alignment.End,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            ) + fadeIn(),
            exit = shrinkHorizontally(
                shrinkTowards = Alignment.End,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            ) + fadeOut()
        ) {
            Box(
                modifier = Modifier
                    .padding(start = 10.dp)
                    .size(32.dp)
                    .clip(CircleShape)
                    .clickable(
                        role = Role.Checkbox,
                        onClick = onClick
                    )
                    .semantics {
                        this.selected = selected
                        contentDescription = if (selected) "已选中 $titleText" else "未选中 $titleText"
                    },
                contentAlignment = Alignment.Center
            ) {
                HistorySelectionIndicator(selected = selected)
            }
        }
    }
}

@Composable
fun HistoryCard(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface,
        RoundedCornerShape(10.dp)).padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
}

@Composable
fun HistoryMessage(text: String, action: String? = null, onAction: () -> Unit = {}) {
    HistoryCard {
        Text(text, fontSize = 14.sp, color = MaterialTheme.colorScheme.secondary)
        if (action != null) TextButton(onClick = onAction) { Text(action, color = cumulusColor().blue) }
    }
}

@Composable
fun HistorySectionTitle(text: String) {
    Text(text, Modifier.padding(start = 20.dp, top = 10.dp, bottom = 4.dp), fontSize = 14.sp,
        color = cumulusColor().purple, fontWeight = FontWeight.Bold)
}

@Composable
fun HistoryHeadline(text: String) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val measurer = rememberTextMeasurer()
        val style = LocalTextStyle.current.copy(fontWeight = FontWeight.Bold)
        val available = with(LocalDensity.current) { maxWidth.roundToPx() }
        val fontSize = remember(measurer, style, available) {
            val widestPercentage = (0..100).maxBy { percentage ->
                measurer.measure("$percentage%", style.copy(fontSize = 40.sp),
                    softWrap = false, maxLines = 1).size.width
            }
            val samples = listOf("充入了$widestPercentage%的电量", "使用了$widestPercentage%的电量",
                "电量回落了$widestPercentage%", "电量回升了$widestPercentage%")
            var low = 4
            var high = 160
            while (low < high) {
                val size = (low + high + 1) / 2
                val width = samples.maxOf { sample ->
                    measurer.measure(sample + "电", style.copy(fontSize = (size / 4f).sp),
                        softWrap = false, maxLines = 1).size.width
                }
                if (width <= available) low = size else high = size - 1
            }
            (low / 4f).sp
        }
        Text(text, modifier = Modifier.offset(x = (-3).dp), style = style, fontSize = fontSize, maxLines = 1, softWrap = false,
            color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
fun HistoryDateRange(start: Long, end: Long) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val measurer = rememberTextMeasurer()
        val style = LocalTextStyle.current.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold)
        val width = with(LocalDensity.current) { maxWidth.roundToPx() }
        val wrap = remember(measurer, style, width) {
            measurer.measure("12月28日 23:59~12月28日 23:59", style, softWrap = false).size.width > width
        }
        val range = historyRange(start, end, ::historyLabel)
        val dateText = when {
            !wrap -> range
            range.substringAfter('~').contains('月') -> range.replace("~", "\n~")
            else -> range.replaceFirst(' ', '\n')
        }
        Text(dateText, style = style, color = Color(0xFF737479))
    }
}
