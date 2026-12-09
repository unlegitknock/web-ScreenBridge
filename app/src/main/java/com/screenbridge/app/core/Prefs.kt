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

    /** Short side of the video in pixels: 480, 720 or 1080. */
    var resolution: Int
        get() = sp.getInt("resolution", 720)
        set(v) = sp.edit { putInt("resolution", v) }

    var fps: Int
        get() = sp.getInt("fps", 30)
        set(v) = sp.edit { putInt("fps", v) }

    /** Maximum bitrate in Mbps (1–12). */
    var bitrateMbps: Int
        get() = sp.getInt("bitrate", 4)
        set(v) = sp.edit { putInt("bitrate", v.coerceIn(1, 12)) }

    /** "H264" (hardware, preferred) or "VP8" (software fallback). */
    var codec: String
        get() = sp.getString("codec", "H264") ?: "H264"
        set(v) = sp.edit { putString("codec", v) }

    var port: Int
        get() = sp.getInt("port", 8080)
        set(v) = sp.edit { putInt("port", v.coerceIn(1024, 65535)) }

    /** "auto", "portrait" or "landscape". */
    var orientation: String
        get() = sp.getString("orientation", "auto") ?: "auto"
        set(v) = sp.edit { putString("orientation", v) }

    var requireCode: Boolean
        get() = sp.getBoolean("require_code", true)
        set(v) = sp.edit { putBoolean("require_code", v) }

    val accessCode: String
        get() = sp.getString(KEY_CODE, "000000") ?: "000000"

    fun regenerateAccessCode() {
        val code = (SecureRandom().nextInt(900_000) + 100_000).toString()
        sp.edit { putString(KEY_CODE, code) }
    }

    /** Keep the phone screen on while streaming (needs remote control enabled). */
    var keepAwake: Boolean
        get() = sp.getBoolean("keep_awake", true)
        set(v) = sp.edit { putBoolean("keep_awake", v) }

    /** "live" (touch follows the finger) or "compat" (gesture sent when the finger lifts). */
    var touchMode: String
        get() = sp.getString("touch_mode", "live") ?: "live"
        set(v) = sp.edit { putString("touch_mode", v) }

    private const val KEY_CODE = "access_code"
}
