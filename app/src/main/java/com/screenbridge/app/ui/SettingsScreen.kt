package com.screenbridge.app.ui

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.screenbridge.app.BuildConfig
import com.screenbridge.app.core.AppState
import com.screenbridge.app.core.Prefs
import com.screenbridge.app.core.ServerStatus
import com.screenbridge.app.net.LanKind

/** Bumped whenever a setting changes so pages re-read [Prefs]. */
object UiPrefs {
    var version by mutableIntStateOf(0)
    fun changed() { version++ }
}

/** A list of options shown on its own page with a checkmark, like iOS Settings. */
class Picker(
    val title: String,
    val footer: String?,
    val options: List<Pair<String, String>>,
    val get: () -> String,
    val set: (String) -> Unit,
) {
    fun label(): String = options.firstOrNull { it.first == get() }?.second ?: get()
}

private const val IPAD = "Let iPad choose"

val Pickers: Map<String, Picker> = mapOf(
    "res" to Picker(
        "Resolution",
        "Higher resolutions look sharper and use more battery.",
        listOf("0" to IPAD, "480" to "480p", "720" to "720p", "1080" to "1080p"),
        { Prefs.resolution.toString() }, { Prefs.resolution = it.toInt() },
    ),
    "fps" to Picker(
        "Frame Rate",
        "60 fps feels smoothest. 30 fps uses less battery. Android only sends new frames when something on screen changes, so a still screen shows a low number.",
        listOf("0" to IPAD, "15" to "15 fps", "30" to "30 fps", "60" to "60 fps"),
        { Prefs.fps.toString() }, { Prefs.fps = it.toInt() },
    ),
    "mbps" to Picker(
        "Maximum Data Rate",
        "6–10 Mbps is plenty for 1080p over a hotspot. Higher values help fast motion.",
        listOf("0" to IPAD) + listOf(2, 4, 6, 8, 12, 16, 20).map { it.toString() to "$it Mbps" },
        { Prefs.bitrateMbps.toString() }, { Prefs.bitrateMbps = it.toInt() },
    ),
    "priority" to Picker(
        "When the Connection Is Busy",
        "Smoothness keeps the frame rate and lowers detail for a moment. Sharpness keeps text crisp and lowers the frame rate.",
        listOf("ipad" to IPAD, "smooth" to "Keep it smooth", "sharp" to "Keep it sharp"),
        { Prefs.priority }, { Prefs.priority = it },
    ),
    "codec" to Picker(
        "Video Format",
        "H.264 uses the phone's hardware encoder and is recommended. VP8 is a software fallback.",
        listOf("H264" to "H.264", "VP8" to "VP8"),
        { Prefs.codec }, { Prefs.codec = it },
    ),
    "orient" to Picker(
        "Phone Rotation",
        "Rotating the phone needs the “Modify system settings” permission. Apps that lock their own orientation keep it.",
        listOf("ipad" to IPAD, "portrait" to "Always portrait", "landscape" to "Always landscape", "none" to "Never rotate"),
        { Prefs.orientation }, { Prefs.orientation = it },
    ),
    "touch" to Picker(
        "Touch Mode",
        "Live follows your finger, so long presses and dragging work naturally. Compatible sends each gesture when you lift your finger – try it if touches misbehave. The iPad can override this.",
        listOf("live" to "Live", "compat" to "Compatible"),
        { Prefs.touchMode }, { Prefs.touchMode = it },
    ),
)

@Composable
fun SettingsScreen(onBack: () -> Unit, onOpenPicker: (String) -> Unit, onOpenRemote: () -> Unit) {
    val c = LocalIos.current
    val ctx = LocalContext.current
    val stream by AppState.stream.collectAsStateWithLifecycle()
    val rc by AppState.remoteControlConnected.collectAsStateWithLifecycle()
    val env by rememberEnv()
    @Suppress("UNUSED_VARIABLE") val v = UiPrefs.version // re-read prefs after changes
    var portText by remember { mutableStateOf(Prefs.port.toString()) }

    IosPage(title = "Settings", backLabel = "ScreenBridge", onBack = onBack) {
        if (stream.status != ServerStatus.STOPPED) {
            Text(
                "Changes apply the next time you start streaming.",
                style = IosType.footnote,
                color = c.secondary,
                modifier = Modifier.padding(horizontal = 32.dp),
            )
        }

        IosSection(
            header = "Quality",
            footer = "“Let iPad choose” lets the iPad set this from its own settings. Any other value is fixed here and locked on the iPad.",
        ) {
            PickerRow("res", Glyph.quality, c.tint)
            PickerRow("fps", Glyph.speed, c.orange)
            PickerRow("mbps", Glyph.gauge, c.teal)
            PickerRow("priority", Glyph.sun, c.blue)
            PickerRow("codec", Glyph.film, c.gray, divider = false)
        }

        IosSection(header = "Phone") {
            PickerRow("orient", Glyph.rotate, c.blue)
            if (Prefs.orientation != "none" && !env.canWriteSettings) {
                IosRow(
                    "Allow Rotation",
                    subtitle = "Grant “Modify system settings”",
                    titleColor = c.tint,
                    onClick = { SystemActions.openWriteSettings(ctx) },
                )
            }
            IosToggleRow(
                "Keep Screen On",
                Prefs.keepAwake,
                { Prefs.keepAwake = it; UiPrefs.changed() },
                icon = Glyph.sun,
                iconColor = c.orange,
                subtitle = "A dark screen streams black. Needs Remote Control.",
            )
            PickerRow("touch", Glyph.touch, c.tint, divider = false)
        }

        IosSection(
            header = "Sound",
            footer = "Plays the sound apps make on this phone through the iPad (when the iPad has sound turned on). " +
                "Android asks for “record audio” for this – only apps' sound is captured, never the microphone. " +
                "Some apps block capture, and calls and system sounds aren't included. The phone keeps playing sound too.",
        ) {
            IosToggleRow(
                "Share Phone Audio",
                Prefs.shareAudio,
                { Prefs.shareAudio = it; UiPrefs.changed() },
                icon = Glyph.speaker,
                iconColor = c.red,
                showDivider = Prefs.shareAudio && !env.audioAllowed,
            )
            if (Prefs.shareAudio && !env.audioAllowed) {
                IosRow(
                    "Allow Audio Capture",
                    subtitle = "You'll be asked when you tap Start Streaming",
                    titleColor = c.tint,
                    showDivider = false,
                    onClick = { SystemActions.openAppInfo(ctx) },
                )
            }
        }

        IosSection(
            header = "Security",
            footer = "The code stops other people on your hotspot from viewing or controlling this phone. It's included in the QR code.",
        ) {
            IosToggleRow("Require Access Code", Prefs.requireCode, { Prefs.requireCode = it; UiPrefs.changed() }, icon = Glyph.lock, iconColor = c.green)
            if (Prefs.requireCode) {
                IosRow("Access Code", value = Prefs.accessCode)
                IosRow("Create New Code", titleColor = c.tint, onClick = { Prefs.regenerateAccessCode(); UiPrefs.changed() })
            }
            IosRow("Port", icon = Glyph.globe, iconColor = c.gray, showDivider = false, trailing = {
                BasicTextField(
                    value = portText,
                    onValueChange = { t ->
                        portText = t.filter { it.isDigit() }.take(5)
                        portText.toIntOrNull()?.takeIf { it in 1024..65535 }?.let { Prefs.port = it }
                    },
                    singleLine = true,
                    textStyle = IosType.body.copy(color = c.secondary, textAlign = TextAlign.End),
                    cursorBrush = SolidColor(c.tint),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.width(80.dp),
                )
            })
        }

        IosSection(header = "Permissions") {
            IosRow("Screen Capture", value = "Asked at start", icon = Glyph.film, iconColor = c.tint)
            IosRow(
                "Remote Control",
                icon = Glyph.touch,
                iconColor = if (rc) c.blue else c.gray,
                value = when { rc -> "On"; env.remoteControlEnabled -> "Starting…"; else -> "Off" },
                chevron = true,
                onClick = onOpenRemote,
            )
            IosRow(
                "Audio Capture",
                icon = Glyph.speaker,
                iconColor = c.red,
                value = if (env.audioAllowed) "Allowed" else "Off",
                subtitle = "Only for playing phone sound on the iPad",
                chevron = !env.audioAllowed,
                onClick = { SystemActions.openAppInfo(ctx) },
            )
            IosRow(
                "Notifications",
                icon = Glyph.bell,
                iconColor = c.red,
                value = if (env.notificationsAllowed) "On" else "Off",
                chevron = !env.notificationsAllowed,
                onClick = { SystemActions.openNotificationSettings(ctx) },
            )
            IosRow(
                "Battery",
                icon = Glyph.battery,
                iconColor = c.green,
                value = if (env.batteryUnrestricted) "Unrestricted" else "Optimised",
                subtitle = if (env.batteryUnrestricted) null else "Set to Unrestricted so One UI doesn't stop the stream",
                chevron = !env.batteryUnrestricted,
                onClick = { SystemActions.requestIgnoreBatteryOptimizations(ctx) },
            )
            IosRow(
                "Modify System Settings",
                icon = Glyph.rotate,
                iconColor = c.blue,
                value = if (env.canWriteSettings) "Allowed" else "Off",
                subtitle = "Only needed for rotation",
                chevron = !env.canWriteSettings,
                showDivider = false,
                onClick = { SystemActions.openWriteSettings(ctx) },
            )
        }

        IosSection(
            header = "Software Update",
            footer = "Checks the GitHub repository this app was built from. Android asks you to confirm each install.",
        ) { UpdateRows() }

        IosSection(header = "Diagnostics") {
            IosRow("Server", value = stream.status.name.lowercase().replaceFirstChar { it.uppercase() })
            IosRow("Hotspot Detected", value = if (env.hotspotDetected) "Yes" else "No")
            if (env.lan.isEmpty()) {
                IosRow("Local Addresses", value = "None")
            } else {
                env.lan.forEach { a ->
                    val kind = when (a.kind) { LanKind.HOTSPOT -> "Hotspot"; LanKind.WIFI -> "Wi‑Fi"; LanKind.USB -> "USB"; LanKind.OTHER -> "Other" }
                    IosRow("$kind (${a.iface})", value = a.ip)
                }
            }
            IosRow("Browsers", value = "${stream.clients}")
            if (stream.status == ServerStatus.RUNNING) {
                IosRow("Capture Size", value = "${stream.width} × ${stream.height}")
                IosRow("Frame Rate", value = "${stream.fps} of ${stream.targetFps} fps")
                IosRow("Data Rate", value = "${stream.bitrateKbps} kbps")
                stream.encoder?.let { IosRow("Encoder", value = it) }
                stream.url?.let { url ->
                    IosRow(
                        "Open Page on This Phone",
                        titleColor = c.tint,
                        subtitle = "Checks that the server answers",
                        onClick = { SystemActions.openInBrowser(ctx, url.replace(Regex("//[^:/]+"), "//127.0.0.1")) },
                    )
                }
            }
            stream.error?.let { IosRow("Last Error", subtitle = it) }
            IosRow("Device", value = "${Build.MANUFACTURER} ${Build.MODEL}")
            IosRow("Android", value = "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            IosRow("Version", value = BuildConfig.VERSION_NAME, showDivider = false)
        }
    }
}

@Composable
private fun PickerRow(key: String, icon: androidx.compose.ui.graphics.vector.ImageVector, color: androidx.compose.ui.graphics.Color, divider: Boolean = true) {
    val p = Pickers.getValue(key)
    @Suppress("UNUSED_VARIABLE") val v = UiPrefs.version
    val nav = LocalNav.current
    IosRow(p.title, icon = icon, iconColor = color, value = p.label(), chevron = true, showDivider = divider, onClick = { nav.push("pick:$key") })
}

@Composable
fun PickerScreen(key: String, backLabel: String, onBack: () -> Unit) {
    val c = LocalIos.current
    val p = Pickers.getValue(key)
    @Suppress("UNUSED_VARIABLE") val v = UiPrefs.version
    IosPage(title = p.title, backLabel = backLabel, onBack = onBack, largeTitle = false) {
        IosSection(footer = p.footer, modifier = Modifier.padding(top = 20.dp)) {
            p.options.forEachIndexed { i, (value, label) ->
                IosRow(
                    label,
                    showDivider = i < p.options.lastIndex,
                    onClick = { p.set(value); UiPrefs.changed(); onBack() },
                    trailing = {
                        if (p.get() == value) GlyphIcon(Glyph.check, c.tint, Modifier.width(22.dp))
                    },
                )
            }
        }
    }
}

@Composable
fun RemoteControlScreen(backLabel: String, onBack: () -> Unit) {
    val c = LocalIos.current
    val ctx = LocalContext.current
    val rc by AppState.remoteControlConnected.collectAsStateWithLifecycle()
    val env by rememberEnv()
    IosPage(title = "Remote Control", backLabel = backLabel, onBack = onBack) {
        IosSection(
            footer = "Lets the iPad tap, swipe, type and press Back, Home and Recents. ScreenBridge only performs what you send from the connected iPad, and does nothing while streaming is stopped.",
        ) {
            IosRow(
                "Status",
                icon = Glyph.touch,
                iconColor = if (rc) c.blue else c.gray,
                value = when { rc -> "On"; env.remoteControlEnabled -> "Starting…"; else -> "Off" },
                showDivider = false,
                trailing = { StatusDot(if (rc) c.green else c.orange) },
            )
        }
        if (!rc) {
            IosSection(header = "Turn it on") {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("1.  Tap Open Accessibility below.", style = IosType.body, color = c.label)
                    Text("2.  Choose Installed apps › ScreenBridge remote control and switch it on.", style = IosType.body, color = c.label)
                    Text(
                        "3.  If the switch is greyed out or says “Restricted setting”: tap Open App Info, then ⋮ (top right) › Allow restricted settings, and repeat step 2.",
                        style = IosType.body,
                        color = c.label,
                    )
                }
            }
            IosSection {
                IosRow("Open Accessibility", titleColor = c.tint, onClick = { SystemActions.openRemoteControlSettings(ctx) })
                IosRow("Open App Info", titleColor = c.tint, showDivider = false, onClick = { SystemActions.openAppInfo(ctx) })
            }
        }
        IosSection(
            header = "Keyboard",
            footer = if (Build.VERSION.SDK_INT >= 33) "Typing on the iPad goes straight into the focused text field on the phone." else "Basic typing into text fields.",
        ) {
            IosRow("Typing from iPad", icon = Glyph.keyboard, iconColor = c.gray, value = if (rc) "Ready" else "Needs Remote Control", showDivider = false)
        }
    }
}
