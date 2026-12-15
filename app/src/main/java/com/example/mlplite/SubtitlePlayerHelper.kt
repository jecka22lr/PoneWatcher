package com.example.mlplite

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.media.MediaPlayer
import android.media.TimedText
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.TextView
import java.io.File
import java.net.URL
import kotlin.concurrent.thread

class SubtitlePlayerHelper(private val activity: Activity) {
    private var mediaPlayer: MediaPlayer? = null
    private var timedTextTrackIndex: Int = -1

    val subtitleView: TextView = TextView(activity).apply {
        setTextColor(Color.WHITE)
        setBackgroundColor(0xBB000000.toInt())
        setTypeface(typeface, Typeface.BOLD)
        textSize = 16f
        gravity = Gravity.CENTER
        setPadding(24, 10, 24, 10)
        visibility = TextView.GONE
        isFocusable = false
    }

    fun attachToRoot(root: FrameLayout) {
        val params = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply {
            bottomMargin = 36
            leftMargin = 24
            rightMargin = 24
        }
        root.addView(subtitleView, params)
    }

    fun onPrepared(mp: MediaPlayer, srtUrl: String?, enabled: Boolean) {
        mediaPlayer = mp
        timedTextTrackIndex = -1
        clearSubtitle()

        mp.setOnTimedTextListener { _, timedText: TimedText? ->
            val raw = timedText?.text?.trim()
            activity.runOnUiThread {
                if (raw.isNullOrEmpty()) {
                    clearSubtitle()
                } else {
                    subtitleView.text = raw.replace(Regex("<[^>]*>"), "")
                    subtitleView.visibility = TextView.VISIBLE
                }
            }
        }

        if (!enabled || srtUrl.isNullOrBlank()) return

        thread {
            try {
                val rawResponse = URL(srtUrl).openStream()
                    .bufferedReader(Charsets.UTF_8)
                    .use { it.readText() }
                val cleanSrt = normalizeSrtTimestamps(extractSrtFromResponse(rawResponse))
                if (cleanSrt.isBlank()) return@thread

                val srtFile = File(activity.cacheDir, "current_subs.srt").apply {
                    writeText(cleanSrt, Charsets.UTF_8)
                }

                activity.runOnUiThread {
                    try {
                        mp.addTimedTextSource(
                            srtFile.absolutePath,
                            MediaPlayer.MEDIA_MIMETYPE_TEXT_SUBRIP
                        )
                        val idx = mp.trackInfo.indexOfFirst { info ->
                            info.trackType == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_TIMEDTEXT
                        }
                        if (idx >= 0) {
                            timedTextTrackIndex = idx
                            mp.selectTrack(idx)
                        }
                    } catch (_: Exception) {
                        clearSubtitle()
                    }
                }
            } catch (_: Exception) {
                activity.runOnUiThread { clearSubtitle() }
            }
        }
    }

    fun toggleSubtitles(enabled: Boolean) {
        val mp = mediaPlayer ?: return
        if (!enabled) {
            if (timedTextTrackIndex >= 0) {
                try {
                    mp.deselectTrack(timedTextTrackIndex)
                } catch (_: Exception) {
                }
            }
            clearSubtitle()
        } else if (timedTextTrackIndex >= 0) {
            try {
                mp.selectTrack(timedTextTrackIndex)
            } catch (_: Exception) {
            }
        }
    }

    fun clearSubtitle() {
        subtitleView.text = ""
        subtitleView.visibility = TextView.GONE
    }

    private fun extractSrtFromResponse(rawBody: String): String {
        val trimmed = rawBody.trim()
        val openParen = trimmed.indexOf('(')
        val closeParen = trimmed.lastIndexOf(')')
        val payload = if (openParen != -1 && closeParen > openParen) {
            trimmed.substring(openParen + 1, closeParen).trim()
        } else {
            trimmed
        }

        if (payload.length >= 2 && payload.startsWith("\"") && payload.endsWith("\"")) {
            val inner = payload.substring(1, payload.length - 1)
            return inner
                .replace("\\r\\n", "\n")
                .replace("\\n", "\n")
                .replace("\\r", "\n")
                .replace("\\\"", "\"")
                .replace("\\/", "/")
                .replace("\\\\", "\\")
                .trim()
        }
        return payload.replace("\r\n", "\n").trim()
    }

    private fun normalizeSrtTimestamps(srt: String): String {
        return srt.replace(Regex("""(\d{2}:\d{2}:\d{2})\.(\d{3})"""), "$1,$2")
    }
}
