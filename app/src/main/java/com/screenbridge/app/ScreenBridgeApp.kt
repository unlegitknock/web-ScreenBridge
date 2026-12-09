package com.screenbridge.app

import android.app.Application
import com.screenbridge.app.core.Prefs
import com.screenbridge.app.net.NetworkScanner

class ScreenBridgeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        NetworkScanner.init(this)
    }
}
