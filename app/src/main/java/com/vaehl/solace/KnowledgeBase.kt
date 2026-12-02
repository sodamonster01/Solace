package com.vaehl.solace

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

data class KnowledgePackInfo(
    val file: File,
    val fileName: String,
    val title: String,
    val description: String,
    val domains: String,
    val articleCount: Int,
    val builtAt: String,
    val sizeBytes: Long,
    val enabled: Boolean,
)

data class KnowledgeHit(
    val packTitle: String,
    val title: String,
    val domain: String,
    val year: Int,
    val summary: String,
    val score: Double,
)

class KnowledgeBase(private val context: Context) {

    companion object {
        private const val PREFS_NAME = "solace_knowledge_prefs"
        private const val KEY_DISABLED_PACKS = "disabled_pack_names"

        private val STOP_WORDS = setOf(
            "the", "and", "for", "that", "this", "with", "you", "your", "are", "was", "were",
            "have", "has", "had", "not", "but", "what", "when", "where", "who", "how", "why",
            "can", "could", "would", "should", "will", "just", "about", "from", "into", "over",
            "then", "than", "them", "they", "their", "there", "here", "been", "being", "also",
            "some", "more", "very", "like", "know", "want", "need", "think", "really", "going",
            "make", "made", "take", "does", "did", "dont", "cant", "wont", "its", "thats",
            "hey", "solace", "please", "tell", "give", "good", "great", "best", "show", "talk",
        )

        private val TOKEN_REGEX = Regex("[a-z0-9]{2,}")
        private val RECENT_CUE = Regex("""\b(recent|newest|latest|new|modern|202[3-9])\b""", RegexOption.IGNORE_CASE)
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getKnowledgeDir(): File {
        val ext = context.getExternalFilesDir("knowledge")
        val dir = ext ?: File(context.filesDir, "knowledge")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getAdbPushHint(): String {
        return "adb push <pack>.db /sdcard/Android/data/${context.packageName}/files/knowledge/"
    }

    private fun getDisabledSet(): Set<String> {
        return prefs.getStringSet(KEY_DISABLED_PACKS, emptySet())?.toSet() ?: emptySet()
    }

    fun setPackEnabled(fileName: String, enabled: Boolean) {
        val next = getDisabledSet().toMutableSet()
        if (enabled) next.remove(fileName) else next.add(fileName)
        prefs.edit().putStringSet(KEY_DISABLED_PACKS, next).apply()
    }

    fun deletePack(file: File): Boolean {
        return runCatching { file.delete() }.getOrDefault(false)
    }

    suspend fun importPackFromUri(uri: Uri): Result<KnowledgePackInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val cr = context.contentResolver
            var name = "knowledge_pack.db"
            cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val n = c.getString(0)
                    if (!n.isNullOrBlank()) name = n
                }
            }
            if (!name.endsWith(".db", ignoreCase = true) && !name.endsWith(".sqlite", ignoreCase = true)) {
                name = "$name.db"
            }
            val dest = File(getKnowledgeDir(), name)
            val tmp = File(getKnowledgeDir(), "$name.part")
            cr.openInputStream(uri)?.use { input ->
                FileOutputStream(tmp).use { output ->
                    input.copyTo(output, bufferSize = 128 * 1024)
                }
            } ?: error("Could not read selected knowledge pack file.")
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) error("Failed to save knowledge pack.")
            inspectPack(dest, getDisabledSet()) ?: error("File is not a valid Solace Knowledge Pack SQLite database.")
        }
    }

    suspend fun listPacks(): List<KnowledgePackInfo> = withContext(Dispatchers.IO) {
        val dirs = listOfNotNull(
            context.getExternalFilesDir("knowledge"),
            File(context.filesDir, "knowledge"),
        ).distinctBy { it.absolutePath }

        val disabled = getDisabledSet()
        val found = mutableListOf<KnowledgePackInfo>()
        for (d in dirs) {
            if (!d.exists()) continue
            d.listFiles()?.forEach { f ->
                if (f.isFile && (f.name.endsWith(".db", ignoreCase = true) || f.name.endsWith(".sqlite", ignoreCase = true))) {
                    inspectPack(f, disabled)?.let { found.add(it) }
                }
            }
        }
        found.sortedByDescending { it.articleCount }
    }

    private fun inspectPack(file: File, disabled: Set<String>): KnowledgePackInfo? {
        return runCatching {
            SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                val meta = mutableMapOf<String, String>()
                runCatching {
                    db.rawQuery("SELECT key, value FROM meta", null).use { c ->
                        while (c.moveToNext()) {
                            meta[c.getString(0)] = c.getString(1)
                        }
                    }
                }
                var count = meta["article_count"]?.toIntOrNull() ?: 0
                if (count == 0) {
                    db.rawQuery("SELECT COUNT(*) FROM articles", null).use { c ->
                        if (c.moveToFirst()) count = c.getInt(0)
                    }
                }
                KnowledgePackInfo(
                    file = file,
                    fileName = file.name,
                    title = meta["pack_name"]?.ifBlank { null } ?: file.nameWithoutExtension,
                    description = meta["description"]?.ifBlank { null } ?: "Offline compressed SQLite FTS5 knowledge pack",
                    domains = meta["domains"]?.ifBlank { null } ?: "General",
                    articleCount = count,
                    builtAt = meta["built_at"]?.ifBlank { null } ?: "",
                    sizeBytes = file.length(),
                    enabled = file.name !in disabled,
                )
            }
        }.getOrNull()
    }

    suspend fun queryOffline(
        rawQuery: String,
        topK: Int = 3,
        embedder: SemanticEmbedder? = null,
    ): List<KnowledgeHit> = withContext(Dispatchers.IO) {
        val terms = extractQueryTerms(rawQuery)
        if (terms.isEmpty()) return@withContext emptyList()

        val packs = listPacks().filter { it.enabled }
        if (packs.isEmpty()) return@withContext emptyList()

        val wantsRecent = RECENT_CUE.containsMatchIn(rawQuery)
        val ftsExpr = terms.joinToString(" OR ") { "\"$it\"" }
        val candidates = mutableListOf<KnowledgeHit>()

        for (pack in packs) {
            runCatching {
                SQLiteDatabase.openDatabase(pack.file.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                    val sql = """
                        SELECT a.title, a.domain, a.year, a.summary, bm25(articles_fts, 4.0, 2.0, 2.0, 1.0) AS rank
                        FROM articles_fts
                        JOIN articles a ON a.id = articles_fts.rowid
                        WHERE articles_fts MATCH ?
                        ORDER BY rank ASC
                        LIMIT 8
                    """.trimIndent()
                    db.rawQuery(sql, arrayOf(ftsExpr)).use { c ->
                        while (c.moveToNext()) {
                            val title = c.getString(0).orEmpty()
                            val domain = c.getString(1).orEmpty()
                            val year = c.getInt(2)
                            val summary = c.getString(3).orEmpty()
                            val bm25Raw = -c.getDouble(4) // FTS5 bm25 returns negative values (more negative = better)

                            // Require meaningful overlap so casual banter doesn't pull random articles
                            val hay = "$title $domain $summary".lowercase(Locale.US)
                            val matchedTerms = terms.count { hay.contains(it) }
                            val minRequired = if (terms.size >= 3) 2 else 1
                            if (matchedTerms < minRequired) continue

                            var score = bm25Raw + matchedTerms * 1.2
                            if (wantsRecent && year >= 2022) score += 2.5
                            if (wantsRecent && year in 1900..2019) score -= 1.0

                            candidates.add(
                                KnowledgeHit(
                                    packTitle = pack.title,
                                    title = title,
                                    domain = domain,
                                    year = year,
                                    summary = summary,
                                    score = score,
                                )
                            )
                        }
                    }
                }
            }
        }

        if (candidates.isEmpty()) return@withContext emptyList()

        // Optional semantic boost via EmbeddingGemma 270M on top 6 FTS5 candidates (~20ms total)
        val topPool = candidates.sortedByDescending { it.score }.take(6)
        val finalRanked = if (embedder != null && embedder.isLoaded() && topPool.size > 1) {
            val qVec = embedder.embedQuery(rawQuery)
            if (qVec != null) {
                topPool.map { hit ->
                    val cacheKey = "kb|${hit.packTitle}|${hit.title}"
                    val docVec = embedder.embedDocumentCached(cacheKey, "${hit.title} (${hit.domain})", hit.summary)
                    val sim = if (docVec != null) SemanticEmbedder.dot(qVec, docVec) else 0.0
                    hit.copy(score = hit.score + sim * 6.0)
                }.sortedByDescending { it.score }
            } else topPool
        } else topPool

        finalRanked.filter { it.score >= 2.2 }.take(topK)
    }

    fun formatForPrompt(hits: List<KnowledgeHit>): String? {
        if (hits.isEmpty()) return null
        return buildString {
            append("[Offline Knowledge Pack Reference — use naturally if helpful]\n")
            for (h in hits) {
                val yr = if (h.year > 0) ", ${h.year}" else ""
                append("- [").append(h.domain).append(yr).append("] ").append(h.title).append(": ")
                append(h.summary.take(360)).append('\n')
            }
        }.trim()
    }

    private fun extractQueryTerms(raw: String): List<String> {
        return TOKEN_REGEX.findAll(raw.lowercase(Locale.US))
            .map { it.value }
            .filter { it.length >= 2 && it !in STOP_WORDS }
            .distinct()
            .take(8)
            .toList()
    }
}
