package app.syncdeck.core

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream

/** Where received files go (Downloads/SyncDecK) and what this device shares. */
class SaveTarget(val out: OutputStream, val name: String, val finish: (Boolean) -> Unit)

object Storage {
    fun open(ctx: Context, wanted: String): SaveTarget {
        val name = File(wanted).name.ifEmpty { "file" }
        if (Build.VERSION.SDK_INT >= 29) {
            val v = ContentValues()
            v.put(MediaStore.Downloads.DISPLAY_NAME, name)
            v.put(MediaStore.Downloads.RELATIVE_PATH, "Download/SyncDecK")
            v.put(MediaStore.Downloads.IS_PENDING, 1)
            val cr = ctx.contentResolver
            val uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: throw IOException("cannot save")
            val out = cr.openOutputStream(uri) ?: throw IOException("cannot save")
            return SaveTarget(out, name) { ok ->
                if (ok) {
                    val done = ContentValues()
                    done.put(MediaStore.Downloads.IS_PENDING, 0)
                    cr.update(uri, done, null, null)
                } else {
                    cr.delete(uri, null, null)
                }
            }
        }
        @Suppress("DEPRECATION")
        var dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "SyncDecK")
        if (!(dir.isDirectory || dir.mkdirs()) || !dir.canWrite()) {
            dir = ctx.getExternalFilesDir(null) ?: ctx.filesDir
        }
        val dst = unique(dir, name)
        val part = File(dir, dst.name + ".part")
        return SaveTarget(FileOutputStream(part), dst.name) { ok ->
            if (ok) part.renameTo(dst) else part.delete()
        }
    }

    private fun unique(dir: File, name: String): File {
        var f = File(dir, name)
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (f.exists()) {
            f = File(dir, "$base ($i)$ext")
            i++
        }
        return f
    }
}

/** Folders this device offers to paired devices (read-only). */
object LocalShares {
    @Suppress("DEPRECATION")
    fun roots(): List<Pair<String, File>> =
        listOf("Movies", "Download", "DCIM", "Music", "Pictures").mapNotNull { n ->
            val type = when (n) {
                "Movies" -> Environment.DIRECTORY_MOVIES
                "Download" -> Environment.DIRECTORY_DOWNLOADS
                "DCIM" -> Environment.DIRECTORY_DCIM
                "Music" -> Environment.DIRECTORY_MUSIC
                else -> Environment.DIRECTORY_PICTURES
            }
            val d = Environment.getExternalStoragePublicDirectory(type)
            if (d != null && d.isDirectory) Pair(n, d) else null
        }

    /** Maps (share id, relative path) to a file that can never be outside the shared folder. */
    fun resolve(shareId: String, rel: String): File? {
        val list = roots()
        val idx = shareId.toIntOrNull() ?: return null
        if (idx < 0 || idx >= list.size) return null
        val root = list[idx].second.canonicalFile
        val f = File(root, rel).canonicalFile
        return if (f.path == root.path || f.path.startsWith(root.path + File.separator)) f else null
    }
}
