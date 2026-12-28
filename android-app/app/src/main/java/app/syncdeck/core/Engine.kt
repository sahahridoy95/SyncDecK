package app.syncdeck.core

import android.content.Context
import fi.iki.elonen.NanoHTTPD
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.CopyOnWriteArrayList
import java.security.MessageDigest
import java.security.SecureRandom

class Reply(val status: Int, val body: JSONObject)

private class Pending(
    val code: String, val peerId: String, val peerName: String, val peerType: String,
    val expires: Long, var attempts: Int = 0
)

/** Owns discovery, the local HTTP server, and pairing. One per app process. */
class Engine private constructor(private val appCtx: Context) {
    val context: Context get() = appCtx
    val config = Config(appCtx)
    val self = Self(config.deviceId, config.deviceName, config.deviceType)
    val discovery = Discovery(self, Protocol.HTTP_PORT)
    private var server: ApiServer? = null
    private var started = false
    private var pending: Pending? = null
    val limiter = Limiter()
    val stats = Stats(appCtx)
    val transfers = CopyOnWriteArrayList<Transfer>()
    private var nextId = 0

    /** Last time something needed us (screen open, another device talking to us, a transfer). */
    @Volatile var lastActive = System.currentTimeMillis()
    fun touch() { lastActive = System.currentTimeMillis() }
    fun isBusy() = transfers.any { it.live() }

    /** Called when another device asks to pair, so the service can show the code even if the app is closed. */
    @Volatile var onPairShown: ((String, String) -> Unit)? = null

    init {
        applyCap()
        discovery.mute = { !config.active() }
    }

    fun applyCap() {
        limiter.setMBps(when (config.speedCap) { "10" -> 10; "25" -> 25; "unlimited" -> 0; else -> 20 })
    }

    fun newTransfer(name: String, peer: String, dir: String, total: Long): Transfer {
        synchronized(transfers) {
            val t = Transfer(++nextId, name, peer, dir, total)
            transfers.add(t)
            while (transfers.size > 20) transfers.removeAt(0)
            return t
        }
    }

    fun finish(t: Transfer, err: String?) {
        if (t.cancelled) { t.err = "cancelled"; t.status = "cancelled"; return }
        t.err = err ?: ""
        t.status = if (err == null) "done" else "error"
        if (err == null) stats.record(t.dir, t.done, System.currentTimeMillis() - t.start)
    }

    /** Pause, resume, cancel or remove a transfer row. */
    fun control(id: Int, action: String) {
        val t = transfers.firstOrNull { it.id == id } ?: return
        when (action) {
            "pause" -> if (t.live()) { t.paused = true; t.status = "paused" }
            "resume" -> if (t.live()) { t.paused = false; t.status = "active" }
            "cancel" -> if (t.live()) { t.cancelled = true; t.paused = false }
            "clear" -> if (!t.live()) transfers.remove(t)
        }
    }

    fun clearFinished() { transfers.removeAll { !it.live() } }

    @Synchronized
    fun start() {
        if (started) return
        started = true
        try {
            server = ApiServer(this).also { it.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false) }
        } catch (_: Exception) {
        }
        discovery.start()
        watchPairs()
    }

    @Synchronized
    fun stop() {
        started = false
        discovery.stop()
        server?.stop()
        server = null
    }

    // ---------- server side ----------

    private fun reply(status: Int, ok: Boolean, error: String? = null): Reply {
        val o = JSONObject().put("ok", ok)
        if (error != null) o.put("error", error)
        return Reply(status, o)
    }

    fun info(): Reply = Reply(200, JSONObject().put("id", self.id).put("name", self.name)
        .put("type", self.type).put("v", Protocol.VERSION))

    // Stops one device on the Wi-Fi from spamming pairing requests or guessing the code.
    private val pairHits = HashMap<String, MutableList<Long>>()
    private val pairFails = HashMap<String, Int>()
    private val pairBlock = HashMap<String, Long>()

    private fun pairLocked(ip: String): Boolean = (pairBlock[ip] ?: 0L) > System.currentTimeMillis()

    private fun pairLock(ip: String) { pairBlock[ip] = System.currentTimeMillis() + 600_000L }

    private fun pairFail(ip: String): Boolean {
        val n = (pairFails[ip] ?: 0) + 1
        pairFails[ip] = n
        return n >= 8
    }

    private fun pairGuardAllow(ip: String): Boolean {
        val now = System.currentTimeMillis()
        if (pairLocked(ip)) return false
        val l = pairHits.getOrPut(ip) { mutableListOf() }
        l.removeAll { now - it >= 60_000L }
        if (l.size >= 4) return false
        l.add(now)
        return true
    }

    /** Another device wants to pair: we create a code and show it on OUR screen. */
    @Synchronized
    fun onPairRequest(b: JSONObject, ip: String = ""): Reply {
        if (!config.active()) return reply(503, false, "switched off")
        if (!pairGuardAllow(ip)) return reply(429, false, "too many requests")
        val id = b.optString("id")
        if (id.isEmpty()) return reply(400, false, "bad request")
        touch()
        val cur = pending
        if (cur != null && System.currentTimeMillis() < cur.expires && cur.peerId != id) {
            return reply(409, false, "busy") // another pairing is in progress
        }
        val code = String.format("%06d", SecureRandom().nextInt(1_000_000))
        pending = Pending(code, id, b.optString("name"), b.optString("type"),
            System.currentTimeMillis() + 120_000)
        onPairShown?.invoke(code, b.optString("name"))
        return reply(200, true)
    }

    @Synchronized
    fun onPairConfirm(b: JSONObject, ip: String = ""): Reply {
        if (pairLocked(ip)) return reply(429, false, "locked for a while")
        val id = b.optString("id")
        val p = pending
        if (p == null || p.peerId != id || System.currentTimeMillis() > p.expires) {
            pending = null
            return reply(403, false, "no active pairing")
        }
        p.attempts++
        if (p.attempts > 5) {
            pending = null
            pairLock(ip)
            return reply(403, false, "too many attempts")
        }
        if (!MessageDigest.isEqual(p.code.toByteArray(), b.optString("code").toByteArray())) {
            if (pairFail(ip)) pairLock(ip)
            return reply(403, false, "wrong code")
        }
        val token = Config.randHex(32)
        config.addPeer(Peer(p.peerId, p.peerName, p.peerType, token))
        config.dropTwins(Peer(p.peerId, p.peerName, p.peerType, token))
        pending = null
        return Reply(200, JSONObject().put("ok", true).put("token", token)
            .put("id", self.id).put("name", self.name).put("type", self.type))
    }

    /** Trusted devices reconnect automatically with their saved token. */
    fun onPing(peerId: String?, token: String?): Reply =
        if (!config.active()) reply(503, false, "switched off") else
        if (config.checkToken(peerId ?: "", token ?: "")) reply(200, true) else reply(401, false)

    /** The other device says it forgot us, so we forget it too. */
    fun onUnpair(peerId: String?, token: String?): Reply {
        if (!config.checkToken(peerId ?: "", token ?: "")) return reply(401, false)
        config.removePeers(listOf(peerId ?: ""))
        return reply(200, true)
    }

    /** Forgets devices here and tells the ones that are online to forget us. Call from the UI; it does its own thread. */
    fun forget(ids: Collection<String>) {
        val jobs = ids.mapNotNull { id -> discovery.online().firstOrNull { it.id == id }?.let { it to authHeaders(it) } }
        config.removePeers(ids)
        if (jobs.isNotEmpty()) Thread {
            for ((d, h) in jobs) try {
                val c = URL("http://${d.ip}:${d.port}/api/unpair").openConnection() as HttpURLConnection
                c.connectTimeout = 2000; c.readTimeout = 2000; c.requestMethod = "POST"
                for ((k, v) in h) c.setRequestProperty(k, v)
                c.responseCode; c.disconnect()
            } catch (_: Exception) {}
        }.start()
    }

    /** Every half minute: a trusted device that no longer trusts us (it was reinstalled) is dropped, so the list is honest. */
    private fun watchPairs() {
        Thread {
            while (started) {
                try { Thread.sleep(30_000) } catch (_: InterruptedException) { return@Thread }
                if (!config.active()) continue
                for (d in discovery.online()) {
                    if (!config.isPaired(d.id)) continue
                    try {
                        val c = open(d, "GET", "/api/ping", emptyMap())
                        c.connectTimeout = 3000; c.readTimeout = 3000
                        val code = c.responseCode
                        c.disconnect()
                        if (code == 401) config.removePeers(listOf(d.id))
                    } catch (_: Exception) {}
                }
            }
        }.also { it.isDaemon = true }.start()
    }

    /** (code, name of the device that asked) while a pairing is waiting. */
    @Synchronized
    fun pendingCode(): Pair<String, String>? {
        val p = pending ?: return null
        if (System.currentTimeMillis() > p.expires) {
            pending = null
            return null
        }
        return Pair(p.code, p.peerName)
    }

    // ---------- client side (call from a background thread) ----------

    private fun post(dev: Device, path: String, body: JSONObject): Reply {
        val c = URL("http://${dev.ip}:${dev.port}$path").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 4000
            c.readTimeout = 5000
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: "{}"
            val json = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
            return Reply(code, json)
        } finally {
            c.disconnect()
        }
    }

    private fun me() = JSONObject().put("id", self.id).put("name", self.name).put("type", self.type)

    /** Returns null on success, otherwise a short error message. */
    fun requestPair(dev: Device): String? = try {
        val r = post(dev, "/api/pair/request", me())
        if (r.status == 200) null else "That device refused"
    } catch (_: Exception) {
        "Could not reach ${dev.name}"
    }

    /** Returns null on success, otherwise a short error message. */
    fun confirmPair(dev: Device, code: String): String? = try {
        val r = post(dev, "/api/pair/confirm", me().put("code", code))
        val token = r.body.optString("token")
        if (r.status == 200 && token.isNotEmpty()) {
            config.addPeer(Peer(dev.id, dev.name, dev.type, token))
            config.dropTwins(Peer(dev.id, dev.name, dev.type, token))
            null
        } else {
            r.body.optString("error").ifEmpty { "Pairing failed" }
        }
    } catch (_: Exception) {
        "Could not reach ${dev.name}"
    }

    // ---------- remote control (client side) ----------

    /** Sends one remote action to a paired device. Call from a background thread. */
    fun ctl(dev: Device, body: JSONObject): JSONObject {
        // a Wi-Fi hiccup is retried quietly (twice) before the user ever sees an error
        var last: Exception? = null
        for (attempt in 0 until 3) {
            try { return ctlOnce(dev, body) } catch (e: java.io.IOException) {
                last = e
                try { Thread.sleep(300L * (attempt + 1)) } catch (_: InterruptedException) { break }
            }
        }
        Diag.add("ctl failed: " + (last?.message ?: "unknown"))
        throw last ?: java.io.IOException("no answer")
    }

    private fun ctlOnce(dev: Device, body: JSONObject): JSONObject {
        val c = open(dev, "POST", "/api/ctl", emptyMap())
        try {
            c.readTimeout = 6000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: "{}"
            val j = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
            if (code !in 200..299 && !j.has("error")) j.put("error", "device refused ($code)")
            if (code !in 200..299) j.put("ok", false)
            return j
        } finally {
            c.disconnect()
        }
    }

    private var udpSock: java.net.DatagramSocket? = null

    /** Fast small packets (trackpad, game pad) over UDP. */
    @Synchronized
    fun udp(dev: Device, kind: String, vararg f: Any) {
        try {
            val s = udpSock ?: java.net.DatagramSocket().also { udpSock = it }
            val tok = config.peers()[dev.id]?.token ?: return
            val msg = (listOf(self.id, tok, kind) + f.map { it.toString() }).joinToString("|").toByteArray()
            s.send(java.net.DatagramPacket(msg, msg.size, java.net.InetAddress.getByName(dev.ip), Protocol.UDP_INPUT_PORT))
        } catch (_: Exception) {
        }
    }

    /** Wake-on-LAN: the "magic packet" (6 x FF, then the MAC 16 times) to the whole local network. Call off the main thread. */
    fun wake(mac: String) {
        try {
            val m = mac.split(":", "-").map { it.trim().toInt(16).toByte() }
            if (m.size != 6) return
            val pkt = ByteArray(6 + 16 * 6)
            for (i in 0 until 6) pkt[i] = 0xFF.toByte()
            for (r in 0 until 16) for (i in 0 until 6) pkt[6 + r * 6 + i] = m[i]
            java.net.DatagramSocket().use { s ->
                s.broadcast = true
                for (port in intArrayOf(9, 7)) s.send(java.net.DatagramPacket(pkt, pkt.size, java.net.InetAddress.getByName("255.255.255.255"), port))
            }
        } catch (_: Exception) {
        }
    }

    fun screenUrl(dev: Device): String {
        val tok = config.peers()[dev.id]?.token ?: ""
        return "http://${dev.ip}:${dev.port}/api/screen?pid=${enc(self.id)}&tok=${enc(tok)}"
    }

    // ---------- files, streaming, transfers ----------

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun open(dev: Device, method: String, path: String, q: Map<String, String>, from: Long = 0L): HttpURLConnection {
        val qs = q.entries.joinToString("&") { enc(it.key) + "=" + enc(it.value) }
        val c = URL("http://${dev.ip}:${dev.port}$path" + (if (qs.isEmpty()) "" else "?$qs"))
            .openConnection() as HttpURLConnection
        c.connectTimeout = 4000
        c.readTimeout = 60000
        c.requestMethod = method
        for ((k, v) in authHeaders(dev)) c.setRequestProperty(k, v)
        if (from > 0) c.setRequestProperty("Range", "bytes=$from-")
        return c
    }

    fun authHeaders(dev: Device): Map<String, String> =
        mapOf("X-Peer-Id" to self.id, "X-Token" to (config.peers()[dev.id]?.token ?: ""))

    fun streamUrl(dev: Device, share: String, rel: String): String {
        val tok = config.peers()[dev.id]?.token ?: ""
        return "http://${dev.ip}:${dev.port}/api/file?share=${enc(share)}&path=${enc(rel)}&pid=${enc(self.id)}&tok=${enc(tok)}"
    }

    /** Lists shares ("/api/shares") or a folder ("/api/list"). Call from a background thread. */
    fun getJson(dev: Device, path: String, q: Map<String, String>): JSONObject {
        val c = open(dev, "GET", path, q)
        try {
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: "{}"
            val json = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
            if (code != 200) throw Exception(json.optString("error").ifEmpty { "device refused ($code)" })
            return json
        } finally {
            c.disconnect()
        }
    }

    /** Reads the PC's home board, or makes one change to it. Call from a background thread. */
    fun board(dev: Device, change: JSONObject?, path: String = "/api/board"): JSONObject {
        if (change == null) return getJson(dev, path, emptyMap())
        val c = open(dev, "POST", path, emptyMap())
        try {
            c.readTimeout = 8000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(change.toString().toByteArray()) }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: "{}"
            val json = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
            if (code != 200) throw Exception(json.optString("error").ifEmpty { "device refused ($code)" })
            return json
        } finally {
            c.disconnect()
        }
    }

    /** Pulls one file into Downloads/SyncDecK in the background. */
    fun download(dev: Device, share: String, rel: String, name: String): Transfer {
        val t = newTransfer(name, dev.name, "down", 0)
        Thread {
            var target: SaveTarget? = null
            var ok = false
            try {
                var attempt = 0
                while (true) {
                    val have = t.done
                    try {
                        // After a dropped connection the same file is continued from the byte where it stopped.
                        val c = open(dev, "GET", "/api/file", mapOf("share" to share, "path" to rel), have)
                        val code = c.responseCode
                        if (code != 200 && code != 206) throw java.io.IOException("device refused")
                        if (have > 0 && code == 200) throw java.io.IOException("cannot continue")
                        val tg = target ?: run {
                            t.total = (c.getHeaderField("Content-Length")?.toLongOrNull() ?: -1L)
                            Storage.open(appCtx, name).also { target = it }
                        }
                        ThrottledInputStream(c.inputStream, limiter, { t.done += it }, { t.gate() }).use { it.copyTo(tg.out, 65536) }
                        c.disconnect()
                        break
                    } catch (e: Exception) {
                        val m = e.message ?: ""
                        if (t.cancelled || attempt >= 3 || m == "device refused" || m == "cannot continue") throw e
                        attempt++
                        Thread.sleep(2000L * attempt)
                    }
                }
                ok = t.total < 0 || t.done == t.total
                if (!ok) t.err = "incomplete"
            } catch (e: Exception) {
                t.err = e.message ?: "failed"
            } finally {
                try { target?.out?.close() } catch (_: Exception) {}
                target?.let { it.finish(ok) }
            }
            finish(t, if (ok) null else t.err.ifEmpty { "failed" })
        }.start()
        return t
    }

    /** Pushes a file to another device in the background. */
    fun send(dev: Device, name: String, size: Long, input: InputStream) {
        Thread { sendNow(dev, name, size, input) }.start()
    }

    /** Sends many files one after another, so a whole gallery does not open hundreds of connections. */
    fun sendAll(dev: Device, items: List<Triple<String, Long, () -> InputStream?>>) {
        Thread {
            for ((name, size, open) in items) {
                val input = try { open() } catch (_: Exception) { null } ?: continue
                if (!sendNow(dev, name, size, input)) break
            }
        }.start()
    }

    private fun sendNow(dev: Device, name: String, size: Long, input: InputStream): Boolean {
        val t = newTransfer(name, dev.name, "up", size)
            var ok = false
            try {
                val c = open(dev, "PUT", "/api/upload", mapOf("name" to name))
                c.doOutput = true
                c.setFixedLengthStreamingMode(size)
                ThrottledInputStream(input, limiter, { t.done += it }, { t.gate() }).use { ins ->
                    c.outputStream.use { ins.copyTo(it, 65536) }
                }
                ok = c.responseCode == 200
                if (!ok) t.err = "device refused"
                c.disconnect()
            } catch (e: Exception) {
                t.err = e.message ?: "failed"
            }
            finish(t, if (ok) null else t.err.ifEmpty { "failed" })
        return ok
    }

    /** Receives a file straight to storage (no big memory use). */
    fun receive(peerId: String, name: String, length: Long, input: InputStream): Reply {
        if (length < 0) return reply(411, false, "length required")
        val target = try { Storage.open(appCtx, name) } catch (_: Exception) {
            return reply(500, false, "cannot save")
        }
        val t = newTransfer(target.name, config.peers()[peerId]?.name ?: peerId, "down", length)
        var ok = false
        try {
            val buf = ByteArray(65536)
            var left = length
            while (left > 0) {
                val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (n < 0) break
                t.gate()
                limiter.acquire(n)
                target.out.write(buf, 0, n)
                t.done += n
                left -= n
            }
            ok = left == 0L
        } catch (_: Exception) {
        } finally {
            try { target.out.close() } catch (_: Exception) {}
            target.finish(ok)
        }
        finish(t, if (ok) null else "incomplete")
        return if (ok) Reply(200, JSONObject().put("ok", true).put("saved", target.name))
        else reply(500, false, "incomplete")
    }

    companion object {
        @Volatile private var inst: Engine? = null
        fun get(ctx: Context): Engine =
            inst ?: synchronized(this) { inst ?: Engine(ctx.applicationContext).also { inst = it } }
    }
}

class ApiServer(private val e: Engine) : NanoHTTPD(Protocol.HTTP_PORT) {
    private fun status(code: Int) = when (code) {
        200 -> Response.Status.OK
        206 -> Response.Status.PARTIAL_CONTENT
        400 -> Response.Status.BAD_REQUEST
        401 -> Response.Status.UNAUTHORIZED
        403 -> Response.Status.FORBIDDEN
        404 -> Response.Status.NOT_FOUND
        409 -> Response.Status.CONFLICT
        411 -> Response.Status.LENGTH_REQUIRED
        503 -> Response.Status.SERVICE_UNAVAILABLE
        else -> Response.Status.INTERNAL_ERROR
    }

    private fun out(r: Reply): Response =
        newFixedLengthResponse(status(r.status), "application/json", r.body.toString())

    private fun err(code: Int, msg: String) = out(Reply(code, JSONObject().put("ok", false).put("error", msg)))

    private fun body(s: IHTTPSession): JSONObject {
        val files = HashMap<String, String>()
        s.parseBody(files)
        return JSONObject(files["postData"] ?: "{}")
    }

    /** Token in headers (apps, players) or in the URL (browser playback). Returns the peer id. */
    private fun authPeer(s: IHTTPSession): String? {
        var id = s.headers["x-peer-id"]
        var tok = s.headers["x-token"]
        if (id.isNullOrEmpty() && s.method == Method.GET) {
            id = s.parms["pid"]
            tok = s.parms["tok"]
        }
        val ok = e.config.checkToken(id ?: "", tok ?: "")
        if (ok) e.touch()
        return if (ok) id else null
    }

    override fun serve(session: IHTTPSession): Response {
        try {
            val post = session.method == Method.POST
            val uri = session.uri
            when (uri) {
                "/api/info" -> return out(e.info())
                "/api/pair/request" -> return if (post) out(e.onPairRequest(body(session), session.remoteIpAddress ?: "")) else err(400, "bad request")
                "/api/pair/confirm" -> return if (post) out(e.onPairConfirm(body(session), session.remoteIpAddress ?: "")) else err(400, "bad request")
                "/api/ping" -> return out(e.onPing(session.headers["x-peer-id"], session.headers["x-token"]))
                "/api/unpair" -> return if (post) out(e.onUnpair(session.headers["x-peer-id"], session.headers["x-token"])) else err(400, "bad request")
                "/api/ctl" -> {
                    if (!e.config.active()) return err(503, "switched off")
                    val who = authPeer(session) ?: return err(401, "not paired")
                    if (e.config.levelRank(e.config.level(who)) < 3) return err(403, "no permission")
                    val q = if (session.method == Method.POST) body(session) else JSONObject().put("a", session.parms["a"] ?: "")
                    return out(Reply(200, Control.handle(e.context, q)))
                }
                "/api/screen" -> {
                    if (!e.config.active()) return err(503, "switched off")
                    val who = authPeer(session) ?: return err(401, "not paired")
                    if (e.config.levelRank(e.config.level(who)) < 3) return err(403, "no permission")
                    if (!ScreenFeed.running) return err(404, "not sharing the screen")
                    return newChunkedResponse(Response.Status.OK, "multipart/x-mixed-replace; boundary=frame", MjpegStream())
                }
                "/api/shares", "/api/list", "/api/file", "/api/upload" -> {
                    if (!e.config.active()) return err(503, "switched off")
                    val peer = authPeer(session) ?: return err(401, "not paired")
                    if (uri == "/api/upload" && e.config.levelRank(e.config.level(peer)) < 2) return err(403, "no permission")
                    return files(session, uri, peer)
                }
            }
            return err(404, "not found")
        } catch (t: Exception) {
            return err(500, "error")
        }
    }

    private fun files(s: IHTTPSession, uri: String, peer: String): Response {
        val share = s.parms["share"] ?: ""
        val rel = s.parms["path"] ?: ""
        when (uri) {
            "/api/shares" -> {
                val arr = JSONArray()
                LocalShares.roots().forEachIndexed { i, r ->
                    arr.put(JSONObject().put("id", i.toString()).put("name", r.first))
                }
                return out(Reply(200, JSONObject().put("ok", true).put("shares", arr)))
            }
            "/api/list" -> {
                val dir = LocalShares.resolve(share, rel)
                if (dir == null || !dir.isDirectory) return err(404, "cannot open folder")
                val items = (dir.listFiles() ?: emptyArray())
                    .sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
                val arr = JSONArray()
                for (f in items) {
                    arr.put(JSONObject().put("name", f.name).put("dir", f.isDirectory)
                        .put("size", if (f.isDirectory) 0 else f.length()))
                }
                return out(Reply(200, JSONObject().put("ok", true).put("entries", arr)))
            }
            "/api/upload" -> {
                if (s.method != Method.PUT) return err(400, "use PUT")
                val len = s.headers["content-length"]?.toLongOrNull() ?: -1L
                return out(e.receive(peer, s.parms["name"] ?: "file", len, s.inputStream))
            }
        }
        // /api/file with Range support (206 Partial Content) so players can seek and stream
        val f = LocalShares.resolve(share, rel)
        if (f == null || !f.isFile) return err(404, "not found")
        val len = f.length()
        var start = 0L
        var end = len - 1
        var partial = false
        val range = s.headers["range"]
        if (range != null && range.startsWith("bytes=")) {
            val spec = range.substring(6).substringBefore(",")
            val a = spec.substringBefore("-")
            val b = spec.substringAfter("-", "")
            if (a.isEmpty()) {
                start = maxOf(0L, len - (b.toLongOrNull() ?: 0L))
            } else {
                start = a.toLongOrNull() ?: 0L
                if (b.isNotEmpty()) end = minOf(end, b.toLongOrNull() ?: end)
            }
            partial = true
            if (start >= len || start > end) {
                val r = newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, "text/plain", "")
                r.addHeader("Content-Range", "bytes */$len")
                return r
            }
        }
        val count = end - start + 1
        val input = java.io.FileInputStream(f)
        var skipped = 0L
        while (skipped < start) {
            val n = input.skip(start - skipped)
            if (n <= 0) break
            skipped += n
        }
        val whole = !partial
        val t = if (whole) e.newTransfer(f.name, e.config.peers()[peer]?.name ?: peer, "up", len) else null
        val stream = ThrottledInputStream(input, e.limiter, { n -> e.touch(); if (t != null) t.done += n }, { t?.gate() }) {
            if (t != null) e.finish(t, if (t.done >= t.total) null else "stopped")
        }
        val ext = f.name.substringAfterLast('.', "").lowercase()
        val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        val r = newFixedLengthResponse(if (partial) Response.Status.PARTIAL_CONTENT else Response.Status.OK, mime, stream, count)
        r.addHeader("Accept-Ranges", "bytes")
        if (partial) r.addHeader("Content-Range", "bytes $start-$end/$len")
        return r
    }
}
