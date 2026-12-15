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
import android.widget.Toast
import java.net.HttpURLConnection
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
    private var suspendedByHost: Boolean = false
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
            bottomMargin = 64
            leftMargin = 24
            rightMargin = 24
        }
        root.addView(subtitleView, params)
        applyStyle(
            sizeSp = Prefs.getSubSizeSp(activity),
            textColor = Prefs.getSubColor(activity),
            bgAlpha = Prefs.getSubAlpha(activity)
        )
    }

    fun applyStyle(sizeSp: Float, textColor: Int, bgAlpha: Int) {
        subtitleView.textSize = sizeSp
        subtitleView.setTextColor(textColor)
        val clampedAlpha = bgAlpha.coerceIn(0x00, 0xFF)
        subtitleView.setBackgroundColor((clampedAlpha shl 24) or 0x000000)
        if (!enabled || suspendedByHost || cues.isEmpty()) {
            subtitleView.visibility = View.GONE
        }
    }

    fun startTracking(
        srtUrl: String?,
        subEnabled: Boolean,
        refererUrl: String? = null,
        getPositionMs: () -> Int
    ) {
        stopTracking()
        enabled = subEnabled
        suspendedByHost = false
        positionProvider = getPositionMs
        cues = emptyList()
        clearSubtitle()

        if (!enabled) return

        if (srtUrl.isNullOrBlank()) {
            Toast.makeText(
                activity,
                "No subtitle file found for this episode",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        thread {
            try {
                val conn = (URL(srtUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10_000
                    readTimeout = 10_000
                    setRequestProperty("User-Agent", "Mozilla/5.0")
                    if (!refererUrl.isNullOrBlank()) {
                        setRequestProperty("Referer", refererUrl)
                    }
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    conn.disconnect()
                    activity.runOnUiThread {
                        Toast.makeText(
                            activity,
                            "Subtitles unavailable (server returned HTTP $code)",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    return@thread
                }

                val rawResponse = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                conn.disconnect()

                val extracted = extractSrtFromResponse(rawResponse)
                val cleanSrt = normalizeSrtTimestamps(extracted)
                val parsed = parseSrtCues(cleanSrt)

                activity.runOnUiThread {
                    cues = parsed
                    if (cues.isEmpty()) {
                        Toast.makeText(
                            activity,
                            "Subtitles could not be read from this episode",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else if (enabled && !suspendedByHost) {
                        updateForPosition()
                        handler.post(tickRunnable)
                    }
                }
            } catch (_: Exception) {
                activity.runOnUiThread {
                    clearSubtitle()
                    Toast.makeText(
                        activity,
                        "Couldn't load subtitles due to a network issue",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    fun setSubtitlesEnabled(subEnabled: Boolean) {
        enabled = subEnabled
        handler.removeCallbacks(tickRunnable)
        if (!enabled || suspendedByHost) {
            clearSubtitle()
        } else if (cues.isNotEmpty()) {
            updateForPosition()
            handler.post(tickRunnable)
        }
    }

    fun setHostSuspended(suspended: Boolean) {
        suspendedByHost = suspended
        handler.removeCallbacks(tickRunnable)
        if (suspendedByHost) {
            clearSubtitle()
        } else if (enabled && cues.isNotEmpty()) {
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
        if (!enabled || suspendedByHost || cues.isEmpty()) {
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
        var payload = rawBody.trim()
        if (payload.startsWith("\uFEFF")) {
            payload = payload.removePrefix("\uFEFF").trim()
        }

        val openParen = payload.indexOf('(')
        val closeParen = payload.lastIndexOf(')')
        if (openParen != -1 && closeParen > openParen) {
            val beforeParen = payload.substring(0, openParen)
            if (!beforeParen.contains("{") && !beforeParen.contains("\"")) {
                payload = payload.substring(openParen + 1, closeParen).trim()
            }
        }

        if (payload.startsWith("{")) {
            val subFieldMatch = Regex(
                """"subtitle"\s*:\s*"((?:\\.|[^"\\])*)"""",
                RegexOption.DOT_MATCHES_ALL
            ).find(payload)
            if (subFieldMatch != null) {
                payload = "\"${subFieldMatch.groupValues[1]}\""
            }
        }

        if (payload.length >= 2 && payload.startsWith("\"") && payload.endsWith("\"")) {
            val inner = payload.substring(1, payload.length - 1)
            payload = unescapeStringLiteral(inner)
        }

        return payload.replace("\r\n", "\n").replace("\r", "\n").trim()
    }

    private fun unescapeStringLiteral(input: String): String {
        val sb = StringBuilder(input.length)
        var i = 0
        while (i < input.length) {
            val c = input[i]
            if (c == '\\' && i + 1 < input.length) {
                when (val next = input[i + 1]) {
                    'n' -> { sb.append('\n'); i += 2 }
                    'r' -> { sb.append('\r'); i += 2 }
                    't' -> { sb.append('\t'); i += 2 }
                    '\\' -> { sb.append('\\'); i += 2 }
                    '"' -> { sb.append('"'); i += 2 }
                    '\'' -> { sb.append('\''); i += 2 }
                    '/' -> { sb.append('/'); i += 2 }
                    'u' -> {
                        if (i + 5 < input.length) {
                            val hex = input.substring(i + 2, i + 6)
                            val code = hex.toIntOrNull(16)
                            if (code != null) {
                                sb.append(code.toChar())
                                i += 6
                                continue
                            }
                        }
                        sb.append(c)
                        i += 1
                    }
                    else -> {
                        sb.append(next)
                        i += 2
                    }
                }
            } else {
                sb.append(c)
                i += 1
            }
        }
        return sb.toString()
    }

    private fun normalizeSrtTimestamps(srt: String): String {
        return srt.replace(Regex("""(\d{1,2}:\d{2}:\d{2})\.(\d{1,3})""")) { match ->
            val hms = match.groupValues[1].padStart(8, '0')
            val ms = match.groupValues[2].padEnd(3, '0')
            "$hms,$ms"
        }
    }

    private fun parseSrtCues(srt: String): List<SrtCue> {
        if (srt.isBlank()) return emptyList()
        val blocks = srt.split(Regex("""\n\s*\n"""))
        val timeLineRegex = Regex(
            """(\d{1,2}):(\d{2}):(\d{2})[,.](\d{1,3})\s*-->\s*(\d{1,2}):(\d{2}):(\d{2})[,.](\d{1,3})"""
        )
        val result = ArrayList<SrtCue>(blocks.size)

        for (block in blocks) {
            val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.size < 2) continue

            val timeMatch = timeLineRegex.find(lines[0]) ?: lines.getOrNull(1)?.let { timeLineRegex.find(it) }
            if (timeMatch == null) continue

            val startMs = toMillis(
                timeMatch.groupValues[1].toLong(),
                timeMatch.groupValues[2].toLong(),
                timeMatch.groupValues[3].toLong(),
                timeMatch.groupValues[4].padEnd(3, '0').toLong()
            )
            val endMs = toMillis(
                timeMatch.groupValues[5].toLong(),
                timeMatch.groupValues[6].toLong(),
                timeMatch.groupValues[7].toLong(),
                timeMatch.groupValues[8].padEnd(3, '0').toLong()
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
}package com.example.mlplite

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import java.net.HttpURLConnection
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
    private var suspendedByHost: Boolean = false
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
            bottomMargin = 64
            leftMargin = 24
            rightMargin = 24
        }
        root.addView(subtitleView, params)
        applyStyle(
            sizeSp = Prefs.getSubSizeSp(activity),
            textColor = Prefs.getSubColor(activity),
            bgAlpha = Prefs.getSubAlpha(activity)
        )
    }

    fun applyStyle(sizeSp: Float, textColor: Int, bgAlpha: Int) {
        subtitleView.textSize = sizeSp
        subtitleView.setTextColor(textColor)
        val clampedAlpha = bgAlpha.coerceIn(0x00, 0xFF)
        subtitleView.setBackgroundColor((clampedAlpha shl 24) or 0x000000)
        if (!enabled || suspendedByHost || cues.isEmpty()) {
            subtitleView.visibility = View.GONE
        }
    }

    fun startTracking(
        srtUrl: String?,
        subEnabled: Boolean,
        refererUrl: String? = null,
        getPositionMs: () -> Int
    ) {
        stopTracking()
        enabled = subEnabled
        suspendedByHost = false
        positionProvider = getPositionMs
        cues = emptyList()
        clearSubtitle()

        if (!enabled) return

        if (srtUrl.isNullOrBlank()) {
            Toast.makeText(
                activity,
                "No subtitle file found for this episode",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        thread {
            try {
                val conn = (URL(srtUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10_000
                    readTimeout = 10_000
                    setRequestProperty("User-Agent", "Mozilla/5.0")
                    if (!refererUrl.isNullOrBlank()) {
                        setRequestProperty("Referer", refererUrl)
                    }
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    conn.disconnect()
                    activity.runOnUiThread {
                        Toast.makeText(
                            activity,
                            "Subtitles unavailable (server returned HTTP $code)",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    return@thread
                }

                val rawResponse = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                conn.disconnect()

                val extracted = extractSrtFromResponse(rawResponse)
                val cleanSrt = normalizeSrtTimestamps(extracted)
                val parsed = parseSrtCues(cleanSrt)

                activity.runOnUiThread {
                    cues = parsed
                    if (cues.isEmpty()) {
                        Toast.makeText(
                            activity,
                            "Subtitles could not be read from this episode",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else if (enabled && !suspendedByHost) {
                        updateForPosition()
                        handler.post(tickRunnable)
                    }
                }
            } catch (_: Exception) {
                activity.runOnUiThread {
                    clearSubtitle()
                    Toast.makeText(
                        activity,
                        "Couldn't load subtitles due to a network issue",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    fun setSubtitlesEnabled(subEnabled: Boolean) {
        enabled = subEnabled
        handler.removeCallbacks(tickRunnable)
        if (!enabled || suspendedByHost) {
            clearSubtitle()
        } else if (cues.isNotEmpty()) {
            updateForPosition()
            handler.post(tickRunnable)
        }
    }

    fun setHostSuspended(suspended: Boolean) {
        suspendedByHost = suspended
        handler.removeCallbacks(tickRunnable)
        if (suspendedByHost) {
            clearSubtitle()
        } else if (enabled && cues.isNotEmpty()) {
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
        if (!enabled || suspendedByHost || cues.isEmpty()) {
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
        var payload = rawBody.trim()
        if (payload.startsWith("\uFEFF")) {
            payload = payload.removePrefix("\uFEFF").trim()
        }

        val openParen = payload.indexOf('(')
        val closeParen = payload.lastIndexOf(')')
        if (openParen != -1 && closeParen > openParen) {
            val beforeParen = payload.substring(0, openParen)
            if (!beforeParen.contains("{") && !beforeParen.contains("\"")) {
                payload = payload.substring(openParen + 1, closeParen).trim()
            }
        }

        if (payload.startsWith("{")) {
            val subFieldMatch = Regex(
                """"subtitle"\s*:\s*"((?:\\.|[^"\\])*)"""",
                RegexOption.DOT_MATCHES_ALL
            ).find(payload)
            if (subFieldMatch != null) {
                payload = "\"${subFieldMatch.groupValues[1]}\""
            }
        }

        if (payload.length >= 2 && payload.startsWith("\"") && payload.endsWith("\"")) {
            val inner = payload.substring(1, payload.length - 1)
            payload = unescapeStringLiteral(inner)
        }

        return payload.replace("\r\n", "\n").replace("\r", "\n").trim()
    }

    private fun unescapeStringLiteral(input: String): String {
        val sb = StringBuilder(input.length)
        var i = 0
        while (i < input.length) {
            val c = input[i]
            if (c == '\\' && i + 1 < input.length) {
                when (val next = input[i + 1]) {
                    'n' -> { sb.append('\n'); i += 2 }
                    'r' -> { sb.append('\r'); i += 2 }
                    't' -> { sb.append('\t'); i += 2 }
                    '\\' -> { sb.append('\\'); i += 2 }
                    '"' -> { sb.append('"'); i += 2 }
                    '\'' -> { sb.append('\''); i += 2 }
                    '/' -> { sb.append('/'); i += 2 }
                    'u' -> {
                        if (i + 5 < input.length) {
                            val hex = input.substring(i + 2, i + 6)
                            val code = hex.toIntOrNull(16)
                            if (code != null) {
                                sb.append(code.toChar())
                                i += 6
                                continue
                            }
                        }
                        sb.append(c)
                        i += 1
                    }
                    else -> {
                        sb.append(next)
                        i += 2
                    }
                }
            } else {
                sb.append(c)
                i += 1
            }
        }
        return sb.toString()
    }

    private fun normalizeSrtTimestamps(srt: String): String {
        return srt.replace(Regex("""(\d{1,2}:\d{2}:\d{2})\.(\d{1,3})""")) { match ->
            val hms = match.groupValues[1].padStart(8, '0')
            val ms = match.groupValues[2].padEnd(3, '0')
            "$hms,$ms"
        }
    }

    private fun parseSrtCues(srt: String): List<SrtCue> {
        if (srt.isBlank()) return emptyList()
        val blocks = srt.split(Regex("""\n\s*\n"""))
        val timeLineRegex = Regex(
            """(\d{1,2}):(\d{2}):(\d{2})[,.](\d{1,3})\s*-->\s*(\d{1,2}):(\d{2}):(\d{2})[,.](\d{1,3})"""
        )
        val result = ArrayList<SrtCue>(blocks.size)

        for (block in blocks) {
            val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.size < 2) continue

            val timeMatch = timeLineRegex.find(lines[0]) ?: lines.getOrNull(1)?.let { timeLineRegex.find(it) }
            if (timeMatch == null) continue

            val startMs = toMillis(
                timeMatch.groupValues[1].toLong(),
                timeMatch.groupValues[2].toLong(),
                timeMatch.groupValues[3].toLong(),
                timeMatch.groupValues[4].padEnd(3, '0').toLong()
            )
            val endMs = toMillis(
                timeMatch.groupValues[5].toLong(),
                timeMatch.groupValues[6].toLong(),
                timeMatch.groupValues[7].toLong(),
                timeMatch.groupValues[8].padEnd(3, '0').toLong()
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
