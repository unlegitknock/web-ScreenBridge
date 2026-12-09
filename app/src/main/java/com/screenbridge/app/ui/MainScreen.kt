@file:OptIn(ExperimentalMaterial3Api::class)

package com.screenbridge.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.screenbridge.app.core.AppState
import com.screenbridge.app.core.Prefs
import com.screenbridge.app.core.ServerStatus
import com.screenbridge.app.core.StreamStatus

@Composable
fun MainScreen(onStart: () -> Unit, onStop: () -> Unit, onOpenSettings: () -> Unit) {
    val ctx = LocalContext.current
    val stream by AppState.stream.collectAsStateWithLifecycle()
    val env by rememberEnv()
    val rcConnected by AppState.remoteControlConnected.collectAsStateWithLifecycle()
    var hotspotConfirmed by rememberSaveable { mutableStateOf(false) }
    var showHotspotDialog by remember { mutableStateOf(false) }
    var showRemoteHelp by remember { mutableStateOf(false) }

    val hotspotOk = env.hotspotDetected || hotspotConfirmed
    val startPressed: () -> Unit = {
        if (!hotspotOk) showHotspotDialog = true else onStart()
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)).background(Brand.gradient))
                        Spacer(Modifier.width(12.dp))
                        Text("ScreenBridge", style = MaterialTheme.typography.titleLarge)
                    }
                },
                actions = {
                    IconButton(onClick = onOpenSettings) { Icon(Icons.Filled.Settings, contentDescription = "Settings") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        BoxWithConstraints(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            val wide = maxWidth > 720.dp
            Column(
                Modifier
                    .widthIn(max = 1040.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                val left: @Composable () -> Unit = {
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        StatusHero(stream, env.hotspotDetected, hotspotConfirmed)
                        stream.error?.let { ErrorBanner(it) }
                        when (stream.status) {
                            ServerStatus.STOPPED -> GradientButton("Start streaming", onClick = startPressed)
                            ServerStatus.STARTING -> GradientButton("Starting…", onClick = {}, enabled = false)
                            ServerStatus.RUNNING -> OutlinedButton(
                                onClick = onStop,
                                modifier = Modifier.fillMaxWidth().height(64.dp),
                                shape = RoundedCornerShape(20.dp),
                            ) { Text("Stop streaming", style = MaterialTheme.typography.titleMedium, color = Brand.Bad) }
                        }
                    }
                }
                val right: @Composable () -> Unit = {
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        if (stream.status == ServerStatus.RUNNING) {
                            ConnectCard(stream)
                            ViewersCard(stream, rcConnected)
                        } else {
                            HotspotCard(env.hotspotDetected, hotspotConfirmed, onConfirm = { hotspotConfirmed = true }) {
                                SystemActions.openHotspotSettings(ctx)
                            }
                        }
                        RemoteControlCard(rcConnected, env.remoteControlEnabled) { showRemoteHelp = true }
                        if (stream.status != ServerStatus.RUNNING) HowItWorksCard()
                    }
                }
                if (wide) {
                    Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        Box(Modifier.weight(1f)) { left() }
                        Box(Modifier.weight(1f)) { right() }
                    }
                } else {
                    left()
                    right()
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (showHotspotDialog) {
        AlertDialog(
            onDismissRequest = { showHotspotDialog = false },
            icon = { Icon(Icons.Filled.Warning, contentDescription = null, tint = Brand.Warn) },
            title = { Text("Hotspot not detected") },
            text = {
                Text(
                    "ScreenBridge couldn't find your Wi-Fi hotspot. Turn it on in Settings → Connections → " +
                        "Mobile Hotspot and Tethering, then connect your iPad to it.\n\n" +
                        "If the hotspot is already on (or your iPad is on the same Wi-Fi as this phone), you can start anyway.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showHotspotDialog = false
                    hotspotConfirmed = true
                    onStart()
                }) { Text("It's on – start") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showHotspotDialog = false
                    SystemActions.openHotspotSettings(ctx)
                }) { Text("Open hotspot settings") }
            },
        )
    }

    if (showRemoteHelp) {
        RemoteControlHelpDialog(onDismiss = { showRemoteHelp = false })
    }
}

@Composable
private fun StatusHero(stream: StreamStatus, hotspotDetected: Boolean, hotspotConfirmed: Boolean) {
    val running = stream.status == ServerStatus.RUNNING
    val (title, subtitle) = when (stream.status) {
        ServerStatus.STOPPED -> "Ready to stream" to
            if (hotspotDetected || hotspotConfirmed) "Tap Start, then open the link on your iPad."
            else "Turn on your hotspot and connect your iPad to it."
        ServerStatus.STARTING -> "Starting…" to "Waiting for screen-sharing permission."
        ServerStatus.RUNNING -> when {
            stream.clients == 0 -> "Streaming" to "Waiting for your iPad to open the link…"
            stream.clients == 1 -> "Streaming" to "1 device is watching your screen."
            else -> "Streaming" to "${stream.clients} devices are watching your screen."
        }
    }
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(
                if (running) Brand.gradient
                else androidx.compose.ui.graphics.Brush.linearGradient(
                    listOf(MaterialTheme.colorScheme.surface, MaterialTheme.colorScheme.surface),
                ),
            )
            .padding(24.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(if (running) Color.White.copy(alpha = 0.2f) else MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    if (stream.status == ServerStatus.STARTING) {
                        CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                    } else {
                        Icon(
                            if (running) Icons.Filled.CheckCircle else Icons.Filled.PlayArrow,
                            contentDescription = null,
                            tint = if (running) Color.White else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(30.dp),
                        )
                    }
                }
                Spacer(Modifier.width(16.dp))
                Column {
                    Text(
                        title,
                        style = MaterialTheme.typography.headlineSmall,
                        color = if (running) Color.White else MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (running) Color.White.copy(alpha = 0.9f) else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (running) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatTile("Picture", if (stream.height > 0) "${minOf(stream.width, stream.height)}p" else "–", Modifier.weight(1f), onDark = true)
                    StatTile("Frames/sec", if (stream.clients > 0) "${stream.fps}" else "–", Modifier.weight(1f), onDark = true)
                    StatTile("Data rate", if (stream.bitrateKbps > 0) "%.1f Mbps".format(stream.bitrateKbps / 1000f) else "–", Modifier.weight(1f), onDark = true)
                }
            }
        }
    }
}

@Composable
private fun ErrorBanner(message: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.error.copy(alpha = 0.12f))
            .padding(16.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(Icons.Filled.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error)
        Spacer(Modifier.width(12.dp))
        Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun ConnectCard(stream: StreamStatus) {
    val ctx = LocalContext.current
    SectionCard(title = "Open on your iPad") {
        val url = stream.url
        if (url == null) {
            Text(
                "No local network found. Turn on your hotspot (or join the same Wi-Fi as your iPad). " +
                    "The address appears here automatically.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Text(
                "Scan with the iPad camera, or type this address into Safari:",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                QrCode(url, Modifier.widthIn(max = 240.dp).fillMaxWidth(0.7f))
            }
            SelectionContainer {
                Text(
                    url.substringBefore('?'),
                    style = MaterialTheme.typography.titleLarge,
                    fontFamily = FontFamily.Monospace,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (Prefs.requireCode) {
                Text(
                    "Access code: ${Prefs.accessCode}",
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "Included in the QR code and copied link. Only needed if you type the address.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledTonalButton(onClick = { SystemActions.copy(ctx, "ScreenBridge link", url) }, modifier = Modifier.weight(1f).height(52.dp)) {
                    Text("Copy link")
                }
                FilledTonalButton(onClick = { SystemActions.share(ctx, url) }, modifier = Modifier.weight(1f).height(52.dp)) {
                    Text("Share")
                }
            }
        }
    }
}

@Composable
private fun ViewersCard(stream: StreamStatus, rcConnected: Boolean) {
    SectionCard(title = "Connection") {
        val (text, color) = when {
            stream.clients == 0 -> "No device connected yet" to Brand.Warn
            stream.compatClients > 0 && stream.videoClients == 0 -> "Connected · compatibility mode" to Brand.Good
            else -> "Connected · smooth video" to Brand.Good
        }
        StatusPill(text, color)
        InfoRow("Devices connected", "${stream.clients}")
        InfoRow("Remote control", if (rcConnected) "On" else "Off (view only)")
        if (stream.clients == 0) {
            Text(
                "Make sure the iPad is connected to this phone's hotspot, then open the link in Safari.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun HotspotCard(detected: Boolean, confirmed: Boolean, onConfirm: () -> Unit, onOpenSettings: () -> Unit) {
    SectionCard(title = "Wi-Fi hotspot") {
        when {
            detected -> StatusPill("Hotspot is on", Brand.Good)
            confirmed -> StatusPill("You confirmed the hotspot is on", Brand.Good)
            else -> StatusPill("Hotspot looks off", Brand.Warn)
        }
        Text(
            if (detected) "Connect your iPad to this phone's hotspot in iPad Settings → Wi-Fi."
            else "Turn on Mobile Hotspot, then connect your iPad to it. Nothing is sent over mobile data – " +
                "video stays between your phone and iPad.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!detected) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledTonalButton(onClick = onOpenSettings, modifier = Modifier.weight(1f).height(52.dp)) { Text("Open settings") }
                if (!confirmed) {
                    OutlinedButton(onClick = onConfirm, modifier = Modifier.weight(1f).height(52.dp)) { Text("It's on") }
                }
            }
        }
    }
}

@Composable
private fun RemoteControlCard(connected: Boolean, enabledInSettings: Boolean, onHelp: () -> Unit) {
    SectionCard(title = "Remote control") {
        when {
            connected -> StatusPill("On – your iPad can tap, swipe and type", Brand.Good)
            enabledInSettings -> StatusPill("Switching on…", Brand.Warn)
            else -> StatusPill("Off – view only", Brand.Warn)
        }
        if (!connected) {
            Text(
                "To control the phone from your iPad, switch on “ScreenBridge remote control” in Accessibility settings. " +
                    "This is a one-time step.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FilledTonalButton(onClick = onHelp, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Turn on remote control") }
        }
    }
}

@Composable
private fun HowItWorksCard() {
    SectionCard(title = "How to connect") {
        NumberedStep(1, "Turn on this phone's Mobile Hotspot.")
        NumberedStep(2, "On your iPad, join the hotspot in Settings → Wi-Fi.")
        NumberedStep(3, "Come back to ScreenBridge.")
        NumberedStep(4, "Tap Start streaming and choose “Share entire screen”.")
        NumberedStep(5, "Open the link (or scan the QR code) in Safari on the iPad.")
    }
}

@Composable
fun RemoteControlHelpDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Filled.Info, contentDescription = null) },
        title = { Text("Turn on remote control") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                NumberedStep(1, "Tap “Open Accessibility”. Go to Installed apps → ScreenBridge remote control and switch it on.")
                NumberedStep(
                    2,
                    "If it's greyed out or says “Restricted setting”: tap “Open App info”, then the ⋮ menu (top right) → " +
                        "“Allow restricted settings”, confirm, and repeat step 1.",
                )
                Text(
                    "Android shows a strong warning because this permission can control the phone. ScreenBridge only " +
                        "performs the taps and typing you send from your connected iPad, and nothing when streaming is off.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onDismiss(); SystemActions.openRemoteControlSettings(ctx) }) { Text("Open Accessibility") }
        },
        dismissButton = {
            TextButton(onClick = { SystemActions.openAppInfo(ctx) }) { Text("Open App info") }
        },
    )
}
