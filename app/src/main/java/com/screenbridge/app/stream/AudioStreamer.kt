package com.screenbridge.app.stream

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection

/**
 * Streams the sound apps are playing (not the microphone) to viewers that asked for it.
 *
 * Uses Android 10+ AudioPlaybackCapture on the existing MediaProjection. Android requires the
 * RECORD_AUDIO permission for this even though only app playback is captured. Apps can opt out
 * of capture (some DRM video/music apps do), and calls and system sounds are never included.
 *
 * Format on the wire (binary WebSocket frame): 4-byte header [0x01, 0, 0, 0] followed by
 * 20 ms of 48 kHz stereo 16-bit little-endian PCM. JPEG frames always start with 0xFF, so the
 * page can tell the two apart. Silent chunks are skipped to save bandwidth.
 */
class AudioStreamer(
    private val context: Context,
    private val projection: MediaProjection,
    private val listeners: () -> Collection<ClientSession>,
) {
    @Volatile private var running = false
    private var record: AudioRecord? = null
    private var thread: Thread? = null

    /** @return null on success, otherwise a reason: "permission" or "unavailable". */
    fun start(): String? {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return "permission"
        }
        return try {
            val config = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build()
            val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            val rec = AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(maxOf(minBuf, CHUNK_BYTES * 8))
                .setAudioPlaybackCaptureConfig(config)
                .build()
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                return "unavailable"
            }
            rec.startRecording()
            record = rec
            running = true
            thread = Thread({ loop(rec) }, "audio-capture").apply {
                priority = Thread.MAX_PRIORITY
                isDaemon = true
                start()
            }
            null
        } catch (_: SecurityException) {
            "permission"
        } catch (_: Exception) {
            "unavailable"
        }
    }

    private fun loop(rec: AudioRecord) {
        val pcm = ByteArray(CHUNK_BYTES)
        while (running) {
            var read = 0
            while (read < CHUNK_BYTES && running) {
                val n = rec.read(pcm, read, CHUNK_BYTES - read, AudioRecord.READ_BLOCKING)
                if (n <= 0) break
                read += n
            }
            if (!running || read < CHUNK_BYTES) {
                if (read <= 0) Thread.sleep(5)
                continue
            }
            if (isSilent(pcm)) continue
            val frame = ByteArray(4 + CHUNK_BYTES)
            frame[0] = 1
            System.arraycopy(pcm, 0, frame, 4, CHUNK_BYTES)
            for (s in listeners()) {
                // Drop audio for a viewer whose connection is backed up rather than add delay.
                if (s.audio && s.conn.isOpen && s.conn.pendingFrames < 25) s.conn.sendBinary(frame)
            }
        }
    }

    private fun isSilent(b: ByteArray): Boolean {
        var i = 0
        while (i < b.size) {
            if (b[i].toInt() != 0) return false
            i += 1
        }
        return true
    }

    fun stop() {
        running = false
        try { record?.stop() } catch (_: Exception) {}
        try { thread?.join(200) } catch (_: Exception) {}
        try { record?.release() } catch (_: Exception) {}
        record = null
        thread = null
    }

    companion object {
        const val SAMPLE_RATE = 48_000
        /** 20 ms of 48 kHz stereo 16-bit. */
        const val CHUNK_BYTES = 960 * 2 * 2
    }
}
