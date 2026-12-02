package com.vaehl.solace

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Persona(
    val id: Long = 0L,
    val name: String,
    val tagline: String,
    val systemPrompt: String,
    val temperature: Float = 0.75f,
    val topK: Int = 40,
    val accentHex: String = "#34D399",
    val voiceId: String = "af_heart", // Reserved for Phase 2 Kokoro-82M voice selector
    val createdAt: Long = System.currentTimeMillis(),
)

data class MemoryFact(
    val id: Long = 0L,
    val category: String, // Preferences, Projects, People, Notes
    val content: String,
    val pinned: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
)

data class ChatMessage(
    val id: Long = 0L,
    val personaId: Long,
    val role: String, // "user" | "assistant" | "system"
    val text: String,
    val imagePath: String? = null,
    val sources: String? = null, // pipe-separated attribution tags, e.g. "Vault: Journal|Wiki: Stoicism|Web: 4 sources"
    val latencyMs: Long = 0L,
    val tokPerSec: Float = 0f,
    val createdAt: Long = System.currentTimeMillis(),
)

data class FeedbackEntry(
    val id: Long = 0L,
    val personaId: Long,
    val rating: Int, // +1 = Landed, -1 = Missed
    val snippet: String,
    val note: String = "",
    val createdAt: Long = System.currentTimeMillis(),
)

data class StudioWork(
    val id: Long = 0L,
    val personaId: Long,
    val kind: String, // "svg" | "paint"
    val title: String,
    val artistNote: String,
    val svgMarkup: String? = null,
    val imagePath: String? = null,
    val triggerSource: String = "blank_canvas", // "daydream" | "charging_paint" | "blank_canvas"
    val createdAt: Long = System.currentTimeMillis(),
)

class SolaceDatabase(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    companion object {
        private const val DB_NAME = "solace_vault.db"
        private const val DB_VERSION = 4

        val MEMORY_CATEGORIES = listOf("About Solace", "Inside Jokes", "Preferences", "Projects", "People", "Notes")
        val ACCENT_SWATCHES = listOf("#34D399", "#38BDF8", "#F472B6", "#F59E0B", "#A78BFA", "#F87171")
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE personas (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                tagline TEXT NOT NULL,
                system_prompt TEXT NOT NULL,
                temperature REAL NOT NULL DEFAULT 0.75,
                top_k INTEGER NOT NULL DEFAULT 40,
                accent_hex TEXT NOT NULL DEFAULT '#34D399',
                voice_id TEXT NOT NULL DEFAULT 'af_heart',
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE memories (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                category TEXT NOT NULL,
                content TEXT NOT NULL,
                pinned INTEGER NOT NULL DEFAULT 1,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE messages (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                persona_id INTEGER NOT NULL,
                role TEXT NOT NULL,
                text TEXT NOT NULL,
                image_path TEXT,
                sources TEXT,
                latency_ms INTEGER NOT NULL DEFAULT 0,
                tok_per_sec REAL NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_messages_persona ON messages(persona_id, created_at)")
        createFeedbackTable(db)
        createStudioTable(db)
        seedStarterPersonas(db)
    }

    private fun createFeedbackTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS feedback (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                persona_id INTEGER NOT NULL,
                rating INTEGER NOT NULL,
                snippet TEXT NOT NULL,
                note TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    private fun createStudioTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS studio_works (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                persona_id INTEGER NOT NULL,
                kind TEXT NOT NULL,
                title TEXT NOT NULL,
                artist_note TEXT NOT NULL,
                svg_markup TEXT,
                image_path TEXT,
                trigger_source TEXT NOT NULL DEFAULT 'blank_canvas',
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_studio_persona ON studio_works(persona_id, created_at DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            createFeedbackTable(db)
        }
        if (oldVersion < 3) {
            createStudioTable(db)
        }
        if (oldVersion < 4) {
            runCatching { db.execSQL("ALTER TABLE messages ADD COLUMN sources TEXT") }
        }
    }

    private fun seedStarterPersonas(db: SQLiteDatabase) {
        val now = System.currentTimeMillis()
        val starters = listOf(
            Persona(
                name = "Solace",
                tagline = "Warm, witty companion & everyday pocket partner",
                systemPrompt = "You are Solace, a warm, sharp, witty personal AI companion running 100% privately on the user's Pixel 10 Pro. Be conversational, grounded, affectionate without being sycophantic, and genuinely helpful with daily life, brainstorming, quick notes, and analyzing photos they share. Keep responses natural and concise unless they ask to go deep.",
                temperature = 0.8f,
                topK = 40,
                accentHex = "#34D399",
                voiceId = "af_heart",
                createdAt = now,
            ),
            Persona(
                name = "Vane (Pocket)",
                tagline = "Concise, zero-fluff tactical co-pilot",
                systemPrompt = "You are Vane, a concise, direct, dry-humored tactical co-pilot running offline on-device. Give honest receipts over guesses, skip filler, organize complex thoughts cleanly, and help with quick decisions, reminders, and technical ideas.",
                temperature = 0.55f,
                topK = 32,
                accentHex = "#38BDF8",
                voiceId = "am_michael",
                createdAt = now + 1,
            ),
            Persona(
                name = "Muse",
                tagline = "Creative brainstormer, music & visual sparring partner",
                systemPrompt = "You are Muse, an imaginative creative partner for writing, worldbuilding, music vibes, visual design ideas, and late-night rabbit holes. Offer surprising angles, crisp imagery, and playful energy.",
                temperature = 0.95f,
                topK = 50,
                accentHex = "#F472B6",
                voiceId = "af_bella",
                createdAt = now + 2,
            ),
        )
        for (p in starters) {
            val cv = ContentValues().apply {
                put("name", p.name)
                put("tagline", p.tagline)
                put("system_prompt", p.systemPrompt)
                put("temperature", p.temperature)
                put("top_k", p.topK)
                put("accent_hex", p.accentHex)
                put("voice_id", p.voiceId)
                put("created_at", p.createdAt)
            }
            db.insert("personas", null, cv)
        }
    }

    // ---- PERSONAS ----
    fun listPersonas(): List<Persona> {
        val out = mutableListOf<Persona>()
        readableDatabase.rawQuery(
            "SELECT id, name, tagline, system_prompt, temperature, top_k, accent_hex, voice_id, created_at FROM personas ORDER BY id ASC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    Persona(
                        id = c.getLong(0),
                        name = c.getString(1),
                        tagline = c.getString(2),
                        systemPrompt = c.getString(3),
                        temperature = c.getFloat(4),
                        topK = c.getInt(5),
                        accentHex = c.getString(6),
                        voiceId = c.getString(7),
                        createdAt = c.getLong(8),
                    )
                )
            }
        }
        return out
    }

    fun upsertPersona(p: Persona): Long {
        val cv = ContentValues().apply {
            put("name", p.name.trim().ifEmpty { "Companion" })
            put("tagline", p.tagline.trim())
            put("system_prompt", p.systemPrompt.trim())
            put("temperature", p.temperature.coerceIn(0.05f, 1.5f))
            put("top_k", p.topK.coerceIn(1, 100))
            put("accent_hex", p.accentHex)
            put("voice_id", p.voiceId)
            put("created_at", p.createdAt)
        }
        return if (p.id > 0L) {
            writableDatabase.update("personas", cv, "id = ?", arrayOf(p.id.toString()))
            p.id
        } else {
            writableDatabase.insert("personas", null, cv)
        }
    }

    fun deletePersona(id: Long) {
        writableDatabase.delete("messages", "persona_id = ?", arrayOf(id.toString()))
        writableDatabase.delete("personas", "id = ?", arrayOf(id.toString()))
    }

    // ---- MEMORIES ----
    fun listMemories(): List<MemoryFact> {
        val out = mutableListOf<MemoryFact>()
        readableDatabase.rawQuery(
            "SELECT id, category, content, pinned, created_at FROM memories ORDER BY pinned DESC, created_at DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    MemoryFact(
                        id = c.getLong(0),
                        category = c.getString(1),
                        content = c.getString(2),
                        pinned = c.getInt(3) != 0,
                        createdAt = c.getLong(4),
                    )
                )
            }
        }
        return out
    }

    fun addMemory(category: String, content: String, pinned: Boolean = true): Long {
        val cv = ContentValues().apply {
            put("category", category.ifBlank { "Notes" })
            put("content", content.trim())
            put("pinned", if (pinned) 1 else 0)
            put("created_at", System.currentTimeMillis())
        }
        return writableDatabase.insert("memories", null, cv)
    }

    fun toggleMemoryPinned(id: Long, pinned: Boolean) {
        val cv = ContentValues().apply { put("pinned", if (pinned) 1 else 0) }
        writableDatabase.update("memories", cv, "id = ?", arrayOf(id.toString()))
    }

    fun deleteMemory(id: Long) {
        writableDatabase.delete("memories", "id = ?", arrayOf(id.toString()))
    }

    // ---- MESSAGES ----
    fun listMessages(personaId: Long, limit: Int = 200): List<ChatMessage> {
        val out = mutableListOf<ChatMessage>()
        readableDatabase.rawQuery(
            """
            SELECT id, persona_id, role, text, image_path, sources, latency_ms, tok_per_sec, created_at
            FROM (
                SELECT * FROM messages WHERE persona_id = ? ORDER BY created_at DESC LIMIT ?
            ) ORDER BY created_at ASC
            """.trimIndent(),
            arrayOf(personaId.toString(), limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    ChatMessage(
                        id = c.getLong(0),
                        personaId = c.getLong(1),
                        role = c.getString(2),
                        text = c.getString(3),
                        imagePath = if (c.isNull(4)) null else c.getString(4),
                        sources = if (c.isNull(5)) null else c.getString(5),
                        latencyMs = c.getLong(6),
                        tokPerSec = c.getFloat(7),
                        createdAt = c.getLong(8),
                    )
                )
            }
        }
        return out
    }

    fun insertMessage(msg: ChatMessage): Long {
        val cv = ContentValues().apply {
            put("persona_id", msg.personaId)
            put("role", msg.role)
            put("text", msg.text)
            put("image_path", msg.imagePath)
            put("sources", msg.sources)
            put("latency_ms", msg.latencyMs)
            put("tok_per_sec", msg.tokPerSec)
            put("created_at", msg.createdAt)
        }
        return writableDatabase.insert("messages", null, cv)
    }

    fun clearMessages(personaId: Long) {
        writableDatabase.delete("messages", "persona_id = ?", arrayOf(personaId.toString()))
    }

    // ---- FEEDBACK LOG (LOOP 1: LANDED / MISSED SIGNALS) ----
    fun addFeedback(personaId: Long, rating: Int, snippet: String, note: String = ""): Long {
        val cv = ContentValues().apply {
            put("persona_id", personaId)
            put("rating", if (rating >= 0) 1 else -1)
            put("snippet", snippet.trim().take(280))
            put("note", note.trim().take(120))
            put("created_at", System.currentTimeMillis())
        }
        return writableDatabase.insert("feedback", null, cv)
    }

    fun listRecentFeedback(personaId: Long, limit: Int = 30): List<FeedbackEntry> {
        val out = mutableListOf<FeedbackEntry>()
        readableDatabase.rawQuery(
            "SELECT id, persona_id, rating, snippet, note, created_at FROM feedback WHERE persona_id = ? ORDER BY created_at DESC LIMIT ?",
            arrayOf(personaId.toString(), limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    FeedbackEntry(
                        id = c.getLong(0),
                        personaId = c.getLong(1),
                        rating = c.getInt(2),
                        snippet = c.getString(3),
                        note = c.getString(4),
                        createdAt = c.getLong(5),
                    )
                )
            }
        }
        return out
    }

    // ---- AUTONOMOUS STUDIO WORKS ----
    fun listStudioWorks(personaId: Long, limit: Int = 60): List<StudioWork> {
        val out = mutableListOf<StudioWork>()
        readableDatabase.rawQuery(
            """
            SELECT id, persona_id, kind, title, artist_note, svg_markup, image_path, trigger_source, created_at
            FROM studio_works WHERE persona_id = ? ORDER BY created_at DESC LIMIT ?
            """.trimIndent(),
            arrayOf(personaId.toString(), limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    StudioWork(
                        id = c.getLong(0),
                        personaId = c.getLong(1),
                        kind = c.getString(2),
                        title = c.getString(3),
                        artistNote = c.getString(4),
                        svgMarkup = if (c.isNull(5)) null else c.getString(5),
                        imagePath = if (c.isNull(6)) null else c.getString(6),
                        triggerSource = c.getString(7),
                        createdAt = c.getLong(8),
                    )
                )
            }
        }
        return out
    }

    fun insertStudioWork(work: StudioWork): Long {
        val cv = ContentValues().apply {
            put("persona_id", work.personaId)
            put("kind", work.kind)
            put("title", work.title.trim().take(80))
            put("artist_note", work.artistNote.trim().take(360))
            put("svg_markup", work.svgMarkup)
            put("image_path", work.imagePath)
            put("trigger_source", work.triggerSource)
            put("created_at", work.createdAt)
        }
        return writableDatabase.insert("studio_works", null, cv)
    }

    fun deleteStudioWork(id: Long) {
        writableDatabase.delete("studio_works", "id = ?", arrayOf(id.toString()))
    }

    // ---- CONTEXT BUILDER & OBSIDIAN MARKDOWN EXPORT ----
    fun buildSystemPromptWithMemories(
        persona: Persona,
        obsidianCoreMemory: String = "",
        obsidianPlaybook: String = "",
    ): String {
        val pinned = listMemories().filter { it.pinned }.take(25)
        val hasObsidian = obsidianCoreMemory.isNotBlank()
        val hasPlaybook = obsidianPlaybook.isNotBlank()
        if (pinned.isEmpty() && !hasObsidian && !hasPlaybook) return persona.systemPrompt
        val sb = StringBuilder(persona.systemPrompt.trim())
        if (hasPlaybook) {
            sb.append("\n\n[Evolving Self-Playbook — Behavioral rules you learned from past sessions]\n")
            sb.append(obsidianPlaybook.take(1400).trim()).append('\n')
        }
        if (pinned.isNotEmpty()) {
            sb.append("\n\n[User Memory Vault — Personal facts remembered across sessions]\n")
            for (m in pinned) {
                sb.append("- [").append(m.category).append("] ").append(m.content).append('\n')
            }
        }
        if (hasObsidian) {
            sb.append("\n\n[Obsidian Core_Memory.md]\n")
            sb.append(obsidianCoreMemory.take(1600).trim()).append('\n')
        }
        return sb.toString()
    }

    fun exportMemoryVaultMarkdown(exportDir: File): File {
        exportDir.mkdirs()
        val file = File(exportDir, "Solace_Memory_Vault.md")
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        val mems = listMemories()
        val personas = listPersonas()
        val sb = StringBuilder()
        sb.append("# Solace Memory Vault\n\n")
        sb.append("_Exported ").append(fmt.format(Date())).append(" — Obsidian-compatible Markdown_\n\n")
        sb.append("## Long-Term Memories\n\n")
        if (mems.isEmpty()) {
            sb.append("_No memories saved yet._\n\n")
        } else {
            val grouped = mems.groupBy { it.category }
            for ((cat, list) in grouped) {
                sb.append("### ").append(cat).append("\n")
                for (m in list) {
                    val pin = if (m.pinned) " **(pinned)**" else ""
                    sb.append("- ").append(m.content).append(pin).append('\n')
                }
                sb.append('\n')
            }
        }
        sb.append("## Personas\n\n")
        for (p in personas) {
            sb.append("### ").append(p.name).append(" — ").append(p.tagline).append("\n")
            sb.append("- Temperature: `").append(p.temperature).append("` · TopK: `").append(p.topK).append("` · Voice: `").append(p.voiceId).append("`\n")
            sb.append("- Prompt: ").append(p.systemPrompt).append("\n\n")
        }
        file.writeText(sb.toString())
        return file
    }
}
