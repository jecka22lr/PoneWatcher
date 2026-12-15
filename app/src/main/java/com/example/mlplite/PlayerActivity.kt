package com.example.mlplite

import android.app.Activity
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import android.widget.VideoView
import org.jsoup.Jsoup
import kotlin.concurrent.thread

class PlayerActivity : Activity() {
    private lateinit var videoView: VideoView
    private lateinit var subHelper: SubtitlePlayerHelper

    private var currentPageUrl: String = ""
    private var parsedEpisode: ParsedEpisode? = null
    private var activeRes: String = "480p"
    private var activeSubs: String = "en"
    private var resumePositionMs: Int = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val root = FrameLayout(this)
        videoView = VideoView(this).apply {
            isFocusable = true
            isFocusableInTouchMode = false
            requestFocus()
        }
        root.addView(
            videoView,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        subHelper = SubtitlePlayerHelper(this)
        subHelper.attachToRoot(root)
        setContentView(root)

        activeRes = Prefs.getRes(this)
        activeSubs = Prefs.getSubs(this)

        val rawUrl = intent.getStringExtra("PAGE_URL") ?: return
        currentPageUrl = MlpParser.rewriteUrlForLang(rawUrl, Prefs.getLang(this))
        loadEpisode(currentPageUrl, seekToMs = 0)
    }

    private fun loadEpisode(pageUrl: String, seekToMs: Int) {
        currentPageUrl = pageUrl
        resumePositionMs = seekToMs
        Toast.makeText(this, "Loading stream...", Toast.LENGTH_SHORT).show()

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

                val srtUrl = if (activeSubs != "none") {
                    parsed.srtByLang[activeSubs] ?: parsed.srtByLang["en"]
                } else {
                    null
                }

                runOnUiThread {
                    if (chosenUrl.isNullOrBlank()) {
                        Toast.makeText(this, "No MP4 stream found", Toast.LENGTH_LONG).show()
                        return@runOnUiThread
                    }
                    startPlayback(chosenUrl, srtUrl)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Load error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun startPlayback(streamUrl: String, srtUrl: String?) {
        subHelper.clearSubtitle()
        videoView.setVideoURI(Uri.parse(streamUrl))
        videoView.setOnPreparedListener { mp: MediaPlayer ->
            if (resumePositionMs > 0) {
                mp.seekTo(resumePositionMs)
            }
            subHelper.onPrepared(mp, srtUrl, enabled = activeSubs != "none")
            mp.start()
        }
        videoView.setOnErrorListener { _, _, _ ->
            Toast.makeText(this, "Playback error on stream", Toast.LENGTH_SHORT).show()
            true
        }
    }

    private fun cycleResolution() {
        val qualities = parsedEpisode?.mp4ByQuality?.keys?.toList().orEmpty()
        if (qualities.size <= 1) return
        val nextIdx = (qualities.indexOf(activeRes) + 1) % qualities.size
        activeRes = qualities[nextIdx]
        Prefs.setPref(this, Prefs.KEY_RES, activeRes)
        val url = parsedEpisode?.mp4ByQuality?.get(activeRes) ?: return
        val srtUrl = if (activeSubs != "none") {
            parsedEpisode?.srtByLang?.get(activeSubs) ?: parsedEpisode?.srtByLang?.get("en")
        } else null
        Toast.makeText(this, "Resolution: $activeRes", Toast.LENGTH_SHORT).show()
        startPlayback(url, srtUrl)
    }

    private fun cycleSubtitles() {
        val order = listOf("en", "fr", "none")
        val nextIdx = (order.indexOf(activeSubs) + 1) % order.size
        activeSubs = order[nextIdx]
        Prefs.setPref(this, Prefs.KEY_SUBS, activeSubs)

        if (activeSubs == "none") {
            subHelper.toggleSubtitles(false)
            Toast.makeText(this, "Captions: Off", Toast.LENGTH_SHORT).show()
        } else {
            val srtUrl = parsedEpisode?.srtByLang?.get(activeSubs)
            if (srtUrl != null) {
                Toast.makeText(this, "Captions: $activeSubs", Toast.LENGTH_SHORT).show()
                val mpUrl = parsedEpisode?.mp4ByQuality?.get(activeRes)
                    ?: parsedEpisode?.mp4ByQuality?.values?.firstOrNull()
                if (mpUrl != null) {
                    startPlayback(mpUrl, srtUrl)
                }
            } else {
                subHelper.toggleSubtitles(false)
                Toast.makeText(this, "No '$activeSubs' track, captions off", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (videoView.isPlaying) videoView.pause() else videoView.start()
                true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val target = (videoView.currentPosition + 10_000).coerceAtMost(videoView.duration.coerceAtLeast(0))
                videoView.seekTo(target)
                subHelper.clearSubtitle()
                true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                val target = (videoView.currentPosition - 10_000).coerceAtLeast(0)
                videoView.seekTo(target)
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
                    Toast.makeText(this, "Switching audio: $nextLang", Toast.LENGTH_SHORT).show()
                    loadEpisode(switchUrl, seekToMs = videoView.currentPosition)
                } else {
                    Toast.makeText(this, "Alternate language link unavailable", Toast.LENGTH_SHORT).show()
                }
                true
            }
            KeyEvent.KEYCODE_9 -> {
                val nextEp = parsedEpisode?.nextUrl
                if (!nextEp.isNullOrBlank()) {
                    loadEpisode(nextEp, seekToMs = 0)
                } else {
                    Toast.makeText(this, "No next episode link", Toast.LENGTH_SHORT).show()
                }
                true
            }
            else -> super.onKeyDown(keyCode, event)
        }
    }
}
