package app.syncdeck.core

import android.content.Context
import android.content.Intent
import android.os.Build
import app.syncdeck.BuildConfig

/** A small in-memory log of things that went wrong, so "Report a problem" can share it. No personal data. */
object Diag {
    private val lines = ArrayDeque<String>()

    @Synchronized fun add(msg: String) {
        lines.addLast(java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date()) + "  " + msg)
        while (lines.size > 80) lines.removeFirst()
    }

    @Synchronized fun text(ctx: Context): String {
        val sb = StringBuilder()
        sb.append("SyncDecK ").append(BuildConfig.VERSION_NAME).append(" build ").append(BuildConfig.VERSION_CODE).append('\n')
        sb.append("Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")  ")
            .append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
        sb.append("Type: ").append(Engine.get(ctx).config.deviceType).append("\n\n")
        if (lines.isEmpty()) sb.append("(nothing went wrong since the app started)\n") else for (l in lines) sb.append(l).append('\n')
        return sb.toString()
    }

    /** Remembers a crash so the next start can offer to send a report. */
    fun installCrashHandler(ctx: Context) {
        val app = ctx.applicationContext
        val old = Thread.getDefaultUncaughtExceptionHandler()
        if (old is CrashHandler) return
        Thread.setDefaultUncaughtExceptionHandler(CrashHandler(app, old))
    }

    private class CrashHandler(val app: Context, val next: Thread.UncaughtExceptionHandler?) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(t: Thread, e: Throwable) {
            try {
                val sw = java.io.StringWriter()
                e.printStackTrace(java.io.PrintWriter(sw))
                add("CRASH: " + sw.toString().take(1800))
                val sp = app.getSharedPreferences("diag", Context.MODE_PRIVATE)
                sp.edit().putString("crash", text(app)).putInt("crashes", sp.getInt("crashes", 0) + 1).commit()
            } catch (_: Throwable) {
            }
            next?.uncaughtException(t, e)
        }
    }

    /** After two crashes in a row the optional extras (charts, health card) stay off until the app runs fine for a while. */
    fun safeMode(ctx: Context): Boolean = ctx.getSharedPreferences("diag", Context.MODE_PRIVATE).getInt("crashes", 0) >= 2

    fun markHealthy(ctx: Context) {
        ctx.getSharedPreferences("diag", Context.MODE_PRIVATE).edit().putInt("crashes", 0).apply()
    }

    /** Returns the saved crash report once (and forgets it). */
    fun takeCrash(ctx: Context): String? {
        val sp = ctx.getSharedPreferences("diag", Context.MODE_PRIVATE)
        val s = sp.getString("crash", null) ?: return null
        sp.edit().remove("crash").apply()
        return s
    }

    fun shareText(ctx: Context, body: String) {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, body).putExtra(Intent.EXTRA_SUBJECT, "SyncDecK crash report")
        try { ctx.startActivity(Intent.createChooser(i, "Send report").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
    }

    fun share(ctx: Context) {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text(ctx)).putExtra(Intent.EXTRA_SUBJECT, "SyncDecK problem report")
        try { ctx.startActivity(Intent.createChooser(i, "Send report").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
    }
}
