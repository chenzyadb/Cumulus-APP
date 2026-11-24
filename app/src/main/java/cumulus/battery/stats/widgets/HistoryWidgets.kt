package cumulus.battery.stats.widgets

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cumulus.battery.stats.R
import cumulus.battery.stats.ui.theme.CumulusTheme
import cumulus.battery.stats.ui.theme.cumulusColor
import cumulus.battery.stats.utils.*
import java.util.TimeZone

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
                    Modifier.padding(top = 10.dp, start = 10.dp, end = 20.dp).height(50.dp).fillMaxWidth(),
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
    val dark = isSystemInDarkTheme()
    val background = when {
        enabled && dark -> Color(0xFF203B60)
        enabled -> Color(0xFFE7F1FF)
        else -> MaterialTheme.colorScheme.surface
    }
    val contentColor = when {
        enabled && dark -> Color(0xFF81B5FF)
        enabled -> cumulusColor().blue
        else -> MaterialTheme.colorScheme.secondary
    }
    val border = if (enabled) null else BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary)
    Surface(
        onClick = onToggle,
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
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.secondary
    )
}

@Composable
fun HistoryLevelBadge(
    kind: SessionKind,
    firstPercentage: Int,
    lastPercentage: Int,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val dark = isSystemInDarkTheme()
    val (background, contentColor) = when (kind) {
        SessionKind.CHARGING -> if (dark) {
            Color(0xFF193826) to Color(0xFF6DD595)
        } else {
            Color(0xFFE7F6EC) to Color(0xFF1E7E45)
        }
        SessionKind.DISCHARGING -> if (dark) {
            Color(0xFF203B60) to Color(0xFF81B5FF)
        } else {
            Color(0xFFE7F1FF) to cumulusColor().blue
        }
    }
    val text = buildAnnotatedString {
        append("${firstPercentage}% ")
        withStyle(SpanStyle(baselineShift = BaselineShift(0.22f))) {
            append("→")
        }
        append(" ${lastPercentage}%")
    }
    Text(
        text = text,
        modifier = modifier
            .background(background, CircleShape)
            .padding(
                horizontal = if (compact) 8.dp else 10.dp,
                vertical = if (compact) 2.dp else 3.dp
            ),
        fontSize = if (compact) 12.sp else 14.sp,
        fontWeight = FontWeight.Bold,
        color = contentColor,
        maxLines = 1,
        softWrap = false
    )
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
