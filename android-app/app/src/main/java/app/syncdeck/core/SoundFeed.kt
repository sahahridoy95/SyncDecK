package app.syncdeck.core

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import androidx.annotation.RequiresApi
import java.io.InputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** The sound of the shared screen (music, videos) as 16-bit stereo PCM. Needs Android 10 or newer. */
object SoundFeed {
    const val RATE = 48000
    @Volatile var running = false
        private set
    private val listeners = CopyOnWriteArrayList<LinkedBlockingQueue<ByteArray>>()

    @RequiresApi(29)
    @SuppressLint("MissingPermission") // the caller checked RECORD_AUDIO
    fun start(p: MediaProjection) {
        if (running) return
        val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build()
        val what = AudioPlaybackCaptureConfiguration.Builder(p)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()
        val rec = AudioRecord.Builder().setAudioFormat(format).setAudioPlaybackCaptureConfig(what)
            .setBufferSizeInBytes(RATE).build()
        rec.startRecording()
        running = true
        Thread {
            val buf = ByteArray(3840) // 20 ms
            try {
                while (running) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n < 0) break
                    if (n == 0 || listeners.isEmpty()) continue
                    val copy = buf.copyOf(n)
                    for (q in listeners) if (!q.offer(copy)) { q.clear(); q.offer(copy) } // slow viewer: skip ahead
                }
            } catch (_: Exception) {
            } finally {
                running = false
                try { rec.stop() } catch (_: Exception) {}
                rec.release()
            }
        }.start()
    }

    fun stop() {
        running = false
    }

    /** One viewer's stream; ends when sharing stops. */
    fun open(): InputStream = object : InputStream() {
        private val q = LinkedBlockingQueue<ByteArray>(25) // half a second at most
        private var cur = ByteArray(0)
        private var at = 0

        init {
            listeners.add(q)
        }

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            while (at >= cur.size) {
                if (!running) return -1
                cur = q.poll(200, TimeUnit.MILLISECONDS) ?: continue
                at = 0
            }
            val n = minOf(len, cur.size - at)
            System.arraycopy(cur, at, b, off, n)
            at += n
            return n
        }

        override fun close() {
            listeners.remove(q)
        }
    }
}
