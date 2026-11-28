package cumulus.battery.stats.widgets

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cumulus.battery.stats.R

@Composable
private fun CumulusTopBarSurface(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.background
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Top + WindowInsetsSides.Horizontal
                    )
                )
        ) {
            content()
        }
    }
}

@Composable
fun CumulusBackTopBar(
    title: String,
    onBack: () -> Unit,
    navigationIcon: (@Composable () -> Unit)? = null,
    navigationContentDescription: String = "返回",
    trailing: @Composable RowScope.() -> Unit = {}
) {
    Row(
        modifier = Modifier
            .padding(top = 10.dp, start = 10.dp, end = 12.dp)
            .defaultMinSize(minHeight = 50.dp)
            .fillMaxWidth(),
        horizontalArrangement = Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically
    ) {
        TextButton(
            onClick = onBack,
            modifier = Modifier.size(50.dp),
            shape = RoundedCornerShape(10.dp),
            contentPadding = if (navigationIcon != null) PaddingValues(0.dp) else ButtonDefaults.TextButtonContentPadding
        ) {
            if (navigationIcon != null) {
                navigationIcon()
            } else {
                Image(
                    painter = painterResource(id = R.drawable.arrow_back),
                    contentDescription = navigationContentDescription,
                    modifier = Modifier.size(32.dp)
                )
            }
        }
        Text(
            modifier = Modifier
                .weight(1f)
                .padding(start = 10.dp, end = 8.dp),
            text = title,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        trailing()
    }
}

@Composable
fun CumulusPageScaffold(
    topBar: @Composable () -> Unit,
    content: @Composable (PaddingValues) -> Unit
) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = { CumulusTopBarSurface(content = topBar) },
        content = content
    )
}

@Composable
fun CumulusScrollableContent(
    innerPadding: PaddingValues,
    horizontalPadding: Dp = 20.dp,
    topSpacing: Dp = 20.dp,
    bottomSpacing: Dp = 20.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    val layoutDirection = LocalLayoutDirection.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(
                top = innerPadding.calculateTopPadding(),
                start = innerPadding.calculateStartPadding(layoutDirection) + horizontalPadding,
                end = innerPadding.calculateEndPadding(layoutDirection) + horizontalPadding
            )
            .consumeWindowInsets(innerPadding)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.Top,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(topSpacing))
        content()
        Spacer(modifier = Modifier.height(innerPadding.calculateBottomPadding() + bottomSpacing))
    }
}

@Composable
fun CumulusScrollablePage(
    title: String,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    CumulusPageScaffold(
        topBar = {
            CumulusBackTopBar(
                title = title,
                onBack = onBack
            )
        }
    ) { innerPadding ->
        CumulusScrollableContent(
            innerPadding = innerPadding,
            content = content
        )
    }
}
