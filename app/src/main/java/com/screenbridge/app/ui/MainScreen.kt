package com.screenbridge.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.screenbridge.app.core.AppState
import com.screenbridge.app.core.Prefs
import com.screenbridge.app.core.ServerStatus
import com.screenbridge.app.core.StreamStatus

@Composable
fun MainScreen(
    onStart: () -> Unit,
    onStop: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenRemote: () -> Unit,
) {
    val c = LocalIos.current
    val ctx = LocalContext.current
    val stream by AppState.stream.collectAsStateWithLifecycle()
    val rc by AppState.remoteControlConnected.collectAsStateWithLifecycle()
    val env by rememberEnv()
    var hotspotConfirmed by rememberSaveable { mutableStateOf(false) }
    var askHotspot by remember { mutableStateOf(false) }
    val hotspotOk = env.hotspotDetected || hotspotConfirmed
    val running = stream.status == ServerStatus.RUNNING

    AutoUpdateCheck()
    IosPage(title = "ScreenBridge", trailing = { BarButton("Settings", onOpenSettings) }) {
        stream.error?.let { ErrorCard(it) }
        UpdateCard()

        // ---- hero: status + primary action
        IosSection {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                StatusOrb(stream.status, stream.clients > 0)
                Spacer(Modifier.height(16.dp))
                val (title, subtitle) = heroText(stream, hotspotOk)
                Text(title, style = IosType.title2, color = c.label, textAlign = TextAlign.Center)
                Spacer(Modifier.height(4.dp))
                Text(subtitle, style = IosType.subhead, color = c.secondary, textAlign = TextAlign.Center)
                if (!running) {
                    Spacer(Modifier.height(20.dp))
                    IosFilledButton(
                        text = if (stream.status == ServerStatus.STARTING) "Starting…" else "Start Streaming",
                        enabled = stream.status == ServerStatus.STOPPED,
                        onClick = { if (hotspotOk) onStart() else askHotspot = true },
                    )
                }
            }
        }

        if (running) {
            ConnectSection(stream)
            StreamSection(stream, rc, onOpenRemote)
            IosSection {
                IosRow("Stop Streaming", titleColor = c.red, showDivider = false, onClick = onStop)
            }
        } else {
            IosSection(
                header = "Before you start",
                footer = if (env.hotspotDetected) {
                    "Join this hotspot on the iPad in Settings › Wi‑Fi. Video stays between the two devices and never uses mobile data."
                } else {
                    "Turn on Mobile Hotspot, then join it on the iPad. Video stays between the two devices and never uses mobile data."
                },
            ) {
                IosRow(
                    "Wi‑Fi Hotspot",
                    icon = Glyph.hotspot,
                    iconColor = if (hotspotOk) c.green else c.orange,
                    value = when {
                        env.hotspotDetected -> "On"
                        hotspotConfirmed -> "On (confirmed)"
                        else -> "Not detected"
                    },
                    chevron = true,
                    onClick = { SystemActions.openHotspotSettings(ctx) },
                )
                if (!hotspotOk) {
                    IosRow("My hotspot is on", titleColor = c.tint, onClick = { hotspotConfirmed = true })
                }
                IosRow(
                    "Remote Control",
                    icon = Glyph.touch,
                    iconColor = if (rc) c.blue else c.gray,
                    value = if (rc) "On" else "Off",
                    chevron = true,
                    showDivider = false,
                    onClick = onOpenRemote,
                )
            }
            IosSection(
                header = "For the smoothest picture",
                footer = "On the S23+: Settings › Connections › Mobile Hotspot and Tethering › Mobile Hotspot › Configure › Band › 5 GHz " +
                    "(or 6 GHz if the iPad supports it). 2.4 GHz is shared with Bluetooth and nearby Wi‑Fi and causes most lag spikes.",
            ) {
                IosRow(
                    "Use the 5 GHz hotspot band",
                    icon = Glyph.hotspot,
                    iconColor = c.blue,
                    chevron = true,
                    showDivider = false,
                    onClick = { SystemActions.openHotspotSettings(ctx) },
                )
            }
            IosSection(header = "How to connect") {
                val steps = listOf(
                    "Turn on Mobile Hotspot on this phone.",
                    "On the iPad, join the hotspot in Settings › Wi‑Fi.",
                    "Tap Start Streaming and choose “Entire screen”.",
                    "Scan the QR code with the iPad camera.",
                )
                steps.forEachIndexed { i, s -> StepRow(i + 1, s, i < steps.lastIndex) }
            }
        }
    }

    if (askHotspot) {
        IosAlert(
            title = "Hotspot Not Detected",
            message = "Turn on Mobile Hotspot and join it from the iPad. If it's already on, or both devices share the same Wi‑Fi, you can start anyway.",
            buttons = listOf(
                alertButton("Open Hotspot Settings") { askHotspot = false; SystemActions.openHotspotSettings(ctx) },
                alertButton("Start Anyway", preferred = true) { askHotspot = false; hotspotConfirmed = true; onStart() },
                alertButton("Cancel") { askHotspot = false },
            ),
            onDismiss = { askHotspot = false },
        )
    }
}

private fun heroText(s: StreamStatus, hotspotOk: Boolean): Pair<String, String> = when (s.status) {
    ServerStatus.STOPPED -> "Ready to Stream" to
        if (hotspotOk) "Start, then open the link on your iPad." else "Turn on your hotspot and join it from the iPad."
    ServerStatus.STARTING -> "Starting…" to "Waiting for screen‑sharing permission."
    ServerStatus.RUNNING -> when (s.clients) {
        0 -> "Streaming" to "Waiting for your iPad to connect."
        1 -> "iPad Connected" to "Your screen is live on the iPad."
        else -> "${s.clients} Devices Connected" to "Your screen is live."
    }
}

@Composable
private fun StatusOrb(status: ServerStatus, viewer: Boolean) {
    val c = LocalIos.current
    val color = when {
        status == ServerStatus.RUNNING && viewer -> c.green
        status == ServerStatus.RUNNING -> c.tint
        else -> c.tint
    }
    Box(
        Modifier.size(88.dp).clip(CircleShape).background(color.copy(alpha = 0.14f)),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(64.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
            when (status) {
                ServerStatus.STARTING -> CircularProgressIndicator(Modifier.size(28.dp), color = Color.White, strokeWidth = 3.dp)
                ServerStatus.RUNNING -> GlyphIcon(if (viewer) Glyph.check else Glyph.hotspot, Color.White, Modifier.size(32.dp))
                ServerStatus.STOPPED -> GlyphIcon(Glyph.play, Color.White, Modifier.size(30.dp))
            }
        }
    }
}

@Composable
private fun ConnectSection(stream: StreamStatus) {
    val c = LocalIos.current
    val ctx = LocalContext.current
    val url = stream.url
    IosSection(
        header = "Connect your iPad",
        footer = if (Prefs.requireCode) {
            "Scan with the iPad camera – the code is included. Typing the address instead? Safari will ask for the code."
        } else {
            "Scan with the iPad camera, or type the address into Safari."
        },
    ) {
        if (url == null) {
            Text(
                "No local network yet. Turn on the hotspot (or join the iPad's Wi‑Fi) – the address appears here automatically.",
                style = IosType.subhead,
                color = c.secondary,
                modifier = Modifier.padding(20.dp),
            )
            return@IosSection
        }
        Column(
            Modifier.fillMaxWidth().padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            QrCode(url, Modifier.widthIn(max = 220.dp).fillMaxWidth(0.62f))
            SelectionContainer {
                Text(url.substringBefore('?'), style = IosType.title3, color = c.label, textAlign = TextAlign.Center)
            }
            if (Prefs.requireCode) {
                CodeTiles(Prefs.accessCode)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                IosTintedButton("Copy Link", Glyph.copy, { SystemActions.copy(ctx, "ScreenBridge link", url) }, Modifier.weight(1f))
                IosTintedButton("Share", Glyph.share, { SystemActions.share(ctx, url) }, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun StreamSection(s: StreamStatus, rc: Boolean, onOpenRemote: () -> Unit) {
    val c = LocalIos.current
    val chooser = { fixed: Boolean -> if (fixed) "set on this phone" else "chosen on iPad" }
    IosSection(header = "Stream") {
        IosRow(
            "iPad",
            value = when (s.clients) { 0 -> "Not connected"; 1 -> "Connected"; else -> "${s.clients} connected" },
            trailing = { StatusDot(if (s.clients > 0) c.green else c.orange) },
        )
        IosRow(
            "Video",
            value = when {
                s.clients == 0 -> "–"
                s.compatClients > 0 && s.videoClients == 0 -> "Compatible"
                else -> "Smooth"
            },
        )
        IosRow(
            "Picture",
            value = if (s.width > 0) "${s.width} × ${s.height}" else "–",
            subtitle = "Up to ${s.targetRes}p, ${chooser(Prefs.resolution > 0)}",
        )
        IosRow(
            "Frame Rate",
            value = if (s.clients > 0) "${s.fps} fps" else "–",
            subtitle = "Up to ${s.targetFps} fps, ${chooser(Prefs.fps > 0)}",
        )
        IosRow(
            "Data Rate",
            value = if (s.bitrateKbps > 0) "%.1f Mbps".format(s.bitrateKbps / 1000f) else "–",
            subtitle = "Up to ${s.targetMbps} Mbps, ${chooser(Prefs.bitrateMbps > 0)}",
        )
        IosRow(
            "Remote Control",
            value = if (rc) "On" else "Off",
            chevron = true,
            showDivider = false,
            onClick = onOpenRemote,
        )
    }
}

@Composable
private fun StepRow(n: Int, text: String, divider: Boolean) {
    val c = LocalIos.current
    Column {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(26.dp).clip(CircleShape).background(c.tint.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                Text("$n", style = IosType.subhead, color = c.tint)
            }
            Spacer(Modifier.width(14.dp))
            Text(text, style = IosType.body, color = c.label)
        }
        if (divider) Box(Modifier.padding(start = 56.dp).fillMaxWidth().height(0.5.dp).background(c.separator))
    }
}

@Composable
private fun ErrorCard(message: String) {
    val c = LocalIos.current
    IosSection {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.Top) {
            IconTile(Glyph.warning, c.red)
            Spacer(Modifier.width(14.dp))
            Text(message, style = IosType.subhead, color = c.label, modifier = Modifier.padding(top = 4.dp))
        }
    }
}
