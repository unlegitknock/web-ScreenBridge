package com.screenbridge.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

// ---------------------------------------------------------------------------------------------
// Design tokens – iOS system colours (light / dark), tinted with systemIndigo to match the icon.
// ---------------------------------------------------------------------------------------------

data class IosColors(
    val background: Color,      // systemGroupedBackground
    val cell: Color,            // secondarySystemGroupedBackground
    val cellPressed: Color,
    val fill: Color,            // tertiarySystemFill
    val label: Color,
    val secondary: Color,       // secondaryLabel
    val tertiary: Color,
    val separator: Color,
    val tint: Color,
    val green: Color,
    val orange: Color,
    val red: Color,
    val teal: Color,
    val blue: Color,
    val gray: Color,
    val dark: Boolean,
)

private val LightIos = IosColors(
    background = Color(0xFFF2F2F7), cell = Color.White, cellPressed = Color(0xFFD1D1D6),
    fill = Color(0x1F767680), label = Color.Black, secondary = Color(0x993C3C43), tertiary = Color(0x4D3C3C43),
    separator = Color(0x4A3C3C43), tint = Color(0xFF5856D6), green = Color(0xFF34C759), orange = Color(0xFFFF9500),
    red = Color(0xFFFF3B30), teal = Color(0xFF30B0C7), blue = Color(0xFF007AFF), gray = Color(0xFF8E8E93), dark = false,
)

private val DarkIos = IosColors(
    background = Color.Black, cell = Color(0xFF1C1C1E), cellPressed = Color(0xFF3A3A3C),
    fill = Color(0x3D767680), label = Color.White, secondary = Color(0x99EBEBF5), tertiary = Color(0x4DEBEBF5),
    separator = Color(0xA6545458), tint = Color(0xFF5E5CE6), green = Color(0xFF30D158), orange = Color(0xFFFF9F0A),
    red = Color(0xFFFF453A), teal = Color(0xFF40C8E0), blue = Color(0xFF0A84FF), gray = Color(0xFF8E8E93), dark = true,
)

val LocalIos = staticCompositionLocalOf { LightIos }

/** iOS text styles (Dynamic Type "Large" sizes). */
object IosType {
    val largeTitle = TextStyle(fontSize = 34.sp, lineHeight = 41.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.2.sp)
    val title2 = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold)
    val title3 = TextStyle(fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.SemiBold)
    val headline = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
    val body = TextStyle(fontSize = 17.sp, lineHeight = 22.sp)
    val callout = TextStyle(fontSize = 16.sp, lineHeight = 21.sp)
    val subhead = TextStyle(fontSize = 15.sp, lineHeight = 20.sp)
    val footnote = TextStyle(fontSize = 13.sp, lineHeight = 18.sp)
    val caption = TextStyle(fontSize = 12.sp, lineHeight = 16.sp)
}

@Composable
fun ScreenBridgeTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val c = if (dark) DarkIos else LightIos
    // Material is only used for a few primitives (Text/Icon/TextField); colours come from IosColors.
    val scheme = if (dark) {
        darkColorScheme(primary = c.tint, background = c.background, surface = c.cell, onSurface = c.label, onBackground = c.label)
    } else {
        lightColorScheme(primary = c.tint, background = c.background, surface = c.cell, onSurface = c.label, onBackground = c.label)
    }
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(LocalIos provides c, LocalContentColor provides c.label, content = content)
    }
}

// ---------------------------------------------------------------------------------------------
// Glyphs – one stroke icon set, shared in spirit with the iPad web app (24×24, 1.9 stroke).
// ---------------------------------------------------------------------------------------------

object Glyph {
    private fun icon(name: String, vararg strokes: String, fill: String? = null): ImageVector {
        val b = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        for (d in strokes) {
            b.addPath(
                pathData = addPathNodes(d),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        if (fill != null) b.addPath(pathData = addPathNodes(fill), fill = SolidColor(Color.Black))
        return b.build()
    }

    val hotspot = icon(
        "hotspot",
        "M8.6 15.4a4.8 4.8 0 0 1 0-6.8", "M15.4 8.6a4.8 4.8 0 0 1 0 6.8",
        "M5.6 18.4a9 9 0 0 1 0-12.8", "M18.4 5.6a9 9 0 0 1 0 12.8",
        fill = "M12 10.5a1.5 1.5 0 1 1 0 3a1.5 1.5 0 1 1 0-3z",
    )
    val touch = icon("touch", "M9 12V5.5a1.6 1.6 0 0 1 3.2 0V11", "M12.2 10.5a1.6 1.6 0 0 1 3.2 0v1", "M15.4 11.5a1.6 1.6 0 0 1 3.2 0v3a6.5 6.5 0 0 1-6.5 6.5h-.6a6.5 6.5 0 0 1-5.1-2.5L3.8 15.4a1.7 1.7 0 0 1 2.6-2.2L9 15.5")
    val quality = icon("quality", "M4 7h9", "M17 7h3", "M4 17h3", "M11 17h9", "M15 5v4", "M9 15v4")
    val rotate = icon("rotate", "M9 3.5h4a2 2 0 0 1 2 2v13a2 2 0 0 1-2 2H9a2 2 0 0 1-2-2v-13a2 2 0 0 1 2-2z", "M18.6 8a6.5 6.5 0 0 1 0 8", "M16.6 15.6l2 .5.6-2")
    val sun = icon("sun", "M12 8.2a3.8 3.8 0 1 1 0 7.6a3.8 3.8 0 1 1 0-7.6z", "M12 2.5v2", "M12 19.5v2", "M2.5 12h2", "M19.5 12h2", "M5.3 5.3l1.4 1.4", "M17.3 17.3l1.4 1.4", "M5.3 18.7l1.4-1.4", "M17.3 6.7l1.4-1.4")
    val battery = icon("battery", "M4.5 8h12a1.5 1.5 0 0 1 1.5 1.5v5a1.5 1.5 0 0 1-1.5 1.5h-12A1.5 1.5 0 0 1 3 14.5v-5A1.5 1.5 0 0 1 4.5 8z", "M21 11v2", "M6.5 11v2", "M9.5 11v2", "M12.5 11v2")
    val lock = icon("lock", "M7.5 11V8a4.5 4.5 0 0 1 9 0v3", "M6.5 11h11a1 1 0 0 1 1 1v7a1 1 0 0 1-1 1h-11a1 1 0 0 1-1-1v-7a1 1 0 0 1 1-1z")
    val globe = icon("globe", "M12 3a9 9 0 1 1 0 18a9 9 0 1 1 0-18z", "M3 12h18", "M12 3c2.4 2.5 3.5 5.5 3.5 9s-1.1 6.5-3.5 9", "M12 3c-2.4 2.5-3.5 5.5-3.5 9s1.1 6.5 3.5 9")
    val bell = icon("bell", "M6.5 16v-5a5.5 5.5 0 0 1 11 0v5l1.5 2H5z", "M10 20.5a2 2 0 0 0 4 0")
    val gauge = icon("gauge", "M4 16a8 8 0 1 1 16 0", "M12 16l4-5")
    val film = icon("film", "M5 4.5h14a1 1 0 0 1 1 1v13a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1v-13a1 1 0 0 1 1-1z", "M8 4.5v15", "M16 4.5v15", "M4 9.5h4", "M4 14.5h4", "M16 9.5h4", "M16 14.5h4")
    val speed = icon("speed", "M13 3 5 13.5h6L10 21l8-10.5h-6z")
    val chevron = icon("chevron", "M9.5 5.5 16 12l-6.5 6.5")
    val back = icon("back", "M15 4.5 7.5 12l7.5 7.5")
    val check = icon("check", "M5 12.5l4.5 4.5L19 7.5")
    val copy = icon("copy", "M9 9h10v10H9z", "M5 15V5h10")
    val share = icon("share", "M12 3.5v11", "M8 7.5l4-4 4 4", "M5.5 11.5v7.5a1 1 0 0 0 1 1h11a1 1 0 0 0 1-1v-7.5")
    val keyboard = icon("keyboard", "M4 6.5h16a1.5 1.5 0 0 1 1.5 1.5v8a1.5 1.5 0 0 1-1.5 1.5H4A1.5 1.5 0 0 1 2.5 16V8A1.5 1.5 0 0 1 4 6.5z", "M6.5 10.5h.01", "M10 10.5h.01", "M14 10.5h.01", "M17.5 10.5h.01", "M7.5 14h9")
    val info = icon("info", "M12 3a9 9 0 1 1 0 18a9 9 0 1 1 0-18z", "M12 11v5.5", "M12 7.7h.01")
    val warning = icon("warning", "M12 4 21 19.5H3z", "M12 10v4", "M12 16.9h.01")
    val gear = icon("gear", "M12 9a3 3 0 1 1 0 6a3 3 0 1 1 0-6z", "M19.4 15a1.6 1.6 0 0 0 .3 1.8l.1.1a2 2 0 1 1-2.8 2.8l-.1-.1a1.6 1.6 0 0 0-2.7 1.1v.2a2 2 0 1 1-4 0v-.1a1.6 1.6 0 0 0-2.8-1.1l-.1.1a2 2 0 1 1-2.8-2.8l.1-.1A1.6 1.6 0 0 0 3.5 14H3.3a2 2 0 1 1 0-4h.1a1.6 1.6 0 0 0 1.1-2.8l-.1-.1a2 2 0 1 1 2.8-2.8l.1.1A1.6 1.6 0 0 0 10 3.5v-.2a2 2 0 1 1 4 0v.1a1.6 1.6 0 0 0 2.8 1.1l.1-.1a2 2 0 1 1 2.8 2.8l-.1.1a1.6 1.6 0 0 0 1 2.7h.1a2 2 0 1 1 0 4h-.1a1.6 1.6 0 0 0-1.2.9z")
    val speaker = icon("speaker", "M4 9.5h3l4.5-4v13L7 14.5H4z", "M15.5 9a4 4 0 0 1 0 6", "M18 6.5a7.5 7.5 0 0 1 0 11")
    val play = icon("play", fill = "M8 5.2v13.6a.8.8 0 0 0 1.2.7l10.5-6.8a.8.8 0 0 0 0-1.4L9.2 4.5A.8.8 0 0 0 8 5.2z")
}

@Composable
fun GlyphIcon(v: ImageVector, tint: Color, modifier: Modifier = Modifier.size(22.dp)) {
    Icon(v, contentDescription = null, tint = tint, modifier = modifier)
}

// ---------------------------------------------------------------------------------------------
// Grouped inset list
// ---------------------------------------------------------------------------------------------

@Composable
fun IosSection(
    header: String? = null,
    footer: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = LocalIos.current
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        if (header != null) {
            Text(header, style = IosType.footnote, color = c.secondary, modifier = Modifier.padding(start = 16.dp, bottom = 7.dp))
        }
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.cell),
            content = content,
        )
        if (footer != null) {
            Text(footer, style = IosType.footnote, color = c.secondary, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 7.dp))
        }
    }
}

/** Coloured rounded-square icon, as in iOS Settings. */
@Composable
fun IconTile(v: ImageVector, color: Color) {
    Box(Modifier.size(29.dp).clip(RoundedCornerShape(7.dp)).background(color), contentAlignment = Alignment.Center) {
        GlyphIcon(v, Color.White, Modifier.size(19.dp))
    }
}

@Composable
fun IosRow(
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    iconColor: Color = LocalIos.current.tint,
    value: String? = null,
    subtitle: String? = null,
    titleColor: Color = LocalIos.current.label,
    chevron: Boolean = false,
    showDivider: Boolean = true,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val c = LocalIos.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Column(
        modifier
            .fillMaxWidth()
            .background(if (pressed && onClick != null) c.cellPressed else Color.Transparent)
            .let { if (onClick != null) it.clickable(interaction, null, onClick = onClick) else it },
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                IconTile(icon, iconColor)
                Spacer(Modifier.width(14.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = IosType.body, color = titleColor)
                if (subtitle != null) Text(subtitle, style = IosType.footnote, color = c.secondary)
            }
            if (value != null) {
                Spacer(Modifier.width(10.dp))
                Text(value, style = IosType.body, color = c.secondary, textAlign = TextAlign.End)
            }
            if (trailing != null) {
                Spacer(Modifier.width(10.dp))
                trailing()
            }
            if (chevron) {
                Spacer(Modifier.width(6.dp))
                GlyphIcon(Glyph.chevron, c.tertiary, Modifier.size(16.dp))
            }
        }
        if (showDivider) {
            Box(
                Modifier
                    .padding(start = if (icon != null) 59.dp else 16.dp)
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .background(c.separator),
            )
        }
    }
}

/** UISwitch look-alike. */
@Composable
fun IosSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit, enabled: Boolean = true) {
    val c = LocalIos.current
    val track by animateColorAsState(if (checked) c.green else c.fill, tween(180), label = "track")
    val x by animateDpAsState(if (checked) 22.dp else 2.dp, tween(180), label = "thumb")
    Box(
        Modifier
            .size(51.dp, 31.dp)
            .clip(RoundedCornerShape(50))
            .background(track)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange),
    ) {
        Box(
            Modifier
                .offset(x = x, y = 2.dp)
                .size(27.dp)
                .shadow(2.dp, CircleShape)
                .clip(CircleShape)
                .background(Color.White),
        )
    }
}

@Composable
fun IosToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    icon: ImageVector? = null,
    iconColor: Color = LocalIos.current.tint,
    subtitle: String? = null,
    showDivider: Boolean = true,
) {
    IosRow(title, icon = icon, iconColor = iconColor, subtitle = subtitle, showDivider = showDivider, trailing = {
        IosSwitch(checked, onCheckedChange)
    })
}

/** Big filled button (iOS "large" bordered-prominent). */
@Composable
fun IosFilledButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = LocalIos.current.tint, enabled: Boolean = true) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Box(
        modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (enabled) color.copy(alpha = if (pressed) 0.75f else 1f) else LocalIos.current.fill)
            .clickable(interaction, null, enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = IosType.headline, color = if (enabled) Color.White else LocalIos.current.tertiary)
    }
}

/** Tinted plain button with optional icon (used in pairs). */
@Composable
fun IosTintedButton(text: String, icon: ImageVector?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalIos.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Row(
        modifier
            .height(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(c.tint.copy(alpha = if (pressed) 0.24f else 0.13f))
            .clickable(interaction, null, onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            GlyphIcon(icon, c.tint, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = IosType.headline.copy(fontSize = 16.sp), color = c.tint)
    }
}

fun alertButton(label: String, preferred: Boolean = false, action: () -> Unit): Triple<String, Boolean, () -> Unit> =
    Triple(label, preferred, action)

/** UIAlertController-style alert. Buttons are (label, isPreferred, action). */
@Composable
fun IosAlert(
    title: String,
    message: String,
    buttons: List<Triple<String, Boolean, () -> Unit>>,
    onDismiss: () -> Unit,
) {
    val c = LocalIos.current
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .width(290.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(if (c.dark) Color(0xFF2C2C2E) else Color(0xFFF8F8F8)),
        ) {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(title, style = IosType.headline, color = c.label, textAlign = TextAlign.Center)
                Spacer(Modifier.height(4.dp))
                Text(message, style = IosType.footnote, color = c.label, textAlign = TextAlign.Center)
            }
            buttons.forEach { (label, preferred, action) ->
                Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.separator))
                Box(
                    Modifier.fillMaxWidth().height(46.dp).clickable { action() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        style = if (preferred) IosType.headline else IosType.body,
                        color = c.blue,
                    )
                }
            }
        }
    }
}

/** The access code, shown as six large digit tiles – the same tiles the iPad asks you to fill. */
@Composable
fun CodeTiles(code: String, modifier: Modifier = Modifier) {
    val c = LocalIos.current
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        code.forEachIndexed { i, ch ->
            if (i == 3) Spacer(Modifier.width(6.dp))
            Box(
                Modifier.size(42.dp, 54.dp).clip(RoundedCornerShape(10.dp)).background(c.fill),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    ch.toString(),
                    style = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                    color = c.label,
                )
            }
        }
    }
}

/** QR code drawn as vector cells: always sharp, no bitmap. */
@Composable
fun QrCode(text: String, modifier: Modifier = Modifier) {
    val matrix: BitMatrix? = remember(text) {
        try {
            QRCodeWriter().encode(
                text, BarcodeFormat.QR_CODE, 0, 0,
                mapOf(EncodeHintType.MARGIN to 1, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M),
            )
        } catch (_: Exception) {
            null
        }
    }
    Box(
        modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .padding(8.dp),
    ) {
        if (matrix != null) {
            Canvas(Modifier.fillMaxWidth().aspectRatio(1f)) {
                val n = matrix.width
                val cell = size.minDimension / n
                for (y in 0 until n) for (x in 0 until n) {
                    if (matrix.get(x, y)) {
                        drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.6f, cell + 0.6f))
                    }
                }
            }
        }
    }
}

@Composable
fun StatusDot(color: Color) {
    Box(Modifier.size(9.dp).clip(CircleShape).background(color))
}
