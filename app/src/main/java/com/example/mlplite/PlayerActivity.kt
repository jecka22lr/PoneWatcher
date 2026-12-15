package com.example.mlplite

import android.app.Activity
import android.graphics.Color
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import org.jsoup.Jsoup
import java.util.Locale
import kotlin.concurrent.thread

class PlayerActivity : Activity() {
    private lateinit var root: FrameLayout
    private lateinit var videoView: VideoView
    private lateinit var subHelper: SubtitlePlayerHelper
    private lateinit var controlsBar: LinearLayout
    private lateinit var prevBtn: Button
    private lateinit var playPauseBtn: Button
    private lateinit var nextBtn: Button
    private lateinit var seekBar: SeekBar
    private lateinit var startTimeText: TextView
    private lateinit var endTimeText: TextView
    private lateinit var currentTimeText: TextView

    private var currentPageUrl: String = ""
    private var parsedEpisode: ParsedEpisode? = null
    private var activeRes: String = "480p"
    private var activeSubs: String = "en"
    private var resumePositionMs: Int = 0
    private var isUserSeeking: Boolean = false
    private var isFinishingOrDestroyed: Boolean = false

    private val uiHandler = Handler(Looper.getMainLooper())
    private val autoHideRunnable = Runnable { hideControls() }
    private val seekSyncRunnable = object : Runnable {
        override fun run() {
            if (isFinishingOrDestroyed) return
            try {
                if (!isUserSeeking && videoView.duration > 0) {
                    val dur = videoView.duration
                    val pos = videoView.currentPosition
                    seekBar.max = dur
                    seekBar.progress = pos
                    endTimeText.text = formatTimestamp(dur)
                    currentTimeText.text = formatTimestamp(pos)
                }
            } catch (_: Exception) {
            }
            uiHandler.postDelayed(this, 500L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideStatusBar()

        root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            isClickable = true
            isFocusable = false
            setOnClickListener { toggleControls() }
        }

        videoView = VideoView(this).apply {
            isFocusable = true
            isFocusableInTouchMode = false
            setOnClickListener { toggleControls() }
        }
        val videoParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
            Gravity.CENTER
        )
        root.addView(videoView, videoParams)

        subHelper = SubtitlePlayerHelper(this)
        subHelper.attachToRoot(root)

        buildControlsOverlay()
        root.addView(controlsBar)

        setContentView(root)
        videoView.requestFocus()

        activeRes = Prefs.getRes(this)
        activeSubs = Prefs.getSubs(this).lowercase()

        val rawUrl = intent.getStringExtra("PAGE_URL")
        if (rawUrl.isNullOrBlank()) {
            Toast.makeText(this, "No episode link was provided", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        currentPageUrl = MlpParser.rewriteUrlForLang(rawUrl, Prefs.getLang(this))
        loadEpisode(currentPageUrl, seekToMs = 0)
    }

    private fun makeTimeLabel(initialText: String = "00:00"): TextView {
        return TextView(this).apply {
            text = initialText
            setTextColor(Color.WHITE)
            textSize = 12f
            gravity = Gravity.CENTER_VERTICAL
        }
    }

    private fun formatTimestamp(ms: Int): String {
        val totalSeconds = (ms.coerceAtLeast(0)) / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    private fun buildControlsOverlay() {
        startTimeText = makeTimeLabel("00:00").apply {
            setPadding(0, 0, 12, 0)
        }
        endTimeText = makeTimeLabel("00:00").apply {
            setPadding(12, 0, 0, 0)
        }
        currentTimeText = makeTimeLabel("00:00").apply {
            textSize = 13f
            setPadding(16, 0, 0, 0)
        }

        prevBtn = Button(this).apply {
            text = "Prev"
            isFocusable = true
            setOnClickListener {
                resetAutoHide()
                val prevEp = parsedEpisode?.prevUrl
                if (!prevEp.isNullOrBlank()) {
                    loadEpisode(prevEp, seekToMs = 0)
                } else {
                    Toast.makeText(this@PlayerActivity, "This is the first episode", Toast.LENGTH_SHORT).show()
                }
            }
        }

        playPauseBtn = Button(this).apply {
            text = "Pause"
            isFocusable = true
            setOnClickListener {
                resetAutoHide()
                togglePlayPause()
            }
        }

        nextBtn = Button(this).apply {
            text = "Next"
            isFocusable = true
            setOnClickListener {
                resetAutoHide()
                val nextEp = parsedEpisode?.nextUrl
                if (!nextEp.isNullOrBlank()) {
                    loadEpisode(nextEp, seekToMs = 0)
                } else {
                    Toast.makeText(this@PlayerActivity, "No next episode available", Toast.LENGTH_SHORT).show()
                }
            }
        }

        seekBar = SeekBar(this).apply {
            isFocusable = true
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        currentTimeText.text = formatTimestamp(progress)
                        resetAutoHide()
                    }
                }

                override fun onStartTrackingTouch(sb: SeekBar?) {
                    isUserSeeking = true
                    resetAutoHide()
                }

                override fun onStopTrackingTouch(sb: SeekBar?) {
                    isUserSeeking = false
                    val target = sb?.progress ?: 0
                    currentTimeText.text = formatTimestamp(target)
                    safeSeekTo(target)
                    subHelper.clearSubtitle()
                    resetAutoHide()
                }
            })
            setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    when (keyCode) {
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            val target = (progress + 10_000).coerceAtMost(max.coerceAtLeast(0))
                            progress = target
                            currentTimeText.text = formatTimestamp(target)
                            safeSeekTo(target)
                            subHelper.clearSubtitle()
                            resetAutoHide()
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            val target = (progress - 10_000).coerceAtLeast(0)
                            progress = target
                            currentTimeText.text = formatTimestamp(target)
                            safeSeekTo(target)
                            subHelper.clearSubtitle()
                            resetAutoHide()
                            true
                        }
                        else -> false
                    }
                } else {
                    false
                }
            }
        }

        val seekRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(startTimeText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(seekBar, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(endTimeText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        val bottomRow = FrameLayout(this).apply {
            val buttonRow = LinearLayout(this@PlayerActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                addView(prevBtn)
                addView(playPauseBtn)
                addView(nextBtn)
            }
            addView(
                buttonRow,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                )
            )
            addView(
                currentTimeText,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM or Gravity.END
                )
            )
        }

        controlsBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xDD111111.toInt())
            setPadding(24, 14, 24, 18)
            visibility = View.GONE
            isFocusable = false
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
            addView(seekRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(bottomRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 6
            })
        }
    }

    private fun formatPlaybackError(what: Int, extra: Int): String {
        return when {
            what == MediaPlayer.MEDIA_ERROR_SERVER_DIED ||
                extra == MediaPlayer.MEDIA_ERROR_IO ||
                extra == MediaPlayer.MEDIA_ERROR_TIMED_OUT ->
                "Connection interrupted while streaming this video"
            extra == MediaPlayer.MEDIA_ERROR_UNSUPPORTED ||
                extra == MediaPlayer.MEDIA_ERROR_MALFORMED ->
                "This video format isn't supported on this device"
            else ->
                "Couldn't play this video right now"
        }
    }

    private fun safeSeekTo(ms: Int) {
        try {
            videoView.seekTo(ms.coerceAtLeast(0))
        } catch (_: Exception) {
        }
    }

    private fun hideStatusBar() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                window.insetsController?.let { controller ->
                    controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                    controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            } else {
                @Suppress("DEPRECATION")
                window.decorView.systemUiVisibility = (
                    View.SYSTEM_UI_FLAG_FULLSCREEN
                        or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    )
            }
        } catch (_: Exception) {
        }
    }

    private fun showControls() {
        hideStatusBar()
        playPauseBtn.text = if (videoView.isPlaying) "Pause" else "Play"
        try {
            if (videoView.duration > 0) {
                val dur = videoView.duration
                val pos = videoView.currentPosition
                seekBar.max = dur
                seekBar.progress = pos
                endTimeText.text = formatTimestamp(dur)
                currentTimeText.text = formatTimestamp(pos)
            }
        } catch (_: Exception) {
        }
        controlsBar.visibility = View.VISIBLE
        playPauseBtn.requestFocus()
        resetAutoHide()
    }

    private fun hideControls() {
        uiHandler.removeCallbacks(autoHideRunnable)
        controlsBar.visibility = View.GONE
        hideStatusBar()
        videoView.requestFocus()
    }

    private fun toggleControls() {
        if (controlsBar.visibility == View.VISIBLE) {
            hideControls()
        } else {
            showControls()
        }
    }

    private fun resetAutoHide() {
        uiHandler.removeCallbacks(autoHideRunnable)
        uiHandler.postDelayed(autoHideRunnable, 4_000L)
    }

    private fun togglePlayPause() {
        try {
            if (videoView.isPlaying) {
                videoView.pause()
                playPauseBtn.text = "Play"
            } else {
                videoView.start()
                playPauseBtn.text = "Pause"
            }
        } catch (_: Exception) {
        }
    }

    private fun resolveSubtitleUrl(parsed: ParsedEpisode): String? {
        if (activeSubs == "none") return null
        val lowerMap = parsed.srtByLang.mapKeys { it.key.lowercase() }
        return lowerMap[activeSubs] ?: lowerMap["en"]
    }

    private fun loadEpisode(pageUrl: String, seekToMs: Int) {
        currentPageUrl = pageUrl
        resumePositionMs = seekToMs
        Toast.makeText(this, "Loading episode...", Toast.LENGTH_SHORT).show()

        thread {
            try {
                val doc = Jsoup.connect(pageUrl)
                    .userAgent("Mozilla/5.0")
                    .timeout(10_000)
                    .get()
                val parsed = MlpParser.parseEpisodePage(doc, pageUrl)
                parsedEpisode = parsed

                val chosenUrl = parsed.mp4ByQuality[activeRes]
                    ?: parsed.mp4ByQuality["480p"]
                    ?: parsed.mp4ByQuality.values.firstOrNull()

                val srtUrl = resolveSubtitleUrl(parsed)

                runOnUiThread {
                    if (isFinishingOrDestroyed) return@runOnUiThread
                    if (chosenUrl.isNullOrBlank()) {
                        Toast.makeText(
                            this,
                            "No video stream was found on this page",
                            Toast.LENGTH_LONG
                        ).show()
                        return@runOnUiThread
                    }
                    startPlayback(chosenUrl, srtUrl)
                }
            } catch (_: Exception) {
                runOnUiThread {
                    if (!isFinishingOrDestroyed) {
                        Toast.makeText(
                            this,
                            "Couldn't load the episode page. Check your connection",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }
    }

    private fun startPlayback(streamUrl: String, srtUrl: String?) {
        subHelper.stopTracking()
        uiHandler.removeCallbacks(seekSyncRunnable)

        videoView.setOnPreparedListener { mp: MediaPlayer ->
            if (isFinishingOrDestroyed) return@setOnPreparedListener
            try {
                mp.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT)
            } catch (_: Exception) {
            }
            if (resumePositionMs > 0) {
                safeSeekTo(resumePositionMs)
            }
            try {
                val dur = mp.duration.coerceAtLeast(0)
                val pos = videoView.currentPosition
                seekBar.max = dur
                seekBar.progress = pos
                endTimeText.text = formatTimestamp(dur)
                currentTimeText.text = formatTimestamp(pos)
            } catch (_: Exception) {
            }
            subHelper.startTracking(srtUrl, subEnabled = activeSubs != "none") {
                try {
                    videoView.currentPosition
                } catch (_: Exception) {
                    0
                }
            }
            try {
                videoView.start()
                playPauseBtn.text = "Pause"
            } catch (_: Exception) {
                Toast.makeText(
                    this,
                    "Couldn't start video playback",
                    Toast.LENGTH_SHORT
                ).show()
            }
            uiHandler.post(seekSyncRunnable)
        }

        videoView.setOnErrorListener { _, what, extra ->
            if (!isFinishingOrDestroyed) {
                Toast.makeText(this, formatPlaybackError(what, extra), Toast.LENGTH_LONG).show()
            }
            true
        }

        try {
            videoView.setVideoURI(Uri.parse(streamUrl))
        } catch (_: Exception) {
            Toast.makeText(this, "The video link looks invalid", Toast.LENGTH_LONG).show()
        }
    }

    private fun cycleResolution() {
        val qualities = parsedEpisode?.mp4ByQuality?.keys?.toList().orEmpty()
        if (qualities.size <= 1) return
        val nextIdx = (qualities.indexOf(activeRes) + 1) % qualities.size
        activeRes = qualities[nextIdx]
        Prefs.setPref(this, Prefs.KEY_RES, activeRes)
        val url = parsedEpisode?.mp4ByQuality?.get(activeRes) ?: return
        val srtUrl = parsedEpisode?.let { resolveSubtitleUrl(it) }
        Toast.makeText(this, "Resolution: $activeRes", Toast.LENGTH_SHORT).show()
        startPlayback(url, srtUrl)
    }

    private fun cycleSubtitles() {
        val order = listOf("en", "fr", "none")
        val nextIdx = (order.indexOf(activeSubs) + 1) % order.size
        activeSubs = order[nextIdx]
        Prefs.setPref(this, Prefs.KEY_SUBS, activeSubs)

        if (activeSubs == "none") {
            subHelper.setSubtitlesEnabled(false)
            Toast.makeText(this, "Captions turned off", Toast.LENGTH_SHORT).show()
        } else {
            val srtUrl = parsedEpisode?.let { resolveSubtitleUrl(it) }
            if (srtUrl != null) {
                Toast.makeText(this, "Captions: ${activeSubs.uppercase()}", Toast.LENGTH_SHORT).show()
                subHelper.startTracking(srtUrl, subEnabled = true) {
                    try {
                        videoView.currentPosition
                    } catch (_: Exception) {
                        0
                    }
                }
            } else {
                subHelper.setSubtitlesEnabled(false)
                Toast.makeText(
                    this,
                    "No ${activeSubs.uppercase()} captions available for this episode",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            hideStatusBar()
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (controlsBar.visibility == View.VISIBLE) {
            resetAutoHide()
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                hideControls()
                return true
            }
            return super.onKeyDown(keyCode, event)
        }

        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                showControls()
                true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val target = (videoView.currentPosition + 10_000).coerceAtMost(videoView.duration.coerceAtLeast(0))
                safeSeekTo(target)
                currentTimeText.text = formatTimestamp(target)
                subHelper.clearSubtitle()
                true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                val target = (videoView.currentPosition - 10_000).coerceAtLeast(0)
                safeSeekTo(target)
                currentTimeText.text = formatTimestamp(target)
                subHelper.clearSubtitle()
                true
            }
            KeyEvent.KEYCODE_0 -> {
                cycleResolution()
                true
            }
            KeyEvent.KEYCODE_7 -> {
                cycleSubtitles()
                true
            }
            KeyEvent.KEYCODE_8 -> {
                val switchUrl = parsedEpisode?.switchLangUrl
                if (!switchUrl.isNullOrBlank()) {
                    val nextLang = if (Prefs.getLang(this) == "VO") "VF" else "VO"
                    Prefs.setPref(this, Prefs.KEY_LANG, nextLang)
                    Toast.makeText(this, "Switching to $nextLang audio", Toast.LENGTH_SHORT).show()
                    loadEpisode(switchUrl, seekToMs = videoView.currentPosition)
                } else {
                    Toast.makeText(this, "No other audio language for this episode", Toast.LENGTH_SHORT).show()
                }
                true
            }
            KeyEvent.KEYCODE_9 -> {
                val nextEp = parsedEpisode?.nextUrl
                if (!nextEp.isNullOrBlank()) {
                    loadEpisode(nextEp, seekToMs = 0)
                } else {
                    Toast.makeText(this, "No next episode available", Toast.LENGTH_SHORT).show()
                }
                true
            }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    override fun onDestroy() {
        isFinishingOrDestroyed = true
        uiHandler.removeCallbacks(autoHideRunnable)
        uiHandler.removeCallbacks(seekSyncRunnable)
        subHelper.stopTracking()
        try {
            videoView.stopPlayback()
        } catch (_: Exception) {
        }
        super.onDestroy()
    }
}
