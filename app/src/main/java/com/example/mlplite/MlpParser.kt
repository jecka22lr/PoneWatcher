package com.jecka22lr.PoneWatcher

import org.jsoup.nodes.Document
import java.net.URI

data class ParsedEpisode(
    val mp4ByQuality: Map<String, String>,
    val srtByLang: Map<String, String>,
    val prevUrl: String?,
    val nextUrl: String?,
    val switchLangUrl: String?
)

object MlpParser {
    fun parseEpisodePage(doc: Document, pageUrl: String): ParsedEpisode {
        val baseUri = URI(pageUrl)
        val scriptText = doc.select("script")
            .firstOrNull { it.data().contains("new NPlayer") }
            ?.data()
            .orEmpty()

        val mp4Regex = Regex("""'(720p|480p|360p)'\s*:\s*'(https?://[^']+\.mp4)'""")
        val mp4ByQuality = mp4Regex.findAll(scriptText).associate { match ->
            match.groupValues[1] to match.groupValues[2]
        }

        val srtEndpoint = Regex("""'srt-get'\s*:\s*'([^']+)'""")
            .find(scriptText)
            ?.groupValues
            ?.get(1)

        val subRegex = Regex("""'file'\s*:\s*'([^']+)'\s*,\s*'lang'\s*:\s*'([^']+)'""")
        val srtByLang = subRegex.findAll(scriptText).associate { match ->
            val file = match.groupValues[1]
            val lang = match.groupValues[2].lowercase()
            val resolvedUrl = if (!srtEndpoint.isNullOrBlank()) {
                val endpointUri = baseUri.resolve(srtEndpoint)
                "$endpointUri?file=$file&callback=subReceiver"
            } else {
                baseUri.resolve(file).toString()
            }
            lang to resolvedUrl
        }

        val prevUrl = doc.selectFirst(".prev a[href]")?.absUrl("href")?.ifBlank { null }
        val nextUrl = doc.selectFirst(".next a[href]")?.absUrl("href")?.ifBlank { null }
        val switchLangUrl = doc.selectFirst(".switch a[href]")?.absUrl("href")?.ifBlank { null }

        return ParsedEpisode(
            mp4ByQuality = mp4ByQuality,
            srtByLang = srtByLang,
            prevUrl = prevUrl,
            nextUrl = nextUrl,
            switchLangUrl = switchLangUrl
        )
    }

    fun rewriteUrlForLang(url: String, targetLang: String): String {
        val wantVo = targetLang.equals("VO", ignoreCase = true)
        return when {
            wantVo && url.contains("vf.php", ignoreCase = true) ->
                url.replace(Regex("""vf\.php""", RegexOption.IGNORE_CASE), "vo.php")
            !wantVo && url.contains("vo.php", ignoreCase = true) ->
                url.replace(Regex("""vo\.php""", RegexOption.IGNORE_CASE), "vf.php")
            else -> url
        }
    }
}
