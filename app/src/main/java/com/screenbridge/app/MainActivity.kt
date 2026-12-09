package com.screenbridge.app

import android.Manifest
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import com.screenbridge.app.core.AppState
import com.screenbridge.app.core.Prefs
import com.screenbridge.app.core.ServerStatus
import com.screenbridge.app.core.StreamStatus
import com.screenbridge.app.stream.StreamingService
import com.screenbridge.app.ui.LocalNav
import com.screenbridge.app.ui.MainScreen
import com.screenbridge.app.ui.Nav
import com.screenbridge.app.ui.PickerScreen
import com.screenbridge.app.ui.RemoteControlScreen
import com.screenbridge.app.ui.ScreenBridgeTheme
import com.screenbridge.app.ui.SettingsScreen

class MainActivity : ComponentActivity() {

    private var askedForPermissions = false

    /** System "Start recording or casting?" dialog. */
    private val projectionLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == RESULT_OK && data != null) {
            StreamingService.start(this, result.resultCode, data)
        } else {
            AppState.update {
                StreamStatus(
                    status = ServerStatus.STOPPED,
                    port = Prefs.port,
                    error = "Screen sharing was cancelled. Tap Start and choose “Share entire screen” to stream.",
                )
            }
        }
    }

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        // Streaming works without either permission (no notification / no sound); continue either way.
        askForScreenCapture()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ScreenBridgeTheme {
                val nav = remember { Nav() }
                BackHandler(enabled = nav.stack.size > 1) { nav.pop() }
                CompositionLocalProvider(LocalNav provides nav) {
                    AnimatedContent(
                        targetState = nav.top,
                        transitionSpec = {
                            // iOS push: new page slides in from the right, old one shifts left a little.
                            if (!nav.lastWasPop) {
                                slideInHorizontally(tween(320)) { it } togetherWith slideOutHorizontally(tween(320)) { -it / 3 }
                            } else {
                                slideInHorizontally(tween(320)) { -it / 3 } togetherWith slideOutHorizontally(tween(320)) { it }
                            }
                        },
                        label = "nav",
                    ) { route ->
                        when {
                            route == "main" -> MainScreen(
                                onStart = ::startStreaming,
                                onStop = { StreamingService.stop(this@MainActivity) },
                                onOpenSettings = { nav.push("settings") },
                                onOpenRemote = { nav.push("remote") },
                            )
                            route == "settings" -> SettingsScreen(
                                onBack = { nav.pop() },
                                onOpenPicker = { nav.push("pick:$it") },
                                onOpenRemote = { nav.push("remote") },
                            )
                            route == "remote" -> RemoteControlScreen(backLabel = nav.backLabel(), onBack = { nav.pop() })
                            route.startsWith("pick:") -> PickerScreen(route.removePrefix("pick:"), backLabel = nav.backLabel(), onBack = { nav.pop() })
                        }
                    }
                }
            }
        }
    }

    private fun startStreaming() {
        if (AppState.stream.value.status != ServerStatus.STOPPED) return
        val missing = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) add(Manifest.permission.POST_NOTIFICATIONS)
            // Android calls this "record audio", but it is only used to capture apps' sound.
            if (Prefs.shareAudio &&
                checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
            ) add(Manifest.permission.RECORD_AUDIO)
        }
        if (missing.isNotEmpty() && !askedForPermissions) {
            askedForPermissions = true
            permissionLauncher.launch(missing.toTypedArray())
            return
        }
        askForScreenCapture()
    }

    private fun askForScreenCapture() {
        val mpm = getSystemService(MediaProjectionManager::class.java)
        // Android 14+: request the whole display so the "single app" option isn't offered –
        // remote control needs the full screen to line up with touches.
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            mpm.createScreenCaptureIntent()
        }
        AppState.update { it.copy(status = ServerStatus.STARTING, error = null) }
        try {
            projectionLauncher.launch(intent)
        } catch (e: Exception) {
            AppState.update {
                StreamStatus(status = ServerStatus.STOPPED, port = Prefs.port, error = "Couldn't open the screen-sharing prompt: ${e.message}")
            }
        }
    }
}
