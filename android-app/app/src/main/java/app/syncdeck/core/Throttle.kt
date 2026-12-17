package app.syncdeck.core

import java.io.InputStream

/** One shared speed cap for every transfer and stream on this device. */
class Limiter {
    private var bps = 20.0 * 1024 * 1024
    private var tokens = 0.0
    private var last = 0L

    @Synchronized
    fun setMBps(m: Int) { bps = m * 1024.0 * 1024.0 } // 0 = unlimited

    @Synchronized
    private fun reserve(n: Int): Long {
        if (bps <= 0) return 0
        val now = System.nanoTime()
        if (last != 0L) tokens += (now - last) / 1e9 * bps
        last = now
        val burst = maxOf(bps / 4, 65536.0)
        if (tokens > burst) tokens = burst
        tokens -= n
        return if (tokens < 0) (-tokens / bps * 1000).toLong() else 0
    }

    fun acquire(n: Int) {
        val ms = reserve(n)
        if (ms > 0) Thread.sleep(ms)
    }
}

class ThrottledInputStream(
    private val src: InputStream,
    private val lim: Limiter,
    private val onBytes: ((Int) -> Unit)?,
    private val gate: (() -> Unit)? = null,
    private val onClose: (() -> Unit)? = null
) : InputStream() {
    override fun read(): Int {
        gate?.invoke()
        val b = src.read()
        if (b >= 0) { lim.acquire(1); onBytes?.invoke(1) }
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        gate?.invoke()
        val n = src.read(b, off, minOf(len, 65536))
        if (n > 0) { lim.acquire(n); onBytes?.invoke(n) }
        return n
    }

    override fun close() {
        try { src.close() } finally { onClose?.invoke() }
    }
}

class Transfer(val id: Int, val name: String, val peer: String, val dir: String, @Volatile var total: Long) {
    @Volatile var done = 0L
    @Volatile var status = "active" // active | paused | done | error | cancelled
    @Volatile var err = ""
    @Volatile var paused = false
    @Volatile var cancelled = false
    val start = System.currentTimeMillis()
    @Volatile var speed = 0L
    private var lastAt = 0L
    private var lastDone = 0L

    /** Blocks while paused and throws once cancelled; called before every chunk. */
    fun gate() {
        while (paused && !cancelled) Thread.sleep(150)
        if (cancelled) throw java.io.IOException("cancelled")
    }

    fun live() = status == "active" || status == "paused"

    /** Updates the recent speed about once a second (called from the UI refresh). */
    fun sample() {
        val now = System.currentTimeMillis()
        if (status != "active") { speed = 0; return }
        if (lastAt == 0L) { lastAt = now; lastDone = done; return }
        if (now - lastAt >= 800) {
            speed = (done - lastDone) * 1000 / (now - lastAt)
            lastAt = now; lastDone = done
        }
    }
}
