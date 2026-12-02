package com.vaehl.solace

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ln

data class VaultChunk(
    val cacheKey: String,
    val notePath: String,
    val heading: String,
    val text: String,
    val tokens: Map<String, Int>,
    val length: Int,
)

data class VaultRecallHit(
    val notePath: String,
    val heading: String,
    val snippet: String,
    val score: Double,
    val mode: String = "Keyword", // "Hybrid" | "Semantic" | "Keyword"
)

data class VaultStatus(
    val linked: Boolean = false,
    val vaultName: String? = null,
    val noteCount: Int = 0,
    val chunkCount: Int = 0,
    val semanticChunks: Int = 0,
    val lastIndexedAt: Long = 0L,
    val error: String? = null,
)

class ObsidianVaultBridge(private val context: Context) {

    companion object {
        private const val PREFS_NAME = "solace_obsidian_prefs"
        private const val KEY_VAULT_URI = "vault_tree_uri"
        private const val SOLACE_DIR = "Solace"
        private const val CORE_FILE = "Core_Memory.md"
        private const val PLAYBOOK_FILE = "Playbook.md"
        private const val PLAYBOOK_HISTORY_FILE = "Playbook_History.md"
        private const val FEEDBACK_FILE = "Feedback_Log.md"
        private const val JOURNAL_DIR = "Journal"
        private const val SKETCHBOOK_DIR = "Sketchbook"
        private const val SKETCHBOOK_LOG = "Sketchbook.md"

        private val STOP_WORDS = setOf(
            "the", "and", "for", "that", "this", "with", "you", "your", "are", "was", "were",
            "have", "has", "had", "not", "but", "what", "when", "where", "who", "how", "why",
            "can", "could", "would", "should", "will", "just", "about", "from", "into", "over",
            "then", "than", "them", "they", "their", "there", "here", "been", "being", "also",
            "some", "more", "very", "like", "know", "want", "need", "think", "really", "going",
            "make", "made", "take", "does", "did", "dont", "cant", "wont", "its", "thats",
        )

        private val TOKEN_REGEX = Regex("[a-z0-9_']{2,}")
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    @Volatile private var chunks: List<VaultChunk> = emptyList()
    @Volatile private var docFreq: Map<String, Int> = emptyMap()
    @Volatile private var avgDocLen: Double = 1.0
    @Volatile private var cachedCoreMemory: String = ""
    @Volatile private var cachedPlaybook: String = ""
    @Volatile private var status: VaultStatus = VaultStatus()

    fun getLinkedUri(): Uri? {
        val raw = prefs.getString(KEY_VAULT_URI, null) ?: return null
        return runCatching { Uri.parse(raw) }.getOrNull()
    }

    fun currentStatus(): VaultStatus = status

    fun getCoreMemoryText(): String = cachedCoreMemory

    fun getPlaybookText(): String = cachedPlaybook

    suspend fun linkVault(treeUri: Uri): Result<VaultStatus> = withContext(Dispatchers.IO) {
        runCatching {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { context.contentResolver.takePersistableUriPermission(treeUri, flags) }
            prefs.edit().putString(KEY_VAULT_URI, treeUri.toString()).apply()
            ensureSolaceStructure(treeUri)
            reindexVault().getOrThrow()
        }
    }

    fun unlinkVault() {
        prefs.edit().remove(KEY_VAULT_URI).apply()
        chunks = emptyList()
        docFreq = emptyMap()
        avgDocLen = 1.0
        cachedCoreMemory = ""
        cachedPlaybook = ""
        status = VaultStatus(linked = false)
    }

    private fun getRootDoc(uri: Uri? = getLinkedUri()): DocumentFile? {
        val u = uri ?: return null
        val doc = DocumentFile.fromTreeUri(context, u)
        return if (doc != null && doc.exists() && doc.isDirectory) doc else null
    }

    private fun ensureSolaceStructure(uri: Uri) {
        val root = getRootDoc(uri) ?: return
        val solaceDir = root.findFile(SOLACE_DIR)?.takeIf { it.isDirectory }
            ?: root.createDirectory(SOLACE_DIR)
            ?: return
        if (solaceDir.findFile(JOURNAL_DIR) == null) {
            solaceDir.createDirectory(JOURNAL_DIR)
        }
        if (solaceDir.findFile(CORE_FILE) == null) {
            val core = solaceDir.createFile("text/markdown", CORE_FILE)
            if (core != null) {
                val seed = """
                    # Solace Core Memory

                    _Shared live between Solace and Obsidian. Keeps a balanced record of both you and Solace._

                    ## About You

                    ## About Solace & Our Dynamic
                """.trimIndent() + "\n"
                writeText(core.uri, seed)
            }
        }
        if (solaceDir.findFile(PLAYBOOK_FILE) == null) {
            val pb = solaceDir.createFile("text/markdown", PLAYBOOK_FILE)
            if (pb != null) {
                val seedPb = """
                    # Solace Self-Playbook

                    _Living behavioral rules that Solace refines after Sleep Cycle reflections (always approved by you)._

                    - Keep casual banter natural and punchy (2–4 sentences) unless asked to go deep.
                    - Match his humor and energy; avoid corporate filler or unsolicited lecturing.
                    - Remember both his world and your own running jokes, promises, and voice.
                """.trimIndent() + "\n"
                writeText(pb.uri, seedPb)
            }
        }
    }

    suspend fun reindexVault(embedder: SemanticEmbedder? = null): Result<VaultStatus> = withContext(Dispatchers.IO) {
        runCatching {
            val root = getRootDoc()
            if (root == null) {
                status = VaultStatus(linked = false)
                return@runCatching status
            }

            val foundChunks = mutableListOf<VaultChunk>()
            var noteCount = 0
            var coreText = ""
            var playbookText = ""

            fun walk(dir: DocumentFile, prefix: String, depth: Int) {
                if (depth > 6 || noteCount >= 600) return
                for (child in dir.listFiles()) {
                    val name = child.name ?: continue
                    if (name.startsWith(".")) continue // skip .obsidian, .trash, .git
                    if (child.isDirectory) {
                        val nextPrefix = if (prefix.isEmpty()) name else "$prefix/$name"
                        walk(child, nextPrefix, depth + 1)
                    } else if (child.isFile && name.endsWith(".md", ignoreCase = true)) {
                        val relPath = if (prefix.isEmpty()) name else "$prefix/$name"
                        val text = readText(child.uri) ?: continue
                        if (text.isBlank()) continue
                        noteCount++
                        if (relPath.equals("$SOLACE_DIR/$CORE_FILE", ignoreCase = true)) {
                            coreText = text.take(2400).trim()
                        } else if (relPath.equals("$SOLACE_DIR/$PLAYBOOK_FILE", ignoreCase = true)) {
                            playbookText = text.take(1800).trim()
                        }
                        splitMarkdownIntoChunks(relPath, text, foundChunks)
                    }
                }
            }

            walk(root, "", 0)

            val df = mutableMapOf<String, Int>()
            var totalLen = 0L
            for (ch in foundChunks) {
                totalLen += ch.length
                for (term in ch.tokens.keys) {
                    df[term] = (df[term] ?: 0) + 1
                }
            }

            chunks = foundChunks
            docFreq = df
            avgDocLen = if (foundChunks.isNotEmpty()) totalLen.toDouble() / foundChunks.size.toDouble() else 1.0
            cachedCoreMemory = coreText
            cachedPlaybook = playbookText

            // Loop 3: compute/refresh cached dense semantic vectors if EmbeddingGemma is loaded
            var semCount = 0
            if (embedder != null && embedder.isLoaded()) {
                val validKeys = HashSet<String>(foundChunks.size)
                for (ch in foundChunks) {
                    if (ch.notePath.equals("$SOLACE_DIR/$CORE_FILE", ignoreCase = true) ||
                        ch.notePath.equals("$SOLACE_DIR/$PLAYBOOK_FILE", ignoreCase = true)
                    ) continue
                    validKeys.add(ch.cacheKey)
                    val vec = embedder.embedDocumentCached(ch.cacheKey, "${ch.notePath} / ${ch.heading}", ch.text)
                    if (vec != null) semCount++
                }
                embedder.persistCacheToDisk(validKeys)
            } else if (embedder != null) {
                for (ch in foundChunks) {
                    if (embedder.getCachedVector(ch.cacheKey) != null) semCount++
                }
            }

            status = VaultStatus(
                linked = true,
                vaultName = root.name ?: "Obsidian Vault",
                noteCount = noteCount,
                chunkCount = foundChunks.size,
                semanticChunks = semCount,
                lastIndexedAt = System.currentTimeMillis(),
            )
            status
        }.onFailure { err ->
            status = status.copy(error = err.message)
        }
    }

    suspend fun retrieveHybrid(
        query: String,
        topK: Int = 3,
        embedder: SemanticEmbedder? = null,
    ): List<VaultRecallHit> = withContext(Dispatchers.IO) {
        val currentChunks = chunks
        if (currentChunks.isEmpty() || query.isBlank()) return@withContext emptyList()

        // 1. BM25 keyword candidates
        val bm25Hits = retrieveRelevant(query, topK = 12)
        val bm25Rank = HashMap<String, Int>()
        bm25Hits.forEachIndexed { idx, hit -> bm25Rank["${hit.notePath}|${hit.heading}|${hit.snippet.hashCode()}"] = idx + 1 }

        // 2. Semantic dense vector candidates via EmbeddingGemma (if loaded)
        val qVec = if (embedder != null && embedder.isLoaded()) embedder.embedQuery(query) else null
        if (qVec == null) {
            return@withContext bm25Hits.take(topK)
        }

        val semScored = mutableListOf<Pair<VaultChunk, Double>>()
        for (ch in currentChunks) {
            if (ch.notePath.equals("$SOLACE_DIR/$CORE_FILE", ignoreCase = true) ||
                ch.notePath.equals("$SOLACE_DIR/$PLAYBOOK_FILE", ignoreCase = true)
            ) continue
            val cVec = embedder?.getCachedVector(ch.cacheKey) ?: continue
            val cos = SemanticEmbedder.dot(qVec, cVec)
            if (cos >= 0.30) {
                semScored.add(ch to cos)
            }
        }
        semScored.sortByDescending { it.second }
        val semRank = HashMap<String, Int>()
        semScored.take(12).forEachIndexed { idx, (ch, _) -> semRank[ch.cacheKey] = idx + 1 }

        // 3. Reciprocal Rank Fusion (BM25 + Semantic)
        val byKey = LinkedHashMap<String, VaultRecallHit>()
        val kRrf = 25.0

        for (ch in currentChunks) {
            if (ch.notePath.equals("$SOLACE_DIR/$CORE_FILE", ignoreCase = true) ||
                ch.notePath.equals("$SOLACE_DIR/$PLAYBOOK_FILE", ignoreCase = true)
            ) continue
            val snip = ch.text.take(480).trim()
            val bKey = "${ch.notePath}|${ch.heading}|${snip.hashCode()}"
            val rBm25 = bm25Rank[bKey]
            val rSem = semRank[ch.cacheKey]
            if (rBm25 == null && rSem == null) continue

            var fused = 0.0
            if (rBm25 != null) fused += 1.0 / (kRrf + rBm25)
            if (rSem != null) fused += 1.35 / (kRrf + rSem)
            val mode = when {
                rBm25 != null && rSem != null -> "Hybrid"
                rSem != null -> "Semantic"
                else -> "Keyword"
            }
            byKey[ch.cacheKey] = VaultRecallHit(
                notePath = ch.notePath,
                heading = ch.heading,
                snippet = snip,
                score = fused,
                mode = mode,
            )
        }

        val picked = mutableListOf<VaultRecallHit>()
        val seenNotes = mutableSetOf<String>()
        for (hit in byKey.values.sortedByDescending { it.score }) {
            if (picked.size >= topK) break
            if (seenNotes.add(hit.notePath) || byKey.size <= topK) {
                picked.add(hit)
            }
        }
        picked
    }

    fun retrieveRelevant(query: String, topK: Int = 3): List<VaultRecallHit> {
        val currentChunks = chunks
        if (currentChunks.isEmpty()) return emptyList()
        val qTerms = tokenize(query)
        if (qTerms.isEmpty()) return emptyList()

        val n = currentChunks.size.toDouble()
        val k1 = 1.5
        val b = 0.75
        val dfMap = docFreq
        val avgL = avgDocLen.coerceAtLeast(1.0)

        val scored = mutableListOf<VaultRecallHit>()
        for (ch in currentChunks) {
            // Skip Core_Memory.md & Playbook.md from dynamic recall because they are always injected in system prompt
            if (ch.notePath.equals("$SOLACE_DIR/$CORE_FILE", ignoreCase = true) ||
                ch.notePath.equals("$SOLACE_DIR/$PLAYBOOK_FILE", ignoreCase = true)
            ) continue
            var score = 0.0
            val titleLower = (ch.notePath + " " + ch.heading).lowercase(Locale.US)
            for (term in qTerms.keys) {
                val tf = ch.tokens[term] ?: 0
                if (tf > 0) {
                    val df = (dfMap[term] ?: 1).toDouble()
                    val idf = ln(((n - df + 0.5) / (df + 0.5)) + 1.0)
                    val num = tf * (k1 + 1.0)
                    val den = tf + k1 * (1.0 - b + b * (ch.length / avgL))
                    score += idf * (num / den)
                    if (titleLower.contains(term)) {
                        score += idf * 1.25 // title / heading match boost
                    }
                }
            }
            if (score > 0.35) {
                scored.add(
                    VaultRecallHit(
                        notePath = ch.notePath,
                        heading = ch.heading,
                        snippet = ch.text.take(480).trim(),
                        score = score,
                    )
                )
            }
        }

        // Deduplicate by notePath so 3 diverse notes are surfaced when available
        val picked = mutableListOf<VaultRecallHit>()
        val seenNotes = mutableSetOf<String>()
        for (hit in scored.sortedByDescending { it.score }) {
            if (picked.size >= topK) break
            if (seenNotes.add(hit.notePath) || scored.size <= topK) {
                picked.add(hit)
            }
        }
        return picked
    }

    suspend fun appendToCoreMemory(category: String, content: String): Boolean = withContext(Dispatchers.IO) {
        val root = getRootDoc() ?: return@withContext false
        ensureSolaceStructure(root.uri)
        val solaceDir = root.findFile(SOLACE_DIR) ?: return@withContext false
        val core = solaceDir.findFile(CORE_FILE)
            ?: solaceDir.createFile("text/markdown", CORE_FILE)
            ?: return@withContext false

        val existing = readText(core.uri).orEmpty()
        val line = "- [$category] ${content.trim()}"
        if (existing.contains(line)) return@withContext true
        val updated = if (existing.endsWith("\n") || existing.isEmpty()) {
            "$existing$line\n"
        } else {
            "$existing\n$line\n"
        }
        val ok = writeText(core.uri, updated)
        if (ok) {
            cachedCoreMemory = updated.take(2400).trim()
        }
        ok
    }

    suspend fun appendJournalEntry(personaName: String, summaryText: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val root = getRootDoc() ?: error("No Obsidian vault linked yet.")
            ensureSolaceStructure(root.uri)
            val solaceDir = root.findFile(SOLACE_DIR) ?: error("Could not access Solace/ folder in vault")
            val journalDir = solaceDir.findFile(JOURNAL_DIR)?.takeIf { it.isDirectory }
                ?: solaceDir.createDirectory(JOURNAL_DIR)
                ?: error("Could not create Solace/Journal/ folder")

            val dateStr = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            val timeStr = SimpleDateFormat("HH:mm", Locale.US).format(Date())
            val fileName = "$dateStr.md"
            val doc = journalDir.findFile(fileName)
                ?: journalDir.createFile("text/markdown", fileName)
                ?: error("Could not create $fileName in Obsidian vault")

            val existing = readText(doc.uri).orEmpty()
            val header = if (existing.isBlank()) "# Solace Journal — $dateStr\n\n" else existing.trimEnd() + "\n\n"
            val block = "## $timeStr · $personaName\n${summaryText.trim()}\n"
            if (!writeText(doc.uri, header + block)) {
                error("Failed writing to $fileName")
            }
            reindexVault()
            "$SOLACE_DIR/$JOURNAL_DIR/$fileName"
        }
    }

    suspend fun appendFeedbackLog(personaName: String, landed: Boolean, snippet: String, note: String = ""): Boolean =
        withContext(Dispatchers.IO) {
            val root = getRootDoc() ?: return@withContext false
            ensureSolaceStructure(root.uri)
            val solaceDir = root.findFile(SOLACE_DIR) ?: return@withContext false
            val fb = solaceDir.findFile(FEEDBACK_FILE)
                ?: solaceDir.createFile("text/markdown", FEEDBACK_FILE)
                ?: return@withContext false

            val ts = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
            val tag = if (landed) "LANDED" else "MISSED"
            val noteSuffix = if (note.isNotBlank()) " — Note: $note" else ""
            val clean = snippet.replace('\n', ' ').trim().take(200)
            val existing = readText(fb.uri).orEmpty()
            val header = if (existing.isBlank()) "# Solace Feedback Log\n\n" else existing.trimEnd() + "\n"
            val line = "- [$ts] **$tag** ($personaName): \"$clean\"$noteSuffix\n"
            writeText(fb.uri, header + line)
        }

    suspend fun collectReflectionMaterial(): String = withContext(Dispatchers.IO) {
        val root = getRootDoc() ?: return@withContext ""
        val solaceDir = root.findFile(SOLACE_DIR) ?: return@withContext ""
        val sb = StringBuilder()

        solaceDir.findFile(FEEDBACK_FILE)?.let { fb ->
            val t = readText(fb.uri).orEmpty().trim()
            if (t.isNotBlank()) {
                sb.append("## Recent Feedback Log\n").append(t.takeLast(1800)).append("\n\n")
            }
        }

        val journalDir = solaceDir.findFile(JOURNAL_DIR)
        if (journalDir != null && journalDir.isDirectory) {
            val recentFiles = journalDir.listFiles()
                .filter { it.isFile && (it.name ?: "").endsWith(".md", ignoreCase = true) }
                .sortedByDescending { it.name ?: "" }
                .take(3)
            for (jf in recentFiles) {
                val t = readText(jf.uri).orEmpty().trim()
                if (t.isNotBlank()) {
                    sb.append("## Journal: ").append(jf.name).append("\n").append(t.takeLast(1200)).append("\n\n")
                }
            }
        }
        sb.toString().trim()
    }

    suspend fun saveApprovedPlaybook(newPlaybookBody: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val root = getRootDoc() ?: error("Link an Obsidian vault folder first.")
            ensureSolaceStructure(root.uri)
            val solaceDir = root.findFile(SOLACE_DIR) ?: error("Missing Solace/ folder")

            // Archive previous Playbook to Playbook_History.md so every evolution is preserved
            val pbFile = solaceDir.findFile(PLAYBOOK_FILE)
                ?: solaceDir.createFile("text/markdown", PLAYBOOK_FILE)
                ?: error("Could not open Playbook.md")
            val prev = readText(pbFile.uri).orEmpty().trim()
            if (prev.isNotBlank()) {
                val histFile = solaceDir.findFile(PLAYBOOK_HISTORY_FILE)
                    ?: solaceDir.createFile("text/markdown", PLAYBOOK_HISTORY_FILE)
                if (histFile != null) {
                    val ts = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
                    val existingHist = readText(histFile.uri).orEmpty()
                    val histHeader = if (existingHist.isBlank()) "# Solace Playbook Evolution History\n\n" else existingHist.trimEnd() + "\n\n---\n\n"
                    writeText(histFile.uri, "$histHeader## Archived $ts\n$prev\n")
                }
            }

            val ts = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
            val fullDoc = "# Solace Self-Playbook\n\n_Updated $ts via Sleep Cycle Reflection_\n\n${newPlaybookBody.trim()}\n"
            if (!writeText(pbFile.uri, fullDoc)) error("Failed writing Playbook.md")
            cachedPlaybook = fullDoc.take(1800).trim()
            reindexVault()
            "$SOLACE_DIR/$PLAYBOOK_FILE"
        }
    }

    suspend fun saveDoodleToVault(
        personaName: String,
        title: String,
        pngBytes: ByteArray,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val root = getRootDoc() ?: error("Link an Obsidian vault folder in Memory first.")
            ensureSolaceStructure(root.uri)
            val solaceDir = root.findFile(SOLACE_DIR) ?: error("Missing Solace/ folder")
            val sketchDir = solaceDir.findFile(SKETCHBOOK_DIR)?.takeIf { it.isDirectory }
                ?: solaceDir.createDirectory(SKETCHBOOK_DIR)
                ?: error("Could not create Solace/Sketchbook/")

            val tsFile = SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.US).format(Date())
            val tsPretty = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
            val slug = DoodleRenderer.slugifyTitle(title)
            val imgName = "${tsFile}_${slug}.png"
            val imgDoc = sketchDir.createFile("image/png", imgName)
                ?: error("Could not create PNG in Obsidian Sketchbook")

            context.contentResolver.openOutputStream(imgDoc.uri, "w")?.use { out ->
                out.write(pngBytes)
            } ?: error("Could not write PNG bytes to Obsidian")

            val actualName = imgDoc.name ?: imgName
            val logDoc = sketchDir.findFile(SKETCHBOOK_LOG)
                ?: sketchDir.createFile("text/markdown", SKETCHBOOK_LOG)
            if (logDoc != null) {
                val existing = readText(logDoc.uri).orEmpty()
                val header = if (existing.isBlank()) {
                    "# $personaName's Sandbox Sketchbook\n\n_Doodles sketched by $personaName and archived from Solace._\n\n"
                } else {
                    existing.trimEnd() + "\n\n"
                }
                val entry = "## $title ($tsPretty)\n![[$actualName]]\n"
                writeText(logDoc.uri, header + entry)
            }

            "$SOLACE_DIR/$SKETCHBOOK_DIR/$actualName"
        }
    }

    private fun splitMarkdownIntoChunks(notePath: String, rawText: String, out: MutableList<VaultChunk>) {
        // Strip YAML frontmatter if present
        val body = if (rawText.startsWith("---")) {
            val end = rawText.indexOf("\n---", 3)
            if (end > 0) rawText.substring(end + 4) else rawText
        } else rawText

        var currentHeading = notePath.substringAfterLast('/').removeSuffix(".md")
        val buf = StringBuilder()

        fun flush() {
            val txt = buf.toString().trim()
            buf.clear()
            if (txt.length < 18) return
            val tok = tokenize("$notePath $currentHeading $txt")
            if (tok.isNotEmpty()) {
                val cKey = "$notePath|$currentHeading|${txt.hashCode()}"
                out.add(
                    VaultChunk(
                        cacheKey = cKey,
                        notePath = notePath,
                        heading = currentHeading,
                        text = txt,
                        tokens = tok,
                        length = tok.values.sum(),
                    )
                )
            }
        }

        for (line in body.lines()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("#")) {
                flush()
                currentHeading = trimmed.trimStart('#').trim().ifEmpty { currentHeading }
            } else {
                if (buf.length + line.length > 520 && buf.length > 160) {
                    flush()
                }
                buf.append(line).append('\n')
            }
        }
        flush()
    }

    private fun tokenize(text: String): Map<String, Int> {
        val counts = mutableMapOf<String, Int>()
        val lower = text.lowercase(Locale.US)
        for (m in TOKEN_REGEX.findAll(lower)) {
            val w = m.value.trim('\'')
            if (w.length < 2 || w in STOP_WORDS) continue
            counts[w] = (counts[w] ?: 0) + 1
        }
        return counts
    }

    private fun readText(uri: Uri): String? {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        }.getOrNull()
    }

    private fun writeText(uri: Uri, content: String): Boolean {
        return runCatching {
            context.contentResolver.openOutputStream(uri, "wt")?.bufferedWriter(Charsets.UTF_8)?.use {
                it.write(content)
            }
            true
        }.getOrDefault(false)
    }
}
