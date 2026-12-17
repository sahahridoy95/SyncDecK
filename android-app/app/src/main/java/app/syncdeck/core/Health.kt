package app.syncdeck.core

import android.content.Context

/** A quick self-check. It only reads state and clears this app's own cache; it never touches personal files. */
object Health {
    class Item(val name: String, val ok: Boolean, val note: String)

    fun run(ctx: Context, e: Engine): Pair<Int, List<Item>> {
        val out = ArrayList<Item>()
        val si = SysInfo.read(ctx)
        if (si.storageFree >= 0) out.add(Item("Free storage", si.storageFree > 500L * 1024 * 1024, fmt(si.storageFree) + " free"))
        if (si.ramUsedPct >= 0) out.add(Item("Memory", si.ramUsedPct < 92, "${si.ramUsedPct}% in use"))
        if (si.battery >= 0) out.add(Item("Battery", si.battery > 15 || si.charging, "${si.battery}%" + if (si.charging) " charging" else ""))
        if (si.tempC >= 0) out.add(Item("Temperature", si.tempC < 45, "${si.tempC} C"))
        out.add(Item("Active", e.config.active(), if (e.config.active()) "Visible to other devices" else "Switched off"))
        val ids = e.config.peers().keys
        val on = e.discovery.online().count { it.id in ids }
        out.add(Item("Paired devices", ids.isEmpty() || on > 0, "$on of ${ids.size} online"))
        val failed = e.transfers.count { it.status == "error" }
        out.add(Item("Transfers", failed == 0, if (failed == 0) "No failures" else "$failed failed"))
        val good = out.count { it.ok }
        return Pair(if (out.isEmpty()) 100 else good * 100 / out.size, out)
    }

    /** Returns memory this app no longer needs. It never closes or touches other apps. */
    fun freeMemory(): Long {
        val rt = Runtime.getRuntime()
        val before = rt.totalMemory() - rt.freeMemory()
        System.gc()
        val after = rt.totalMemory() - rt.freeMemory()
        return (before - after).coerceAtLeast(0)
    }

    /** Size of this app's temporary files. */
    fun cacheSize(ctx: Context): Long = ctx.cacheDir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }

    fun clearCache(ctx: Context): Long {
        val before = cacheSize(ctx)
        ctx.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
        return before
    }

    fun fmt(n: Long): String = when {
        n > 1_000_000_000 -> String.format("%.1f GB", n / 1e9)
        n > 1_000_000 -> String.format("%.1f MB", n / 1e6)
        n > 1000 -> "${n / 1000} KB"
        else -> "$n B"
    }
}
