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

    /** "auto" | "10" | "25" | "unlimited" */
    var speedCap: String
        get() = sp.getString("speedCap", "auto") ?: "auto"
        set(v) { sp.edit().putString("speedCap", v).apply() }

    fun isPaired(id: String) = peers().containsKey(id)

    fun checkToken(id: String, token: String) =
        token.isNotEmpty() && peers()[id]?.token == token

    companion object {
        fun randHex(bytes: Int): String {
            val b = ByteArray(bytes)
            SecureRandom().nextBytes(b)
            return b.joinToString("") { "%02x".format(it) }
        }
    }
}
