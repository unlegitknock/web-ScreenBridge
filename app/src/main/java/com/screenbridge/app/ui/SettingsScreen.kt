@file:OptIn(ExperimentalMaterial3Api::class)

package com.screenbridge.app.ui

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.screenbridge.app.BuildConfig
import com.screenbridge.app.core.AppState
import com.screenbridge.app.core.Prefs
import com.screenbridge.app.core.ServerStatus
import com.screenbridge.app.net.LanKind

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val ctx = LocalContext.current
    val stream by AppState.stream.collectAsStateWithLifecycle()
    val rcConnected by AppState.remoteControlConnected.collectAsStateWithLifecycle()
    val env by rememberEnv()
    var showRemoteHelp by remember { mutableStateOf(false) }

    var resolution by remember { mutableIntStateOf(Prefs.resolution) }
    var fps by remember { mutableIntStateOf(Prefs.fps) }
    var bitrate by remember { mutableIntStateOf(Prefs.bitrateMbps) }
    var codec by remember { mutableStateOf(Prefs.codec) }
    var orientation by remember { mutableStateOf(Prefs.orientation) }
    var portText by remember { mutableStateOf(Prefs.port.toString()) }
    var requireCode by remember { mutableStateOf(Prefs.requireCode) }
    var code by remember { mutableStateOf(Prefs.accessCode) }
    var keepAwake by remember { mutableStateOf(Prefs.keepAwake) }
    var touchMode by remember { mutableStateOf(Prefs.touchMode) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .widthIn(max = 720.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (stream.status != ServerStatus.STOPPED) {
                    Text(
                        "Changes apply the next time you start streaming.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                SectionCard(title = "Video quality") {
                    Label("Resolution", "Higher looks sharper but uses more battery.")
                    Choice(listOf(480 to "480p", 720 to "720p", 1080 to "1080p"), resolution) { resolution = it; Prefs.resolution = it }
                    Label("Frame rate", "60 fps is smoothest; 30 fps saves battery.")
                    Choice(listOf(15 to "15", 30 to "30", 60 to "60"), fps) { fps = it; Prefs.fps = it }
                    Label("Maximum bitrate: $bitrate Mbps", "4–6 Mbps is plenty for 720p on a hotspot.")
                    Slider(
                        value = bitrate.toFloat(),
                        onValueChange = { bitrate = it.toInt().coerceIn(1, 12) },
                        onValueChangeFinished = { Prefs.bitrateMbps = bitrate },
                        valueRange = 1f..12f,
                        steps = 10,
                    )
                    Label("Video codec", "H.264 uses the phone's hardware encoder (recommended).")
                    Choice(listOf("H264" to "H.264", "VP8" to "VP8"), codec) { codec = it; Prefs.codec = it }
                }

                SectionCard(title = "Display") {
                    Label(
                        "Phone orientation while streaming",
                        "Portrait/Landscape rotate the phone itself (apps that force an orientation keep theirs).",
                    )
                    Choice(listOf("auto" to "Automatic", "portrait" to "Portrait", "landscape" to "Landscape"), orientation) {
                        orientation = it; Prefs.orientation = it
                    }
                    if (orientation != "auto" && !env.canWriteSettings) {
                        Text(
                            "Needs the “Modify system settings” permission.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Brand.Warn,
                        )
                        FilledTonalButton(onClick = { SystemActions.openWriteSettings(ctx) }) { Text("Allow") }
                    }
                    ToggleRow(
                        "Keep phone screen on",
                        "A dark screen streams a black picture. Needs remote control switched on.",
                        keepAwake,
                    ) { keepAwake = it; Prefs.keepAwake = it }
                }

                SectionCard(title = "Touch & connection") {
                    Label("Touch mode", "Live follows your finger. Compatible sends each gesture when you lift your finger – try it if touches misbehave.")
                    Choice(listOf("live" to "Live", "compat" to "Compatible"), touchMode) { touchMode = it; Prefs.touchMode = it }
                    ToggleRow("Require access code", "Stops other people on your hotspot from viewing or controlling the phone.", requireCode) {
                        requireCode = it; Prefs.requireCode = it
                    }
                    if (requireCode) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Code: $code", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            TextButton(onClick = { Prefs.regenerateAccessCode(); code = Prefs.accessCode }) { Text("New code") }
                        }
                    }
                    OutlinedTextField(
                        value = portText,
                        onValueChange = { v ->
                            portText = v.filter { it.isDigit() }.take(5)
                            portText.toIntOrNull()?.takeIf { it in 1024..65535 }?.let { Prefs.port = it }
                        },
                        label = { Text("Server port") },
                        supportingText = { Text("1024–65535. Default 8080.") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                SectionCard(title = "Permissions") {
                    PermissionRow("Screen capture", "Asked each time you start (Android requirement)", true, null)
                    PermissionRow(
                        "Remote control (Accessibility)",
                        when {
                            rcConnected -> "On"
                            env.remoteControlEnabled -> "Enabled, connecting…"
                            else -> "Off – iPad can only watch"
                        },
                        rcConnected,
                    ) { showRemoteHelp = true }
                    PermissionRow(
                        "Keyboard input",
                        if (Build.VERSION.SDK_INT >= 33) "Built-in (Android 13+)" else "Basic (text fields only)",
                        rcConnected,
                        null,
                    )
                    PermissionRow("Notifications", if (env.notificationsAllowed) "Allowed" else "Off – stream still works", env.notificationsAllowed) {
                        SystemActions.openNotificationSettings(ctx)
                    }
                    PermissionRow(
                        "Battery: unrestricted",
                        if (env.batteryUnrestricted) "Yes" else "Recommended – stops Samsung from ending the stream",
                        env.batteryUnrestricted,
                    ) { SystemActions.requestIgnoreBatteryOptimizations(ctx) }
                    PermissionRow("Modify system settings", if (env.canWriteSettings) "Allowed" else "Only for orientation lock", env.canWriteSettings) {
                        SystemActions.openWriteSettings(ctx)
                    }
                }

                SectionCard(title = "Diagnostics") {
                    InfoRow("Server", stream.status.name.lowercase().replaceFirstChar { it.uppercase() })
                    InfoRow("Hotspot detected", if (env.hotspotDetected) "Yes" else "No")
                    if (env.lan.isEmpty()) {
                        InfoRow("Local addresses", "None found")
                    } else {
                        env.lan.forEach { a ->
                            val kind = when (a.kind) {
                                LanKind.HOTSPOT -> "Hotspot"
                                LanKind.WIFI -> "Wi-Fi"
                                LanKind.USB -> "USB"
                                LanKind.OTHER -> "Other"
                            }
                            InfoRow("$kind (${a.iface})", a.ip)
                        }
                    }
                    InfoRow("Connected browsers", "${stream.clients} (${stream.videoClients} video, ${stream.compatClients} compatible)")
                    if (stream.status == ServerStatus.RUNNING) {
                        InfoRow("Capture size", "${stream.width} × ${stream.height}")
                        InfoRow("Measured frame rate", "${stream.fps} fps")
                        InfoRow("Measured bitrate", "${stream.bitrateKbps} kbps")
                        stream.encoder?.let { InfoRow("Encoder", it) }
                    }
                    stream.error?.let { InfoRow("Last error", it) }
                    InfoRow("Device", "${Build.MANUFACTURER} ${Build.MODEL}")
                    InfoRow("Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                    InfoRow("App version", BuildConfig.VERSION_NAME)
                    HorizontalDivider()
                    Text(
                        "Self-test: while streaming, “Open on this phone” loads the page in this phone's browser to check the server works.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FilledTonalButton(
                        onClick = { stream.url?.let { SystemActions.openInBrowser(ctx, it.replace(Regex("//[^:/]+"), "//127.0.0.1")) } },
                        enabled = stream.status == ServerStatus.RUNNING,
                    ) { Text("Open on this phone") }
                }

                SectionCard(title = "About battery") {
                    Text(
                        "Streaming uses the phone's hardware video encoder, which is efficient, but the screen staying on " +
                            "and the hotspot radio use power. Lower the resolution or frame rate for longer sessions, and " +
                            "set ScreenBridge's battery usage to “Unrestricted” so One UI doesn't stop it in the background.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (showRemoteHelp) RemoteControlHelpDialog(onDismiss = { showRemoteHelp = false })
}

@Composable
private fun Label(title: String, hint: String) {
    Column {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun <T> Choice(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { i, (value, label) ->
            SegmentedButton(
                selected = value == selected,
                onClick = { onSelect(value) },
                shape = SegmentedButtonDefaults.itemShape(index = i, count = options.size),
            ) { Text(label) }
        }
    }
}

@Composable
private fun ToggleRow(title: String, hint: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun PermissionRow(title: String, status: String, ok: Boolean, onFix: (() -> Unit)?) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        StatusDot(if (ok) Brand.Good else Brand.Warn)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (onFix != null && !ok) TextButton(onClick = onFix) { Text("Fix") }
    }
}
