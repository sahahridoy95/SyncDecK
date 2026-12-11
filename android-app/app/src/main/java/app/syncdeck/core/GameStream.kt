package app.syncdeck.core

import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.view.Surface
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer

/**
 * Plays the PC's game picture and sound: raw H.264 over HTTP into MediaCodec (hardware decoder),
 * PCM into AudioTrack. Everything is best effort: no sound is fine, a lost link is retried.
 */
class GameStream(
    private val engine: Engine,
    private val dev: Device,
    private val surface: Surface,
    private val w: Int,
    private val h: Int,
    private val fps: Int,
    private val quality: String,
    private val onInfo: (String) -> Unit,
    private val onError: (String) -> Unit,
    private val onFirstFrame: () -> Unit
) {
    @Volatile private var running = false
    @Volatile private var frames = 0
    @Volatile private var bytes = 0L
    @Volatile private var encoder = ""
    @Volatile private var shown = false
    private var video: Thread? = null
    private var audio: Thread? = null
    private var hud: Thread? = null
    @Volatile private var conn: HttpURLConnection? = null
    @Volatile private var aconn: HttpURLConnection? = null

    fun start() {
        if (running) return
        running = true
        video = Thread({ videoLoop() }, "game-video").also { it.start() }
        audio = Thread({ audioLoop() }, "game-audio").also { it.start() }
        hud = Thread({
            var lastF = 0
            var lastB = 0L
            while (running) {
                try { Thread.sleep(1000) } catch (_: InterruptedException) { return@Thread }
                val f = frames
                val b = bytes
                if (shown) onInfo("${f - lastF} fps  ${((b - lastB) * 8 / 1000000.0).let { "%.1f".format(it) }} Mbit  $encoder")
                lastF = f; lastB = b
            }
        }, "game-hud").also { it.start() }
    }

    fun stop() {
        running = false
        try { conn?.disconnect() } catch (_: Exception) {}
        try { aconn?.disconnect() } catch (_: Exception) {}
        video?.interrupt(); audio?.interrupt(); hud?.interrupt()
    }

    private fun url(path: String): String {
        val tok = engine.config.peers()[dev.id]?.token ?: ""
        fun e(s: String) = URLEncoder.encode(s, "UTF-8")
        return "http://${dev.ip}:${dev.port}$path?w=$w&h=$h&fps=$fps&q=${e(quality)}&pid=${e(engine.self.id)}&tok=${e(tok)}"
    }

    // ---- video ----

    private fun videoLoop() {
        var tries = 0
        while (running && tries < 4) {
            val before = frames
            val msg = try { playVideo() } catch (e: Exception) { e.message ?: "stream stopped" }
            if (!running) return
            if (frames > before) tries = 0 else tries++
            if (tries >= 4) { Diag.add("game: " + (msg ?: "stopped")); onError(msg ?: "Could not start the game picture"); return }
            try { Thread.sleep(700) } catch (_: InterruptedException) { return }
        }
    }

    /** Returns a short reason when the stream ended. */
    private fun playVideo(): String? {
        val c = URL(url("/api/game/video")).openConnection() as HttpURLConnection
        conn = c
        c.connectTimeout = 5000
        c.readTimeout = 15000
        val code = c.responseCode
        if (code != 200) {
            val t = try { c.errorStream?.bufferedReader()?.readText() ?: "" } catch (_: Exception) { "" }
            return when {
                code == 409 -> "Someone else is watching this PC already"
                code == 403 || code == 401 -> "This device is not paired with the PC"
                t.contains("engine", true) -> "The PC is still getting its video engine ready"
                else -> "The PC could not start the picture"
            }
        }
        encoder = c.getHeaderField("X-Encoder") ?: ""
        var dw = w
        var dh = h
        c.getHeaderField("X-Size")?.split("x")?.let { if (it.size == 2) { dw = it[0].toIntOrNull() ?: w; dh = it[1].toIntOrNull() ?: h } }
        val input = c.inputStream
        var codec: MediaCodec? = null
        var drain: Thread? = null
        try {
            var sps: ByteArray? = null
            var pps: ByteArray? = null
            val nals = NalSplitter()
            val tmp = ByteArray(64 * 1024)
            var frame = java.io.ByteArrayOutputStream()
            var frameKey = false
            var pts = 0L
            var haveFrame = false

            fun flush() {
                val cd = codec ?: return
                if (!haveFrame) return
                val data = frame.toByteArray()
                frame.reset()
                haveFrame = false
                val idx = cd.dequeueInputBuffer(100000)
                if (idx < 0) return // decoder is behind: drop, the next keyframe heals it
                val buf = cd.getInputBuffer(idx) ?: return
                buf.clear()
                if (data.size > buf.capacity()) { cd.queueInputBuffer(idx, 0, 0, 0, 0); return }
                buf.put(data)
                pts += 1000000L / fps.coerceAtLeast(1)
                cd.queueInputBuffer(idx, 0, data.size, pts, if (frameKey) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                frameKey = false
            }

            fun onNal(n: ByteArray) {
                if (n.size < 2) return
                val type = n[0].toInt() and 0x1f
                val sc = byteArrayOf(0, 0, 0, 1)
                when (type) {
                    7 -> { sps = n; if (codec != null) { flush() } }
                    8 -> {
                        pps = n
                        if (codec == null && sps != null) {
                            val f = MediaFormat.createVideoFormat("video/avc", dw, dh)
                            f.setByteBuffer("csd-0", ByteBuffer.wrap(sc + sps!!))
                            f.setByteBuffer("csd-1", ByteBuffer.wrap(sc + pps!!))
                            if (Build.VERSION.SDK_INT >= 30) f.setInteger("low-latency", 1)
                            if (Build.VERSION.SDK_INT >= 23) f.setInteger(MediaFormat.KEY_PRIORITY, 0)
                            val cd = MediaCodec.createDecoderByType("video/avc")
                            cd.configure(f, surface, null, 0)
                            cd.start()
                            codec = cd
                            drain = Thread({ drainLoop(cd) }, "game-drain").also { it.start() }
                        }
                    }
                    1, 5 -> {
                        if (codec == null) return
                        val firstSlice = (n[1].toInt() and 0x80) != 0 // first_mb_in_slice == 0 starts a new picture
                        if (firstSlice) flush()
                        if (type == 5) frameKey = true
                        frame.write(sc)
                        frame.write(n)
                        haveFrame = true
                    }
                    else -> {}
                }
            }

            while (running) {
                val r = input.read(tmp)
                if (r < 0) break
                bytes += r
                nals.feed(tmp, r) { onNal(it) }
            }
            return if (frames == 0) "The PC stopped sending video" else "Connection lost"
        } finally {
            try { drain?.interrupt() } catch (_: Exception) {}
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            try { input.close() } catch (_: Exception) {}
            try { c.disconnect() } catch (_: Exception) {}
        }
    }

    private fun drainLoop(cd: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        while (running) {
            try {
                val i = cd.dequeueOutputBuffer(info, 20000)
                if (i >= 0) {
                    cd.releaseOutputBuffer(i, true)
                    frames++
                    if (!shown) { shown = true; onFirstFrame() }
                }
            } catch (_: IllegalStateException) {
                return
            } catch (_: Exception) {
                return
            }
        }
    }

    /** Splits an Annex-B byte stream into NAL units (without start codes). */
    private class NalSplitter {
        private var buf = ByteArray(256 * 1024)
        private var len = 0

        fun feed(d: ByteArray, n: Int, out: (ByteArray) -> Unit) {
            if (len + n > buf.size) buf = buf.copyOf(Math.max(buf.size * 2, len + n))
            System.arraycopy(d, 0, buf, len, n)
            len += n
            var start = -1 // index of first byte after a start code
            var i = 0
            var consumed = 0
            while (i + 2 < len) {
                if (buf[i].toInt() == 0 && buf[i + 1].toInt() == 0 && buf[i + 2].toInt() == 1) {
                    if (start >= 0) {
                        var end = i
                        while (end > start && buf[end - 1].toInt() == 0) end--
                        if (end > start) out(buf.copyOfRange(start, end))
                        consumed = i
                    } else consumed = i
                    start = i + 3
                    i += 3
                } else i++
            }
            if (consumed > 0) {
                System.arraycopy(buf, consumed, buf, 0, len - consumed)
                len -= consumed
            }
            if (len > 8 * 1024 * 1024) len = 0 // garbage guard
        }
    }

    // ---- audio ----

    private fun audioLoop() {
        var track: AudioTrack? = null
        try {
            val c = URL(url("/api/game/audio")).openConnection() as HttpURLConnection
            aconn = c
            c.connectTimeout = 5000
            c.readTimeout = 20000
            if (c.responseCode != 200) return
            val rate = c.getHeaderField("X-Rate")?.toIntOrNull() ?: 48000
            val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            if (min <= 0) return
            @Suppress("DEPRECATION")
            val t = AudioTrack(AudioManager.STREAM_MUSIC, rate, AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT, min * 2, AudioTrack.MODE_STREAM)
            track = t
            t.play()
            val input: InputStream = c.inputStream
            val b = ByteArray(8192)
            while (running) {
                val r = input.read(b)
                if (r < 0) break
                if (r > 0) t.write(b, 0, r)
            }
        } catch (_: Exception) {
        } finally {
            try { track?.stop() } catch (_: Exception) {}
            try { track?.release() } catch (_: Exception) {}
        }
    }

    companion object {
        /** True when this device can show the picture (every phone and TV with Android 5.1+ has an H.264 decoder). */
        fun canDecode(): Boolean = try {
            val c = MediaCodec.createDecoderByType("video/avc"); c.release(); true
        } catch (_: Exception) { false }
    }
}
