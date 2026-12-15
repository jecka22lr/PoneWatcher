package com.jecka22lr.PoneWatcher

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Rational
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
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
    private lateinit var subSizeBtn: Button
    private lateinit var subColorBtn: Button
    private lateinit var subOpacityBtn: Button
    private lateinit var bgPlayBtn: Button
    private lateinit var pipBtn: Button
    private lateinit var seekBar: SeekBar
    private lateinit var currentTimeText: TextView
    private lateinit var endTimeText: TextView

    private var windowManager: WindowManager? = null
    private var legacyPopupView: LinearLayout? = null
    private var legacyPopupVideo: VideoView? = null
    private var bgMediaPlayer: MediaPlayer? = null
    private var isPlayingInBackground: Boolean = false

    private var currentPageUrl: String = ""
    private var currentStreamUrl: String? = null
    private var currentSrtUrl: String? = null
    private var parsedEpisode: ParsedEpisode? = null
    private var activeRes: String = "480p"
    private var activeSubs: String = "en"
    private var activeSubSizeSp: Float = 16f
    private var activeSubColor: Int = Color.WHITE
    private var activeSubAlpha: Int = 0xCC
    private var bgPlayEnabled: Boolean = false
    private var resumePositionMs: Int = 0
    private var lastKnownPositionMs: Int = 0
    private var retryAttempts: Int = 0
    private val maxRetryAttempts: Int = 3
    private var isUserSeeking: Boolean = false
    private var isFinishingOrDestroyed: Boolean = false
    private var isInPipMode: Boolean = false
    private var isInLegacyOverlay: Boolean = false

    private val uiHandler = Handler(Looper.getMainLooper())
    private val autoHideRunnable = Runnable { hideControls() }
    private val retryRunnable = Runnable { performRetryPlayback() }
    private val seekSyncRunnable = object : Runnable {
        override fun run() {
            if (isFinishingOrDestroyed) return
            try {
                if (isPlayingInBackground && bgMediaPlayer != null) {
                    val pos = bgMediaPlayer!!.currentPosition
                    if (pos > 0) lastKnownPositionMs = pos
                } else {
                    val activePlayer = if (isInLegacyOverlay) legacyPopupVideo else videoView
                    if (activePlayer != null && activePlayer.duration > 0) {
                        val dur = activePlayer.duration
                        val pos = activePlayer.currentPosition
                        if (pos > 0) {
                            lastKnownPositionMs = pos
                        }
                        if (!isInLegacyOverlay && !isUserSeeking) {
                            seekBar.max = dur
                            seekBar.progress = pos
                            endTimeText.text = formatTimestamp(dur)
                            currentTimeText.text = formatTimestamp(pos)
                        }
                    }
                }
            } catch (_: Exception) {
            }
            uiHandler.postDelayed(this, 500L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        windowManager = getSystemService(WINDOW_SERVICE) as? WindowManager
        hideStatusBar()

        activeRes = Prefs.getRes(this)
        activeSubs = Prefs.getSubs(this).lowercase()
        activeSubSizeSp = Prefs.getSubSizeSp(this)
        activeSubColor = Prefs.getSubColor(this)
        activeSubAlpha = Prefs.getSubAlpha(this)
        bgPlayEnabled = Prefs.isBgPlayEnabled(this)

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

    private fun colorLabel(color: Int): String = when (color) {
        Color.YELLOW -> "Yellow"
        Color.CYAN -> "Cyan"
        else -> "White"
    }

    private fun opacityLabel(alpha: Int): String = when (alpha) {
        0x00 -> "0%"
        0x80 -> "50%"
        0xFF -> "100%"
        else -> "80%"
    }

    private fun refreshStyleButtonLabels() {
        subSizeBtn.text = "Size: ${activeSubSizeSp.toInt()}sp"
        subColorBtn.text = "Color: ${colorLabel(activeSubColor)}"
        subOpacityBtn.text = "BG: ${opacityLabel(activeSubAlpha)}"
        bgPlayBtn.text = if (bgPlayEnabled) "Keep Audio: On" else "Keep Audio: Off"
    }

    private fun buildControlsOverlay() {
        currentTimeText = makeTimeLabel("00:00").apply {
            setPadding(0, 0, 12, 0)
        }
        endTimeText = makeTimeLabel("00:00").apply {
            setPadding(12, 0, 0, 0)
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

        subSizeBtn = Button(this).apply {
            isFocusable = true
            setOnClickListener {
                resetAutoHide()
                val sizes = listOf(14f, 16f, 20f)
                val next = sizes[(sizes.indexOf(activeSubSizeSp) + 1) % sizes.size]
                activeSubSizeSp = next
                Prefs.setSubSizeSp(this@PlayerActivity, next)
                subHelper.applyStyle(activeSubSizeSp, activeSubColor, activeSubAlpha)
                refreshStyleButtonLabels()
                Toast.makeText(this@PlayerActivity, "Caption size: ${next.toInt()}sp", Toast.LENGTH_SHORT).show()
            }
        }

        subColorBtn = Button(this).apply {
            isFocusable = true
            setOnClickListener {
                resetAutoHide()
                val colors = listOf(Color.WHITE, Color.YELLOW, Color.CYAN)
                val next = colors[(colors.indexOf(activeSubColor) + 1) % colors.size]
                activeSubColor = next
                Prefs.setSubColor(this@PlayerActivity, next)
                subHelper.applyStyle(activeSubSizeSp, activeSubColor, activeSubAlpha)
                refreshStyleButtonLabels()
                Toast.makeText(this@PlayerActivity, "Caption color: ${colorLabel(next)}", Toast.LENGTH_SHORT).show()
            }
        }

        subOpacityBtn = Button(this).apply {
            isFocusable = true
            setOnClickListener {
                resetAutoHide()
                val alphas = listOf(0x00, 0x80, 0xCC, 0xFF)
                val next = alphas[(alphas.indexOf(activeSubAlpha) + 1) % alphas.size]
                activeSubAlpha = next
                Prefs.setSubAlpha(this@PlayerActivity, next)
                subHelper.applyStyle(activeSubSizeSp, activeSubColor, activeSubAlpha)
                refreshStyleButtonLabels()
                Toast.makeText(this@PlayerActivity, "Caption box: ${opacityLabel(next)}", Toast.LENGTH_SHORT).show()
            }
        }

        bgPlayBtn = Button(this).apply {
            isFocusable = true
            setOnClickListener {
                resetAutoHide()
                bgPlayEnabled = !bgPlayEnabled
                Prefs.setBgPlayEnabled(this@PlayerActivity, bgPlayEnabled)
                refreshStyleButtonLabels()
                Toast.makeText(
                    this@PlayerActivity,
                    if (bgPlayEnabled) "Audio continues in background" else "Audio pauses in background",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        pipBtn = Button(this).apply {
            text = "PiP"
            isFocusable = true
            setOnClickListener {
                resetAutoHide()
                triggerPipMode()
            }
        }

        refreshStyleButtonLabels()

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
                    lastKnownPositionMs = target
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
                            lastKnownPositionMs = target
                            safeSeekTo(target)
                            subHelper.clearSubtitle()
                            resetAutoHide()
                            true
                        }
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            val target = (progress - 10_000).coerceAtLeast(0)
                            progress = target
                            currentTimeText.text = formatTimestamp(target)
                            lastKnownPositionMs = target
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
            addView(currentTimeText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(seekBar, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(endTimeText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        val buttonRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(prevBtn)
            addView(playPauseBtn)
            addView(nextBtn)
        }

        val optionsStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(subSizeBtn)
            addView(subColorBtn)
            addView(subOpacityBtn)
            addView(bgPlayBtn)
            addView(pipBtn)
        }

        val optionsScroll = HorizontalScrollView(this).apply {
            isFocusable = false
            addView(optionsStrip)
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
            addView(buttonRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 6
            })
            addView(optionsScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 4
            })
        }
    }

    private fun startBackgroundAudio(streamUrl: String, startAtMs: Int) {
        stopBackgroundAudio()
        try {
            val mp = MediaPlayer().apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .build()
                    )
                } else {
                    @Suppress("DEPRECATION")
                    setAudioStreamType(android.media.AudioManager.STREAM_MUSIC)
                }
                setDataSource(this@PlayerActivity, Uri.parse(streamUrl))
                setOnPreparedListener { player ->
                    try {
                        if (startAtMs > 0) player.seekTo(startAtMs)
                        player.start()
                        isPlayingInBackground = true
                    } catch (_: Exception) {
                    }
                }
                setOnCompletionListener {
                    stopBackgroundAudio()
                }
                setOnErrorListener { _, _, _ ->
                    stopBackgroundAudio()
                    true
                }
                prepareAsync()
            }
            bgMediaPlayer = mp
        } catch (_: Exception) {
            stopBackgroundAudio()
        }
    }

    private fun stopBackgroundAudio(): Int {
        isPlayingInBackground = false
        val mp = bgMediaPlayer
        bgMediaPlayer = null
        if (mp != null) {
            val pos = try {
                if (mp.currentPosition > 0) mp.currentPosition else lastKnownPositionMs
            } catch (_: Exception) {
                lastKnownPositionMs
            }
            try {
                if (mp.isPlaying) mp.stop()
            } catch (_: Exception) {
            }
            try {
                mp.release()
            } catch (_: Exception) {
            }
            return pos
        }
        return lastKnownPositionMs
    }

    private fun triggerPipMode() {
        val currentPos = try {
            if (videoView.currentPosition > 0) videoView.currentPosition else lastKnownPositionMs
        } catch (_: Exception) {
            lastKnownPositionMs
        }
        resumePositionMs = currentPos
        lastKnownPositionMs = currentPos

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                hideControls()
                subHelper.setHostSuspended(true)
                val params = PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(16, 9))
                    .build()
                enterPictureInPictureMode(params)
            } catch (_: Exception) {
                Toast.makeText(this, "Picture-in-Picture isn't available here", Toast.LENGTH_SHORT).show()
            }
        } else {
            showLegacyFloatingPopup(currentStreamUrl, currentPos)
        }
    }

    @Suppress("DEPRECATION")
    private fun showLegacyFloatingPopup(streamUrl: String?, startAtMs: Int) {
        if (streamUrl.isNullOrBlank()) {
            Toast.makeText(this, "No video stream ready for popup", Toast.LENGTH_SHORT).show()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Allow 'Display over other apps' for popup playback", Toast.LENGTH_LONG).show()
            try {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            } catch (_: Exception) {
            }
            return
        }

        val wm = windowManager ?: return
        removeLegacyFloatingPopup(resumeInActivity = false)

        try {
            videoView.pause()
        } catch (_: Exception) {
        }
        subHelper.setHostSuspended(true)
        hideControls()

        val popupVideo = VideoView(this).apply {
            setVideoURI(Uri.parse(streamUrl))
            setOnPreparedListener { mp ->
                try {
                    mp.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT)
                    if (startAtMs > 0) seekTo(startAtMs)
                    start()
                } catch (_: Exception) {
                }
            }
            setOnErrorListener { _, _, _ ->
                scheduleRetryFrom(lastKnownPositionMs, "Popup stream interrupted; retrying...")
                true
            }
        }

        val expandBtn = Button(this).apply {
            text = "Expand"
            textSize = 11f
            setOnClickListener {
                val pos = try {
                    if (popupVideo.currentPosition > 0) popupVideo.currentPosition else lastKnownPositionMs
                } catch (_: Exception) {
                    lastKnownPositionMs
                }
                removeLegacyFloatingPopup(resumeInActivity = true, resumePosMs = pos)
            }
        }

        val closeBtn = Button(this).apply {
            text = "Close"
            textSize = 11f
            setOnClickListener {
                removeLegacyFloatingPopup(resumeInActivity = false)
            }
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setBackgroundColor(0xAA000000.toInt())
            addView(expandBtn)
            addView(closeBtn)
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            addView(headerRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(popupVideo, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            480,
            300,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            x = 24
            y = 48
        }

        try {
            wm.addView(container, params)
            legacyPopupView = container
            legacyPopupVideo = popupVideo
            isInLegacyOverlay = true
            moveTaskToBack(true)
        } catch (_: Exception) {
            Toast.makeText(this, "Couldn't open floating popup window", Toast.LENGTH_SHORT).show()
            subHelper.setHostSuspended(false)
        }
    }

    private fun removeLegacyFloatingPopup(resumeInActivity: Boolean, resumePosMs: Int = lastKnownPositionMs) {
        val wm = windowManager
        val popup = legacyPopupView
        val pv = legacyPopupVideo
        legacyPopupView = null
        legacyPopupVideo = null
        isInLegacyOverlay = false

        try {
            pv?.stopPlayback()
        } catch (_: Exception) {
        }
        if (popup != null && wm != null) {
            try {
                wm.removeView(popup)
            } catch (_: Exception) {
            }
        }

        if (resumeInActivity && !isFinishingOrDestroyed) {
            try {
                val mainIntent = Intent(this, PlayerActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    putExtra("PAGE_URL", currentPageUrl)
                }
                startActivity(mainIntent)
            } catch (_: Exception) {
            }
            resumePositionMs = resumePosMs
            lastKnownPositionMs = resumePosMs
            currentStreamUrl?.let { startPlayback(it, currentSrtUrl, isRetry = false) }
        }
    }

    @Suppress("DEPRECATION")
    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPipMode = isInPictureInPictureMode
        if (isInPictureInPictureMode) {
            controlsBar.visibility = View.GONE
            subHelper.setHostSuspended(true)
        } else {
            hideStatusBar()
            subHelper.setHostSuspended(false)
        }
    }

    override fun onStop() {
        super.onStop()
        val wasPlaying = try {
            if (videoView.currentPosition > 0) lastKnownPositionMs = videoView.currentPosition
            videoView.isPlaying
        } catch (_: Exception) {
            false
        }
        if (!isFinishing && !isInPipMode && !isInLegacyOverlay) {
            val stream = currentStreamUrl
            if (bgPlayEnabled && wasPlaying && !stream.isNullOrBlank()) {
                try {
                    videoView.pause()
                } catch (_: Exception) {
                }
                startBackgroundAudio(stream, lastKnownPositionMs)
            } else {
                try {
                    if (videoView.isPlaying) {
                        videoView.pause()
                        playPauseBtn.text = "Play"
                    }
                } catch (_: Exception) {
                }
            }
            subHelper.setHostSuspended(true)
        }
    }

    override fun onStart() {
        super.onStart()
        if (!isInPipMode && !isInLegacyOverlay) {
            hideStatusBar()
            subHelper.setHostSuspended(false)
            if (isPlayingInBackground) {
                val bgPos = stopBackgroundAudio()
                lastKnownPositionMs = bgPos
                resumePositionMs = bgPos
                val stream = currentStreamUrl
                if (!stream.isNullOrBlank()) {
                    startPlayback(stream, currentSrtUrl, isRetry = true)
                }
            }
        }
    }

    private fun scheduleRetryFrom(positionMs: Int, message: String) {
        if (isFinishingOrDestroyed) return
        val targetPos = positionMs.coerceAtLeast(lastKnownPositionMs).coerceAtLeast(0)
        lastKnownPositionMs = targetPos
        resumePositionMs = targetPos

        if (retryAttempts >= maxRetryAttempts) {
            Toast.makeText(
                this,
                "Connection lost after $maxRetryAttempts retries at ${formatTimestamp(targetPos)}",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        retryAttempts += 1
        val delayMs = 1_500L * retryAttempts
        Toast.makeText(
            this,
            "$message (retry $retryAttempts/$maxRetryAttempts from ${formatTimestamp(targetPos)})",
            Toast.LENGTH_SHORT
        ).show()

        uiHandler.removeCallbacks(retryRunnable)
        uiHandler.postDelayed(retryRunnable, delayMs)
    }

    private fun performRetryPlayback() {
        if (isFinishingOrDestroyed) return
        val streamUrl = currentStreamUrl
        if (!streamUrl.isNullOrBlank()) {
            startPlayback(streamUrl, currentSrtUrl, isRetry = true)
        } else if (currentPageUrl.isNotBlank()) {
            loadEpisode(currentPageUrl, seekToMs = lastKnownPositionMs, resetRetryCounter = false)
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
        if (isInPipMode || isInLegacyOverlay) return
        hideStatusBar()
        refreshStyleButtonLabels()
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
                lastKnownPositionMs = videoView.currentPosition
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

    private fun loadEpisode(pageUrl: String, seekToMs: Int, resetRetryCounter: Boolean = true) {
        stopBackgroundAudio()
        currentPageUrl = pageUrl
        resumePositionMs = seekToMs
        lastKnownPositionMs = seekToMs
        if (resetRetryCounter) {
            retryAttempts = 0
        }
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
                    startPlayback(chosenUrl, srtUrl, isRetry = !resetRetryCounter)
                }
            } catch (_: Exception) {
                runOnUiThread {
                    if (!isFinishingOrDestroyed) {
                        scheduleRetryFrom(
                            lastKnownPositionMs,
                            "Couldn't load the episode page; retrying..."
                        )
                    }
                }
            }
        }
    }

    private fun startPlayback(streamUrl: String, srtUrl: String?, isRetry: Boolean = false) {
        currentStreamUrl = streamUrl
        currentSrtUrl = srtUrl
        if (!isRetry) {
            retryAttempts = 0
        }
        val seekTarget = if (resumePositionMs > 0) resumePositionMs else lastKnownPositionMs

        uiHandler.removeCallbacks(seekSyncRunnable)

        videoView.setOnPreparedListener { mp: MediaPlayer ->
            if (isFinishingOrDestroyed) return@setOnPreparedListener
            retryAttempts = 0
            try {
                mp.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT)
            } catch (_: Exception) {
            }
            if (seekTarget > 0) {
                safeSeekTo(seekTarget)
                resumePositionMs = 0
            }
            try {
                val dur = mp.duration.coerceAtLeast(0)
                val pos = if (seekTarget > 0) seekTarget else videoView.currentPosition
                seekBar.max = dur
                seekBar.progress = pos
                endTimeText.text = formatTimestamp(dur)
                currentTimeText.text = formatTimestamp(pos)
            } catch (_: Exception) {
            }
            subHelper.applyStyle(activeSubSizeSp, activeSubColor, activeSubAlpha)
            if (currentSrtUrl != srtUrl || !isRetry) {
                subHelper.startTracking(
                    srtUrl = srtUrl,
                    subEnabled = activeSubs != "none",
                    refererUrl = currentPageUrl
                ) {
                    try {
                        videoView.currentPosition
                    } catch (_: Exception) {
                        0
                    }
                }
            }
            try {
                videoView.start()
                playPauseBtn.text = "Pause"
            } catch (_: Exception) {
                scheduleRetryFrom(lastKnownPositionMs, "Couldn't start playback; retrying...")
            }
            uiHandler.post(seekSyncRunnable)
        }

        videoView.setOnInfoListener { _, what, _ ->
            if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) {
                try {
                    if (videoView.currentPosition > 0) {
                        lastKnownPositionMs = videoView.currentPosition
                    }
                } catch (_: Exception) {
                }
            }
            false
        }

        videoView.setOnCompletionListener { mp ->
            if (isFinishingOrDestroyed) return@setOnCompletionListener
            val dur = try { mp.duration } catch (_: Exception) { 0 }
            val pos = try { mp.currentPosition } catch (_: Exception) { lastKnownPositionMs }
            if (dur > 10_000 && pos < dur - 5_000) {
                scheduleRetryFrom(pos, "Stream cut off early; reconnecting...")
            }
        }

        videoView.setOnErrorListener { _, what, extra ->
            if (isFinishingOrDestroyed) return@setOnErrorListener true
            val pos = try {
                if (videoView.currentPosition > 0) videoView.currentPosition else lastKnownPositionMs
            } catch (_: Exception) {
                lastKnownPositionMs
            }
            val friendly = formatPlaybackError(what, extra)
            scheduleRetryFrom(pos, friendly)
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
        try {
            if (videoView.currentPosition > 0) {
                lastKnownPositionMs = videoView.currentPosition
                resumePositionMs = lastKnownPositionMs
            }
        } catch (_: Exception) {
        }
        Toast.makeText(this, "Resolution: $activeRes", Toast.LENGTH_SHORT).show()
        startPlayback(url, srtUrl, isRetry = false)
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
                subHelper.startTracking(
                    srtUrl = srtUrl,
                    subEnabled = true,
                    refererUrl = currentPageUrl
                ) {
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
        if (hasFocus && !isInPipMode) {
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
                lastKnownPositionMs = target
                currentTimeText.text = formatTimestamp(target)
                subHelper.clearSubtitle()
                true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                val target = (videoView.currentPosition - 10_000).coerceAtLeast(0)
                safeSeekTo(target)
                lastKnownPositionMs = target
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
        uiHandler.removeCallbacks(retryRunnable)
        stopBackgroundAudio()
        removeLegacyFloatingPopup(resumeInActivity = false)
        subHelper.stopTracking()
        try {
            videoView.stopPlayback()
        } catch (_: Exception) {
        }
        super.onDestroy()
    }
}
