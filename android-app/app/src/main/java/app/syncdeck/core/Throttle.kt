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
    private val onClose: (() -> Unit)? = null
) : InputStream() {
    override fun read(): Int {
        val b = src.read()
        if (b >= 0) { lim.acquire(1); onBytes?.invoke(1) }
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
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
    @Volatile var status = "active" // active | done | error
    @Volatile var err = ""
}
