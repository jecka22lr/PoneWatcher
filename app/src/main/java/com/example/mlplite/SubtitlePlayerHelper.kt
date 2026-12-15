package com.example.mlplite

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import java.net.URL
import kotlin.concurrent.thread

data class SrtCue(
    val startMs: Long,
    val endMs: Long,
    val text: String
)

class SubtitlePlayerHelper(private val activity: Activity) {
    private var cues: List<SrtCue> = emptyList()
    private var enabled: Boolean = true
    private var positionProvider: (() -> Int)? = null

    private val handler = Handler(Looper.getMainLooper())
    private val tickRunnable = object : Runnable {
        override fun run() {
            updateForPosition()
            handler.postDelayed(this, 200L)
        }
    }

    val subtitleView: TextView = TextView(activity).apply {
        setTextColor(Color.WHITE)
        setBackgroundColor(0xCC000000.toInt())
        setTypeface(typeface, Typeface.BOLD)
        textSize = 16f
        gravity = Gravity.CENTER
        setPadding(24, 10, 24, 10)
        visibility = View.GONE
        isFocusable = false
        isClickable = false
    }

    fun attachToRoot(root: FrameLayout) {
        val params = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply {
            bottomMargin = 56
            leftMargin = 24
            rightMargin = 24
        }
        root.addView(subtitleView, params)
    }

    fun startTracking(srtUrl: String?, subEnabled: Boolean, getPositionMs: () -> Int) {
        stopTracking()
        enabled = subEnabled
        positionProvider = getPositionMs
        cues = emptyList()
        clearSubtitle()

        if (!enabled || srtUrl.isNullOrBlank()) return

        thread {
            try {
                val rawResponse = URL(srtUrl).openStream()
                    .bufferedReader(Charsets.UTF_8)
                    .use { it.readText() }
                val cleanSrt = normalizeSrtTimestamps(extractSrtFromResponse(rawResponse))
                val parsed = parseSrtCues(cleanSrt)
                activity.runOnUiThread {
                    cues = parsed
                    if (cues.isNotEmpty() && enabled) {
                        handler.post(tickRunnable)
                    }
                }
            } catch (_: Exception) {
                activity.runOnUiThread { clearSubtitle() }
            }
        }
    }

    fun setSubtitlesEnabled(subEnabled: Boolean) {
        enabled = subEnabled
        handler.removeCallbacks(tickRunnable)
        if (!enabled) {
            clearSubtitle()
        } else if (cues.isNotEmpty()) {
            updateForPosition()
            handler.post(tickRunnable)
        }
    }

    fun stopTracking() {
        handler.removeCallbacks(tickRunnable)
        cues = emptyList()
        clearSubtitle()
    }

    fun clearSubtitle() {
        subtitleView.text = ""
        subtitleView.visibility = View.GONE
    }

    private fun updateForPosition() {
        if (!enabled || cues.isEmpty()) {
            clearSubtitle()
            return
        }
        val pos = (positionProvider?.invoke() ?: 0).toLong()
        val active = cues.firstOrNull { pos in it.startMs..it.endMs }
        if (active == null) {
            if (subtitleView.visibility != View.GONE) {
                clearSubtitle()
            }
        } else {
            if (subtitleView.text != active.text || subtitleView.visibility != View.VISIBLE) {
                subtitleView.text = active.text
                subtitleView.visibility = View.VISIBLE
            }
        }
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

    private fun parseSrtCues(srt: String): List<SrtCue> {
        if (srt.isBlank()) return emptyList()
        val blocks = srt.split(Regex("""\n\s*\n"""))
        val timeLineRegex = Regex(
            """(\d{2}):(\d{2}):(\d{2}),(\d{3})\s*-->\s*(\d{2}):(\d{2}):(\d{2}),(\d{3})"""
        )
        val result = ArrayList<SrtCue>(blocks.size)

        for (block in blocks) {
            val lines = block.lines().map { it.trimEnd('\r') }.filter { it.isNotBlank() }
            if (lines.size < 2) continue

            val timeMatch = timeLineRegex.find(lines[0]) ?: lines.getOrNull(1)?.let { timeLineRegex.find(it) }
            if (timeMatch == null) continue

            val startMs = toMillis(
                timeMatch.groupValues[1].toLong(),
                timeMatch.groupValues[2].toLong(),
                timeMatch.groupValues[3].toLong(),
                timeMatch.groupValues[4].toLong()
            )
            val endMs = toMillis(
                timeMatch.groupValues[5].toLong(),
                timeMatch.groupValues[6].toLong(),
                timeMatch.groupValues[7].toLong(),
                timeMatch.groupValues[8].toLong()
            )

            val textStartIdx = if (timeLineRegex.containsMatchIn(lines[0])) 1 else 2
            if (textStartIdx >= lines.size) continue

            val cleanText = lines.subList(textStartIdx, lines.size)
                .joinToString("\n")
                .replace(Regex("<[^>]*>"), "")
                .trim()

            if (cleanText.isNotEmpty() && endMs >= startMs) {
                result.add(SrtCue(startMs, endMs, cleanText))
            }
        }
        return result
    }

    private fun toMillis(hours: Long, minutes: Long, seconds: Long, millis: Long): Long {
        return ((hours * 3600L) + (minutes * 60L) + seconds) * 1000L + millis
    }
}
