package com.screenbridge.app.ui

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.staticCompositionLocalOf

/** Minimal push/pop navigation stack (routes: "main", "settings", "remote", "pick:<key>"). */
class Nav {
    val stack = mutableStateListOf("main")
    var lastWasPop = false
        private set

    val top: String get() = stack.last()

    fun push(route: String) {
        lastWasPop = false
        stack.add(route)
    }

    fun pop(): Boolean {
        if (stack.size <= 1) return false
        lastWasPop = true
        stack.removeAt(stack.lastIndex)
        return true
    }

    /** Title of the page underneath, used as the "‹ Back" label. */
    fun backLabel(): String = when (stack.getOrNull(stack.size - 2)) {
        "settings" -> "Settings"
        else -> "ScreenBridge"
    }
}

val LocalNav = staticCompositionLocalOf { Nav() }
