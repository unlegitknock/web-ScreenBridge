package com.screenbridge.app.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.screenbridge.app.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * In-app updates from the GitHub repository the APK was built from.
 *
 * The build workflow publishes every build as a GitHub release tagged "build-<number>" with
 * ScreenBridge.apk attached, and bakes the repository name and build number into the app.
 * The app compares numbers, downloads the newer APK and hands it to Android's PackageInstaller,
 * which always asks you to confirm. Updates only install if they're signed with the same key,
 * which is why the workflow signs with a fixed key stored in the repository's secrets.
 */
object Updater {

    sealed class State {
        object Idle : State()
        object Checking : State()
        object UpToDate : State()
        data class Available(val build: Int, val sizeBytes: Long, val url: String, val notes: String) : State()
        data class Downloading(val build: Int, val progress: Float) : State()
        object Installing : State()
        data class Failed(val message: String) : State()
    }

    val state = MutableStateFlow<State>(State.Idle)

    /** False for local builds (no repository baked in) – the update UI is hidden then. */
    val enabled: Boolean get() = BuildConfig.UPDATE_REPO.isNotBlank()

    private var lastCheck = 0L

    /** Checks GitHub (a few KB). [force] ignores the 6-hour throttle. Call off the main thread. */
    fun check(force: Boolean = false) {
        if (!enabled) return
        val now = System.currentTimeMillis()
        if (!force && now - lastCheck < 6 * 60 * 60 * 1000L) return
        lastCheck = now
        state.value = State.Checking
        try {
            val conn = URL("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest")
                .openConnection() as HttpURLConnection
            conn.connectTimeout = 8000
            conn.readTimeout = 8000
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("User-Agent", "ScreenBridge-Updater")
            val code = conn.responseCode
            if (code == 404) { state.value = State.UpToDate; return }  // no releases yet
            if (code != 200) { state.value = State.Failed("GitHub answered $code"); return }
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val build = json.optString("tag_name").removePrefix("build-").toIntOrNull()
            val assets = json.optJSONArray("assets")
            var url: String? = null
            var size = 0L
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    if (a.optString("name").endsWith(".apk")) {
                        url = a.optString("browser_download_url"); size = a.optLong("size"); break
                    }
                }
            }
            state.value = if (build != null && url != null && build > BuildConfig.VERSION_CODE) {
                State.Available(build, size, url, json.optString("body").take(300))
            } else {
                State.UpToDate
            }
        } catch (e: Exception) {
            state.value = State.Failed("No internet connection to GitHub")
        }
    }

    /** Android must allow ScreenBridge to install apps (asked once). */
    fun canInstall(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(context: Context) {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** Downloads and installs the available update. Call off the main thread. */
    fun downloadAndInstall(context: Context) {
        val avail = state.value as? State.Available ?: return
        val app = context.applicationContext
        try {
            state.value = State.Downloading(avail.build, 0f)
            val file = File(app.cacheDir, "update.apk")
            val conn = URL(avail.url).openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = true
            conn.connectTimeout = 10_000
            conn.readTimeout = 20_000
            conn.setRequestProperty("User-Agent", "ScreenBridge-Updater")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: avail.sizeBytes
            conn.inputStream.use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) state.value = State.Downloading(avail.build, done.toFloat() / total)
                    }
                }
            }
            state.value = State.Installing
            install(app, file)
        } catch (e: Exception) {
            state.value = State.Failed("Download failed – try again")
        }
    }

    private fun install(context: Context, apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("ScreenBridge.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val callback = PendingIntent.getBroadcast(
                context, id,
                Intent(context, InstallResultReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            session.commit(callback.intentSender)
        }
    }
}

/** Receives the installer's answer; shows Android's confirmation screen when it's needed. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirm != null) context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> Updater.state.value = Updater.State.UpToDate
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""
                Updater.state.value = Updater.State.Failed(
                    if (msg.contains("signature", true) || msg.contains("conflict", true)) {
                        "This update is signed with a different key. Uninstall ScreenBridge once, then install the latest APK."
                    } else {
                        "Install didn't finish${if (msg.isNotBlank()) ": $msg" else ""}"
                    },
                )
            }
        }
    }
}
