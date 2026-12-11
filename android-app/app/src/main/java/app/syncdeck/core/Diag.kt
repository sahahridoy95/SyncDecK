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

    fun share(ctx: Context) {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text(ctx)).putExtra(Intent.EXTRA_SUBJECT, "SyncDecK problem report")
        try { ctx.startActivity(Intent.createChooser(i, "Send report").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
    }
}
