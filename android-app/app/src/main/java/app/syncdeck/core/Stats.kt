package app.syncdeck.core

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import android.os.SystemClock
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Small daily counters (bytes in and out, time spent transferring), kept on this device only. */
class Stats(ctx: Context) {
    private val sp = ctx.getSharedPreferences("syncdeck_stats", Context.MODE_PRIVATE)
    private val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    val bootAt = System.currentTimeMillis()

    private fun key(daysAgo: Int): String {
        val c = Calendar.getInstance()
        c.add(Calendar.DAY_OF_YEAR, -daysAgo)
        return fmt.format(c.time)
    }

    @Synchronized
    fun record(dir: String, bytes: Long, ms: Long) {
        val k = "d_" + key(0)
        val o = try { JSONObject(sp.getString(k, "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
        val f = if (dir == "up") "out" else "in"
        o.put(f, o.optLong(f) + bytes)
        o.put("ms", o.optLong("ms") + ms)
        sp.edit().putString(k, o.toString()).apply()
        // forget days older than 60
        val cut = "d_" + key(60)
        val e = sp.edit()
        for (name in sp.all.keys) if (name.startsWith("d_") && name < cut) e.remove(name)
        e.apply()
    }

    class Day(val label: String, val inB: Long, val outB: Long)

    class Summary(val week: List<Day>, val todayIn: Long, val todayOut: Long, val avgSpeed: Long)

    @Synchronized
    fun summary(): Summary {
        val days = ArrayList<Day>()
        var ms = 0L
        var bytes = 0L
        val names = SimpleDateFormat("EEE", Locale.US)
        for (i in 6 downTo 0) {
            val o = try { JSONObject(sp.getString("d_" + key(i), "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
            val c = Calendar.getInstance()
            c.add(Calendar.DAY_OF_YEAR, -i)
            days.add(Day(names.format(c.time), o.optLong("in"), o.optLong("out")))
            ms += o.optLong("ms")
            bytes += o.optLong("in") + o.optLong("out")
        }
        val t = days.last()
        return Summary(days, t.inB, t.outB, if (ms > 0) bytes * 1000 / ms else 0)
    }
}

/** What this device can tell about its own health. Anything it cannot read stays -1. */
object SysInfo {
    class Snap(
        val battery: Int, val charging: Boolean, val tempC: Int,
        val ramUsedPct: Int, val storageFree: Long, val storageTotal: Long, val uptimeSec: Long
    )

    fun read(ctx: Context): Snap {
        var bat = -1
        var charging = false
        var temp = -1
        try {
            val i: Intent? = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (i != null) {
                val lvl = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val sc = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                if (lvl >= 0 && sc > 0) bat = lvl * 100 / sc
                val st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
                val t = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1)
                if (t > 0) temp = t / 10
            }
        } catch (_: Exception) {
        }
        var ram = -1
        try {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            if (mi.totalMem > 0) ram = ((mi.totalMem - mi.availMem) * 100 / mi.totalMem).toInt()
        } catch (_: Exception) {
        }
        var free = -1L
        var total = -1L
        try {
            val sf = StatFs(Environment.getDataDirectory().path)
            free = sf.availableBytes
            total = sf.totalBytes
        } catch (_: Exception) {
        }
        return Snap(bat, charging, temp, ram, free, total, SystemClock.elapsedRealtime() / 1000)
    }
}
