package com.screenbridge.app.core

import android.content.Context
import android.provider.Settings
import android.view.Surface

/**
 * Optional "force portrait/landscape while streaming". Uses the system auto-rotate setting,
 * which needs the user-granted "Modify system settings" permission. The previous values are
 * restored when streaming stops.
 */
object OrientationLock {
    private var saved: Pair<Int, Int>? = null

    fun canWrite(context: Context): Boolean = Settings.System.canWrite(context)

    /** @return false if [mode] needs rotating but the permission is missing. */
    fun apply(context: Context, mode: String): Boolean {
        if (mode != "portrait" && mode != "landscape") { restore(context); return true }
        if (!canWrite(context)) return false
        val cr = context.contentResolver
        try {
            if (saved == null) {
                saved = Settings.System.getInt(cr, Settings.System.ACCELEROMETER_ROTATION, 1) to
                    Settings.System.getInt(cr, Settings.System.USER_ROTATION, Surface.ROTATION_0)
            }
            Settings.System.putInt(cr, Settings.System.ACCELEROMETER_ROTATION, 0)
            Settings.System.putInt(
                cr, Settings.System.USER_ROTATION,
                if (mode == "landscape") Surface.ROTATION_90 else Surface.ROTATION_0,
            )
        } catch (_: Exception) {
            return false
        }
        return true
    }

    fun restore(context: Context) {
        val s = saved ?: return
        saved = null
        if (!canWrite(context)) return
        try {
            val cr = context.contentResolver
            Settings.System.putInt(cr, Settings.System.USER_ROTATION, s.second)
            Settings.System.putInt(cr, Settings.System.ACCELEROMETER_ROTATION, s.first)
        } catch (_: Exception) {
        }
    }
}
