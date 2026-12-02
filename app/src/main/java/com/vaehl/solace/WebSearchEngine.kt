package com.vaehl.solace

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class WebSnippet(
    val title: String,
    val snippet: String,
    val source: String,
    val dateLabel: String = "",
    val url: String = "",
)

data class WebSearchResult(
    val query: String,
    val todayDate: String,
    val snippets: List<WebSnippet>,
    val error: String? = null,
)

class WebSearchEngine {

    companion object {
        private const val USER_AGENT = "Solace-Android/0.6 (Offline-First Companion; https://github.com/sodamonster01/Solace)"
        private const val TIMEOUT_MS = 8_000

        private val FILLER_PREFIX = Regex(
            """^(?:hey\s+solace[,!\s]*|solace[,!\s]*|can\s+you\s+|could\s+you\s+|please\s+|tell\s+me\s+about\s+|what(?:'s|\s+is|\s+are)\s+(?:a\s+|some\s+|the\s+)?|recommend\s+(?:me\s+)?(?:a\s+|some\s+)?|find\s+(?:me\s+)?|search\s+(?:for\s+)?|look\s+up\s+)+""",
            RegexOption.IGNORE_CASE,
        )
    }

    suspend fun search(rawUserPrompt: String): WebSearchResult = withContext(Dispatchers.IO) {
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val cleanQuery = cleanSearchQuery(rawUserPrompt)
        if (cleanQuery.isBlank()) {
            return@withContext WebSearchResult(query = rawUserPrompt, todayDate = today, snippets = emptyList(), error = "Empty query")
        }

        val combined = mutableListOf<WebSnippet>()
        var lastError: String? = null

        coroutineScope {
            val newsDeferred = async { runCatching { fetchGoogleNewsRss(cleanQuery, limit = 4) } }
            val wikiDeferred = async { runCatching { fetchWikipediaSearch(cleanQuery, limit = 3) } }
            val hnDeferred = async { runCatching { fetchHackerNews(cleanQuery, limit = 3) } }

            newsDeferred.await().onSuccess { combined.addAll(it) }.onFailure { lastError = it.message }
            wikiDeferred.await().onSuccess { combined.addAll(it) }.onFailure { if (lastError == null) lastError = it.message }
            hnDeferred.await().onSuccess { combined.addAll(it) }.onFailure { if (lastError == null) lastError = it.message }
        }

        // Deduplicate by normalized title and pick top balanced mix (News + Wikipedia + HN)
        val seen = HashSet<String>()
        val deduped = mutableListOf<WebSnippet>()
        for (item in combined) {
            val key = item.title.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "").take(40)
            if (key.isEmpty() || !seen.add(key)) continue
            deduped.add(item)
            if (deduped.size >= 6) break
        }

        WebSearchResult(
            query = cleanQuery,
            todayDate = today,
            snippets = deduped,
            error = if (deduped.isEmpty()) (lastError ?: "No web results (check internet connection)") else null,
        )
    }

    fun formatForPrompt(res: WebSearchResult): String? {
        if (res.snippets.isEmpty()) return null
        return buildString {
            append("[Live Web Lookup · Today is ").append(res.todayDate).append(" · Query: \"").append(res.query).append("\"]\n")
            for (s in res.snippets) {
                val datePart = if (s.dateLabel.isNotBlank()) "${s.dateLabel} · " else ""
                append("- [").append(datePart).append(s.source).append("] ")
                append(s.title)
                if (s.snippet.isNotBlank()) {
                    append(": ").append(s.snippet.take(260))
                }
                append('\n')
            }
            append("Use these fresh sources to answer accurately (prioritize recent dates over old training cutoffs). Keep your natural conversational voice.")
        }.trim()
    }

    private fun cleanSearchQuery(raw: String): String {
        val trimmed = raw.trim().replace(Regex("\\s+"), " ")
        val stripped = FILLER_PREFIX.replace(trimmed, "").trim().trimEnd('?', '!', '.')
        val candidate = if (stripped.length >= 4) stripped else trimmed
        return candidate.take(120)
    }

    private fun fetchGoogleNewsRss(query: String, limit: Int): List<WebSnippet> {
        val enc = URLEncoder.encode(query, "UTF-8")
        val url = "https://news.google.com/rss/search?q=$enc&hl=en-US&gl=US&ceid=US:en"
        val xml = httpGet(url) ?: return emptyList()

        val out = mutableListOf<WebSnippet>()
        val factory = XmlPullParserFactory.newInstance()
        val parser = factory.newPullParser()
        parser.setInput(StringReader(xml))

        var inItem = false
        var title = ""
        var pubDate = ""
        var source = "News"
        var link = ""
        var currentTag = ""

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT && out.size < limit) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    currentTag = parser.name.orEmpty()
                    if (currentTag == "item") {
                        inItem = true
                        title = ""
                        pubDate = ""
                        source = "News"
                        link = ""
                    }
                }
                XmlPullParser.TEXT -> {
                    if (inItem) {
                        val txt = parser.text.orEmpty().trim()
                        if (txt.isNotEmpty()) {
                            when (currentTag) {
                                "title" -> title += txt
                                "pubDate" -> pubDate += txt
                                "source" -> source = txt
                                "link" -> link += txt
                            }
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    val endTag = parser.name.orEmpty()
                    if (endTag == "item" && inItem) {
                        inItem = false
                        val cleanTitle = title.substringBeforeLast(" - ").trim().ifEmpty { title.trim() }
                        val shortDate = parseShortRssDate(pubDate)
                        if (cleanTitle.isNotBlank()) {
                            out.add(
                                WebSnippet(
                                    title = cleanTitle,
                                    snippet = "",
                                    source = source.ifBlank { "News" },
                                    dateLabel = shortDate,
                                    url = link,
                                )
                            )
                        }
                    }
                    currentTag = ""
                }
            }
            eventType = parser.next()
        }
        return out
    }

    private fun fetchWikipediaSearch(query: String, limit: Int): List<WebSnippet> {
        val enc = URLEncoder.encode(query, "UTF-8")
        val url = "https://en.wikipedia.org/w/api.php?action=query&list=search&srsearch=$enc&srlimit=$limit&format=json&utf8=1"
        val body = httpGet(url) ?: return emptyList()
        val root = JSONObject(body)
        val arr = root.optJSONObject("query")?.optJSONArray("search") ?: return emptyList()

        val out = mutableListOf<WebSnippet>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val title = obj.optString("title").trim()
            val rawSnip = obj.optString("snippet")
                .replace(Regex("<[^>]+>"), "")
                .replace("&quot;", "\"")
                .replace("&amp;", "&")
                .replace("&#039;", "'")
                .replace(Regex("\\s+"), " ")
                .trim()
            val ts = obj.optString("timestamp").take(10)
            if (title.isNotBlank()) {
                out.add(
                    WebSnippet(
                        title = title,
                        snippet = rawSnip,
                        source = "Wikipedia",
                        dateLabel = ts,
                        url = "https://en.wikipedia.org/wiki/${URLEncoder.encode(title.replace(' ', '_'), "UTF-8")}",
                    )
                )
            }
        }
        return out
    }

    private fun fetchHackerNews(query: String, limit: Int): List<WebSnippet> {
        val enc = URLEncoder.encode(query, "UTF-8")
        val url = "https://hn.algolia.com/api/v1/search?query=$enc&tags=story&hitsPerPage=$limit"
        val body = httpGet(url) ?: return emptyList()
        val root = JSONObject(body)
        val hits = root.optJSONArray("hits") ?: return emptyList()

        val out = mutableListOf<WebSnippet>()
        for (i in 0 until hits.length()) {
            val obj = hits.optJSONObject(i) ?: continue
            val title = obj.optString("title").trim()
            val points = obj.optInt("points", 0)
            val created = obj.optString("created_at").take(10)
            val storyUrl = obj.optString("url").trim()
            if (title.isNotBlank() && points >= 5) {
                out.add(
                    WebSnippet(
                        title = title,
                        snippet = "Hacker News discussion ($points pts)",
                        source = "HN",
                        dateLabel = created,
                        url = storyUrl,
                    )
                )
            }
        }
        return out
    }

    private fun parseShortRssDate(raw: String): String {
        val r = raw.trim()
        if (r.isEmpty()) return ""
        return runCatching {
            val parser = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss z", Locale.US)
            val d = parser.parse(r) ?: return r.take(16)
            SimpleDateFormat("yyyy-MM-dd", Locale.US).format(d)
        }.getOrElse { r.take(16) }
    }

    private fun httpGet(urlStr: String): String? {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json, application/rss+xml, text/xml;q=0.9")
        }
        return try {
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } else null
        } finally {
            conn.disconnect()
        }
    }
}
