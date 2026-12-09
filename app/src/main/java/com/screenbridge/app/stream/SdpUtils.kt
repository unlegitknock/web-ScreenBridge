package com.screenbridge.app.stream

/** Small, defensive SDP edits. Every function returns the input unchanged if anything looks odd. */
object SdpUtils {

    /** Moves the payload types of [codec] (and their RTX) to the front of the m=video line. */
    fun preferCodec(sdp: String, codec: String): String {
      return try {
        val lines = sdp.split("\r\n").toMutableList()
        val mIndex = lines.indexOfFirst { it.startsWith("m=video ") }
        if (mIndex < 0) return sdp
        val end = (mIndex + 1 until lines.size).firstOrNull { lines[it].startsWith("m=") } ?: lines.size
        val section = lines.subList(mIndex, end)
        val rtpmap = Regex("^a=rtpmap:(\\d+) ([^/]+)/")
        val apt = Regex("^a=fmtp:(\\d+) apt=(\\d+)")
        val preferred = LinkedHashSet<String>()
        section.forEach { l -> rtpmap.find(l)?.let { if (it.groupValues[2].equals(codec, true)) preferred += it.groupValues[1] } }
        if (preferred.isEmpty()) return sdp
        val rtx = section.mapNotNull { l -> apt.find(l)?.takeIf { it.groupValues[2] in preferred }?.groupValues?.get(1) }
        val m = lines[mIndex].split(' ')
        if (m.size < 4) return sdp
        val pts = m.drop(3)
        val first = pts.filter { it in preferred } + pts.filter { it in rtx }
        val reordered = first + pts.filter { it !in first }
        lines[mIndex] = (m.take(3) + reordered).joinToString(" ")
        lines.joinToString("\r\n")
      } catch (_: Exception) {
        sdp
      }
    }

    /**
     * Adds x-google bitrate hints to the browser's answer so the hardware encoder starts near the
     * chosen quality instead of slowly ramping up from 300 kbps (the network is local, not the internet).
     */
    fun tuneAnswer(sdp: String, maxKbps: Int): String {
      return try {
        val startKbps = (maxKbps * 0.6).toInt().coerceAtLeast(500)
        val minKbps = (maxKbps / 6).coerceIn(150, 1000)
        val params = "x-google-start-bitrate=$startKbps;x-google-min-bitrate=$minKbps;x-google-max-bitrate=$maxKbps"
        val lines = sdp.split("\r\n").toMutableList()
        val mIndex = lines.indexOfFirst { it.startsWith("m=video ") }
        if (mIndex < 0) return sdp
        val end = (mIndex + 1 until lines.size).firstOrNull { lines[it].startsWith("m=") } ?: lines.size
        val rtpmap = Regex("^a=rtpmap:(\\d+) (H264|VP8|VP9|AV1)/", RegexOption.IGNORE_CASE)
        val videoPts = (mIndex until end).mapNotNull { i -> rtpmap.find(lines[i])?.let { it.groupValues[1] to i } }
        val out = ArrayList<String>(lines.size + videoPts.size)
        for (i in lines.indices) {
            var line = lines[i]
            if (i in mIndex until end) {
                val fm = Regex("^a=fmtp:(\\d+) (.*)$").find(line)
                if (fm != null && videoPts.any { it.first == fm.groupValues[1] } && !line.contains("x-google-")) {
                    line = "$line;$params"
                }
            }
            out += line
            val pt = videoPts.firstOrNull { it.second == i }?.first
            if (pt != null && lines.subList(mIndex, end).none { it.startsWith("a=fmtp:$pt ") }) {
                out += "a=fmtp:$pt $params"
            }
        }
        out.joinToString("\r\n")
      } catch (_: Exception) {
        sdp
      }
    }

    /**
     * Keeps only ICE candidates on the local network the viewer is on (hotspot / Wi-Fi / USB),
     * so the browser never tries mobile-data or VPN addresses.
     */
    fun filterCandidates(sdp: String, allowedIps: Set<String>): String {
        if (allowedIps.isEmpty()) return sdp
        val lines = sdp.split("\r\n")
        val kept = lines.filter { l ->
            if (!l.startsWith("a=candidate:")) true
            else l.split(' ').getOrNull(4)?.let { it in allowedIps } ?: false
        }
        // Never strip everything: if nothing matched, fall back to the original.
        return if (kept.none { it.startsWith("a=candidate:") }) sdp else kept.joinToString("\r\n")
    }

    fun candidateAllowed(candidate: String, allowedIps: Set<String>): Boolean {
        if (allowedIps.isEmpty()) return true
        val ip = candidate.removePrefix("a=").split(' ').getOrNull(4) ?: return true
        return ip in allowedIps
    }
}
