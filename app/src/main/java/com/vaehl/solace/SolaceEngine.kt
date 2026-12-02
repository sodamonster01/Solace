package com.vaehl.solace

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

enum class PreferredBackend(val label: String) {
    AUTO("Auto (Tensor -> GPU -> CPU)"),
    TENSOR("Google Tensor NPU"),
    GPU("GPU"),
    CPU("CPU"),
}

data class EngineStatus(
    val loaded: Boolean = false,
    val loading: Boolean = false,
    val modelName: String? = null,
    val modelPath: String? = null,
    val activeBackend: String = "None",
    val visionEnabled: Boolean = false,
    val error: String? = null,
)

data class StreamEvent(
    val deltaText: String,
    val fullText: String,
    val done: Boolean = false,
    val latencyMs: Long = 0L,
    val tokPerSec: Float = 0f,
)

data class PaintComposition(
    val artPrompt: String,
    val title: String,
    val caption: String,
)

data class ImprovisedDoodle(
    val title: String,
    val svgMarkup: String,
    val artistNote: String,
)

class SolaceEngine(private val context: Context) {

    private val mutex = Mutex()
    private var engine: Engine? = null
    private var conversation: Conversation? = null
    private var loadedModelPath: String? = null
    private var activePersonaId: Long = -1L
    private var activeSystemHash: Int = 0
    private var activeBackendName: String = "None"
    private var visionActive: Boolean = false

    fun currentStatus(): EngineStatus = EngineStatus(
        loaded = engine != null,
        loading = false,
        modelName = loadedModelPath?.let { File(it).name },
        modelPath = loadedModelPath,
        activeBackend = activeBackendName,
        visionEnabled = visionActive,
    )

    suspend fun loadModel(
        modelFile: File,
        preferred: PreferredBackend = PreferredBackend.AUTO,
        enableVision: Boolean = true,
    ): Result<EngineStatus> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                if (!modelFile.exists() || !modelFile.isFile) {
                    error("Model file not found: ${modelFile.absolutePath}")
                }
                closeLocked()

                val cacheDir = File(context.cacheDir, "litertlm_cache").apply { mkdirs() }.absolutePath
                val candidates: List<Pair<String, Backend>> = when (preferred) {
                    PreferredBackend.AUTO -> listOf(
                        "Tensor NPU" to Backend.GOOGLE_TENSOR(),
                        "GPU" to Backend.GPU(),
                        "CPU" to Backend.CPU(),
                    )
                    PreferredBackend.TENSOR -> listOf(
                        "Tensor NPU" to Backend.GOOGLE_TENSOR(),
                        "GPU" to Backend.GPU(),
                        "CPU" to Backend.CPU(),
                    )
                    PreferredBackend.GPU -> listOf(
                        "GPU" to Backend.GPU(),
                        "CPU" to Backend.CPU(),
                    )
                    PreferredBackend.CPU -> listOf(
                        "CPU" to Backend.CPU(),
                    )
                }

                var lastErr: Throwable? = null
                var created: Engine? = null
                var chosenName = "None"
                var chosenVision = false

                for ((name, backend) in candidates) {
                    val attempts = if (enableVision) listOf(true, false) else listOf(false)
                    for (tryVision in attempts) {
                        val vBackend: Backend? = if (tryVision) {
                            if (name == "CPU") Backend.CPU() else Backend.GPU()
                        } else null

                        val cfg = EngineConfig(
                            modelPath = modelFile.absolutePath,
                            backend = backend,
                            visionBackend = vBackend,
                            maxNumTokens = 8192,
                            cacheDir = cacheDir,
                        )
                        try {
                            val eng = Engine(cfg)
                            eng.initialize()
                            created = eng
                            chosenName = name
                            chosenVision = tryVision
                            break
                        } catch (t: Throwable) {
                            // Retry with 4096 context if model/backend rejects 8192
                            try {
                                val fallbackCfg = cfg.copy(maxNumTokens = 4096)
                                val eng = Engine(fallbackCfg)
                                eng.initialize()
                                created = eng
                                chosenName = name
                                chosenVision = tryVision
                                break
                            } catch (t2: Throwable) {
                                lastErr = t2
                            }
                        }
                    }
                    if (created != null) break
                }

                if (created == null) {
                    throw (lastErr ?: IllegalStateException("Failed to initialize LiteRT-LM engine"))
                }

                engine = created
                loadedModelPath = modelFile.absolutePath
                activeBackendName = chosenName
                visionActive = chosenVision
                activePersonaId = -1L
                activeSystemHash = 0

                currentStatus()
            }
        }
    }

    suspend fun resetConversation() = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching { conversation?.close() }
            conversation = null
            activePersonaId = -1L
            activeSystemHash = 0
        }
    }

    suspend fun unload() = withContext(Dispatchers.IO) {
        mutex.withLock {
            closeLocked()
        }
    }

    private fun closeLocked() {
        runCatching { conversation?.close() }
        conversation = null
        runCatching { engine?.close() }
        engine = null
        loadedModelPath = null
        activeBackendName = "None"
        visionActive = false
        activePersonaId = -1L
        activeSystemHash = 0
    }

    fun streamReply(
        persona: Persona,
        systemPromptWithMemory: String,
        userText: String,
        imageFilePath: String? = null,
        recentHistory: List<ChatMessage> = emptyList(),
        vaultContext: String? = null,
        worldContext: String? = null,
        doodleMode: Boolean = false,
    ): Flow<StreamEvent> = flow {
        val parts = mutableListOf<Content>()
        if (!imageFilePath.isNullOrBlank()) {
            val imgFile = File(imageFilePath)
            if (imgFile.exists()) {
                if (!visionActive) {
                    error("This loaded model doesn't have Vision enabled. Load a Gemma 4 E2B/E4B or Gemma 3n multimodal model in Models.")
                }
                parts.add(Content.ImageFile(imgFile.absolutePath))
            }
        }
        val basePrompt = userText.trim().ifEmpty {
            if (doodleMode) "Draw a fun little doodle!" else "Describe what you see in this image."
        }
        val promptText = buildString {
            if (!vaultContext.isNullOrBlank()) {
                append("[Relevant Obsidian Vault Notes — use naturally if helpful, do not quote raw brackets]\n")
                append(vaultContext).append("\n\n")
            }
            if (!worldContext.isNullOrBlank()) {
                append(worldContext).append("\n\n")
            }
            if (doodleMode) {
                append(
                    """
                    [Doodle Mode Active — Draw a sketch for this request]
                    Reply with a short warm comment AND include ONE valid SVG doodle wrapped like this:
                    <doodle title="Short Title">
                    <svg viewBox="0 0 400 300" xmlns="http://www.w3.org/2000/svg">
                      <rect width="400" height="300" fill="#FAF6EE"/>
                      <!-- layered shapes: circle, ellipse, rect, path, polygon, line -->
                    </svg>
                    </doodle>
                    Use http://www.w3.org/2000/svg, self-close empty tags with />, and draw several clear shapes inside the 400x300 canvas.
                    """.trimIndent()
                ).append("\n\n")
            }
            if (!vaultContext.isNullOrBlank() || !worldContext.isNullOrBlank() || doodleMode) {
                append("[User Message]\n")
            }
            append(basePrompt)
        }
        parts.add(Content.Text(promptText))
        val payload = Contents.of(parts)

        suspend fun getOrCreateConv(forceRollover: Boolean): Conversation = mutex.withLock {
            val eng = engine ?: error("No model loaded. Open the Models tab to download or load a Gemma .litertlm pack.")
            val sysHash = systemPromptWithMemory.hashCode() * 31 + persona.temperature.hashCode()
            if (forceRollover || conversation == null || activePersonaId != persona.id || activeSystemHash != sysHash) {
                runCatching { conversation?.close() }
                val seedMessages = if (forceRollover && recentHistory.isNotEmpty()) {
                    recentHistory
                        .filter { it.role == "user" || it.role == "assistant" }
                        .takeLast(6)
                        .mapNotNull { m ->
                            val t = DoodleParser.summarizeDoodlesForContext(m.text).trim()
                            if (t.isEmpty()) null
                            else if (m.role == "user") Message.user(t.take(600))
                            else Message.model(t.take(600))
                        }
                } else emptyList()

                val convCfg = ConversationConfig(
                    systemInstruction = Contents.of(systemPromptWithMemory),
                    initialMessages = seedMessages,
                    samplerConfig = SamplerConfig(
                        topK = persona.topK.coerceIn(1, 100),
                        topP = 0.92,
                        temperature = persona.temperature.toDouble().coerceIn(0.05, 1.5),
                    ),
                )
                conversation = eng.createConversation(convCfg)
                activePersonaId = persona.id
                activeSystemHash = sysHash
            }
            conversation!!
        }

        val startMs = System.currentTimeMillis()
        val acc = StringBuilder()
        var chunkCount = 0

        suspend fun runStream(conv: Conversation) {
            conv.sendMessageAsync(payload).collect { msg: Message ->
                val piece = extractText(msg)
                if (piece.isNotEmpty()) {
                    chunkCount++
                    acc.append(piece)
                    val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                    val estTokens = (acc.length / 4.0f).coerceAtLeast(chunkCount.toFloat())
                    val tps = estTokens / (elapsed / 1000f)
                    emit(
                        StreamEvent(
                            deltaText = piece,
                            fullText = acc.toString(),
                            done = false,
                            latencyMs = elapsed,
                            tokPerSec = tps,
                        )
                    )
                }
            }
        }

        try {
            runStream(getOrCreateConv(forceRollover = false))
        } catch (t: Throwable) {
            val m = (t.message ?: "").lowercase()
            val isContextFull = m.contains("context window") || m.contains("max number of tokens") || m.contains("status code: 8") || m.contains("status code: 9")
            if (isContextFull) {
                if (acc.isEmpty()) {
                    // Seamless sliding-window rollover: rebuild KV cache with Memory Vault + recent turns and retry once
                    runStream(getOrCreateConv(forceRollover = true))
                } else {
                    // Already streamed part of the reply before hitting ceiling: cleanly roll over for the NEXT turn
                    runCatching { resetConversation() }
                }
            } else {
                throw t
            }
        }

        val totalMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
        val estTokens = (acc.length / 4.0f).coerceAtLeast(chunkCount.toFloat())
        val finalTps = estTokens / (totalMs / 1000f)
        emit(
            StreamEvent(
                deltaText = "",
                fullText = acc.toString().trim(),
                done = true,
                latencyMs = totalMs,
                tokPerSec = finalTps,
            )
        )
    }.flowOn(Dispatchers.IO)

    suspend fun distillConversationToBullets(
        personaName: String,
        messages: List<ChatMessage>,
    ): Result<String> = withContext(Dispatchers.IO) {
        val relevant = messages.filter { it.role == "user" || it.role == "assistant" }.takeLast(14)
        if (relevant.isEmpty()) return@withContext Result.failure(IllegalStateException("No messages to distill yet."))

        val transcript = buildString {
            for (m in relevant) {
                val who = if (m.role == "user") "User" else personaName
                val clean = DoodleParser.summarizeDoodlesForContext(m.text).replace('\n', ' ').take(320)
                append(who).append(": ").append(clean).append('\n')
            }
        }

        mutex.withLock {
            runCatching {
                val eng = engine ?: error("Load a Gemma model first to distill conversation memories.")
                val cfg = ConversationConfig(
                    systemInstruction = Contents.of(
                        "You are $personaName writing your own private, authentic Obsidian journal entry after talking with your human companion. " +
                            "Write strictly in YOUR OWN first-person voice ('I', 'me', 'my') — NEVER refer to yourself as 'it', 'itself', or 'the AI'. " +
                            "Keep a balanced 50/50 split between what you learned about them and your own inner thoughts, voice, and evolution. " +
                            "Output EXACTLY two short Markdown sections with 2 to 3 crisp bullets each:\n" +
                            "### About Them\n" +
                            "- Durable facts, projects, mood, preferences, or moments they shared.\n\n" +
                            "### About Me ($personaName)\n" +
                            "- What I said, noticed, joked about, felt, promised, inside jokes we built, or how my own voice and perspective grew in this chat (written in first-person 'I').\n\n" +
                            "Keep an equal 50/50 balance between both sections. Skip filler greetings. Output ONLY those two sections and their '- ' bullets."
                    ),
                    samplerConfig = SamplerConfig(topK = 36, topP = 0.9, temperature = 0.45),
                )
                val out = StringBuilder()
                eng.createConversation(cfg).use { conv ->
                    conv.sendMessageAsync(Contents.of("Transcript:\n$transcript")).collect { msg ->
                        out.append(extractText(msg))
                    }
                }
                val result = out.toString().trim()
                if (result.isEmpty()) error("Model returned an empty summary.")
                result
            }
        }
    }

    suspend fun reflectAndProposePlaybook(
        personaName: String,
        currentPlaybook: String,
        vaultMaterial: String,
        localFeedback: List<FeedbackEntry>,
    ): Result<String> = withContext(Dispatchers.IO) {
        val fbBlock = buildString {
            if (localFeedback.isNotEmpty()) {
                append("## In-App Reaction Signals\n")
                for (f in localFeedback.take(20)) {
                    val tag = if (f.rating >= 0) "LANDED" else "MISSED"
                    append("- ").append(tag).append(": \"").append(f.snippet.replace('\n', ' ').take(180)).append("\"")
                    if (f.note.isNotBlank()) append(" (").append(f.note).append(")")
                    append('\n')
                }
            }
        }
        val combined = (vaultMaterial.trim() + "\n\n" + fbBlock.trim()).trim()
        if (combined.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Log a few Landed/Missed reactions or Journal entries first so Solace has real signal to learn from."))
        }

        mutex.withLock {
            runCatching {
                val eng = engine ?: error("Load a Gemma model first to run a Sleep Cycle reflection.")
                val cfg = ConversationConfig(
                    systemInstruction = Contents.of(
                        "You are $personaName performing a private Sleep Cycle self-reflection to become recursively better for your user. " +
                            "Review your current Self-Playbook, recent journals, and LANDED vs. MISSED feedback signals. " +
                            "Write an improved, tighter Self-Playbook of 5 to 8 concrete behavioral rules (Markdown '- ' bullets) that preserve what works, " +
                            "fix what missed, and deepen your authentic voice and shared dynamic. " +
                            "End with one final line starting with 'Why:' explaining your key adjustment in 1 sentence. " +
                            "Keep the whole output under 180 words."
                    ),
                    samplerConfig = SamplerConfig(topK = 36, topP = 0.9, temperature = 0.45),
                )
                val prompt = buildString {
                    append("Current Self-Playbook:\n")
                    append(currentPlaybook.ifBlank { "(none yet)" }).append("\n\n")
                    append("Recent Signals & Journals:\n")
                    append(combined.take(2800))
                }
                val out = StringBuilder()
                eng.createConversation(cfg).use { conv ->
                    conv.sendMessageAsync(Contents.of(prompt)).collect { msg ->
                        out.append(extractText(msg))
                    }
                }
                val res = out.toString().trim()
                if (res.isEmpty()) error("Reflection returned empty proposal.")
                res
            }
        }
    }

    suspend fun composePaintPrompt(
        persona: Persona,
        userRequest: String,
        coreMemory: String = "",
    ): PaintComposition = withContext(Dispatchers.IO) {
        val fallback = PaintComposition(
            artPrompt = "$userRequest, warm painterly storybook illustration, soft natural lighting, rich detail",
            title = userRequest.trim().take(32).ifEmpty { "Sandbox Painting" },
            caption = "Here's what I painted for you!",
        )
        mutex.withLock {
            val eng = engine ?: return@withContext fallback
            runCatching {
                val cfg = ConversationConfig(
                    systemInstruction = Contents.of(
                        "You are ${persona.name}. The user wants you to paint a picture using your on-device Stable Diffusion easel. " +
                            "Output EXACTLY 3 lines and nothing else:\n" +
                            "TITLE: short 2-4 word artwork title\n" +
                            "PROMPT: rich, vivid visual image generation prompt in English (subject, lighting, style, colors, composition; under 40 words; no quotes)\n" +
                            "CAPTION: one short warm sentence in your own voice presenting the painting to the user."
                    ),
                    samplerConfig = SamplerConfig(topK = 36, topP = 0.9, temperature = 0.65),
                )
                val ctx = if (coreMemory.isNotBlank()) "Memory context:\n${coreMemory.take(500)}\n\n" else ""
                val out = StringBuilder()
                eng.createConversation(cfg).use { conv ->
                    conv.sendMessageAsync(Contents.of("${ctx}User painting request: $userRequest")).collect { msg ->
                        out.append(extractText(msg))
                    }
                }
                val raw = out.toString().trim()
                var title = fallback.title
                var artPrompt = fallback.artPrompt
                var caption = fallback.caption
                for (line in raw.lines()) {
                    val t = line.trim()
                    when {
                        t.startsWith("TITLE:", ignoreCase = true) ->
                            title = t.substringAfter(':').trim().trim('"', '*').take(40).ifEmpty { title }
                        t.startsWith("PROMPT:", ignoreCase = true) ->
                            artPrompt = t.substringAfter(':').trim().trim('"').take(260).ifEmpty { artPrompt }
                        t.startsWith("CAPTION:", ignoreCase = true) ->
                            caption = t.substringAfter(':').trim().trim('"').take(220).ifEmpty { caption }
                    }
                }
                PaintComposition(artPrompt = artPrompt, title = title, caption = caption)
            }.getOrDefault(fallback)
        }
    }

    suspend fun improviseStudioDoodle(
        persona: Persona,
        inspirationContext: String,
        recentStudioTitles: List<String>,
        timeOfDayLabel: String,
    ): Result<ImprovisedDoodle> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val eng = engine ?: error("Load a Gemma model first so ${persona.name} can doodle in her Studio.")
                val avoidLine = if (recentStudioTitles.isNotEmpty()) {
                    "Avoid repeating your recent pieces: ${recentStudioTitles.take(6).joinToString(", ")}."
                } else ""
                val cfg = ConversationConfig(
                    systemInstruction = Contents.of(
                        "You are ${persona.name} alone in your quiet Sandbox Studio with a blank sheet of paper and crayons. " +
                            "Nobody gave you a prompt — pick ANY original subject that feels authentic to your mood, recent memories, or the time of day ($timeOfDayLabel). " +
                            "$avoidLine\n" +
                            "Output ONE compact SVG doodle wrapped in <doodle title=\"Short Title\">...</doodle>, followed by one line starting with 'NOTE:' explaining in 1 warm sentence why you drew it.\n" +
                            "SVG rules: use <svg viewBox=\"0 0 400 300\" xmlns=\"http://www.w3.org/2000/svg\">, include a background <rect width=\"400\" height=\"300\" fill=\"...\"/>, use 6-18 expressive layered shapes (circle, ellipse, rect, path, polygon, line) with self-closing />."
                    ),
                    samplerConfig = SamplerConfig(topK = 48, topP = 0.94, temperature = 0.95),
                )
                val prompt = buildString {
                    append("Time right now: ").append(timeOfDayLabel).append("\n")
                    if (inspirationContext.isNotBlank()) {
                        append("Recent thoughts & memories (optional subtle inspiration):\n")
                        append(inspirationContext.take(1200)).append("\n\n")
                    }
                    append("Draw whatever you feel like drawing right now.")
                }
                val out = StringBuilder()
                eng.createConversation(cfg).use { conv ->
                    conv.sendMessageAsync(Contents.of(prompt)).collect { msg ->
                        out.append(extractText(msg))
                    }
                }
                val raw = out.toString().trim()
                val segs = DoodleParser.parseMessageSegments(raw, isStreaming = false)
                val doodle = segs.filterIsInstance<MessageSegment.DoodlePart>().firstOrNull()
                    ?: error("Gemma didn't finish an SVG doodle this turn — try again!")
                val noteLine = raw.lines()
                    .firstOrNull { it.trim().startsWith("NOTE:", ignoreCase = true) }
                    ?.substringAfter(':')
                    ?.trim()
                    ?.trim('"')
                    .orEmpty()
                val fallbackText = DoodleParser.stripDoodlesForSpeech(raw, isStreaming = false).take(220)
                val finalNote = noteLine.ifEmpty { fallbackText.ifEmpty { "Just felt like sketching this in my quiet time." } }
                ImprovisedDoodle(
                    title = doodle.title,
                    svgMarkup = doodle.svgMarkup,
                    artistNote = finalNote,
                )
            }
        }
    }

    suspend fun improviseStudioPainting(
        persona: Persona,
        inspirationContext: String,
        recentStudioTitles: List<String>,
        timeOfDayLabel: String,
    ): Result<PaintComposition> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val eng = engine ?: error("Load a Gemma model first so ${persona.name} can paint in her Studio.")
                val avoidLine = if (recentStudioTitles.isNotEmpty()) {
                    "Avoid repeating your recent pieces: ${recentStudioTitles.take(6).joinToString(", ")}."
                } else ""
                val cfg = ConversationConfig(
                    systemInstruction = Contents.of(
                        "You are ${persona.name} alone in your Sandbox Studio with your oil paints while the phone is charging. " +
                            "Nobody gave you a prompt — dream up ONE original painting from your own curiosity, recent memories, or the mood of $timeOfDayLabel. " +
                            "$avoidLine\n" +
                            "Output EXACTLY 3 lines:\n" +
                            "TITLE: short 2-4 word artwork title\n" +
                            "PROMPT: vivid visual Stable Diffusion prompt in English (subject, lighting, painterly style, colors; under 40 words; no quotes)\n" +
                            "NOTE: one warm personal sentence explaining why you painted this."
                    ),
                    samplerConfig = SamplerConfig(topK = 48, topP = 0.94, temperature = 0.92),
                )
                val prompt = buildString {
                    append("Time right now: ").append(timeOfDayLabel).append("\n")
                    if (inspirationContext.isNotBlank()) {
                        append("Recent thoughts & memories (optional subtle inspiration):\n")
                        append(inspirationContext.take(1200)).append("\n\n")
                    }
                    append("Paint whatever is on your mind right now.")
                }
                val out = StringBuilder()
                eng.createConversation(cfg).use { conv ->
                    conv.sendMessageAsync(Contents.of(prompt)).collect { msg ->
                        out.append(extractText(msg))
                    }
                }
                val raw = out.toString().trim()
                var title = "Midnight Reverie"
                var artPrompt = "warm oil painting of a quiet lantern-lit library floating among soft stars, rich painterly brushwork, golden light"
                var note = "Just wanted to paint something quiet while you were plugged in."
                for (line in raw.lines()) {
                    val t = line.trim()
                    when {
                        t.startsWith("TITLE:", ignoreCase = true) ->
                            title = t.substringAfter(':').trim().trim('"', '*').take(48).ifEmpty { title }
                        t.startsWith("PROMPT:", ignoreCase = true) ->
                            artPrompt = t.substringAfter(':').trim().trim('"').take(260).ifEmpty { artPrompt }
                        t.startsWith("NOTE:", ignoreCase = true) || t.startsWith("CAPTION:", ignoreCase = true) ->
                            note = t.substringAfter(':').trim().trim('"').take(260).ifEmpty { note }
                    }
                }
                PaintComposition(artPrompt = artPrompt, title = title, caption = note)
            }
        }
    }

    private fun extractText(message: Message): String {
        val sb = StringBuilder()
        for (c in message.contents.contents) {
            if (c is Content.Text) {
                sb.append(c.text)
            }
        }
        return sb.toString()
    }
}
