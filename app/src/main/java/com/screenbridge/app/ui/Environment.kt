package com.screenbridge.app.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import com.screenbridge.app.core.OrientationLock
import com.screenbridge.app.input.RemoteControlService
import com.screenbridge.app.net.LanAddress
import com.screenbridge.app.net.NetworkScanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Snapshot of things the UI shows but Android doesn't push to us (polled every 2 s). */
data class EnvState(
    val lan: List<LanAddress> = emptyList(),
    val hotspotDetected: Boolean = false,
    val remoteControlEnabled: Boolean = false,
    val remoteControlRunning: Boolean = false,
    val notificationsAllowed: Boolean = true,
    val batteryUnrestricted: Boolean = false,
    val canWriteSettings: Boolean = false,
    val audioAllowed: Boolean = false,
)

fun readEnv(ctx: Context): EnvState {
    val lan = NetworkScanner.scan()
    return EnvState(
        lan = lan,
        hotspotDetected = NetworkScanner.hotspotDetected(lan),
        remoteControlEnabled = RemoteControlService.isEnabledInSettings(ctx),
        remoteControlRunning = RemoteControlService.instance != null,
        notificationsAllowed = Build.VERSION.SDK_INT < 33 ||
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED,
        batteryUnrestricted = SystemActions.isIgnoringBatteryOptimizations(ctx),
        canWriteSettings = OrientationLock.canWrite(ctx),
        audioAllowed = ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED,
    )
}

@Composable
fun rememberEnv(): State<EnvState> {
    val ctx = LocalContext.current.applicationContext
    return produceState(initialValue = EnvState()) {
        while (true) {
            value = withContext(Dispatchers.IO) { readEnv(ctx) }
            delay(2000)
        }
    }
}
