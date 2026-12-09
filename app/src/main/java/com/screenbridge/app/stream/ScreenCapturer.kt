package com.screenbridge.app.stream

import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.os.Build
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Display
import android.view.Surface
import android.view.WindowManager
import org.webrtc.CapturerObserver
import org.webrtc.SurfaceTextureHelper
import org.webrtc.ThreadUtils
import org.webrtc.VideoCapturer
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Screen capturer built directly on MediaProjection + VirtualDisplay, rendering into a
 * WebRTC SurfaceTextureHelper (GPU texture -> hardware encoder, no CPU copies).
 *
 * Why not WebRTC's ScreenCapturerAndroid: on Android 14+ a MediaProjection may create only
 * one VirtualDisplay, so rotation must be handled with VirtualDisplay.resize(), and the
 * projection callback must be registered before capture starts. Doing it here keeps full
 * control on Android 16.
 *
 * Frame pacing: the display may compose at 120 Hz. Instead of dropping surplus frames (which
 * could drop the *last* frame of an animation and leave a stale picture), a too-early frame is
 * held and delivered at the next slot; while it is held the SurfaceTexture just keeps the newest
 * image, so the latest content is always what gets sent.
 *
 * Idle refresh: a VirtualDisplay produces no frames while the screen is static. New viewers and
 * packet-loss recovery need a frame to build a key frame from, so when idle we briefly re-attach
 * the surface, which makes the system compose one fresh frame (~1 frame per second while idle).
 */
class ScreenCapturer(
    context: Context,
    private val projection: MediaProjection,
    private val listener: Listener,
) : VideoCapturer, VideoSink {

    interface Listener {
        fun onProjectionStopped()
        fun onCaptureSizeChanged(width: Int, height: Int)
    }

    private val appContext = context.applicationContext
    private val displayManager = appContext.getSystemService(DisplayManager::class.java)
    private var windowContext: Context? = null

    private lateinit var helper: SurfaceTextureHelper
    private lateinit var observer: CapturerObserver
    private var surface: Surface? = null
    private var virtualDisplay: VirtualDisplay? = null

    /** Target length of the short side, in pixels. */
    private var shortSide = 720
    @Volatile var fps = 30
    @Volatile var width = 0; private set
    @Volatile var height = 0; private set

    /** Extra consumer of delivered frames (JPEG compatibility stream). Called on the capture thread. */
    @Volatile var frameTap: ((VideoFrame) -> Unit)? = null

    val deliveredFrames = AtomicInteger(0)

    private var pending: VideoFrame? = null
    private var lastDeliveredNs = 0L
    private var lastDeliveredAtMs = 0L
    private var lastRefreshAtMs = 0L
    private var started = false

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            listener.onProjectionStopped()
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY) updateSize()
        }
    }

    private val deliverPending = Runnable {
        val f = pending ?: return@Runnable
        pending = null
        deliver(f)
        f.release()
    }

    private val idleTick = object : Runnable {
        override fun run() {
            if (!started) return
            val now = SystemClock.uptimeMillis()
            if (now - lastDeliveredAtMs > 800 && now - lastRefreshAtMs > 1000) refresh()
            helper.handler.postDelayed(this, 250)
        }
    }

    override fun initialize(surfaceTextureHelper: SurfaceTextureHelper, context: Context, capturerObserver: CapturerObserver) {
        helper = surfaceTextureHelper
        observer = capturerObserver
    }

    /**
     * @param width target short-side length in pixels (480/720/1080). The long side follows the
     *   phone's aspect ratio. [height] is ignored.
     */
    override fun startCapture(width: Int, height: Int, framerate: Int) {
        shortSide = width
        fps = framerate.coerceIn(5, 60)
        ThreadUtils.invokeAtFrontUninterruptibly(helper.handler, Runnable {
            val size = computeSize()
            this.width = size[0]
            this.height = size[1]
            helper.setTextureSize(size[0], size[1])
            val s = Surface(helper.surfaceTexture)
            surface = s
            // Android 14+: the callback must be registered before createVirtualDisplay().
            projection.registerCallback(projectionCallback, helper.handler)
            virtualDisplay = projection.createVirtualDisplay(
                "ScreenBridge",
                size[0], size[1], size[2],
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                s, null, helper.handler,
            )
            started = true
            observer.onCapturerStarted(true)
            helper.startListening(this)
            displayManager.registerDisplayListener(displayListener, helper.handler)
            helper.handler.postDelayed(idleTick, 500)
        })
    }

    override fun onFrame(frame: VideoFrame) {
        val interval = 1_000_000_000L / fps
        val now = System.nanoTime()
        pending?.let { it.release(); pending = null }
        helper.handler.removeCallbacks(deliverPending)
        val since = now - lastDeliveredNs
        if (since >= interval * 9 / 10) {
            deliver(frame)
        } else {
            frame.retain()
            pending = frame
            val delayMs = ((interval - since) / 1_000_000L).coerceAtLeast(1L)
            helper.handler.postDelayed(deliverPending, delayMs)
        }
    }

    private fun deliver(frame: VideoFrame) {
        lastDeliveredNs = System.nanoTime()
        lastDeliveredAtMs = SystemClock.uptimeMillis()
        deliveredFrames.incrementAndGet()
        observer.onFrameCaptured(frame)
        try {
            frameTap?.invoke(frame)
        } catch (_: Exception) {
        }
    }

    /** Change resolution (short side) and frame rate while capturing. */
    fun setTarget(shortSidePx: Int, framerate: Int) {
        fps = framerate.coerceIn(5, 60)
        if (!started) { shortSide = shortSidePx; return }
        helper.handler.post {
            if (shortSide != shortSidePx) {
                shortSide = shortSidePx
                updateSize()
            }
        }
    }

    /** Ask for a fresh frame soon (e.g. a new viewer joined). */
    fun requestRefresh() {
        if (!started) return
        helper.handler.post { refresh() }
    }

    private fun refresh() {
        val vd = virtualDisplay ?: return
        val s = surface ?: return
        lastRefreshAtMs = SystemClock.uptimeMillis()
        try {
            vd.surface = null
            vd.surface = s
        } catch (_: Exception) {
        }
    }

    private fun updateSize() {
        if (!started) return
        val size = computeSize()
        if (size[0] == width && size[1] == height) return
        width = size[0]
        height = size[1]
        helper.setTextureSize(size[0], size[1])
        try {
            virtualDisplay?.resize(size[0], size[1], size[2])
        } catch (_: Exception) {
        }
        listener.onCaptureSizeChanged(size[0], size[1])
        refresh()
    }

    /** Returns [width, height, densityDpi] for the virtual display in the current rotation. */
    private fun computeSize(): IntArray {
        val (realW, realH) = realDisplaySize()
        val realShort = min(realW, realH).coerceAtLeast(1)
        val targetShort = min(shortSide, realShort)
        val scale = targetShort.toDouble() / realShort
        // Multiples of 16 keep hardware encoders from cropping (which would offset touches).
        val w = max(16, align16(realW * scale))
        val h = max(16, align16(realH * scale))
        val dpi = max(72, (appContext.resources.displayMetrics.densityDpi * scale).roundToInt())
        return intArrayOf(w, h, dpi)
    }

    private fun align16(v: Double): Int = ((v / 16.0).roundToInt() * 16)

    private fun realDisplaySize(): Pair<Int, Int> {
        val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && display != null) {
            try {
                val ctx = windowContext ?: appContext.createDisplayContext(display)
                    .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
                    .also { windowContext = it }
                val bounds = ctx.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
                var w = bounds.width()
                var h = bounds.height()
                // Window-context metrics can lag behind a rotation; trust the display rotation.
                val rotated = display.rotation == Surface.ROTATION_90 || display.rotation == Surface.ROTATION_270
                val longSide = max(w, h)
                val short = min(w, h)
                val landscape = if (naturalLandscape == null) {
                    naturalLandscape = if (rotated) h > w else w > h
                    w > h
                } else {
                    rotated != naturalLandscape
                }
                w = if (landscape) longSide else short
                h = if (landscape) short else longSide
                return w to h
            } catch (_: Exception) {
            }
        }
        @Suppress("DEPRECATION")
        val m = DisplayMetrics().also { display?.getRealMetrics(it) }
        return m.widthPixels.coerceAtLeast(1) to m.heightPixels.coerceAtLeast(1)
    }

    private var naturalLandscape: Boolean? = null

    override fun stopCapture() {
        if (!::helper.isInitialized) return
        ThreadUtils.invokeAtFrontUninterruptibly(helper.handler, Runnable {
            started = false
            helper.handler.removeCallbacks(idleTick)
            helper.handler.removeCallbacks(deliverPending)
            helper.stopListening()
            pending?.release()
            pending = null
            try { displayManager.unregisterDisplayListener(displayListener) } catch (_: Exception) {}
            try { virtualDisplay?.release() } catch (_: Exception) {}
            virtualDisplay = null
            surface?.release()
            surface = null
            try { projection.unregisterCallback(projectionCallback) } catch (_: Exception) {}
            observer.onCapturerStopped()
        })
    }

    override fun changeCaptureFormat(width: Int, height: Int, framerate: Int) {
        fps = framerate.coerceIn(5, 60)
    }

    override fun dispose() {}

    override fun isScreencast(): Boolean = true
}
