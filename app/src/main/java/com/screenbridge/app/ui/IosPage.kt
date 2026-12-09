package com.screenbridge.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

/**
 * A UINavigationController-style page: large title that collapses into a centred inline title
 * as you scroll, an optional "‹ Back" button and a trailing bar item.
 */
@Composable
fun IosPage(
    title: String,
    backLabel: String? = null,
    onBack: (() -> Unit)? = null,
    largeTitle: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = LocalIos.current
    val scroll = rememberScrollState()
    val threshold = with(LocalDensity.current) { 40.dp.toPx() }
    val scrolled = scroll.value > 0
    val showInline = !largeTitle || scroll.value > threshold
    val barBg = if (scrolled) (if (c.dark) Color(0xF0161618) else Color(0xF2F9F9F9)) else c.background

    Column(Modifier.fillMaxSize().background(c.background)) {
        Box(Modifier.fillMaxWidth().background(barBg).statusBarsPadding().height(44.dp)) {
            if (onBack != null) {
                Row(
                    Modifier
                        .align(Alignment.CenterStart)
                        .clickable(onClick = onBack)
                        .padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GlyphIcon(Glyph.back, c.tint, Modifier.size(24.dp))
                    if (backLabel != null) Text(backLabel, style = IosType.body, color = c.tint)
                }
            }
            if (showInline) {
                Text(title, style = IosType.headline, color = c.label, modifier = Modifier.align(Alignment.Center))
            }
            if (trailing != null) {
                Box(Modifier.align(Alignment.CenterEnd).padding(end = 8.dp)) { trailing() }
            }
        }
        if (scrolled) Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.separator))

        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 680.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(28.dp)) {
                if (largeTitle) {
                    Text(
                        title,
                        style = IosType.largeTitle,
                        color = c.label,
                        modifier = Modifier.padding(start = 20.dp, top = 2.dp),
                    )
                }
                content()
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

/** Plain text bar button (e.g. "Settings"). */
@Composable
fun BarButton(text: String, onClick: () -> Unit) {
    Text(
        text,
        style = IosType.body,
        color = LocalIos.current.tint,
        modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp),
    )
}
