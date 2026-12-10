package com.screenbridge.app.stream

import android.content.Context
import android.media.projection.MediaProjection
import android.os.Build
import android.provider.Settings
import com.screenbridge.app.core.AppState
import com.screenbridge.app.core.OrientationLock
import com.screenbridge.app.core.Prefs
import com.screenbridge.app.core.ServerStatus
import com.screenbridge.app.input.RemoteControlService
import com.screenbridge.app.net.LanAddress
import com.screenbridge.app.net.NetworkScanner
import com.screenbridge.app.server.LocalServer
import com.screenbridge.app.server.WebSocketConnection
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RTCStatsCollectorCallback
import org.webrtc.RtpParameters
import org.webrtc.RtpSender
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class StartException(message: String) : Exception(message)

/** One connected browser tab. */
class ClientSession(val conn: WebSocketConnection) {
    enum class Mode { NONE, WEBRTC, JPEG }

    @Volatile var mode = Mode.NONE
    @Volatile var pc: PeerConnection? = null
    @Volatile var sender: RtpSender? = null
    @Volatile var awaitingAckSince = 0L
    val offerSent = AtomicBoolean(false)
    @Volatile var rtcConnected = false
    @Volatile var lastBytes = 0L
    @Volatile var kbps = 0
    @Volatile var encoderName: String? = null
    /** Viewer wants the phone's audio. */
    @Volatile var audio = false
}

/**
 * Owns everything that runs while streaming: the local web server, screen capture,
 * WebRTC peer connections (one per viewer), the JPEG compatibility stream and the
 * routing of input events to the accessibility service.
 */
class StreamEngine(
    private val context: Context,
    private val projection: MediaProjection,
    private val onFatal: (String) -> Unit,
    /** The iPad asked to stop streaming (and maybe switch the hotspot off and lock the phone). */
    private val onRemoteStop: (hotspotOff: Boolean, lock: Boolean) -> Unit = { _, _ -> },
) : LocalServer.Handler, ScreenCapturer.Listener {

    // Phone-side settings: 0 / "ipad" = the iPad may choose.
    private val fixedRes = Prefs.resolution
    private val fixedFps = Prefs.fps
    private val fixedMbps = Prefs.bitrateMbps
    private val fixedPriority = Prefs.priority
    private val orientationPref = Prefs.orientation
    private val codec = Prefs.codec
    private val shareAudio = Prefs.shareAudio
    private var audioStreamer: AudioStreamer? = null
    private val audioLock = Any()

    // Current targets (shared by all viewers – there is one capture).
    @Volatile private var resolution = if (fixedRes > 0) fixedRes else Prefs.DEFAULT_RES
    @Volatile private var fps = if (fixedFps > 0) fixedFps else Prefs.DEFAULT_FPS
    @Volatile private var bitrateMbps = if (fixedMbps > 0) fixedMbps else Prefs.DEFAULT_MBPS
    @Volatile private var priority = if (fixedPriority != "ipad") fixedPriority else "smooth"
    private val port = Prefs.port
    private val requireCode = Prefs.requireCode
    private val accessCode = Prefs.accessCode
    private val touchMode = Prefs.touchMode

    private val sessions = ConcurrentHashMap<Int, ClientSession>()
    private val scheduler = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "stream-engine").apply { isDaemon = true }
    }

    private var eglBase: EglBase? = null
    private var factory: PeerConnectionFactory? = null
    private var helper: SurfaceTextureHelper? = null
    private var source: VideoSource? = null
    private var track: VideoTrack? = null
    private var capturer: ScreenCapturer? = null
    private var server: LocalServer? = null
    private var jpeg: JpegStreamer? = null

    @Volatile private var lan: List<LanAddress> = emptyList()
    @Volatile private var stopped = false
    private var lastJpegBytes = 0L
    private var ticks = 0

    fun start() {
        lan = NetworkScanner.scan()
        val assets = context.applicationContext.assets
        val srv = LocalServer(port, this) { name ->
            try { assets.open("web/$name").use { it.readBytes() } } catch (_: IOException) { null }
        }
        try {
            srv.start()
        } catch (e: IOException) {
            throw StartException("Port $port is already in use. Pick a different port in Settings → Connection.")
        }
        server = srv
        try {
            startCapture()
        } catch (e: Exception) {
            stop()
            throw StartException("Screen capture could not start: ${e.message ?: e.javaClass.simpleName}")
        }
        active = this
        publish()
        scheduler.scheduleWithFixedDelay({ tick() }, 1, 1, TimeUnit.SECONDS)
    }

    private fun startCapture() {
        ensureWebRtcInitialized(context)
        val egl = EglBase.create()
        eglBase = egl
        val encoderFactory = DefaultVideoEncoderFactory(egl.eglBaseContext, true, true)
        val options = PeerConnectionFactory.Options().apply {
            // Never use mobile data or VPN interfaces (cellular, VPN and cellular 2G–5G bits).
            networkIgnoreMask = (1 shl 2) or (1 shl 3) or (1 shl 6) or (1 shl 7) or (1 shl 8) or (1 shl 9)
        }
        val f = PeerConnectionFactory.builder()
            .setOptions(options)
            .setVideoEncoderFactory(encoderFactory)
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()
        factory = f

        val h = SurfaceTextureHelper.create("ScreenCapture", egl.eglBaseContext)
            ?: throw IllegalStateException("Could not create the GPU capture surface")
        helper = h
        val src = f.createVideoSource(true)
        source = src
        val js = JpegStreamer({ sessions.values }, { fps })
        jpeg = js
        val cap = ScreenCapturer(context, projection, this)
        capturer = cap
        cap.initialize(h, context, src.capturerObserver)
        cap.frameTap = { frame -> js.offer(frame) }
        cap.startCapture(resolution, 0, fps)
        track = f.createVideoTrack("screen0", src)
    }

    // ---------------------------------------------------------------- server callbacks

    override fun authorize(code: String?): Boolean = !requireCode || code == accessCode

    override fun onOpen(conn: WebSocketConnection) {
        if (stopped) { conn.close(); return }
        val s = ClientSession(conn)
        sessions[conn.id] = s
        val cap = capturer
        conn.sendText(JSONObject().apply {
            put("t", "hello")
            put("device", deviceName())
            put("w", cap?.width ?: 0)
            put("h", cap?.height ?: 0)
            put("input", RemoteControlService.instance != null)
            put("touch", touchMode)
            put("codec", codec)
            put("limits", limitsJson())
            put("audio", audioStatus())
            put("quality", qualityJson())
        }.toString())
        publish()
    }

    override fun onText(conn: WebSocketConnection, text: String) {
        val s = sessions[conn.id] ?: return
        val msg = try { JSONObject(text) } catch (_: Exception) { return }
        when (val t = msg.optString("t")) {
            "start" -> {
                if (msg.optString("mode") == "jpeg") startJpeg(s) else startWebRtc(s, msg.optString("buffer", "balanced"))
            }
            "answer" -> onAnswer(s, msg.optString("sdp"))
            "ice" -> {
                val cand = msg.optString("candidate")
                if (cand.isNotEmpty()) {
                    s.pc?.addIceCandidate(IceCandidate(msg.optString("sdpMid", "0"), msg.optInt("sdpMLineIndex", 0), cand))
                }
            }
            "ack" -> s.awaitingAckSince = 0L
            "refresh" -> capturer?.requestRefresh()
            "quality" -> applyQuality(msg)
            "shutdown" -> {
                val canControl = RemoteControlService.instance != null
                val hotspot = msg.optBoolean("hotspot", true) && canControl
                val lock = msg.optBoolean("lock", true) && canControl
                conn.sendText(JSONObject().put("t", "shutdown").put("hotspot", hotspot).put("lock", lock).toString())
                broadcast("{\"t\":\"bye\",\"reason\":\"Stopped from the iPad.\"}")
                // Give the replies a moment to reach the iPad before the connection goes away.
                scheduler.schedule(Runnable { onRemoteStop(hotspot, lock) }, 400, TimeUnit.MILLISECONDS)
            }
            "audio" -> {
                s.audio = msg.optBoolean("on") && shareAudio
                val problem = updateAudio()
                conn.sendText(JSONObject().put("t", "audio").put("status", problem ?: audioStatus()).toString())
            }
            "orient" -> applyOrientation(conn, msg.optString("mode"))
            "ping" -> conn.sendText("{\"t\":\"pong\",\"ts\":${msg.optLong("ts")}}")
            in INPUT_TYPES -> {
                val svc = RemoteControlService.instance
                if (svc == null) {
                    conn.sendText("{\"t\":\"input\",\"available\":false}")
                } else {
                    svc.handle(msg)
                }
            }
            else -> Unit
        }
    }

    override fun onBinary(conn: WebSocketConnection, data: ByteArray) {}

    override fun onClosed(conn: WebSocketConnection) {
        val s = sessions.remove(conn.id) ?: return
        closeRtc(s)
        updateAudio()
        publish()
    }

    // ---------------------------------------------------------------- WebRTC

    private fun startWebRtc(s: ClientSession, buffer: String = "balanced") {
        closeRtc(s)
        applyBuffer(buffer)
        val f = factory ?: return
        val t = track ?: return
        s.mode = ClientSession.Mode.WEBRTC
        s.offerSent.set(false)
        val config = PeerConnection.RTCConfiguration(emptyList()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
            tcpCandidatePolicy = PeerConnection.TcpCandidatePolicy.DISABLED
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_ONCE
        }
        val pc = f.createPeerConnection(config, observerFor(s))
        if (pc == null) {
            s.conn.sendText("{\"t\":\"rtc\",\"state\":\"failed\"}")
            return
        }
        s.pc = pc
        val transceiver = pc.addTransceiver(
            t,
            RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_ONLY, listOf("screen")),
        )
        s.sender = transceiver.sender
        pc.createOffer(object : SdpAdapter() {
            override fun onCreateSuccess(desc: SessionDescription?) {
                if (desc == null) return
                val munged = SessionDescription(desc.type, SdpUtils.preferCodec(desc.description, codec))
                pc.setLocalDescription(object : SdpAdapter() {
                    override fun onSetSuccess() {
                        // Usually gathering completes within a few ms on a local network;
                        // send the offer anyway after 1.5 s and trickle the rest.
                        scheduler.schedule(Runnable { sendOffer(s, pc) }, 1500, TimeUnit.MILLISECONDS)
                    }

                    override fun onSetFailure(error: String?) {
                        s.conn.sendText("{\"t\":\"rtc\",\"state\":\"failed\"}")
                    }
                }, munged)
            }

            override fun onCreateFailure(error: String?) {
                s.conn.sendText("{\"t\":\"rtc\",\"state\":\"failed\"}")
            }
        }, MediaConstraints())
    }

    private fun sendOffer(s: ClientSession, pc: PeerConnection) {
        if (s.pc !== pc || stopped) return
        val desc = pc.localDescription ?: return
        if (!s.offerSent.compareAndSet(false, true)) return
        val sdp = SdpUtils.filterCandidates(desc.description, allowedIps(s))
        s.conn.sendText(JSONObject().put("t", "offer").put("sdp", sdp).toString())
    }

    private fun onAnswer(s: ClientSession, sdp: String) {
        val pc = s.pc ?: return
        if (sdp.isEmpty()) return
        val answer = SessionDescription(SessionDescription.Type.ANSWER, SdpUtils.tuneAnswer(sdp, bitrateMbps * 1000))
        pc.setRemoteDescription(object : SdpAdapter() {
            override fun onSetSuccess() {
                applyEncoding(s)
            }

            override fun onSetFailure(error: String?) {
                s.conn.sendText("{\"t\":\"rtc\",\"state\":\"failed\"}")
            }
        }, answer)
    }

    private fun applyEncoding(s: ClientSession) {
        val sender = s.sender ?: return
        try {
            val params = sender.parameters
            for (enc in params.encodings) {
                enc.maxBitrateBps = bitrateMbps * 1_000_000
                enc.minBitrateBps = minOf(bitrateMbps * 1_000_000 / 6, 1_000_000)
                enc.maxFramerate = fps
            }
            // Screen content defaults to "keep resolution", which lets WebRTC drop to ~30 fps or
            // lower whenever the encoder is busy. "Smooth" keeps the frame rate instead.
            params.degradationPreference = if (priority == "sharp") {
                RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION
            } else {
                RtpParameters.DegradationPreference.MAINTAIN_FRAMERATE
            }
            sender.setParameters(params)
        } catch (_: Exception) {
        }
    }

    private fun observerFor(s: ClientSession) = object : PeerConnection.Observer {
        override fun onSignalingChange(state: PeerConnection.SignalingState?) {}
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {}
        override fun onIceConnectionReceivingChange(receiving: Boolean) {}
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {
            if (state == PeerConnection.IceGatheringState.COMPLETE) {
                val pc = s.pc ?: return
                scheduler.execute { sendOffer(s, pc) }
            }
        }

        override fun onIceCandidate(candidate: IceCandidate?) {
            if (candidate == null || !s.offerSent.get()) return
            if (!SdpUtils.candidateAllowed(candidate.sdp, allowedIps(s))) return
            s.conn.sendText(JSONObject().apply {
                put("t", "ice")
                put("candidate", candidate.sdp)
                put("sdpMid", candidate.sdpMid)
                put("sdpMLineIndex", candidate.sdpMLineIndex)
            }.toString())
        }

        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}
        override fun onAddStream(stream: MediaStream?) {}
        override fun onRemoveStream(stream: MediaStream?) {}
        override fun onDataChannel(channel: DataChannel?) {}
        override fun onRenegotiationNeeded() {}

        override fun onConnectionChange(newState: PeerConnection.PeerConnectionState?) {
            when (newState) {
                PeerConnection.PeerConnectionState.CONNECTED -> {
                    s.rtcConnected = true
                    s.conn.sendText("{\"t\":\"rtc\",\"state\":\"connected\"}")
                    capturer?.requestRefresh()
                }
                PeerConnection.PeerConnectionState.FAILED -> {
                    s.rtcConnected = false
                    s.conn.sendText("{\"t\":\"rtc\",\"state\":\"failed\"}")
                }
                PeerConnection.PeerConnectionState.DISCONNECTED -> {
                    s.rtcConnected = false
                    s.conn.sendText("{\"t\":\"rtc\",\"state\":\"disconnected\"}")
                }
                else -> Unit
            }
            publish()
        }
    }

    private fun applyBuffer(buffer: String) {
        val level = if (buffer in setOf("low", "balanced", "smooth")) buffer else "balanced"
        setBufferLevel(level, sessions.values.none { it.pc != null })
    }

    private fun closeRtc(s: ClientSession) {
        val pc = s.pc ?: return
        s.pc = null
        s.sender = null
        s.rtcConnected = false
        try { pc.dispose() } catch (_: Exception) {}
    }

    private fun allowedIps(s: ClientSession): Set<String> =
        lan.map { it.ip }.toSet() + s.conn.localAddress

    // ---------------------------------------------------------------- quality & orientation

    private fun limitsJson() = JSONObject().apply {
        put("res", if (fixedRes > 0) fixedRes else JSONObject.NULL)
        put("fps", if (fixedFps > 0) fixedFps else JSONObject.NULL)
        put("mbps", if (fixedMbps > 0) fixedMbps else JSONObject.NULL)
        put("priority", if (fixedPriority != "ipad") fixedPriority else JSONObject.NULL)
        put("maxMbps", Prefs.MAX_MBPS)
        put("orient", orientationPref)
        put("canRotate", orientationPref == "ipad" && OrientationLock.canWrite(context))
    }

    private fun qualityJson() = JSONObject().apply {
        put("res", resolution)
        put("fps", fps)
        put("mbps", bitrateMbps)
        put("priority", priority)
    }

    /** {"t":"quality","res":720,"fps":60,"mbps":8,"priority":"smooth"} – values the phone fixed are ignored. */
    private fun applyQuality(msg: JSONObject) {
        if (fixedRes == 0 && msg.has("res")) {
            resolution = msg.optInt("res", resolution).let { r -> listOf(480, 720, 1080).minByOrNull { kotlin.math.abs(it - r) } ?: 720 }
        }
        if (fixedFps == 0 && msg.has("fps")) fps = msg.optInt("fps", fps).coerceIn(15, 60)
        if (fixedMbps == 0 && msg.has("mbps")) bitrateMbps = msg.optInt("mbps", bitrateMbps).coerceIn(1, Prefs.MAX_MBPS)
        if (fixedPriority == "ipad" && msg.has("priority")) priority = if (msg.optString("priority") == "sharp") "sharp" else "smooth"
        capturer?.setTarget(resolution, fps)
        sessions.values.forEach { applyEncoding(it) }
        broadcast(JSONObject().put("t", "quality").put("quality", qualityJson()).toString())
        publish()
    }

    private fun audioStatus(): String = when {
        !shareAudio -> "off"
        context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED -> "permission"
        else -> "ok"
    }

    /** Capture audio only while at least one viewer listens. Returns a problem code, if any. */
    private fun updateAudio(): String? = synchronized(audioLock) {
        val wanted = !stopped && sessions.values.any { it.audio }
        val current = audioStreamer
        if (wanted && current == null) {
            val a = AudioStreamer(context, projection) { sessions.values }
            val problem = a.start()
            if (problem == null) audioStreamer = a
            problem
        } else {
            if (!wanted && current != null) {
                current.stop()
                audioStreamer = null
            }
            null
        }
    }

    /** {"t":"orient","mode":"portrait"|"landscape"|"auto"} – rotate the phone if allowed. */
    private fun applyOrientation(conn: WebSocketConnection, mode: String) {
        val reply = JSONObject().put("t", "orient").put("mode", mode)
        when {
            orientationPref != "ipad" -> reply.put("ok", false).put("reason", "fixed")
            !OrientationLock.apply(context, mode) -> reply.put("ok", false).put("reason", "permission")
            else -> reply.put("ok", true)
        }
        conn.sendText(reply.toString())
    }

    /** Public, unauthenticated info for the iPad's start screen (no screen content, no settings). */
    override fun infoJson(): String = JSONObject().apply {
        put("device", deviceName())
        put("codeRequired", requireCode)
        put("streaming", !stopped)
    }.toString()

    // ---------------------------------------------------------------- JPEG compatibility

    private fun startJpeg(s: ClientSession) {
        closeRtc(s)
        s.mode = ClientSession.Mode.JPEG
        s.awaitingAckSince = 0L
        capturer?.requestRefresh()
        publish()
    }

    // ---------------------------------------------------------------- capture callbacks

    override fun onProjectionStopped() {
        if (stopped) return
        onFatal("Android ended screen sharing (for example because the phone was locked or another app started recording). Tap Start to share again.")
    }

    override fun onCaptureSizeChanged(width: Int, height: Int) {
        broadcast("{\"t\":\"screen\",\"w\":$width,\"h\":$height}")
        publish()
    }

    // ---------------------------------------------------------------- housekeeping

    private fun tick() {
        if (stopped) return
        ticks++
        val cap = capturer ?: return
        val frames = cap.deliveredFrames.getAndSet(0)
        for (s in sessions.values) {
            if (ticks % 10 == 0) s.conn.sendPing()
            val pc = s.pc
            if (s.mode == ClientSession.Mode.WEBRTC && pc != null) {
                pc.getStats(RTCStatsCollectorCallback { report ->
                    for (st in report.statsMap.values) {
                        if (st.type != "outbound-rtp" || st.members["kind"] != "video") continue
                        val bytes = (st.members["bytesSent"] as? Number)?.toLong() ?: continue
                        if (s.lastBytes in 1..bytes) s.kbps = ((bytes - s.lastBytes) * 8 / 1000).toInt()
                        s.lastBytes = bytes
                        (st.members["encoderImplementation"] as? String)?.let { s.encoderName = it }
                    }
                })
            }
        }
        if (ticks % 3 == 0) lan = NetworkScanner.scan()
        val jpegBytes = jpeg?.bytesSent?.get() ?: 0L
        val jpegKbps = ((jpegBytes - lastJpegBytes) * 8 / 1000).toInt().coerceAtLeast(0)
        lastJpegBytes = jpegBytes
        publish(frames, jpegKbps)
    }

    private fun publish(measuredFps: Int? = null, jpegKbps: Int = 0) {
        val primary = NetworkScanner.primary(lan)
        val cap = capturer
        val rtc = sessions.values.count { it.mode == ClientSession.Mode.WEBRTC }
        val compat = sessions.values.count { it.mode == ClientSession.Mode.JPEG }
        val rtcKbps = sessions.values.filter { it.mode == ClientSession.Mode.WEBRTC }.sumOf { it.kbps }
        val encoder = sessions.values.firstNotNullOfOrNull { it.encoderName }
        AppState.update { st ->
            st.copy(
                status = if (stopped) st.status else ServerStatus.RUNNING,
                ip = primary?.ip,
                port = port,
                url = primary?.let { "http://${it.ip}:$port/" + if (requireCode) "?k=$accessCode" else "" },
                clients = sessions.size,
                videoClients = rtc,
                compatClients = compat,
                width = cap?.width ?: 0,
                height = cap?.height ?: 0,
                fps = measuredFps ?: st.fps,
                bitrateKbps = if (measuredFps != null) rtcKbps + jpegKbps else st.bitrateKbps,
                encoder = encoder ?: st.encoder,
                targetRes = resolution,
                targetFps = fps,
                targetMbps = bitrateMbps,
                error = null,
            )
        }
    }

    private fun broadcast(text: String) {
        sessions.values.forEach { it.conn.sendText(text) }
    }

    /** Called when the accessibility service connects/disconnects, so pages can update. */
    fun onInputAvailabilityChanged(available: Boolean) {
        broadcast("{\"t\":\"input\",\"available\":$available}")
    }

    fun stop() {
        if (stopped) return
        stopped = true
        if (active === this) active = null
        broadcast("{\"t\":\"bye\",\"reason\":\"Streaming was stopped on the phone.\"}")
        scheduler.shutdownNow()
        for (s in sessions.values) {
            closeRtc(s)
            s.conn.close()
        }
        sessions.clear()
        server?.stop()
        server = null
        synchronized(audioLock) { audioStreamer?.stop(); audioStreamer = null }
        try { capturer?.stopCapture() } catch (_: Exception) {}
        capturer = null
        jpeg?.shutdown()
        jpeg = null
        try { track?.dispose() } catch (_: Exception) {}
        track = null
        try { source?.dispose() } catch (_: Exception) {}
        source = null
        try { helper?.dispose() } catch (_: Exception) {}
        helper = null
        try { factory?.dispose() } catch (_: Exception) {}
        factory = null
        try { eglBase?.release() } catch (_: Exception) {}
        eglBase = null
        try { projection.stop() } catch (_: Exception) {}
    }

    private fun deviceName(): String =
        Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
            ?.takeIf { it.isNotBlank() } ?: Build.MODEL

    private open class SdpAdapter : SdpObserver {
        override fun onCreateSuccess(desc: SessionDescription?) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(error: String?) {}
        override fun onSetFailure(error: String?) {}
    }

    companion object {
        private val INPUT_TYPES = setOf("down", "move", "up", "gesture", "scroll", "key", "text", "nav")
        @Volatile private var webRtcInitialized = false

        /** The running engine, if any (used by the accessibility service to notify viewers). */
        @Volatile var active: StreamEngine? = null
            private set

        /** Current playout-buffer level baked into the field trials. */
        @Volatile private var currentBuffer = "balanced"

        // 1) Treat interfaces Android does not report as a "Network" (the hotspot, e.g. Samsung's
        //    swlan0) as usable – otherwise WebRTC ignores them.
        // 2) Don't bind sockets by interface-name substring ("wlan0" is a substring of "swlan0"),
        //    which would push hotspot traffic onto the Wi-Fi network.
        // 3) Tell the viewer how much to buffer (RTP playout-delay extension): a minimum keeps
        //    playback smooth through Wi-Fi jitter, a maximum stops the delay from growing.
        private fun fieldTrials(buffer: String): String {
            val (min, max) = when (buffer) {
                "low" -> 0 to 120
                "smooth" -> 150 to 450
                else -> 60 to 250
            }
            return "WebRTC-AndroidNetworkMonitor-IsAdapterAvailable/Disabled/" +
                "WebRTC-BindUsingInterfaceName/Disabled/" +
                "WebRTC-ForceSendPlayoutDelay/min_ms:$min,max_ms:$max/"
        }

        private fun ensureWebRtcInitialized(context: Context) {
            synchronized(this) {
                if (webRtcInitialized) return
                PeerConnectionFactory.initialize(
                    PeerConnectionFactory.InitializationOptions.builder(context.applicationContext)
                        .setFieldTrials(fieldTrials(currentBuffer))
                        .createInitializationOptions(),
                )
                webRtcInitialized = true
            }
        }

        /**
         * Field trials are read when a peer connection is built, and replacing them frees the old
         * string – so this is only done while no peer connection exists (the usual case when an
         * iPad starts or restarts its video). Otherwise the current level stays in effect.
         */
        @Suppress("DEPRECATION") // initializeFieldTrials is the supported way to change trials later.
        private fun setBufferLevel(buffer: String, noConnections: Boolean) {
            synchronized(this) {
                if (buffer == currentBuffer || !noConnections) return
                PeerConnectionFactory.initializeFieldTrials(fieldTrials(buffer))
                currentBuffer = buffer
            }
        }
    }
}
