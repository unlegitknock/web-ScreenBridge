package com.screenbridge.app.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

enum class ServerStatus { STOPPED, STARTING, RUNNING }

data class StreamStatus(
    val status: ServerStatus = ServerStatus.STOPPED,
    val ip: String? = null,
    val port: Int = 8080,
    val url: String? = null,
    val clients: Int = 0,
    val videoClients: Int = 0,
    val compatClients: Int = 0,
    val width: Int = 0,
    val height: Int = 0,
    val fps: Int = 0,
    val bitrateKbps: Int = 0,
    val encoder: String? = null,
    /** Current targets (set by the phone, or chosen by the iPad). */
    val targetRes: Int = 0,
    val targetFps: Int = 0,
    val targetMbps: Int = 0,
    val error: String? = null,
)

/** Process-wide observable state shared by the service, the UI and the input service. */
object AppState {
    val stream = MutableStateFlow(StreamStatus())
    val remoteControlConnected = MutableStateFlow(false)

    fun update(block: (StreamStatus) -> StreamStatus) = stream.update(block)
}
