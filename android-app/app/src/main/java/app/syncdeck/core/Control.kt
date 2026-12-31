package app.syncdeck.core

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream

/** Things the TV app can do that a normal app cannot (needs the user to turn on its accessibility service). */
interface Injector {
    fun key(k: String): Boolean
    fun tap(x: Float, y: Float): Boolean
    fun longPress(x: Float, y: Float): Boolean
    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long): Boolean
    fun text(s: String): Boolean
    fun lock(): Boolean
}

object Inject {
    @Volatile var impl: Injector? = null
}

/** Runs remote actions that another paired device asked this Android device to do. */
object Control {
    private val main = Handler(Looper.getMainLooper())

    private const val TURN_ON = "Turn on SyncDecK Remote on that device (Settings, Accessibility)"

    private fun fail(msg: String): JSONObject { Diag.add("control: " + msg); return JSONObject().put("ok", false).put("error", msg) }

    private fun mediaKey(am: AudioManager, code: Int) {
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    @Suppress("DEPRECATION")
    fun handle(ctx: Context, q: JSONObject): JSONObject {
        val a = q.optString("a")
        val out = JSONObject().put("ok", true)
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        try {
            when (a) {
                "state" -> {
                    val tv = Engine.get(ctx).config.deviceType == "tv"
                    out.put("platform", "android")
                    out.put("api", Build.VERSION.SDK_INT)
                    out.put("tv", tv)
                    out.put("canBrightness", !tv && (Build.VERSION.SDK_INT < 23 || Settings.System.canWrite(ctx)))
                    out.put("canInject", Inject.impl != null)
                    out.put("canScreen", ScreenFeed.running)
                    out.put("canPower", Inject.impl != null)
                    val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                    out.put("volume", am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max)
                    out.put("brightness", Settings.System.getInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) * 100 / 255)
                    val si = SysInfo.read(ctx)
                    out.put("battery", si.battery)
                    out.put("charging", si.charging)
                    out.put("temp", si.tempC)
                    out.put("ramUsed", si.ramUsedPct)
                    out.put("diskFree", si.storageFree)
                    out.put("diskTotal", si.storageTotal)
                    out.put("uptime", si.uptimeSec)
                }
                "media" -> when (q.optString("k")) {
                    "playpause" -> mediaKey(am, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                    "next" -> mediaKey(am, KeyEvent.KEYCODE_MEDIA_NEXT)
                    "prev" -> mediaKey(am, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                    "stop" -> mediaKey(am, KeyEvent.KEYCODE_MEDIA_STOP)
                    else -> return fail("unknown media key")
                }
                "vol" -> {
                    val d = q.optInt("d", 0)
                    when {
                        q.has("v") -> {
                            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                            am.setStreamVolume(AudioManager.STREAM_MUSIC, (q.optInt("v") * max / 100).coerceIn(0, max), AudioManager.FLAG_SHOW_UI)
                        }
                        d > 0 -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                        d < 0 -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                        else -> if (Build.VERSION.SDK_INT >= 23)
                            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI)
                        else am.setStreamMute(AudioManager.STREAM_MUSIC, true)
                    }
                }
                "bright" -> {
                    if (Build.VERSION.SDK_INT >= 23 && !Settings.System.canWrite(ctx))
                        return fail("Brightness is not allowed on that device")
                    val cr = ctx.contentResolver
                    val cur = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, 128) * 100 / 255
                    val target = if (q.has("n") && q.optInt("n", -1) >= 0) q.optInt("n") else cur + q.optInt("d", 0)
                    Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                    Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, (target.coerceIn(1, 100) * 255 / 100))
                }
                "key", "keydown" -> {
                    val inj = Inject.impl ?: return fail(TURN_ON)
                    if (!inj.key(q.optString("k"))) return fail("That key did nothing")
                }
                "tap" -> {
                    val inj = Inject.impl ?: return fail(TURN_ON)
                    if (!inj.tap(q.optDouble("x").toFloat(), q.optDouble("y").toFloat())) return fail("Tap not supported on this Android version")
                }
                "long", "rclick" -> {
                    val inj = Inject.impl ?: return fail(TURN_ON)
                    if (!inj.longPress(q.optDouble("x").toFloat(), q.optDouble("y").toFloat())) return fail("Long press did not work there")
                }
                "swipe" -> {
                    val inj = Inject.impl ?: return fail(TURN_ON)
                    if (!inj.swipe(q.optDouble("x").toFloat(), q.optDouble("y").toFloat(), q.optDouble("x2").toFloat(), q.optDouble("y2").toFloat(), q.optLong("n", 250L)))
                        return fail("Swipe did not work there")
                }
                "view" -> {
                    val peer = q.optString("peer")
                    // Android 10+ silently refuses to open a screen for an app in the background
                    val state = android.app.ActivityManager.RunningAppProcessInfo()
                    android.app.ActivityManager.getMyMemoryState(state)
                    if (android.os.Build.VERSION.SDK_INT >= 29 && Inject.impl == null &&
                        state.importance != android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND)
                        return fail("Open SyncDecK on that device first")
                    main.post {
                        try {
                            ctx.startActivity(Intent(ctx, app.syncdeck.ui.ScreenViewActivity::class.java).putExtra("id", peer).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        } catch (_: Exception) {
                        }
                    }
                }
                "text" -> {
                    val inj = Inject.impl ?: return fail(TURN_ON)
                    if (!inj.text(q.optString("s"))) return fail("No text box is selected on that device")
                }
                "ring" -> {
                    main.post {
                        try {
                            val am2 = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                            am2.setStreamVolume(AudioManager.STREAM_ALARM, am2.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
                            val r = android.media.RingtoneManager.getRingtone(ctx, android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_ALARM))
                            r.setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ALARM).build())
                            r.play()
                            main.postDelayed({ try { r.stop() } catch (_: Exception) {} }, 15000)
                        } catch (_: Exception) {
                        }
                    }
                }
                "power" -> {
                    val inj = Inject.impl ?: return fail("This device cannot lock remotely")
                    if (!inj.lock()) return fail("Lock not supported on this Android version")
                }
                "open.url" -> {
                    val u = q.optString("s")
                    val ok = u.length in 8..2000 && (u.startsWith("http://") || u.startsWith("https://")) &&
                        u.none { it.isWhitespace() || it.code < 32 }
                    if (!ok) return fail("Not a web address")
                    main.post {
                        try {
                            ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        } catch (_: Exception) {
                        }
                    }
                }
                "notify" -> {
                    val s = q.optString("s").take(320)
                    if (s.isNotBlank()) main.post {
                        try { android.widget.Toast.makeText(ctx, s, android.widget.Toast.LENGTH_LONG).show() } catch (_: Exception) {}
                    }
                }
                "clip.set" -> {
                    val s = q.optString("s")
                    main.post {
                        try {
                            (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                                .setPrimaryClip(ClipData.newPlainText("SyncDecK", s))
                        } catch (_: Exception) {
                        }
                    }
                }
                "clip.get" -> {
                    var text = ""
                    val latch = java.util.concurrent.CountDownLatch(1)
                    main.post {
                        try {
                            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            text = cm.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString() ?: ""
                        } catch (_: Exception) {
                        }
                        latch.countDown()
                    }
                    latch.await(2, java.util.concurrent.TimeUnit.SECONDS)
                    out.put("text", text)
                }
                "apps" -> {
                    val pm = ctx.packageManager
                    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                    val arr = JSONArray()
                    val list = pm.queryIntentActivities(intent, 0).sortedBy { it.loadLabel(pm).toString().lowercase() }
                    for (r in list) {
                        val pkg = r.activityInfo.packageName
                        if (pkg == ctx.packageName) continue
                        arr.put(JSONObject().put("id", pkg).put("name", r.loadLabel(pm).toString()))
                    }
                    out.put("apps", arr)
                }
                "launch" -> {
                    val pkg = q.optString("id")
                    val i = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return fail("App not found")
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    ctx.startActivity(i)
                }
                else -> return fail("unknown action")
            }
        } catch (e: Exception) {
            return fail(e.message ?: "failed")
        }
        return out
    }
}

/** The latest captured screen frame (JPEG) of this device while it is being shared. */
object ScreenFeed {
    @Volatile var running = false
    private val lock = Object()
    private var frame: ByteArray? = null
    private var seq = 0L

    fun publish(jpg: ByteArray) {
        synchronized(lock) {
            frame = jpg
            seq++
            lock.notifyAll()
        }
    }

    /** Waits for a frame newer than [after]. Returns null if sharing stopped. */
    fun next(after: Long): Pair<Long, ByteArray>? {
        synchronized(lock) {
            var waited = 0
            while (running && seq == after && waited < 2) {
                lock.wait(1000)
                waited++
            }
            val f = frame
            return if (running && f != null) Pair(seq, f) else null
        }
    }

    fun stop() {
        running = false
        synchronized(lock) { lock.notifyAll() }
    }
}

/** MJPEG body: frames separated by "--frame" boundaries (same format as the PC app). */
class MjpegStream : InputStream() {
    private var buf = ByteArray(0)
    private var pos = 0
    private var last = 0L
    private var done = false

    private fun fill(): Boolean {
        if (done) return false
        val n = ScreenFeed.next(last)
        if (n == null) {
            done = true
            return false
        }
        last = n.first
        val head = "--frame\r\nContent-Type: image/jpeg\r\nContent-Length: ${n.second.size}\r\n\r\n".toByteArray()
        buf = head + n.second + "\r\n".toByteArray()
        pos = 0
        return true
    }

    override fun read(): Int {
        if (pos >= buf.size && !fill()) return -1
        return buf[pos++].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (pos >= buf.size && !fill()) return -1
        val n = minOf(len, buf.size - pos)
        System.arraycopy(buf, pos, b, off, n)
        pos += n
        return n
    }
}
