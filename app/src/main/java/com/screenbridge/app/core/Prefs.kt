package com.screenbridge.app.core

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import java.security.SecureRandom

/** User settings. Read once when streaming starts; changes apply to the next session. */
object Prefs {
    private lateinit var sp: SharedPreferences

    fun init(context: Context) {
        sp = context.getSharedPreferences("screenbridge_settings", Context.MODE_PRIVATE)
        if (!sp.contains(KEY_CODE)) regenerateAccessCode()
    }

    // Quality settings. 0 / "ipad" means "Let iPad choose": the connected iPad picks the value
    // (within the phone's hardware limits). Any other value is fixed and the iPad can't change it.

    /** Short side of the video in pixels: 0 (iPad chooses), 480, 720 or 1080. */
    var resolution: Int
        get() = sp.getInt("resolution2", 0)
        set(v) = sp.edit { putInt("resolution2", v) }

    /** Frames per second: 0 (iPad chooses), 15, 30 or 60. */
    var fps: Int
        get() = sp.getInt("fps2", 0)
        set(v) = sp.edit { putInt("fps2", v) }

    /** Maximum bitrate in Mbps: 0 (iPad chooses) or 1–20. */
    var bitrateMbps: Int
        get() = sp.getInt("bitrate2", 0)
        set(v) = sp.edit { putInt("bitrate2", v.coerceIn(0, MAX_MBPS)) }

    /** "ipad", "smooth" (keep frame rate) or "sharp" (keep resolution). */
    var priority: String
        get() = sp.getString("priority", "ipad") ?: "ipad"
        set(v) = sp.edit { putString("priority", v) }

    /** "H264" (hardware, preferred) or "VP8" (software fallback). */
    var codec: String
        get() = sp.getString("codec", "H264") ?: "H264"
        set(v) = sp.edit { putString("codec", v) }

    var port: Int
        get() = sp.getInt("port", 8080)
        set(v) = sp.edit { putInt("port", v.coerceIn(1024, 65535)) }

    /** "ipad" (iPad may rotate the phone), "portrait", "landscape" or "none" (never rotate). */
    var orientation: String
        get() = sp.getString("orientation2", "ipad") ?: "ipad"
        set(v) = sp.edit { putString("orientation2", v) }

    var requireCode: Boolean
        get() = sp.getBoolean("require_code", true)
        set(v) = sp.edit { putBoolean("require_code", v) }

    val accessCode: String
        get() = sp.getString(KEY_CODE, "000000") ?: "000000"

    fun regenerateAccessCode() {
        val code = (SecureRandom().nextInt(900_000) + 100_000).toString()
        sp.edit { putString(KEY_CODE, code) }
    }

    /** Let viewers play the phone's audio (apps' sound, not the microphone). */
    var shareAudio: Boolean
        get() = sp.getBoolean("share_audio", true)
        set(v) = sp.edit { putBoolean("share_audio", v) }

    /** Keep the phone screen on while streaming (needs remote control enabled). */
    var keepAwake: Boolean
        get() = sp.getBoolean("keep_awake", true)
        set(v) = sp.edit { putBoolean("keep_awake", v) }

    /** "live" (touch follows the finger) or "compat" (gesture sent when the finger lifts). */
    var touchMode: String
        get() = sp.getString("touch_mode", "live") ?: "live"
        set(v) = sp.edit { putString("touch_mode", v) }

    private const val KEY_CODE = "access_code"

    const val MAX_MBPS = 20
    // Used when the iPad is allowed to choose but hasn't said anything yet.
    const val DEFAULT_RES = 720
    const val DEFAULT_FPS = 60
    const val DEFAULT_MBPS = 8
}
