package cumulus.battery.stats.widgets

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

private fun strokeIcon(
    name: String,
    strokeWidth: Float = 1.8f,
    block: PathBuilder.() -> Unit
): ImageVector = ImageVector.Builder(
    name = name,
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f
).apply {
    path(
        stroke = SolidColor(Color.Black),
        strokeLineWidth = strokeWidth,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
        pathBuilder = block
    )
}.build()

internal val HistoryFilterIcon: ImageVector by lazy {
    strokeIcon("HistoryFilter") {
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
}

internal val HistoryCloseIcon: ImageVector by lazy {
    strokeIcon("HistoryClose", strokeWidth = 2f) {
        moveTo(6f, 6f)
        lineTo(18f, 18f)
        moveTo(18f, 6f)
        lineTo(6f, 18f)
    }
}

internal val HistoryDeleteIcon: ImageVector by lazy {
    strokeIcon("HistoryDelete") {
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
}

internal val HistorySelectAllIcon: ImageVector by lazy {
    strokeIcon("HistorySelectAll") {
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
}

internal val HistoryCheckIcon: ImageVector by lazy {
    strokeIcon("HistoryCheck", strokeWidth = 2.2f) {
        moveTo(5.5f, 12.5f)
        lineTo(10f, 17f)
        lineTo(18.5f, 7.5f)
    }
}
