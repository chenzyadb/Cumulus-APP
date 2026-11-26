package cumulus.battery.stats.widgets

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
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
import cumulus.battery.stats.ui.theme.CumulusTheme
import cumulus.battery.stats.ui.theme.cumulusColor
import cumulus.battery.stats.utils.*
import java.util.TimeZone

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
    fontWeight = FontWeight.SemiBold,
    fontFeatureSettings = "tnum"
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
    loadingMessage: String? = null,
    itemSpacing: Dp = 10.dp,
    topBarAction: @Composable RowScope.() -> Unit = {},
    content: LazyListScope.() -> Unit
) {
    CumulusTheme {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Scaffold(topBar = {
                Row(
                    Modifier.padding(top = 10.dp, start = 10.dp, end = 20.dp).defaultMinSize(minHeight = 50.dp).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onBack, modifier = Modifier.size(50.dp), shape = RoundedCornerShape(10.dp)) {
                        Image(painterResource(R.drawable.arrow_back), contentDescription = "返回", modifier = Modifier.size(32.dp))
                    }
                    Text(
                        title,
                        Modifier.weight(1f).padding(start = 10.dp, end = 8.dp),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    topBarAction()
                }
            }) { padding ->
                val listState = rememberLazyListState()
                if (loadingMessage != null) {
                    Column(Modifier.fillMaxSize().padding(padding).padding(start = 20.dp, end = 20.dp, top = 20.dp)) {
                        HistoryMessage(loadingMessage)
                    }
                } else {
                    LazyColumn(
                        Modifier.fillMaxSize().padding(padding),
                        state = listState,
                        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 32.dp),
                        verticalArrangement = Arrangement.spacedBy(itemSpacing),
                        content = content
                    )
                }
            }
        }
    }
}

@Composable
fun HistoryFilterChip(enabled: Boolean, onToggle: () -> Unit) {
    val colors = cumulusColor()
    val background = if (enabled) colors.badgeBlueBg else MaterialTheme.colorScheme.surface
    val contentColor = if (enabled) colors.badgeBlueFg else MaterialTheme.colorScheme.secondary
    val border = if (enabled) null else BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary)
    Surface(
        onClick = onToggle,
        modifier = Modifier.semantics {
            role = Role.Switch
            toggleableState = ToggleableState(enabled)
            contentDescription = "过滤短时无变化记录"
        },
        shape = CircleShape,
        color = background,
        border = border
    ) {
        Text(
            text = if (enabled) "已过滤" else "全部",
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = contentColor,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
fun HistoryDayHeader(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 2.dp),
        style = HistoryDayHeaderTextStyle,
        color = MaterialTheme.colorScheme.secondary
    )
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HistorySessionRow(
    session: HistorySessionSummary,
    wallClockEncoding: Boolean,
    zone: TimeZone,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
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
                        text = historySessionTitle(
                            session.ref.kind,
                            session.firstPercentage,
                            session.lastPercentage
                        ),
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
