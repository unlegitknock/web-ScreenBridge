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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.screenbridge.app.core.AppState
import com.screenbridge.app.core.Prefs
import com.screenbridge.app.core.ServerStatus
import com.screenbridge.app.core.StreamStatus
import com.screenbridge.app.stream.StreamingService
import com.screenbridge.app.ui.MainScreen
import com.screenbridge.app.ui.ScreenBridgeTheme
import com.screenbridge.app.ui.SettingsScreen

class MainActivity : ComponentActivity() {

    private var askedForNotifications = false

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

    private val notificationLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        // Streaming works with or without the notification; continue either way.
        askForScreenCapture()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ScreenBridgeTheme {
                var showSettings by rememberSaveable { mutableStateOf(false) }
                if (showSettings) {
                    SettingsScreen(onBack = { showSettings = false })
                } else {
                    MainScreen(
                        onStart = ::startStreaming,
                        onStop = { StreamingService.stop(this) },
                        onOpenSettings = { showSettings = true },
                    )
                }
            }
        }
    }

    private fun startStreaming() {
        if (AppState.stream.value.status != ServerStatus.STOPPED) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !askedForNotifications &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askedForNotifications = true
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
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
