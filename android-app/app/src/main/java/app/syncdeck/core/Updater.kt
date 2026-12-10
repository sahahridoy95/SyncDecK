package app.syncdeck.core

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import app.syncdeck.BuildConfig
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Finds a newer version on GitHub and installs it from inside the app. */
object Updater {
    class Info(val build: Int, val apk: String?)

    private val asset get() = if (BuildConfig.TV) "SyncDecK-tv.apk" else "SyncDecK-phone.apk"

    /** Blocking. Returns null when there is no internet or no answer. */
    fun fetch(): Info? = try {
        val c = URL("https://api.github.com/repos/sahahridoy95/SyncDecK/releases/latest").openConnection() as HttpURLConnection
        c.connectTimeout = 6000
        c.readTimeout = 6000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        if (c.responseCode != 200) null else {
            val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            c.disconnect()
            val build = Regex("build=(\\d+)").find(j.optString("body"))?.groupValues?.get(1)?.toIntOrNull() ?: 0
            var apk: String? = null
            val arr = j.optJSONArray("assets")
            if (arr != null) for (i in 0 until arr.length()) {
                val a = arr.getJSONObject(i)
                if (a.optString("name") == asset) apk = a.optString("browser_download_url")
            }
            Info(build, apk)
        }
    } catch (e: Exception) {
        null
    }

    fun isNewer(i: Info?) = i != null && i.apk != null && i.build > BuildConfig.VERSION_CODE

    /** Blocking. Saves the new APK and returns it, or null if the download failed. */
    fun download(act: Activity, i: Info): File? = try {
        val dir = act.getExternalFilesDir(null) ?: act.cacheDir
        val f = File(dir, "update.apk")
        val c = URL(i.apk).openConnection() as HttpURLConnection
        c.connectTimeout = 10000
        c.readTimeout = 30000
        c.instanceFollowRedirects = true
        if (c.responseCode != 200) null else {
            c.inputStream.use { inp -> f.outputStream().use { inp.copyTo(it) } }
            c.disconnect()
            if (f.length() > 1_000_000) f else null
        }
    } catch (e: Exception) {
        null
    }

    /**
     * Installs the downloaded file with Android's package installer and reports the real result.
     * [done] gets null on success, or a short reason on failure. [conflict] is true when the old copy
     * was signed with a different key and must be removed once.
     */
    fun install(act: Activity, f: File, done: (String?, Boolean) -> Unit): Boolean {
        if (Build.VERSION.SDK_INT >= 26 && !act.packageManager.canRequestPackageInstalls()) {
            try {
                act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + act.packageName)))
            } catch (_: Exception) {
                try { act.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) } catch (_: Exception) {}
            }
            return false
        }
        val action = act.packageName + ".INSTALL_RESULT"
        val pi = act.packageManager.packageInstaller
        val recv = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: Intent) {
                val st = i.getIntExtra(android.content.pm.PackageInstaller.EXTRA_STATUS, -1)
                val msg = i.getStringExtra(android.content.pm.PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""
                when (st) {
                    android.content.pm.PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                        @Suppress("DEPRECATION")
                        val confirm = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                        if (confirm != null) { confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); try { c.startActivity(confirm) } catch (_: Exception) {} }
                    }
                    android.content.pm.PackageInstaller.STATUS_SUCCESS -> { try { act.unregisterReceiver(this) } catch (_: Exception) {}; done(null, false) }
                    else -> {
                        try { act.unregisterReceiver(this) } catch (_: Exception) {}
                        val conflict = st == android.content.pm.PackageInstaller.STATUS_FAILURE_CONFLICT ||
                            msg.contains("INCOMPATIBLE", true) || msg.contains("signature", true)
                        done(if (st == android.content.pm.PackageInstaller.STATUS_FAILURE_ABORTED) "Cancelled" else msg.ifEmpty { "Install failed" }, conflict)
                    }
                }
            }
        }
        androidx.core.content.ContextCompat.registerReceiver(act, recv, android.content.IntentFilter(action), androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        return try {
            val params = android.content.pm.PackageInstaller.SessionParams(android.content.pm.PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setAppPackageName(act.packageName)
            if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(android.content.pm.PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            val id = pi.createSession(params)
            pi.openSession(id).use { s ->
                f.inputStream().use { inp -> s.openWrite("app.apk", 0, f.length()).use { out -> inp.copyTo(out); s.fsync(out) } }
                val flags = if (Build.VERSION.SDK_INT >= 31) android.app.PendingIntent.FLAG_MUTABLE else 0
                val intent = Intent(action).setPackage(act.packageName)
                s.commit(android.app.PendingIntent.getBroadcast(act, id, intent, flags or android.app.PendingIntent.FLAG_UPDATE_CURRENT).intentSender)
            }
            true
        } catch (e: Exception) {
            try { act.unregisterReceiver(recv) } catch (_: Exception) {}
            done(e.message ?: "Install failed", false)
            true
        }
    }

    /** Opens Android's own "remove this app" screen for this app. */
    fun uninstallSelf(act: Activity) {
        try { act.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:" + act.packageName))) } catch (_: Exception) {}
    }

    /**
     * The whole update in one call: download, install, and tell the user in plain words what happened.
     * [say] is called on the UI thread with short status text.
     */
    fun run(act: Activity, i: Info, say: (String) -> Unit) {
        say("Downloading...")
        Thread {
            val f = download(act, i)
            act.runOnUiThread {
                if (f == null) { say("Download failed. Tap to try again"); return@runOnUiThread }
                say("Installing...")
                val started = install(act, f) { err, conflict ->
                    act.runOnUiThread {
                        when {
                            err == null -> say("Updated")
                            conflict -> {
                                say("Remove the old copy once")
                                android.app.AlertDialog.Builder(act)
                                    .setTitle("One-time step")
                                    .setMessage("This copy was signed with a different key. Remove it, then install the new one. Your pairings will be asked again once.")
                                    .setPositiveButton("Remove old") { _, _ -> uninstallSelf(act) }
                                    .setNegativeButton("Later", null)
                                    .show()
                            }
                            else -> say("Not installed: $err. Tap to try again")
                        }
                    }
                }
                if (!started) say("Allow installs, then tap again")
            }
        }.start()
    }
}
