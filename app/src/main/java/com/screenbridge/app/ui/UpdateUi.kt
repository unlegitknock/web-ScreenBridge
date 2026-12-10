package com.screenbridge.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.screenbridge.app.BuildConfig
import com.screenbridge.app.update.Updater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Checks for an update when the app opens (at most every 6 h) – a few KB from GitHub. */
@Composable
fun AutoUpdateCheck() {
    LaunchedEffect(Unit) {
        if (Updater.enabled) launch(Dispatchers.IO) { Updater.check() }
    }
}

/** Card on the main screen, only shown when there is something to say. */
@Composable
fun UpdateCard() {
    val st by Updater.state.collectAsStateWithLifecycle()
    if (st !is Updater.State.Available && st !is Updater.State.Downloading &&
        st !is Updater.State.Installing && st !is Updater.State.Failed
    ) return
    if (st is Updater.State.Failed && !(st as Updater.State.Failed).message.contains("key")) return
    IosSection(header = "Software Update") { UpdateRows(compact = true) }
}

@Composable
fun UpdateRows(compact: Boolean = false) {
    val c = LocalIos.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by Updater.state.collectAsStateWithLifecycle()

    if (!Updater.enabled) {
        IosRow("Updates", value = "Off", subtitle = "Only builds made on GitHub can update themselves", showDivider = false)
        return
    }
    when (val s = st) {
        is Updater.State.Available -> {
            IosRow(
                "Build ${s.build} is available",
                icon = Glyph.share,
                iconColor = c.green,
                subtitle = "You have build ${BuildConfig.VERSION_CODE}" +
                    (if (s.sizeBytes > 0) " · ${"%.1f".format(s.sizeBytes / 1_048_576f)} MB" else "") +
                    (if (s.notes.isNotBlank()) "\n${s.notes}" else ""),
            )
            IosRow("Download and Install", titleColor = c.tint, showDivider = false, onClick = {
                if (!Updater.canInstall(ctx)) {
                    Updater.openInstallPermission(ctx)
                } else {
                    scope.launch(Dispatchers.IO) { Updater.downloadAndInstall(ctx) }
                }
            })
            if (!Updater.canInstall(ctx)) {
                Text(
                    "First time only: allow ScreenBridge to install apps, then come back and tap again.",
                    style = IosType.footnote, color = c.secondary,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                )
            }
        }
        is Updater.State.Downloading -> {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text("Downloading build ${s.build}… ${(s.progress * 100).toInt()}%", style = IosType.body, color = c.label)
                Box(Modifier.padding(top = 10.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(c.fill)) {
                    Box(Modifier.fillMaxWidth(s.progress.coerceIn(0f, 1f)).height(4.dp).background(c.tint))
                }
            }
        }
        is Updater.State.Installing -> IosRow("Installing…", subtitle = "Confirm on the next screen", showDivider = false)
        is Updater.State.Failed -> {
            IosRow("Update", subtitle = s.message, showDivider = !compact)
            if (!compact) IosRow("Try Again", titleColor = c.tint, showDivider = false, onClick = {
                scope.launch(Dispatchers.IO) { Updater.check(force = true) }
            })
        }
        is Updater.State.Checking -> IosRow("Checking for updates…", showDivider = false)
        else -> {
            IosRow("Build ${BuildConfig.VERSION_CODE}", value = if (s is Updater.State.UpToDate) "Up to date" else null)
            IosRow("Check for Updates", titleColor = c.tint, showDivider = false, onClick = {
                scope.launch(Dispatchers.IO) { Updater.check(force = true) }
            })
        }
    }
}
