package app.syncdeck.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import app.syncdeck.core.Engine
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia

/**
 * Plays video and music from another device with sound, audio and subtitle tracks.
 * Touch: swipe left side = brightness, right side = volume, swipe sideways = seek, double tap = 10 s.
 * TV remote: left/right = 10 s, up/down = volume, OK = pause, Menu = audio and subtitles.
 */
class PlayerActivity : Activity() {
    private var vlc: LibVLC? = null
    private var mp: MediaPlayer? = null
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var kit: Kit
    private lateinit var surface: SurfaceView
    private lateinit var overlay: LinearLayout
    private lateinit var top: LinearLayout
    private lateinit var seek: SeekBar
    private lateinit var timeText: TextView
    private lateinit var toast: TextView
    private lateinit var playBtn: TextView
    private lateinit var audio: AudioManager
    private var started = false
    private var titleView: TextView? = null
    private var length = 0L
    private var hideAt = 0L
    private var userSeeking = false
    private var fitFill = false
    private val speeds = floatArrayOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
    private var speedIdx = 2

    private val hider = object : Runnable {
        override fun run() {
            Engine.get(this@PlayerActivity).touch()
            if (overlay.visibility == View.VISIBLE && System.currentTimeMillis() > hideAt && mp?.isPlaying == true) showOverlay(false)
            ui.postDelayed(this, 500)
        }
    }

    private fun fmt(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (!Kit.isTv) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        kit = Kit.of(this)
        audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        val root = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()) }
        surface = SurfaceView(this)
        root.addView(surface, FrameLayout.LayoutParams(-1, -1))

        top = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xCC000000.toInt())
            setPadding(kit.dp(16), kit.dp(10), kit.dp(16), kit.dp(10))
        }
        top.addView(kit.button("Back") { finish() }, LinearLayout.LayoutParams(-2, -2))
        curTitle = intent.getStringExtra("title")
        curUrl = intent.getStringExtra("url")
        queueUrls = intent.getStringArrayListExtra("queue") ?: ArrayList()
        queueTitles = intent.getStringArrayListExtra("queueTitles") ?: ArrayList()
        titleView = kit.text("  " + (curTitle ?: ""), 15f, 0xFFFFFFFF.toInt(), true)
        top.addView(titleView, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        overlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xCC000000.toInt())
            setPadding(kit.dp(16), kit.dp(8), kit.dp(16), kit.dp(12))
        }
        seek = SeekBar(this).apply { isFocusable = true }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser) { mp?.time = p * 1000L; hideAt = System.currentTimeMillis() + 4000 }
            }
            override fun onStartTrackingTouch(s: SeekBar?) { userSeeking = true }
            override fun onStopTrackingTouch(s: SeekBar?) { userSeeking = false }
        })
        overlay.addView(seek)
        timeText = kit.text("0:00 / 0:00", 13f, 0xFFDDDDDD.toInt())
        overlay.addView(timeText)
        val bar = LinearLayout(this)
        playBtn = kit.button("Pause", true) { toggle() }
        bar.addView(playBtn, kit.weight(4, 4))
        bar.addView(kit.button("-10 s") { jump(-10000) }, kit.weight(4, 4))
        bar.addView(kit.button("+10 s") { jump(10000) }, kit.weight(4, 4))
        if (queueUrls.isNotEmpty()) bar.addView(kit.button("Next") { playNext() }, kit.weight(4, 4))
        val more = LinearLayout(this).apply { visibility = View.GONE }
        bar.addView(kit.button("More") { more.visibility = if (more.visibility == View.GONE) View.VISIBLE else View.GONE; hideAt = System.currentTimeMillis() + 6000 }, kit.weight(4, 4))
        more.addView(kit.button("Audio") { pickTrack(true) }, kit.weight(4, 4))
        more.addView(kit.button("Sound fix") { cycleSound() }, kit.weight(4, 4))
        more.addView(kit.button("Subtitles") { pickTrack(false) }, kit.weight(4, 4))
        more.addView(kit.button("Speed 1x") {}.also { b ->
            b.setOnClickListener {
                speedIdx = (speedIdx + 1) % speeds.size
                mp?.rate = speeds[speedIdx]
                b.text = "Speed " + speeds[speedIdx].toString().removeSuffix(".0") + "x"
            }
        }, kit.weight(4, 4))
        more.addView(kit.button("Fit") {}.also { b ->
            b.setOnClickListener {
                fitFill = !fitFill
                applyFit()
                b.text = if (fitFill) "Fill" else "Fit"
            }
        }, kit.weight(4, 4))
        overlay.addView(bar, kit.lp(top = 8))
        overlay.addView(more, kit.lp(top = 6))
        root.addView(overlay, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))

        toast = kit.text("", 22f, 0xFFFFFFFF.toInt(), true).apply {
            setBackgroundColor(0xAA000000.toInt())
            setPadding(kit.dp(18), kit.dp(10), kit.dp(18), kit.dp(10))
            visibility = View.GONE
        }
        root.addView(toast, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        setContentView(root)
        hideSystemBars()

        // ----- gestures -----
        val g = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            private var mode = 0 // 1 seek, 2 brightness, 3 volume
            private var startTime = 0L
            private var accX = 0f
            private var accY = 0f
            override fun onDown(e: MotionEvent): Boolean { mode = 0; accX = 0f; accY = 0f; return true }
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean { showOverlay(overlay.visibility != View.VISIBLE); return true }
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (e.x < surface.width / 2f) jump(-10000) else jump(10000)
                return true
            }
            override fun onScroll(a: MotionEvent?, b: MotionEvent, dx: Float, dy: Float): Boolean {
                if (a == null) return false
                accX += dx; accY += dy
                if (mode == 0) {
                    mode = if (Math.abs(accX) > Math.abs(accY) * 1.3f && Math.abs(accX) > kit.dp(20)) 1
                    else if (Math.abs(accY) > kit.dp(14)) { if (a.x < surface.width / 2f) 2 else 3 } else 0
                    if (mode == 1) startTime = mp?.time ?: 0L
                    if (mode != 0) { accX = 0f; accY = 0f }
                    return true
                }
                when (mode) {
                    1 -> {
                        val t = (startTime - (b.x - a.x) / surface.width * 120000f).toLong().coerceIn(0, Math.max(length, 1))
                        mp?.time = t
                        say(fmt(t) + " / " + fmt(length))
                    }
                    2 -> {
                        val cur = if (window.attributes.screenBrightness < 0) 0.5f else window.attributes.screenBrightness
                        val v = (cur + dy / surface.height * 1.3f).coerceIn(0.02f, 1f)
                        window.attributes = window.attributes.also { it.screenBrightness = v }
                        say("Brightness " + (v * 100).toInt() + "%")
                    }
                    3 -> {
                        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                        val cur = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                        accY2 += dy / surface.height * max * 1.6f
                        val steps = accY2.toInt()
                        if (steps != 0) {
                            accY2 -= steps
                            audio.setStreamVolume(AudioManager.STREAM_MUSIC, (cur + steps).coerceIn(0, max), 0)
                        }
                        say("Volume " + audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max + "%")
                    }
                }
                return true
            }
        })
        surface.setOnTouchListener { _, e -> g.onTouchEvent(e); true }
        root.setOnTouchListener { _, e -> g.onTouchEvent(e); true }

        surface.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(h: SurfaceHolder) { attach(); startPlayback() }
            override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hh: Int) { mp?.vlcVout?.setWindowSize(w, hh) }
            override fun surfaceDestroyed(h: SurfaceHolder) { mp?.vlcVout?.detachViews() }
        })
        ui.post(hider)
        showOverlay(true)
    }

    private var accY2 = 0f

    private fun hideSystemBars() {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun say(s: String) {
        toast.text = s
        toast.visibility = View.VISIBLE
        ui.removeCallbacks(hideToast)
        ui.postDelayed(hideToast, 900)
    }
    private val hideToast = Runnable { toast.visibility = View.GONE }

    private fun showOverlay(show: Boolean) {
        overlay.visibility = if (show) View.VISIBLE else View.GONE
        top.visibility = overlay.visibility
        if (show) {
            hideAt = System.currentTimeMillis() + 4500
            if (!playBtn.hasFocus()) playBtn.requestFocus()
        } else {
            surface.requestFocus()
        }
    }

    private fun attach() {
        val p = mp ?: return
        val v = p.vlcVout
        if (!v.areViewsAttached()) {
            v.setVideoView(surface)
            v.setWindowSize(surface.width, surface.height)
            v.attachViews()
        }
    }

    private fun applyFit() {
        val p = mp ?: return
        if (fitFill) p.setAspectRatio(surface.width.toString() + ":" + surface.height) else p.setAspectRatio(null)
    }

    /** 0 = automatic, 1 = stereo through OpenSL ES (works on TVs whose chip cannot play 5.1 / E-AC3 / DTS directly). */
    private var soundMode = 0
    private var restartAt = 0L

    private fun cycleSound() {
        val p = mp
        val at = p?.time ?: 0L
        soundMode = (soundMode + 1) % 2
        getSharedPreferences("player", MODE_PRIVATE).edit().putInt("sound", soundMode).apply()
        say(if (soundMode == 0) "Sound: automatic" else "Sound: stereo safe mode")
        stopPlayer()
        resumed = false
        restartAt = at
        started = false
        attach2()
    }

    private fun attach2() { ui.postDelayed({ startPlayback() }, 300) }

    private fun stopPlayer() {
        try {
            mp?.setEventListener(null)
            mp?.stop()
            mp?.vlcVout?.detachViews()
            mp?.release()
            vlc?.release()
        } catch (_: Throwable) {
        }
        mp = null
        vlc = null
    }

    private fun startPlayback() {
        if (started) return
        val url = curUrl ?: intent.getStringExtra("url") ?: return finish()
        started = true
        soundMode = getSharedPreferences("player", MODE_PRIVATE).getInt("sound", if (Kit.isTv) 1 else 0)
        try {
            val opts = arrayListOf("--network-caching=2000", "--http-reconnect", "--no-drop-late-frames", "--no-skip-frames", "--audio-time-stretch")
            if (soundMode == 1) { opts += "--aout=opensles_android"; opts += "--no-spdif" }
            val lib = LibVLC(this, opts)
            vlc = lib
            val player = MediaPlayer(lib)
            mp = player
            player.setEventListener(MediaPlayer.EventListener { e ->
                runOnUiThread {
                    when (e.type) {
                        MediaPlayer.Event.LengthChanged -> {
                            length = e.lengthChanged; seek.max = (length / 1000).toInt()
                            val at = if (restartAt > 0) restartAt else getSharedPreferences("resume", MODE_PRIVATE).getLong(resumeKey(), 0L)
                            if (!resumed && at > 5000 && at < length - 15000) { player.time = at; say("Continuing from " + fmt(at)) }
                            resumed = true; restartAt = 0L
                        }
                        MediaPlayer.Event.TimeChanged -> if (!userSeeking && length > 0) {
                            if (e.timeChanged - lastSaved > 5000 || e.timeChanged < lastSaved) { lastSaved = e.timeChanged; saveResume(e.timeChanged) }
                            seek.progress = (e.timeChanged / 1000).toInt()
                            timeText.text = fmt(e.timeChanged) + " / " + fmt(length)
                        }
                        MediaPlayer.Event.Playing -> playBtn.text = "Pause"
                        MediaPlayer.Event.Paused -> playBtn.text = "Play"
                        MediaPlayer.Event.EndReached -> { saveResume(0); if (!playNext()) finish() }
                        MediaPlayer.Event.EncounteredError -> {
                            Toast.makeText(this, "Cannot play this file", Toast.LENGTH_LONG).show()
                            finish()
                        }
                    }
                }
            })
            attach()
            val media = Media(lib, Uri.parse(url))
            media.setHWDecoderEnabled(true, false)
            player.media = media
            media.release()
            player.play()
            val sub = intent.getStringExtra("sub")
            if (!sub.isNullOrEmpty()) player.addSlave(IMedia.Slave.Type.Subtitle, Uri.parse(sub), true)
        } catch (e: Throwable) {
            Toast.makeText(this, "Player could not start on this device", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private var queueUrls = ArrayList<String>()
    private var queueTitles = ArrayList<String>()
    private var curUrl: String? = null
    private var curTitle: String? = null

    /** Starts the next file of the folder by itself (next episode, next song). Returns false when there is none. */
    private fun playNext(): Boolean {
        if (queueUrls.isEmpty()) return false
        curUrl = queueUrls.removeAt(0)
        curTitle = queueTitles.removeAt(0)
        intent.removeExtra("sub")
        stopPlayer()
        resumed = false; restartAt = 0L; lastSaved = 0L; length = 0
        started = false
        titleView?.text = "  " + curTitle
        attach2()
        return true
    }

    private fun isAudioFile() = Regex(".*\\.(mp3|m4a|aac|flac|wav|ogg|opus)$", RegexOption.IGNORE_CASE).matches(curTitle ?: "")

    private var resumed = false
    private var lastSaved = 0L
    private fun resumeKey() = (curUrl ?: intent.getStringExtra("url") ?: "").substringBefore("&pid=")
    private fun saveResume(t: Long) {
        getSharedPreferences("resume", MODE_PRIVATE).edit().putLong(resumeKey(), t).apply()
    }

    private fun toggle() {
        val p = mp ?: return
        if (p.isPlaying) p.pause() else p.play()
    }

    private fun jump(ms: Long) {
        val p = mp ?: return
        p.time = (p.time + ms).coerceIn(0, Math.max(length, 1))
        say((if (ms > 0) "+" else "-") + Math.abs(ms / 1000) + " s")
    }

    private fun pickTrack(isAudio: Boolean) {
        val p = mp ?: return
        val tracks = (if (isAudio) p.audioTracks else p.spuTracks) ?: emptyArray()
        if (tracks.isEmpty()) {
            Toast.makeText(this, if (isAudio) "No other audio tracks" else "No subtitles in this file", Toast.LENGTH_SHORT).show()
            return
        }
        val cur = if (isAudio) p.audioTrack else p.spuTrack
        val names = tracks.map { it.name ?: "Track ${it.id}" }.toTypedArray()
        var checked = tracks.indexOfFirst { it.id == cur }
        AlertDialog.Builder(this)
            .setTitle(if (isAudio) "Audio language" else "Subtitles")
            .setSingleChoiceItems(names, checked) { d, i ->
                if (isAudio) p.audioTrack = tracks[i].id else p.spuTrack = tracks[i].id
                checked = i
                d.dismiss()
                hideSystemBars()
            }
            .setOnDismissListener { hideSystemBars() }
            .show()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val shown = overlay.visibility == View.VISIBLE
        hideAt = System.currentTimeMillis() + 4500
        when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> { toggle(); return true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { jump(30000); return true }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { jump(-30000); return true }
            KeyEvent.KEYCODE_MENU -> { pickTrack(true); return true }
        }
        if (!shown) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> { jump(-10000); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { jump(10000); return true }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_VOLUME_UP -> { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI); return true }
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_VOLUME_DOWN -> { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI); return true }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { showOverlay(true); return true }
            }
        } else if (keyCode == KeyEvent.KEYCODE_BACK) {
            showOverlay(false)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onStop() {
        super.onStop()
        if (!isAudioFile()) mp?.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        ui.removeCallbacksAndMessages(null)
        stopPlayer()
    }
}
