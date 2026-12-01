package cumulus.battery.stats.widgets

import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cumulus.battery.stats.ui.theme.cumulusColor
import cumulus.battery.stats.utils.SessionKind
import cumulus.battery.stats.utils.historyRange
import cumulus.battery.stats.utils.historyTime
import kotlinx.coroutines.delay
import java.util.TimeZone

internal val HistoryMetricTextBase = TextStyle(
    letterSpacing = 0.sp,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.None
    )
)

internal enum class HistoryBadgeSize(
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

internal fun historyLabel(timestamp: Long, pattern: String = "MM-dd HH:mm", usesUtcTime: Boolean = false): String =
    historyTime(timestamp, !usesUtcTime && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P,
        TimeZone.getDefault(), pattern)

@Composable
internal fun HistoryPage(
    title: String,
    onBack: () -> Unit,
    navigationIcon: (@Composable () -> Unit)? = null,
    itemSpacing: Dp = 10.dp,
    trailingEndPadding: Dp = 20.dp,
    topBarAction: @Composable RowScope.() -> Unit = {},
    beforeList: @Composable () -> Unit = {},
    content: LazyListScope.() -> Unit
) {
    CumulusPageScaffold(
        topBar = {
            if (navigationIcon != null) {
                CumulusBackTopBar(
                    title = title,
                    onBack = onBack,
                    navigationIcon = navigationIcon,
                    trailingEndPadding = trailingEndPadding,
                    trailing = topBarAction
                )
            } else {
                CumulusBackTopBar(
                    title = title,
                    onBack = onBack,
                    trailingEndPadding = trailingEndPadding,
                    trailing = topBarAction
                )
            }
        }
    ) { padding ->
        val layoutDirection = LocalLayoutDirection.current
        val listState = rememberLazyListState()
        Column(
            Modifier.fillMaxSize()
                .padding(top = padding.calculateTopPadding())
                .consumeWindowInsets(padding)
        ) {
            beforeList()
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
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
internal fun historyReadHint(loading: Boolean): Boolean {
    val show = remember(loading) { mutableStateOf(false) }
    LaunchedEffect(loading) {
        if (loading) {
            delay(250)
            show.value = true
        }
    }
    return show.value
}

@Composable
internal fun HistoryRefreshMessage(onRetry: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("历史记录更新失败", color = MaterialTheme.colorScheme.secondary, fontSize = 14.sp)
        TextButton(onClick = onRetry) { Text("重试", color = cumulusColor().blue) }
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
internal fun HistoryLevelBadge(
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
internal fun HistoryDetailHeader(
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
            modifier = Modifier.offset(x = (-2).dp),
            size = HistoryBadgeSize.PROMINENT
        )
    }
}

@Composable
internal fun HistoryCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(10.dp))
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        content = content
    )
}

@Composable
internal fun HistoryMessage(text: String, action: String? = null, onAction: () -> Unit = {}) {
    HistoryCard {
        Text(text, fontSize = 14.sp, color = MaterialTheme.colorScheme.secondary)
        if (action != null) TextButton(onClick = onAction) { Text(action, color = cumulusColor().blue) }
    }
}

@Composable
internal fun HistorySectionTitle(text: String) {
    Text(
        text,
        Modifier.padding(start = 20.dp, top = 10.dp, bottom = 4.dp),
        fontSize = 14.sp,
        color = cumulusColor().purple,
        fontWeight = FontWeight.Bold
    )
}

@Composable
internal fun HistoryHeadline(text: String) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val measurer = rememberTextMeasurer()
        val style = LocalTextStyle.current.copy(fontWeight = FontWeight.Bold)
        val available = with(LocalDensity.current) { maxWidth.roundToPx() }
        val fontSize = remember(measurer, style, available) {
            val widestPercentage = (0..100).maxBy { percentage ->
                measurer.measure(
                    "$percentage%",
                    style.copy(fontSize = 40.sp),
                    softWrap = false,
                    maxLines = 1
                ).size.width
            }
            val samples = listOf(
                "充入了$widestPercentage%的电量",
                "使用了$widestPercentage%的电量",
                "电量回落了$widestPercentage%",
                "电量回升了$widestPercentage%"
            )
            var low = 4
            var high = 160
            while (low < high) {
                val size = (low + high + 1) / 2
                val width = samples.maxOf { sample ->
                    measurer.measure(
                        sample + "电",
                        style.copy(fontSize = (size / 4f).sp),
                        softWrap = false,
                        maxLines = 1
                    ).size.width
                }
                if (width <= available) low = size else high = size - 1
            }
            (low / 4f).sp
        }
        Text(
            text,
            modifier = Modifier.offset(x = (-3).dp),
            style = style,
            fontSize = fontSize,
            maxLines = 1,
            softWrap = false,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
internal fun HistoryDateRange(start: Long, end: Long, usesUtcTime: Boolean) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val measurer = rememberTextMeasurer()
        val style = LocalTextStyle.current.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold)
        val width = with(LocalDensity.current) { maxWidth.roundToPx() }
        val wrap = remember(measurer, style, width) {
            measurer.measure("12月28日 23:59~12月28日 23:59", style, softWrap = false).size.width > width
        }
        val range = historyRange(start, end) { timestamp, pattern -> historyLabel(timestamp, pattern, usesUtcTime) }
        val dateText = when {
            !wrap -> range
            range.substringAfter('~').contains('月') -> range.replace("~", "\n~")
            else -> range.replaceFirst(' ', '\n')
        }
        Text(dateText, style = style, color = Color(0xFF737479))
    }
}
