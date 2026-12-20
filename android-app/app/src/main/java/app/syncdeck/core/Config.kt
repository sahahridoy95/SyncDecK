package app.syncdeck.core

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import org.json.JSONObject
import java.security.SecureRandom

/** Everything is saved on this device only (SharedPreferences). */
class Config(ctx: Context) {
    private val sp = ctx.getSharedPreferences("syncdeck", Context.MODE_PRIVATE)

    val deviceId: String
    val deviceName: String
    val deviceType: String

    init {
        var id = sp.getString("deviceId", null)
        if (id == null) {
            id = randHex(8)
            sp.edit().putString("deviceId", id).apply()
        }
        deviceId = id
        val maker = Build.MANUFACTURER ?: ""
        val model = Build.MODEL ?: "Android"
        deviceName = if (model.startsWith(maker, ignoreCase = true)) model else "$maker $model".trim()
        val um = ctx.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager
        deviceType = if (um.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION) "tv" else "phone"
    }

    @Synchronized
    fun peers(): Map<String, Peer> {
        val out = LinkedHashMap<String, Peer>()
        try {
            val o = JSONObject(sp.getString("peers", "{}") ?: "{}")
            for (k in o.keys()) {
                val p = o.getJSONObject(k)
                out[k] = Peer(k, p.optString("name"), p.optString("type"), p.optString("token"))
            }
        } catch (_: Exception) {
        }
        return out
    }

    @Synchronized
    fun addPeer(p: Peer) {
        val all = peers().toMutableMap()
        all[p.id] = p
        val o = JSONObject()
        for ((k, v) in all) {
            o.put(k, JSONObject().put("name", v.name).put("type", v.type).put("token", v.token))
        }
        sp.edit().putString("peers", o.toString()).apply()
    }

    @Synchronized
    fun removePeers(ids: Collection<String>) {
        val all = peers().toMutableMap()
        if (!all.keys.removeAll(ids.toSet())) return
        val o = JSONObject()
        for ((k, v) in all) o.put(k, JSONObject().put("name", v.name).put("type", v.type).put("token", v.token))
        sp.edit().putString("peers", o.toString()).apply()
    }

    /** Old copies of the same device (same name and kind, older id after a reinstall) are not kept. */
    @Synchronized
    fun dropTwins(keep: Peer) {
        removePeers(peers().values.filter { it.id != keep.id && it.type == keep.type && it.name.equals(keep.name, true) }.map { it.id })
    }

    /** "auto" | "10" | "25" | "unlimited" */
    var speedCap: String
        get() = sp.getString("speedCap", "auto") ?: "auto"
        set(v) { sp.edit().putString("speedCap", v).apply() }

    /** "auto" | "dark" | "light" */
    var mode: String
        get() = sp.getString("mode", if (deviceType == "tv") "dark" else "auto") ?: "auto"
        set(v) { sp.edit().putString("mode", v).apply() }

    /** "cyan" | "green" | "violet" | "orange" | "blue" */
    /** "en" or "bn" */
    var lang: String
        get() = sp.getString("lang", "en") ?: "en"
        set(v) { sp.edit().putString("lang", v).apply() }

    /** Touchpad speed in percent (60, 100, 150) and whether two-finger scroll is reversed. */
    var padSpeed: Int
        get() = sp.getInt("padSpeed", 100)
        set(v) { sp.edit().putInt("padSpeed", v).apply() }
    var padScrollFlip: Boolean
        get() = sp.getBoolean("padScrollFlip", false)
        set(v) { sp.edit().putBoolean("padScrollFlip", v).apply() }

    /** "fast" | "balanced" | "best" for game streaming. */
    var gameQuality: String
        get() = sp.getString("gameQuality", "balanced") ?: "balanced"
        set(v) { sp.edit().putString("gameQuality", v).apply() }

    /** Wake-on-LAN: the MAC address each PC reported the last time it was online. */
    fun mac(id: String): String = sp.getString("mac_$id", "") ?: ""
    fun setMac(id: String, m: String) { if (m.isNotEmpty()) sp.edit().putString("mac_$id", m).apply() }

    var accent: String
        get() = sp.getString("accent", "cyan") ?: "cyan"
        set(v) { sp.edit().putString("accent", v).apply() }

    /** Manual off switch and a daily quiet window. */
    var paused: Boolean
        get() = sp.getBoolean("paused", false)
        set(v) { sp.edit().putBoolean("paused", v).apply() }
    var schedOn: Boolean
        get() = sp.getBoolean("schedOn", false)
        set(v) { sp.edit().putBoolean("schedOn", v).apply() }
    var schedFrom: String
        get() = sp.getString("schedFrom", "23:00") ?: "23:00"
        set(v) { sp.edit().putString("schedFrom", v).apply() }
    var schedTo: String
        get() = sp.getString("schedTo", "07:00") ?: "07:00"
        set(v) { sp.edit().putString("schedTo", v).apply() }

    /** Game pad layout and the custom button mapping per layout (control id -> logical button). */
    var padLayout: String
        get() = sp.getString("padLayout", "xbox") ?: "xbox"
        set(v) { sp.edit().putString("padLayout", v).apply() }
    fun padMap(layout: String): Map<String, String> {
        val out = HashMap<String, String>()
        try {
            val o = JSONObject(sp.getString("padmap_$layout", "{}") ?: "{}")
            for (k in o.keys()) out[k] = o.getString(k)
        } catch (_: Exception) {
        }
        return out
    }
    fun setPadMap(layout: String, m: Map<String, String>) {
        val o = JSONObject()
        for ((k, v) in m) o.put(k, v)
        sp.edit().putString("padmap_$layout", o.toString()).apply()
    }

    private fun minutes(s: String): Int {
        val p = s.split(":")
        return if (p.size == 2) (p[0].toIntOrNull() ?: 0) * 60 + (p[1].toIntOrNull() ?: 0) else 0
    }

    /** False while switched off or inside the quiet window. */
    fun active(): Boolean {
        if (paused) return false
        if (schedOn) {
            val c = java.util.Calendar.getInstance()
            val now = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE)
            val f = minutes(schedFrom)
            val t = minutes(schedTo)
            val inside = if (f == t) false else if (f < t) now in f until t else (now >= f || now < t)
            if (inside) return false
        }
        return true
    }

    fun isPaired(id: String) = peers().containsKey(id)

    /** The nickname the user gave a device (empty when none). */
    fun nick(id: String): String = sp.getString("nick_$id", "") ?: ""

    /** Accent colour the user picked for a device, or 0 for none. */
    fun color(id: String): Int = sp.getInt("color_$id", 0)

    fun setColor(id: String, c: Int) {
        sp.edit().apply { if (c == 0) remove("color_$id") else putInt("color_$id", c) }.apply()
    }

    fun setNick(id: String, nick: String) {
        val n = nick.trim().take(40)
        sp.edit().apply { if (n.isEmpty()) remove("nick_$id") else putString("nick_$id", n) }.apply()
    }

    fun checkToken(id: String, token: String): Boolean {
        val t = peers()[id]?.token ?: return false
        return token.isNotEmpty() && java.security.MessageDigest.isEqual(t.toByteArray(), token.toByteArray())
    }

    /** What a paired device may do here: "all" (default), "files" or "view". Unknown devices get "view". */
    fun level(id: String): String {
        if (peers()[id] == null) return "view"
        val l = sp.getString("level_$id", "all") ?: "all"
        return if (l == "files" || l == "view") l else "all"
    }

    fun setLevel(id: String, level: String) {
        if (level != "all" && level != "files" && level != "view") return
        sp.edit().apply { if (level == "all") remove("level_$id") else putString("level_$id", level) }.apply()
    }

    fun levelRank(l: String) = when (l) { "view" -> 1; "files" -> 2; else -> 3 }

    companion object {
        fun randHex(bytes: Int): String {
            val b = ByteArray(bytes)
            SecureRandom().nextBytes(b)
            return b.joinToString("") { "%02x".format(it) }
        }
    }
}
