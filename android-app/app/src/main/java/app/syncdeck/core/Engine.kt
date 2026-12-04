package app.syncdeck.core

import android.content.Context
import fi.iki.elonen.NanoHTTPD
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom

class Reply(val status: Int, val body: JSONObject)

private class Pending(
    val code: String, val peerId: String, val peerName: String, val peerType: String,
    val expires: Long, var attempts: Int = 0
)

/** Owns discovery, the local HTTP server, and pairing. One per app process. */
class Engine private constructor(ctx: Context) {
    val config = Config(ctx)
    val self = Self(config.deviceId, config.deviceName, config.deviceType)
    val discovery = Discovery(self, Protocol.HTTP_PORT)
    private var server: ApiServer? = null
    private var started = false
    private var pending: Pending? = null

    @Synchronized
    fun start() {
        if (started) return
        started = true
        try {
            server = ApiServer(this).also { it.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false) }
        } catch (_: Exception) {
        }
        discovery.start()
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

    /** Another device wants to pair: we create a code and show it on OUR screen. */
    @Synchronized
    fun onPairRequest(b: JSONObject): Reply {
        val id = b.optString("id")
        if (id.isEmpty()) return reply(400, false, "bad request")
        val code = String.format("%06d", SecureRandom().nextInt(1_000_000))
        pending = Pending(code, id, b.optString("name"), b.optString("type"),
            System.currentTimeMillis() + 120_000)
        return reply(200, true)
    }

    @Synchronized
    fun onPairConfirm(b: JSONObject): Reply {
        val id = b.optString("id")
        val p = pending
        if (p == null || p.peerId != id || System.currentTimeMillis() > p.expires) {
            pending = null
            return reply(403, false, "no active pairing")
        }
        p.attempts++
        if (p.attempts > 5) {
            pending = null
            return reply(403, false, "too many attempts")
        }
        if (!MessageDigest.isEqual(p.code.toByteArray(), b.optString("code").toByteArray())) {
            return reply(403, false, "wrong code")
        }
        val token = Config.randHex(32)
        config.addPeer(Peer(p.peerId, p.peerName, p.peerType, token))
        pending = null
        return Reply(200, JSONObject().put("ok", true).put("token", token)
            .put("id", self.id).put("name", self.name).put("type", self.type))
    }

    /** Trusted devices reconnect automatically with their saved token. */
    fun onPing(peerId: String?, token: String?): Reply =
        if (config.checkToken(peerId ?: "", token ?: "")) reply(200, true) else reply(401, false)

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
            null
        } else {
            r.body.optString("error").ifEmpty { "Pairing failed" }
        }
    } catch (_: Exception) {
        "Could not reach ${dev.name}"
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
        400 -> Response.Status.BAD_REQUEST
        401 -> Response.Status.UNAUTHORIZED
        403 -> Response.Status.FORBIDDEN
        404 -> Response.Status.NOT_FOUND
        else -> Response.Status.INTERNAL_ERROR
    }

    private fun out(r: Reply): Response =
        newFixedLengthResponse(status(r.status), "application/json", r.body.toString())

    private fun body(s: IHTTPSession): JSONObject {
        val files = HashMap<String, String>()
        s.parseBody(files)
        return JSONObject(files["postData"] ?: "{}")
    }

    override fun serve(session: IHTTPSession): Response {
        return try {
            val post = session.method == Method.POST
            when {
                session.uri == "/api/info" -> out(e.info())
                session.uri == "/api/pair/request" && post -> out(e.onPairRequest(body(session)))
                session.uri == "/api/pair/confirm" && post -> out(e.onPairConfirm(body(session)))
                session.uri == "/api/ping" ->
                    out(e.onPing(session.headers["x-peer-id"], session.headers["x-token"]))
                else -> out(Reply(404, JSONObject().put("ok", false)))
            }
        } catch (t: Exception) {
            out(Reply(500, JSONObject().put("ok", false)))
        }
    }
}
