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

    /** Opens Android's installer for the downloaded file. Returns false if the user must first allow installs. */
    fun install(act: Activity, f: File): Boolean {
        if (Build.VERSION.SDK_INT >= 26 && !act.packageManager.canRequestPackageInstalls()) {
            try {
                act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + act.packageName)))
            } catch (_: Exception) {
            }
            return false
        }
        val uri = if (Build.VERSION.SDK_INT >= 24) FileProvider.getUriForFile(act, act.packageName + ".files", f) else Uri.fromFile(f)
        val it = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        act.startActivity(it)
        return true
    }
}
