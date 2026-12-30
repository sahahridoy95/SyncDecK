package app.syncdeck.core

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import app.syncdeck.BuildConfig
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Finds a newer version on GitHub and installs it from inside the app. */
object Updater {
    class Info(val build: Int, val apk: String?, val sha: String? = null, val notes: String = "")

    private val asset get() = if (BuildConfig.TV) "SyncDecK-tv.apk" else "SyncDecK-phone.apk"

    // Plain downloads of the newest release. The GitHub API is not used: it allows only 60 calls
    // an hour per internet address, which many homes share.
    private const val BASE = "https://github.com/sahahridoy95/SyncDecK/releases/latest/download/"

    /** Blocking. Returns null when there is no internet or no answer. */
    fun fetch(): Info? = try {
        val c = URL(BASE + "version.txt").openConnection() as HttpURLConnection
        c.connectTimeout = 10000
        c.readTimeout = 10000
        c.instanceFollowRedirects = true
        if (c.responseCode != 200) null else {
            val body = c.inputStream.bufferedReader().use { it.readText() }
            c.disconnect()
            val build = Regex("build=(\\d+)").find(body)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val sums = Regex("(?m)^sha256\\s+([0-9a-fA-F]{64})\\s+(\\S+)").findAll(body)
                .associate { it.groupValues[2] to it.groupValues[1].lowercase() }
            // the small APK made for this processor, if the release has it; otherwise the one that fits all
            val abi = when (android.os.Build.SUPPORTED_ABIS.firstOrNull()) { "arm64-v8a" -> "arm64"; "armeabi-v7a" -> "arm32"; else -> "" }
            val small = asset.removeSuffix(".apk") + "-$abi.apk"
            val name = if (abi.isNotEmpty() && sums.containsKey(small)) small else asset
            val notes = body.substringAfter("What's new:", "").substringBefore("Checksums").trim().lines().filter { it.isNotBlank() }.take(4).joinToString("\n")
            Info(build, if (sums.containsKey(name)) BASE + name else null, sums[name], notes)
        }
    } catch (e: Exception) {
        null
    }

    fun isNewer(i: Info?) = i != null && i.apk != null && i.build > BuildConfig.VERSION_CODE

    /** Blocking. Saves the new APK (continuing a half download if there is one), checks it, and returns it, or null. */
    fun download(act: Activity, i: Info, progress: (Int) -> Unit = {}): File? = try {
        val dir = act.getExternalFilesDir(null) ?: act.cacheDir
        val f = File(dir, "update.apk")
        val part = File(dir, "update-${i.build}-$asset.part")
        dir.listFiles()?.filter { it.name.endsWith(".part") && it != part }?.forEach { it.delete() }
        var ok = false
        for (attempt in 0 until 3) {
            val have = if (part.exists()) part.length() else 0L
            val c = URL(i.apk).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 10000
                c.readTimeout = 30000
                c.instanceFollowRedirects = true
                if (have > 0) c.setRequestProperty("Range", "bytes=$have-")
                val code = c.responseCode
                if (code == 416) { ok = true; break } // already complete
                if (code != 200 && code != 206) continue
                val append = code == 206 && have > 0
                val total = (c.getHeaderField("Content-Length")?.toLongOrNull() ?: -1L).let { if (it > 0) it + (if (append) have else 0L) else 0L }
                var got = if (append) have else 0L
                var last = -1
                c.inputStream.use { inp ->
                    java.io.FileOutputStream(part, append).use { out ->
                        val buf = ByteArray(65536)
                        while (true) {
                            val n = inp.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            got += n
                            if (total > 0) { val p = (got * 100 / total).toInt(); if (p != last) { last = p; progress(p) } }
                        }
                    }
                }
                ok = true
                break
            } catch (_: Exception) {
                // keep what we have; the next round continues from there
            } finally {
                c.disconnect()
            }
        }
        if (!ok || part.length() < 1_000_000) null else if (!matches(part, i)) { part.delete(); null } else {
            f.delete()
            if (part.renameTo(f)) f else null
        }
    } catch (e: Exception) {
        null
    }

    /** The release text lists the SHA-256 of the file. A broken or swapped download never gets installed. */
    private fun matches(file: File, i: Info): Boolean {
        val want = i.sha ?: return true // older release without a list
        return try {
            val md = java.security.MessageDigest.getInstance("SHA-256")
            file.inputStream().use { inp -> val b = ByteArray(65536); while (true) { val n = inp.read(b); if (n < 0) break; md.update(b, 0, n) } }
            md.digest().joinToString("") { "%02x".format(it) } == want
        } catch (_: Exception) {
            true
        }
    }

    /**
     * Installs the downloaded file with Android's package installer and reports the real result.
     * [done] gets null on success, or a short reason on failure. [conflict] is true when the old copy
     * was signed with a different key and must be removed once.
     */
    fun install(act: Activity, f: File, copied: (Int) -> Unit, done: (String?, Boolean) -> Unit): Boolean {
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
                f.inputStream().use { inp ->
                    s.openWrite("app.apk", 0, f.length()).use { out ->
                        val buf = ByteArray(65536)
                        var done0 = 0L
                        var last = -1
                        while (true) {
                            val n = inp.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done0 += n
                            val p = (done0 * 100 / f.length()).toInt()
                            if (p != last) { last = p; copied(p) }
                        }
                        s.fsync(out)
                    }
                }
                copied(-1)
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
     * [progress] gets 0..100, or -1 while Android works without a number. [say] gets a short status and
     * whether the person can try again. Both run on the UI thread.
     */
    fun run(act: Activity, i: Info, progress: (Int) -> Unit, say: (String, Boolean) -> Unit) {
        progress(0)
        say("Downloading 0%", false)
        Thread {
            val f = download(act, i) { p -> act.runOnUiThread { progress(p); say("Downloading $p%", false) } }
            if (f == null) {
                act.runOnUiThread { say("Download failed. Check the internet and try again", true) }
                return@Thread
            }
            val started = install(act, f, { p ->
                act.runOnUiThread {
                    progress(p)
                    say(if (p < 0) "Installing..." else "Preparing to install $p%", false)
                }
            }) { err, conflict ->
                act.runOnUiThread {
                    when {
                        err == null -> { progress(100); say("Updated", false) }
                        conflict -> {
                            say("Remove the old copy once", true)
                            android.app.AlertDialog.Builder(act)
                                .setTitle("One-time step")
                                .setMessage("This copy was signed with a different key. Remove it, then install the new one. Your pairings will be asked again once.")
                                .setPositiveButton("Remove old") { _, _ -> uninstallSelf(act) }
                                .setNegativeButton("Later", null)
                                .show()
                        }
                        else -> say("Not installed: $err", true)
                    }
                }
            }
            if (!started) act.runOnUiThread { say("Allow installs from SyncDecK, then tap Update again", true) }
        }.start()
    }
}
