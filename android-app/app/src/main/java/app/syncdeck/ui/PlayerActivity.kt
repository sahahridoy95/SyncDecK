package app.syncdeck.ui

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.MediaItem
import com.google.android.exoplayer2.PlaybackException
import com.google.android.exoplayer2.Player
import com.google.android.exoplayer2.source.DefaultMediaSourceFactory
import com.google.android.exoplayer2.upstream.DefaultHttpDataSource
import com.google.android.exoplayer2.video.VideoSize

/** Streams a video/audio file from another device (HTTP byte-range) with ExoPlayer. */
class PlayerActivity : Activity() {
    private var player: ExoPlayer? = null
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var surface: SurfaceView
    private lateinit var container: FrameLayout
    private lateinit var overlay: LinearLayout
    private lateinit var seek: SeekBar
    private lateinit var timeText: TextView
    private var videoW = 0
    private var videoH = 0
    private var resumeAt = 0L
    private var hideAt = 0L

    private val tick = object : Runnable {
        override fun run() {
            val p = player
            app.syncdeck.core.Engine.get(this@PlayerActivity).touch()
            if (p != null) {
                val dur = p.duration
                if (dur > 0) {
                    seek.max = (dur / 1000).toInt()
                    seek.progress = (p.currentPosition / 1000).toInt()
                    timeText.text = fmt(p.currentPosition) + " / " + fmt(dur)
                }
            }
            if (overlay.visibility == View.VISIBLE && System.currentTimeMillis() > hideAt) overlay.visibility = View.GONE
            handler.postDelayed(this, 500)
        }
    }

    private fun fmt(ms: Long): String {
        val s = ms / 1000
        return "%d:%02d".format(s / 60, s % 60)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        container = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()) }
        surface = SurfaceView(this)
        container.addView(surface, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER))

        val kit = Kit(this, 1f)
        overlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xAA000000.toInt())
            setPadding(kit.dp(16), kit.dp(10), kit.dp(16), kit.dp(14))
        }
        overlay.addView(kit.text(intent.getStringExtra("title") ?: "", 15f, bold = true))
        seek = SeekBar(this)
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) player?.seekTo(progress * 1000L)
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        overlay.addView(seek)
        timeText = kit.text("", 13f, Theme.MUTED)
        overlay.addView(timeText)
        container.addView(overlay, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        setContentView(container)
        container.setOnClickListener { togglePlay() }
        container.isFocusable = true
        container.requestFocus()
        container.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fit() }
    }

    override fun onStart() {
        super.onStart()
        val url = intent.getStringExtra("url") ?: return finish()
        val headers = mapOf(
            "X-Peer-Id" to (intent.getStringExtra("pid") ?: ""),
            "X-Token" to (intent.getStringExtra("tok") ?: "")
        )
        val ds = DefaultHttpDataSource.Factory().setDefaultRequestProperties(headers)
        val p = ExoPlayer.Builder(this).setMediaSourceFactory(DefaultMediaSourceFactory(ds)).build()
        p.setVideoSurfaceView(surface)
        p.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                videoW = videoSize.width
                videoH = videoSize.height
                fit()
            }
            override fun onPlayerError(error: PlaybackException) {
                Toast.makeText(this@PlayerActivity, "Cannot play this file on this device", Toast.LENGTH_LONG).show()
            }
        })
        p.setMediaItem(MediaItem.fromUri(url))
        p.prepare()
        if (resumeAt > 0) p.seekTo(resumeAt)
        p.playWhenReady = true
        player = p
        showOverlay()
        handler.post(tick)
    }

    override fun onStop() {
        handler.removeCallbacks(tick)
        player?.let { resumeAt = it.currentPosition; it.release() }
        player = null
        super.onStop()
    }

    /** Letterbox: keep the picture's shape inside the screen. */
    private fun fit() {
        val cw = container.width
        val ch = container.height
        if (videoW <= 0 || videoH <= 0 || cw <= 0 || ch <= 0) return
        val scale = minOf(cw.toFloat() / videoW, ch.toFloat() / videoH)
        val w = (videoW * scale).toInt()
        val h = (videoH * scale).toInt()
        val lp = surface.layoutParams as FrameLayout.LayoutParams
        if (lp.width != w || lp.height != h) {
            lp.width = w
            lp.height = h
            surface.layoutParams = lp
        }
    }

    private fun showOverlay() {
        overlay.visibility = View.VISIBLE
        hideAt = System.currentTimeMillis() + 4000
    }

    private fun togglePlay() {
        val p = player ?: return
        p.playWhenReady = !p.playWhenReady
        showOverlay()
    }

    private fun seekBy(ms: Long) {
        val p = player ?: return
        p.seekTo(maxOf(0L, p.currentPosition + ms))
        showOverlay()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_SPACE,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { togglePlay(); return true }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> { seekBy(-10_000); return true }
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { seekBy(10_000); return true }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> { showOverlay(); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onTouchEvent(event: MotionEvent?): Boolean {
        if (event?.action == MotionEvent.ACTION_DOWN) showOverlay()
        return super.onTouchEvent(event)
    }
}
