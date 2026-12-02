package com.vaehl.solace

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.BatteryManager
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Calendar
import java.util.Locale

private enum class SolaceTab(val label: String) {
    CHAT("Chat"),
    STUDIO("Studio"),
    PERSONAS("Personas"),
    MEMORY("Memory"),
    MODELS("Models"),
}

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as SolaceApplication

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = SolaceColors.Bg,
                    surface = SolaceColors.Card,
                    primary = SolaceColors.Emerald,
                    secondary = SolaceColors.Cyan,
                )
            ) {
                SolaceAppRoot(
                    activity = this,
                    db = app.db,
                    modelManager = app.modelManager,
                    engine = app.engine,
                    voice = app.voice,
                    vault = app.vault,
                    embedder = app.embedder,
                    paintEngine = app.paintEngine,
                    webSearch = app.webSearch,
                    knowledgeBase = app.knowledgeBase,
                    telemetry = app.telemetry,
                )
            }
        }
    }
}

@Composable
private fun SolaceAppRoot(
    activity: ComponentActivity,
    db: SolaceDatabase,
    modelManager: ModelManager,
    engine: SolaceEngine,
    voice: VoiceEngine,
    vault: ObsidianVaultBridge,
    embedder: SemanticEmbedder,
    paintEngine: PaintEngine,
    webSearch: WebSearchEngine,
    knowledgeBase: KnowledgeBase,
    telemetry: TelemetryMonitor,
) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    val appPrefs = remember { activity.getSharedPreferences("solace_app_prefs", Context.MODE_PRIVATE) }
    var activeTab by remember { mutableStateOf(SolaceTab.CHAT) }
    var personas by remember { mutableStateOf(db.listPersonas()) }
    var activePersonaId by remember {
        val savedId = appPrefs.getLong("active_persona_id", -1L)
        val valid = personas.firstOrNull { it.id == savedId }?.id ?: personas.firstOrNull()?.id ?: 1L
        mutableLongStateOf(valid)
    }
    val activePersona = personas.firstOrNull { it.id == activePersonaId } ?: personas.first()
    var showClearDialog by remember { mutableStateOf(false) }
    var showStats by remember { mutableStateOf(false) }
    var telemetryState by remember { mutableStateOf(telemetry.sampleAndGetState()) }
    var activeKokoroSpan by remember { mutableStateOf<EngineSpan?>(null) }

    var messages by remember(activePersonaId) { mutableStateOf(db.listMessages(activePersonaId)) }
    var studioWorks by remember(activePersonaId) { mutableStateOf(db.listStudioWorks(activePersonaId)) }
    val studioPrefs = remember { activity.getSharedPreferences("solace_studio_prefs", Context.MODE_PRIVATE) }
    var autoDoodleEnabled by remember { mutableStateOf(studioPrefs.getBoolean("auto_doodle_enabled", true)) }
    var isCharging by remember { mutableStateOf(false) }
    var showChargingPaintPrompt by remember { mutableStateOf(false) }
    var dismissedChargingThisSession by remember { mutableStateOf(false) }
    var studioBusyStage by remember { mutableStateOf<String?>(null) }
    var studioJob by remember { mutableStateOf<Job?>(null) }
    var hasUnseenStudioWork by remember { mutableStateOf(false) }
    var memories by remember { mutableStateOf(db.listMemories()) }
    var feedbackList by remember(activePersonaId) { mutableStateOf(db.listRecentFeedback(activePersonaId)) }
    var ratedMessages by remember(activePersonaId) { mutableStateOf<Map<Long, Boolean>>(emptyMap()) }
    var vaultStatus by remember { mutableStateOf(vault.currentStatus()) }
    var activePlaybook by remember { mutableStateOf(vault.getPlaybookText()) }
    var proposedPlaybook by remember { mutableStateOf<String?>(null) }
    var isDistilling by remember { mutableStateOf(false) }
    var isReflecting by remember { mutableStateOf(false) }
    var installedModels by remember { mutableStateOf(modelManager.listInstalledModels()) }
    var installedEmbedNames by remember {
        mutableStateOf(ModelManager.EMBED_MODELS.filter { modelManager.isEmbedModelInstalled(it.fileName) }.map { it.fileName }.toSet())
    }
    var installedPaintNames by remember {
        mutableStateOf(ModelManager.PAINT_MODELS.filter { modelManager.isPaintModelInstalled(it.fileName) }.map { it.fileName }.toSet())
    }
    var embedderStatus by remember { mutableStateOf(embedder.currentStatus()) }
    var kokoroInstalled by remember { mutableStateOf(modelManager.isVoicePackInstalled("kokoro")) }
    var whisperInstalled by remember { mutableStateOf(modelManager.isVoicePackInstalled("whisper")) }
    var ramInfo by remember { mutableStateOf(modelManager.getDeviceRamInfo()) }
    var engineStatus by remember { mutableStateOf(engine.currentStatus()) }
    var voiceStatus by remember { mutableStateOf(voice.currentStatus()) }
    var micLevel by remember { mutableFloatStateOf(0f) }
    var autoSpeak by rememberSaveable { mutableStateOf(false) }
    var doodleMode by rememberSaveable { mutableStateOf(false) }
    var paintMode by rememberSaveable { mutableStateOf(false) }
    var webMode by rememberSaveable { mutableStateOf(false) }
    var paintingStage by remember { mutableStateOf<String?>(null) }
    var webLookupLabel by remember { mutableStateOf<String?>(null) }
    var knowledgePacks by remember { mutableStateOf<List<KnowledgePackInfo>>(emptyList()) }
    var preferredBackend by remember {
        val savedName = appPrefs.getString("preferred_backend", PreferredBackend.AUTO.name)
        val parsed = PreferredBackend.entries.firstOrNull { it.name == savedName } ?: PreferredBackend.AUTO
        mutableStateOf(parsed)
    }

    var streamingText by remember { mutableStateOf<String?>(null) }
    var streamingSources by remember { mutableStateOf<String?>(null) }
    var genJob by remember { mutableStateOf<Job?>(null) }
    var pendingImagePath by rememberSaveable { mutableStateOf<String?>(null) }
    var cameraTempPath by rememberSaveable { mutableStateOf<String?>(null) }

    var hfToken by remember { mutableStateOf("") }
    var downloadLabel by remember { mutableStateOf<String?>(null) }
    var downloadProgress by remember { mutableStateOf<Float?>(null) }
    var downloadDetail by remember { mutableStateOf<String?>(null) }
    var downloadJob by remember { mutableStateOf<Job?>(null) }

    DisposableEffect(voice) {
        voice.onStatusChanged = { st ->
            scope.launch(Dispatchers.Main) {
                val wasSpeaking = voiceStatus.isSpeaking
                voiceStatus = st
                if (st.isSpeaking && !wasSpeaking) {
                    activeKokoroSpan = telemetry.beginSpan("Kokoro TTS", "CPU (ONNX)")
                } else if (!st.isSpeaking && wasSpeaking) {
                    activeKokoroSpan?.let { telemetry.endSpan(it, "Spoke reply") }
                    activeKokoroSpan = null
                }
            }
        }
        voice.onMicLevel = { lvl ->
            scope.launch(Dispatchers.Main) { micLevel = lvl }
        }
        onDispose {
            voice.onStatusChanged = null
            voice.onMicLevel = null
        }
    }

    // 1 Hz background telemetry sampler (tracks live Watts, thermal, CPU, RAM, and per-tab mAh)
    LaunchedEffect(Unit) {
        while (true) {
            telemetryState = withContext(Dispatchers.IO) { telemetry.sampleAndGetState() }
            delay(1000L)
        }
    }

    LaunchedEffect(activeTab, showStats) {
        telemetry.setActiveTab(if (showStats) "Stats" else activeTab.label)
    }

    // Live device charging state monitor — SD-Turbo autonomous painting only prompts when charging
    DisposableEffect(activity) {
        fun checkCharging(intent: Intent?): Boolean {
            val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            return status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        }
        val initial = activity.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val initCharging = checkCharging(initial)
        isCharging = initCharging
        if (initCharging && !dismissedChargingThisSession && modelManager.getInstalledPaintModel() != null) {
            showChargingPaintPrompt = true
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val nowCharging = checkCharging(intent)
                val wasCharging = isCharging
                isCharging = nowCharging
                if (nowCharging && !wasCharging) {
                    dismissedChargingThisSession = false
                    if (modelManager.getInstalledPaintModel() != null) {
                        showChargingPaintPrompt = true
                    }
                } else if (!nowCharging) {
                    showChargingPaintPrompt = false
                    dismissedChargingThisSession = false
                }
            }
        }
        activity.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        onDispose {
            runCatching { activity.unregisterReceiver(receiver) }
        }
    }

    fun currentTimeOfDayLabel(): String {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return when (h) {
            in 5..8 -> "early morning"
            in 9..11 -> "late morning"
            in 12..16 -> "afternoon"
            in 17..20 -> "evening"
            in 21..23 -> "night"
            else -> "quiet late night"
        }
    }

    fun buildStudioInspiration(): String {
        val sb = StringBuilder()
        val core = vault.getCoreMemoryText().trim()
        if (core.isNotBlank()) sb.append(core.take(650)).append("\n\n")
        val recentChat = messages.takeLast(6).joinToString("\n") { m ->
            val who = if (m.role == "user") "User" else activePersona.name
            "$who: ${DoodleParser.summarizeDoodlesForContext(m.text).replace('\n', ' ').take(140)}"
        }
        if (recentChat.isNotBlank()) sb.append("Recent chat:\n").append(recentChat)
        return sb.toString().trim()
    }

    fun runStudioDoodle(triggerSource: String) {
        if (!engineStatus.loaded) {
            if (triggerSource != "daydream") {
                scope.launch { snackbar.showSnackbar("Load a Gemma model in Models first so ${activePersona.name} can doodle.") }
            }
            return
        }
        if (genJob?.isActive == true || studioJob?.isActive == true) return
        studioJob = scope.launch {
            studioBusyStage = if (triggerSource == "daydream") {
                "${activePersona.name} is daydreaming a sketch..."
            } else {
                "${activePersona.name} is sketching on blank paper..."
            }
            try {
                val doodleSpan = telemetry.beginSpan("Gemma 4 LLM / Vision", engineStatus.activeBackend)
                val res = try {
                    engine.improviseStudioDoodle(
                        persona = activePersona,
                        inspirationContext = buildStudioInspiration(),
                        recentStudioTitles = studioWorks.map { it.title },
                        timeOfDayLabel = currentTimeOfDayLabel(),
                    )
                } finally {
                    telemetry.endSpan(doodleSpan, "Studio Doodle")
                }
                res.onSuccess { d ->
                    val work = StudioWork(
                        personaId = activePersona.id,
                        kind = "svg",
                        title = d.title,
                        artistNote = d.artistNote,
                        svgMarkup = d.svgMarkup,
                        triggerSource = triggerSource,
                    )
                    val id = db.insertStudioWork(work)
                    studioWorks = listOf(work.copy(id = id)) + studioWorks
                    studioPrefs.edit().putLong("last_auto_doodle_at", System.currentTimeMillis()).apply()
                    if (activeTab != SolaceTab.STUDIO) {
                        hasUnseenStudioWork = true
                        snackbar.showSnackbar("${activePersona.name} left a new doodle in Studio: \"${d.title}\"")
                    }
                }.onFailure { err ->
                    if (triggerSource != "daydream") {
                        snackbar.showSnackbar(err.message ?: "Doodle failed — try handing her paper again")
                    }
                }
            } finally {
                studioBusyStage = null
            }
        }
    }

    fun runStudioPaint(triggerSource: String) {
        val installedPaint = modelManager.getInstalledPaintModel()
        if (installedPaint == null) {
            scope.launch { snackbar.showSnackbar("Download SD-Turbo in Models to unlock Studio Oil Painting!") }
            activeTab = SolaceTab.MODELS
            return
        }
        if (genJob?.isActive == true || studioJob?.isActive == true) {
            scope.launch { snackbar.showSnackbar("${activePersona.name} is busy right now — try in a moment.") }
            return
        }
        val (paintFile, paintSpec) = installedPaint
        showChargingPaintPrompt = false
        dismissedChargingThisSession = true
        studioJob = scope.launch {
            val prevModelPath = engineStatus.modelPath
            val prevVision = engineStatus.visionEnabled
            val wasEngineLoaded = engineStatus.loaded
            try {
                studioBusyStage = "${activePersona.name} is dreaming up a painting..."
                val comp = if (wasEngineLoaded) {
                    engine.improviseStudioPainting(
                        persona = activePersona,
                        inspirationContext = buildStudioInspiration(),
                        recentStudioTitles = studioWorks.map { it.title },
                        timeOfDayLabel = currentTimeOfDayLabel(),
                    ).getOrElse {
                        PaintComposition(
                            artPrompt = "warm oil painting of a lantern-lit studio looking out onto a starry night sky, painterly brushstrokes",
                            title = "Starlit Studio",
                            caption = "Painted something quiet from imagination while plugged in.",
                        )
                    }
                } else {
                    PaintComposition(
                        artPrompt = "warm oil painting of a peaceful cozy cabin under golden northern lights, rich storybook style",
                        title = "Northern Lights Cabin",
                        caption = "Painted a cozy daydream while your phone was charging.",
                    )
                }

                if (wasEngineLoaded) {
                    studioBusyStage = "Pausing Gemma to free RAM for SD-Turbo..."
                    engine.unload()
                    engineStatus = engine.currentStatus()
                }

                val paintSpan = telemetry.beginSpan("SD-Turbo Paint", "ARM CPU")
                val paintRes = try {
                    paintEngine.paint(
                        modelFile = paintFile,
                        spec = paintSpec,
                        prompt = comp.artPrompt,
                        onStage = { st -> scope.launch(Dispatchers.Main) { studioBusyStage = st } },
                    )
                } finally {
                    telemetry.endSpan(paintSpan, "Studio 512x512")
                }

                paintRes.onSuccess { pr ->
                    val work = StudioWork(
                        personaId = activePersona.id,
                        kind = "paint",
                        title = comp.title,
                        artistNote = comp.caption,
                        imagePath = pr.file.absolutePath,
                        triggerSource = triggerSource,
                    )
                    val id = db.insertStudioWork(work)
                    studioWorks = listOf(work.copy(id = id)) + studioWorks
                    if (activeTab != SolaceTab.STUDIO) {
                        hasUnseenStudioWork = true
                        snackbar.showSnackbar("${activePersona.name} painted \"${comp.title}\" in her Studio!")
                    }
                }.onFailure { err ->
                    snackbar.showSnackbar("Studio paint failed: ${err.message}")
                }
            } catch (_: CancellationException) {
                // User stopped studio paint
            } finally {
                studioBusyStage = null
                if (wasEngineLoaded && !prevModelPath.isNullOrBlank()) {
                    val prevFile = File(prevModelPath)
                    if (prevFile.exists()) {
                        engineStatus = engineStatus.copy(loading = true, error = null)
                        val reloadRes = engine.loadModel(prevFile, preferredBackend, enableVision = prevVision)
                        engineStatus = reloadRes.getOrElse { err ->
                            EngineStatus(loaded = false, loading = false, error = err.message ?: "Reload failed")
                        }
                    }
                }
                ramInfo = modelManager.getDeviceRamInfo()
            }
        }
    }

    // Autonomous SVG Daydream loop — lightweight SVG doodles can happen whenever idle (4h cooldown)
    LaunchedEffect(engineStatus.loaded, autoDoodleEnabled, activePersonaId) {
        if (!engineStatus.loaded || !autoDoodleEnabled) return@LaunchedEffect
        delay(8_000L)
        val now = System.currentTimeMillis()
        val lastAt = studioPrefs.getLong("last_auto_doodle_at", 0L)
        val cooldownMs = 4L * 60L * 60L * 1000L
        val due = studioWorks.isEmpty() || (now - lastAt) >= cooldownMs
        if (due && genJob?.isActive != true && studioJob?.isActive != true && streamingText == null && paintingStage == null) {
            runStudioDoodle(triggerSource = "daydream")
        }
    }

    // Auto-load installed LLM + Voice packs on startup (only if not already alive in Application singleton)
    LaunchedEffect(Unit) {
        val st = engine.currentStatus()
        engineStatus = st
        if (!st.loaded && installedModels.isNotEmpty()) {
            val first = installedModels.first()
            engineStatus = st.copy(loading = true, error = null)
            val res = engine.loadModel(first.file, preferredBackend, enableVision = first.supportsVision)
            engineStatus = res.getOrElse { err ->
                EngineStatus(loaded = false, loading = false, error = err.message ?: "Failed to load model")
            }
        }
        if (!voice.currentStatus().ttsLoaded && kokoroInstalled) {
            voice.loadKokoro(modelManager.getVoicePackDir("kokoro"))
            voiceStatus = voice.currentStatus()
        }
        if (!voice.currentStatus().sttLoaded && whisperInstalled) {
            voice.loadWhisper(modelManager.getVoicePackDir("whisper"))
            voiceStatus = voice.currentStatus()
        }
        if (!embedder.isLoaded()) {
            val emFile = modelManager.getInstalledEmbedModel()
            if (emFile != null) {
                embedderStatus = embedderStatus.copy(loading = true)
                embedder.loadModel(emFile)
                embedderStatus = embedder.currentStatus()
            }
        }
        if (vault.getLinkedUri() != null) {
            vault.reindexVault(embedder)
            vaultStatus = vault.currentStatus()
            activePlaybook = vault.getPlaybookText()
        }
        knowledgePacks = knowledgeBase.listPacks()
        ramInfo = modelManager.getDeviceRamInfo()
    }

    fun distillActiveChatToVault() {
        if (!vaultStatus.linked) {
            scope.launch { snackbar.showSnackbar("Link an Obsidian vault folder in Memory first.") }
            return
        }
        if (!engineStatus.loaded) {
            scope.launch { snackbar.showSnackbar("Load a Gemma model first to distill conversation memories.") }
            return
        }
        if (isDistilling) return
        val lastKey = "last_journaled_msg_id_${activePersona.id}"
        val lastSavedId = appPrefs.getLong(lastKey, 0L)
        val unjournaled = messages.filter { it.id > lastSavedId && (it.role == "user" || it.role == "assistant") }
        if (unjournaled.isEmpty()) {
            scope.launch { snackbar.showSnackbar("Everything in this chat is already journaled to Obsidian!") }
            return
        }
        val maxId = unjournaled.maxOf { it.id }
        isDistilling = true
        scope.launch {
            val res = engine.distillConversationToBullets(activePersona.name, unjournaled)
            res.onSuccess { bullets ->
                val writeRes = vault.appendJournalEntry(activePersona.name, bullets)
                vaultStatus = vault.currentStatus()
                writeRes.onSuccess { relPath ->
                    appPrefs.edit().putLong(lastKey, maxId).apply()
                    snackbar.showSnackbar("Saved ${unjournaled.size} new turns to Obsidian ($relPath)")
                }.onFailure { err ->
                    snackbar.showSnackbar("Vault write error: ${err.message}")
                }
            }.onFailure { err ->
                snackbar.showSnackbar("Distill error: ${err.message}")
            }
            isDistilling = false
        }
    }

    fun runPaintFlow(prompt: String) {
        val installedPaint = modelManager.getInstalledPaintModel()
        if (installedPaint == null) {
            scope.launch { snackbar.showSnackbar("Download SD-Turbo in Models to unlock offline Paint mode!") }
            activeTab = SolaceTab.MODELS
            return
        }
        val (paintFile, paintSpec) = installedPaint
        val cleanPrompt = prompt.trim().ifEmpty { "a cozy painting from your imagination" }
        val userMsg = ChatMessage(
            personaId = activePersona.id,
            role = "user",
            text = cleanPrompt,
        )
        val newId = db.insertMessage(userMsg)
        messages = messages + userMsg.copy(id = newId)

        voice.stopSpeaking()
        streamingText = null
        genJob?.cancel()
        genJob = scope.launch {
            val prevModelPath = engineStatus.modelPath
            val prevVision = engineStatus.visionEnabled
            val wasEngineLoaded = engineStatus.loaded
            try {
                paintingStage = "${activePersona.name} is composing the scene..."
                val comp = if (wasEngineLoaded) {
                    engine.composePaintPrompt(
                        persona = activePersona,
                        userRequest = cleanPrompt,
                        coreMemory = vault.getCoreMemoryText(),
                    )
                } else {
                    PaintComposition(
                        artPrompt = "$cleanPrompt, rich warm painterly illustration, soft natural lighting",
                        title = cleanPrompt.take(32),
                        caption = "Here's what I painted for you!",
                    )
                }

                if (wasEngineLoaded) {
                    paintingStage = "Making room on GPU (pausing Gemma)..."
                    engine.unload()
                    engineStatus = engine.currentStatus()
                }

                val paintSpan = telemetry.beginSpan("SD-Turbo Paint", "ARM CPU")
                val paintRes = try {
                    paintEngine.paint(
                        modelFile = paintFile,
                        spec = paintSpec,
                        prompt = comp.artPrompt,
                        onStage = { st -> scope.launch(Dispatchers.Main) { paintingStage = st } },
                    )
                } finally {
                    telemetry.endSpan(paintSpan, "Chat 512x512")
                }

                paintRes.onSuccess { pr ->
                    val sec = String.format(Locale.US, "%.1fs", pr.latencyMs / 1000f)
                    val replyText = "${comp.caption}\n\n${comp.title} (${pr.steps} steps · $sec · ${pr.backendLabel})"
                    val botMsg = ChatMessage(
                        personaId = activePersona.id,
                        role = "assistant",
                        text = replyText,
                        imagePath = pr.file.absolutePath,
                        latencyMs = pr.latencyMs,
                    )
                    val bid = db.insertMessage(botMsg)
                    messages = messages + botMsg.copy(id = bid)
                    if (autoSpeak && voice.currentStatus().ttsLoaded && comp.caption.isNotBlank()) {
                        voice.speakFresh(comp.caption, activePersona.voiceId)
                    }
                }.onFailure { err ->
                    val errMsg = ChatMessage(
                        personaId = activePersona.id,
                        role = "system",
                        text = "Paint error: ${err.message ?: err.javaClass.simpleName}",
                    )
                    val eid = db.insertMessage(errMsg)
                    messages = messages + errMsg.copy(id = eid)
                }
            } catch (_: CancellationException) {
                // User cancelled paint
            } finally {
                paintingStage = null
                if (wasEngineLoaded && !prevModelPath.isNullOrBlank()) {
                    val prevFile = File(prevModelPath)
                    if (prevFile.exists()) {
                        engineStatus = engineStatus.copy(loading = true, error = null)
                        val reloadRes = engine.loadModel(prevFile, preferredBackend, enableVision = prevVision)
                        engineStatus = reloadRes.getOrElse { err ->
                            EngineStatus(loaded = false, loading = false, error = err.message ?: "Reload failed")
                        }
                    }
                }
                ramInfo = modelManager.getDeviceRamInfo()
            }
        }
    }

    fun sendPrompt(prompt: String, forceDoodle: Boolean = false) {
        if (paintMode && !forceDoodle) {
            paintMode = false
            doodleMode = false
            webMode = false
            pendingImagePath = null
            runPaintFlow(prompt)
            return
        }
        val imgPath = pendingImagePath
        pendingImagePath = null
        val useDoodle = doodleMode || forceDoodle
        val useWeb = webMode && !useDoodle
        doodleMode = false
        paintMode = false
        webMode = false
        val userMsg = ChatMessage(
            personaId = activePersona.id,
            role = "user",
            text = prompt,
            imagePath = imgPath,
        )
        val newId = db.insertMessage(userMsg)
        messages = messages + userMsg.copy(id = newId)

        if (!engineStatus.loaded) {
            val errMsg = ChatMessage(
                personaId = activePersona.id,
                role = "system",
                text = "No local model loaded yet. Open the Models tab to load a Gemma 4 .litertlm file.",
            )
            val eid = db.insertMessage(errMsg)
            messages = messages + errMsg.copy(id = eid)
            return
        }

        val recentSnapshot = messages.takeLast(8)
        voice.stopSpeaking()
        streamingText = ""
        genJob?.cancel()
        genJob = scope.launch {
            val sysPrompt = db.buildSystemPromptWithMemories(
                persona = activePersona,
                obsidianCoreMemory = vault.getCoreMemoryText(),
                obsidianPlaybook = vault.getPlaybookText(),
            )
            val recallHits = if (vaultStatus.linked && prompt.isNotBlank()) {
                val embSpan = telemetry.beginSpan("EmbeddingGemma", embedderStatus.activeBackend.ifBlank { "GPU" })
                try {
                    vault.retrieveHybrid(prompt, topK = 3, embedder = embedder)
                } finally {
                    telemetry.endSpan(embSpan, "Vault recall")
                }
            } else emptyList()
            val vaultCtx = if (recallHits.isNotEmpty()) {
                recallHits.joinToString("\n") { h -> "- [${h.notePath} / ${h.heading}]: ${h.snippet}" }
            } else null

            val sourceBadges = mutableListOf<String>()
            if (recallHits.isNotEmpty()) {
                recallHits.take(2).forEach { h ->
                    val shortNote = h.notePath.substringAfterLast('/').removeSuffix(".md").take(22)
                    sourceBadges.add("Vault: $shortNote (${h.mode})")
                }
            }

            val worldParts = mutableListOf<String>()
            if (useWeb && prompt.isNotBlank()) {
                webLookupLabel = "Searching live web & news..."
                val webSpan = telemetry.beginSpan("Knowledge / Web", "Network + CPU")
                val webRes = try {
                    webSearch.search(prompt)
                } finally {
                    telemetry.endSpan(webSpan, "Live Web lookup")
                }
                webLookupLabel = null
                val formattedWeb = webSearch.formatForPrompt(webRes)
                if (!formattedWeb.isNullOrBlank()) {
                    worldParts.add(formattedWeb)
                    sourceBadges.add("Web: ${webRes.snippets.size} live sources")
                } else if (!webRes.error.isNullOrBlank()) {
                    scope.launch { snackbar.showSnackbar("Web lookup skipped: ${webRes.error}") }
                }
            }
            if (!useDoodle && prompt.isNotBlank() && knowledgePacks.any { it.enabled }) {
                val kbHits = knowledgeBase.queryOffline(prompt, topK = 3, embedder = embedder)
                if (kbHits.isNotEmpty()) {
                    knowledgeBase.formatForPrompt(kbHits)?.let { worldParts.add(it) }
                    kbHits.take(2).forEach { kh ->
                        val yr = if (kh.year > 0) " '${kh.year % 100}" else ""
                        sourceBadges.add("Wiki: ${kh.title.take(24)}$yr")
                    }
                }
            }
            val worldCtx = worldParts.joinToString("\n\n").ifBlank { null }
            val sourcesJoined = sourceBadges.distinct().joinToString("|").ifBlank { null }
            streamingSources = sourcesJoined

            val shouldSpeak = autoSpeak && voice.currentStatus().ttsLoaded
            var spokenOffset = 0
            val llmSpan = telemetry.beginSpan("Gemma 4 LLM / Vision", engineStatus.activeBackend)
            try {
                var finalReply = ""
                var finalLat = 0L
                var finalTps = 0f
                engine.streamReply(
                    persona = activePersona,
                    systemPromptWithMemory = sysPrompt,
                    userText = prompt,
                    imageFilePath = imgPath,
                    recentHistory = recentSnapshot,
                    vaultContext = vaultCtx,
                    worldContext = worldCtx,
                    doodleMode = useDoodle,
                ).collect { ev ->
                    streamingText = ev.fullText
                    if (shouldSpeak && !ev.done) {
                        val cleanSpoken = DoodleParser.stripDoodlesForSpeech(ev.fullText, isStreaming = true)
                        if (spokenOffset > cleanSpoken.length) spokenOffset = cleanSpoken.length
                        val pending = cleanSpoken.substring(spokenOffset)
                        val match = Regex("[.!?](?:\\s+|\$)|\\n").find(pending)
                        if (match != null) {
                            val endPos = match.range.last + 1
                            if (endPos >= 16) {
                                val sentence = pending.substring(0, endPos).trim()
                                if (sentence.isNotEmpty()) {
                                    voice.enqueueSpeech(sentence, activePersona.voiceId)
                                }
                                spokenOffset += endPos
                            }
                        }
                    }
                    if (ev.done) {
                        finalReply = ev.fullText
                        finalLat = ev.latencyMs
                        finalTps = ev.tokPerSec
                        if (shouldSpeak) {
                            val cleanFinal = DoodleParser.stripDoodlesForSpeech(ev.fullText, isStreaming = false)
                            if (spokenOffset > cleanFinal.length) spokenOffset = cleanFinal.length
                            if (spokenOffset < cleanFinal.length) {
                                val tail = cleanFinal.substring(spokenOffset).trim()
                                if (tail.isNotEmpty()) {
                                    voice.enqueueSpeech(tail, activePersona.voiceId)
                                }
                            }
                        }
                    }
                }
                streamingText = null
                streamingSources = null
                if (finalReply.isNotBlank()) {
                    val botMsg = ChatMessage(
                        personaId = activePersona.id,
                        role = "assistant",
                        text = finalReply,
                        sources = sourcesJoined,
                        latencyMs = finalLat,
                        tokPerSec = finalTps,
                    )
                    val bid = db.insertMessage(botMsg)
                    messages = messages + botMsg.copy(id = bid)
                }
            } catch (_: CancellationException) {
                webLookupLabel = null
                val partial = streamingText.orEmpty().trim()
                streamingText = null
                streamingSources = null
                if (partial.isNotBlank()) {
                    val botMsg = ChatMessage(
                        personaId = activePersona.id,
                        role = "assistant",
                        text = "$partial [stopped]",
                        sources = sourcesJoined,
                    )
                    val bid = db.insertMessage(botMsg)
                    messages = messages + botMsg.copy(id = bid)
                }
            } catch (t: Throwable) {
                webLookupLabel = null
                streamingText = null
                streamingSources = null
                val errMsg = ChatMessage(
                    personaId = activePersona.id,
                    role = "system",
                    text = "Inference error: ${t.message ?: t.javaClass.simpleName}",
                )
                val eid = db.insertMessage(errMsg)
                messages = messages + errMsg.copy(id = eid)
            } finally {
                telemetry.endSpan(llmSpan, if (useDoodle) "Doodle reply" else "Chat reply")
            }
        }
    }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                val res = ImageUtils.saveResizedAttachment(activity, uri)
                withContext(Dispatchers.Main) {
                    res.onSuccess { f -> pendingImagePath = f.absolutePath }
                        .onFailure { e -> scope.launch { snackbar.showSnackbar("Image error: ${e.message}") } }
                }
            }
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val path = cameraTempPath
        if (ok && !path.isNullOrBlank()) {
            scope.launch(Dispatchers.IO) {
                val res = ImageUtils.saveResizedFile(activity, File(path))
                withContext(Dispatchers.Main) {
                    res.onSuccess { f -> pendingImagePath = f.absolutePath }
                        .onFailure { e -> scope.launch { snackbar.showSnackbar("Camera error: ${e.message}") } }
                }
            }
        }
    }

    val systemSpeechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val list = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val heard = list?.firstOrNull()?.trim()
            if (!heard.isNullOrBlank()) {
                sendPrompt(heard)
            }
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            if (voice.currentStatus().sttLoaded) {
                voice.startListening()
            } else {
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.US.toString())
                    putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to ${activePersona.name}...")
                }
                runCatching { systemSpeechLauncher.launch(intent) }
                    .onFailure { scope.launch { snackbar.showSnackbar("Download Whisper in Models for 100% offline voice input.") } }
            }
        } else {
            scope.launch { snackbar.showSnackbar("Microphone permission is needed to talk to Solace.") }
        }
    }

    val vaultFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        if (treeUri != null) {
            scope.launch {
                val res = vault.linkVault(treeUri)
                if (res.isSuccess && embedder.isLoaded()) {
                    vault.reindexVault(embedder)
                }
                vaultStatus = vault.currentStatus()
                activePlaybook = vault.getPlaybookText()
                engine.resetConversation()
                res.onSuccess {
                    snackbar.showSnackbar("Linked Obsidian vault '${vaultStatus.vaultName}' (${vaultStatus.noteCount} notes indexed!)")
                }.onFailure { err ->
                    snackbar.showSnackbar("Vault link failed: ${err.message}")
                }
            }
        }
    }

    val knowledgePackImporter = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val res = knowledgeBase.importPackFromUri(uri)
                knowledgePacks = knowledgeBase.listPacks()
                res.onSuccess { p ->
                    snackbar.showSnackbar("Imported offline pack '${p.title}' (${p.articleCount} articles)")
                }.onFailure { e ->
                    snackbar.showSnackbar("Pack import failed: ${e.message}")
                }
            }
        }
    }

    val modelImporter = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            downloadJob?.cancel()
            downloadLabel = "Importing local model..."
            downloadProgress = 0f
            downloadDetail = "Copying to Solace models folder..."
            downloadJob = scope.launch {
                val res = modelManager.importModelFromUri(uri) { copied, total ->
                    downloadProgress = if (total > 0L) copied.toFloat() / total.toFloat() else null
                    downloadDetail = if (total > 0L) "${formatBytes(copied)} / ${formatBytes(total)}" else formatBytes(copied)
                }
                downloadLabel = null
                downloadProgress = null
                downloadDetail = null
                res.onSuccess { f ->
                    installedModels = modelManager.listInstalledModels()
                    snackbar.showSnackbar("Imported ${f.name}")
                }.onFailure { e ->
                    if (e !is CancellationException) {
                        snackbar.showSnackbar("Import failed: ${e.message}")
                    }
                }
            }
        }
    }

    val accent = parseHexColor(activePersona.accentHex)

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .background(SolaceColors.Bg)
            .safeDrawingPadding(),
        containerColor = SolaceColors.Bg,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Surface(
                color = SolaceColors.Card,
                border = BorderStroke(1.dp, SolaceColors.Border),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(accent.copy(alpha = 0.2f))
                                .border(1.5.dp, accent, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (activePersona.name.equals("Solace", ignoreCase = true)) {
                                Image(
                                    painter = painterResource(id = R.drawable.solace_avatar),
                                    contentDescription = "Solace",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize().clip(CircleShape),
                                )
                            } else {
                                Text(activePersona.name.take(1).uppercase(), color = accent, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            }
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(activePersona.name, color = SolaceColors.Text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            val voiceTag = buildString {
                                if (vaultStatus.linked) append(" · Vault(${vaultStatus.noteCount})")
                                val activePacks = knowledgePacks.count { it.enabled }
                                if (activePacks > 0) append(" · Wiki($activePacks)")
                                if (embedderStatus.loaded) append(" · Semantic")
                                if (voiceStatus.ttsLoaded) append(" · Kokoro")
                                if (voiceStatus.sttLoaded) append(" · Whisper")
                            }
                            Text(
                                text = if (engineStatus.loaded) {
                                    "${engineStatus.activeBackend}" + (if (engineStatus.visionEnabled) " · Vision" else "") + voiceTag
                                } else if (engineStatus.loading) {
                                    "Loading model..."
                                } else {
                                    "Offline · Tap Models to load Gemma"
                                },
                                color = if (engineStatus.loaded) SolaceColors.Emerald else SolaceColors.Amber,
                                fontSize = 10.sp,
                                modifier = Modifier.clickable {
                                    showStats = false
                                    activeTab = SolaceTab.MODELS
                                },
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (showStats) SolaceColors.Cyan.copy(alpha = 0.22f) else SolaceColors.Bg,
                            border = BorderStroke(1.dp, if (showStats) SolaceColors.Cyan else SolaceColors.Border),
                            modifier = Modifier.clickable { showStats = !showStats },
                        ) {
                            Text(
                                text = "Stats",
                                color = if (showStats) SolaceColors.Cyan else SolaceColors.Muted,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                            )
                        }
                    }

                    if (activeTab == SolaceTab.CHAT || voiceStatus.ttsLoaded) {
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (activeTab == SolaceTab.CHAT) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (webMode) SolaceColors.Cyan.copy(alpha = 0.22f) else SolaceColors.Bg,
                                    border = BorderStroke(1.dp, if (webMode) SolaceColors.Cyan else SolaceColors.Border),
                                    modifier = Modifier.clickable {
                                        webMode = !webMode
                                        if (webMode) {
                                            doodleMode = false
                                            paintMode = false
                                        }
                                    },
                                ) {
                                    Text(
                                        text = if (webMode) "Web ON" else "Web",
                                        color = if (webMode) SolaceColors.Cyan else SolaceColors.Muted,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (doodleMode) SolaceColors.Amber.copy(alpha = 0.22f) else SolaceColors.Bg,
                                    border = BorderStroke(1.dp, if (doodleMode) SolaceColors.Amber else SolaceColors.Border),
                                    modifier = Modifier.clickable {
                                        doodleMode = !doodleMode
                                        if (doodleMode) {
                                            paintMode = false
                                            webMode = false
                                        }
                                    },
                                ) {
                                    Text(
                                        text = if (doodleMode) "Doodle ON" else "Doodle",
                                        color = if (doodleMode) SolaceColors.Amber else SolaceColors.Muted,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (paintMode) Color(0xFFA78BFA).copy(alpha = 0.22f) else SolaceColors.Bg,
                                    border = BorderStroke(1.dp, if (paintMode) Color(0xFFA78BFA) else SolaceColors.Border),
                                    modifier = Modifier.clickable {
                                        if (!paintMode && modelManager.getInstalledPaintModel() == null) {
                                            scope.launch { snackbar.showSnackbar("Download SD-Turbo in Models to unlock offline Paint!") }
                                            activeTab = SolaceTab.MODELS
                                        } else {
                                            paintMode = !paintMode
                                            if (paintMode) {
                                                doodleMode = false
                                                webMode = false
                                            }
                                        }
                                    },
                                ) {
                                    Text(
                                        text = if (paintMode) "Paint ON" else "Paint",
                                        color = if (paintMode) Color(0xFFA78BFA) else SolaceColors.Muted,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                            }
                            if (voiceStatus.ttsLoaded) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (autoSpeak) SolaceColors.Emerald.copy(alpha = 0.18f) else SolaceColors.Bg,
                                    border = BorderStroke(1.dp, if (autoSpeak) SolaceColors.Emerald else SolaceColors.Border),
                                    modifier = Modifier.clickable {
                                        autoSpeak = !autoSpeak
                                        if (!autoSpeak) voice.stopSpeaking()
                                    },
                                ) {
                                    Text(
                                        text = if (autoSpeak) "Voice ON" else "Muted",
                                        color = if (autoSpeak) SolaceColors.Emerald else SolaceColors.Muted,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                    )
                                }
                            }
                            Spacer(Modifier.weight(1f))
                            if (activeTab == SolaceTab.CHAT && vaultStatus.linked && messages.isNotEmpty()) {
                                Text(
                                    text = if (isDistilling) "Saving..." else "Journal",
                                    color = if (!isDistilling && engineStatus.loaded) Color(0xFFA78BFA) else SolaceColors.Muted,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .clickable(enabled = !isDistilling && engineStatus.loaded) { distillActiveChatToVault() }
                                        .padding(horizontal = 4.dp, vertical = 2.dp),
                                )
                            }
                            if (activeTab == SolaceTab.CHAT && messages.isNotEmpty()) {
                                Text(
                                    text = "Clear",
                                    color = SolaceColors.Muted,
                                    fontSize = 11.sp,
                                    modifier = Modifier
                                        .clickable { showClearDialog = true }
                                        .padding(horizontal = 4.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                }
            }
        },
        bottomBar = {
            Surface(
                color = SolaceColors.Card,
                border = BorderStroke(1.dp, SolaceColors.Border),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    for (tab in SolaceTab.entries) {
                        val sel = tab == activeTab
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (sel) accent.copy(alpha = 0.16f) else Color.Transparent,
                            border = if (sel) BorderStroke(1.dp, accent.copy(alpha = 0.7f)) else null,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 2.dp)
                                .clickable {
                                    showStats = false
                                    activeTab = tab
                                    if (tab == SolaceTab.STUDIO) {
                                        hasUnseenStudioWork = false
                                        studioWorks = db.listStudioWorks(activePersona.id)
                                    } else if (tab == SolaceTab.MODELS) {
                                        ramInfo = modelManager.getDeviceRamInfo()
                                        installedModels = modelManager.listInstalledModels()
                                        installedPaintNames = ModelManager.PAINT_MODELS.filter { modelManager.isPaintModelInstalled(it.fileName) }.map { it.fileName }.toSet()
                                        kokoroInstalled = modelManager.isVoicePackInstalled("kokoro")
                                        whisperInstalled = modelManager.isVoicePackInstalled("whisper")
                                        scope.launch { knowledgePacks = knowledgeBase.listPacks() }
                                    }
                                },
                        ) {
                            Box(
                                modifier = Modifier.padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                val badgeDot = if (tab == SolaceTab.STUDIO && hasUnseenStudioWork) " •" else ""
                                Text(
                                    text = tab.label + badgeDot,
                                    color = if (sel) accent else if (badgeDot.isNotEmpty()) SolaceColors.Amber else SolaceColors.Muted,
                                    fontSize = 11.sp,
                                    fontWeight = if (sel || badgeDot.isNotEmpty()) FontWeight.Bold else FontWeight.Normal,
                                )
                            }
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (showStats) {
                AnalyticsScreen(
                    state = telemetryState,
                    engineStatus = engineStatus,
                    embedderStatus = embedderStatus,
                    voiceStatus = voiceStatus,
                    onResetStats = {
                        telemetry.resetSession()
                        telemetryState = telemetry.sampleAndGetState()
                    },
                    onClose = { showStats = false },
                )
            } else when (activeTab) {
                SolaceTab.CHAT -> ChatScreen(
                    persona = activePersona,
                    messages = messages,
                    streamingText = streamingText,
                    streamingSources = streamingSources,
                    isGenerating = genJob?.isActive == true,
                    engineStatus = engineStatus,
                    voiceStatus = voiceStatus,
                    micLevel = micLevel,
                    pendingImagePath = pendingImagePath,
                    doodleMode = doodleMode,
                    paintMode = paintMode,
                    webMode = webMode,
                    paintingStage = paintingStage,
                    webLookupLabel = webLookupLabel,
                    showChargingPaintPrompt = showChargingPaintPrompt && installedPaintNames.isNotEmpty() && studioBusyStage == null,
                    onAcceptChargingPaint = {
                        activeTab = SolaceTab.STUDIO
                        hasUnseenStudioWork = false
                        runStudioPaint(triggerSource = "charging_paint")
                    },
                    onDismissChargingPaint = {
                        showChargingPaintPrompt = false
                        dismissedChargingThisSession = true
                    },
                    onCancelDoodleMode = { doodleMode = false },
                    onCancelPaintMode = { paintMode = false },
                    onCancelWebMode = { webMode = false },
                    onInspectPainting = { path ->
                        pendingImagePath = path
                        scope.launch { snackbar.showSnackbar("Attached painting — ask ${activePersona.name} what she thinks!") }
                    },
                    onSend = { prompt -> sendPrompt(prompt) },
                    onSendDoodle = { prompt -> sendPrompt(prompt, forceDoodle = true) },
                    onStop = {
                        paintEngine.cancelActive()
                        genJob?.cancel()
                        voice.stopSpeaking()
                    },
                    onMicClick = {
                        if (voiceStatus.isListening) {
                            scope.launch {
                                val sttSpan = telemetry.beginSpan("Whisper STT", "CPU (ONNX)")
                                val res = try {
                                    voice.stopListeningAndTranscribe()
                                } finally {
                                    telemetry.endSpan(sttSpan, "Voice input")
                                }
                                res.onSuccess { text ->
                                    if (text.isNotBlank()) {
                                        sendPrompt(text)
                                    } else {
                                        snackbar.showSnackbar("Didn't catch any words — try again.")
                                    }
                                }.onFailure { e ->
                                    snackbar.showSnackbar(e.message ?: "Transcription failed")
                                }
                            }
                        } else {
                            val hasPerm = ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                            if (!hasPerm) {
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            } else if (voiceStatus.sttLoaded) {
                                voice.startListening()
                            } else {
                                voice.stopSpeaking()
                                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.US.toString())
                                    putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to ${activePersona.name}...")
                                }
                                runCatching { systemSpeechLauncher.launch(intent) }
                                    .onFailure { scope.launch { snackbar.showSnackbar("Download Whisper in Models for offline Mic.") } }
                            }
                        }
                    },
                    onStopSpeaking = { voice.stopSpeaking() },
                    onSpeakMessage = { txt ->
                        val clean = DoodleParser.stripDoodlesForSpeech(txt, isStreaming = false)
                        if (clean.isNotBlank()) voice.speakFresh(clean, activePersona.voiceId)
                    },
                    vaultLinked = vaultStatus.linked,
                    onSaveDoodleGallery = { title, bmp ->
                        scope.launch {
                            val res = DoodleRenderer.saveToGallery(activity, title, bmp)
                            res.onSuccess { loc ->
                                snackbar.showSnackbar("Saved sketch to Gallery ($loc)")
                            }.onFailure { err ->
                                snackbar.showSnackbar("Gallery save failed: ${err.message}")
                            }
                        }
                    },
                    onSaveDoodleVault = { title, bmp ->
                        scope.launch {
                            val bytes = withContext(Dispatchers.Default) { DoodleRenderer.encodePngBytes(bmp) }
                            val res = vault.saveDoodleToVault(activePersona.name, title, bytes)
                            res.onSuccess { relPath ->
                                snackbar.showSnackbar("Archived sketch to Obsidian ($relPath)")
                            }.onFailure { err ->
                                snackbar.showSnackbar("Obsidian sketch save failed: ${err.message}")
                            }
                        }
                    },
                    ratedMessages = ratedMessages,
                    onRateMessage = { msgId, landed, txt ->
                        val clean = DoodleParser.summarizeDoodlesForContext(txt)
                        ratedMessages = ratedMessages + (msgId to landed)
                        db.addFeedback(activePersona.id, if (landed) 1 else -1, clean)
                        feedbackList = db.listRecentFeedback(activePersona.id)
                        scope.launch {
                            vault.appendFeedbackLog(activePersona.name, landed, clean)
                            snackbar.showSnackbar(
                                if (landed) "Marked Landed -> logged for Sleep Cycle" else "Marked Missed -> Solace will adjust in Sleep Cycle"
                            )
                        }
                    },
                    onPickPhoto = {
                        photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    onTakePhoto = {
                        runCatching {
                            val camDir = File(activity.cacheDir, "camera").apply { mkdirs() }
                            val camFile = File(camDir, "snap_${System.currentTimeMillis()}.jpg")
                            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", camFile)
                            cameraTempPath = camFile.absolutePath
                            cameraLauncher.launch(uri)
                        }.onFailure { e ->
                            scope.launch { snackbar.showSnackbar("Camera unavailable: ${e.message}") }
                        }
                    },
                    onClearPendingImage = { pendingImagePath = null },
                    onPinMemory = { snippet ->
                        val clean = DoodleParser.summarizeDoodlesForContext(snippet).take(240)
                        db.addMemory("Notes", clean, pinned = true)
                        memories = db.listMemories()
                        scope.launch {
                            val synced = vault.appendToCoreMemory("Notes", clean)
                            snackbar.showSnackbar(if (synced) "Pinned to Memory + Obsidian Core_Memory.md" else "Pinned to Memory Vault")
                        }
                    },
                    onOpenModels = { activeTab = SolaceTab.MODELS },
                )

                SolaceTab.STUDIO -> StudioScreen(
                    persona = activePersona,
                    works = studioWorks,
                    isCharging = isCharging,
                    hasPaintModel = installedPaintNames.isNotEmpty(),
                    showChargingPaintPrompt = showChargingPaintPrompt && installedPaintNames.isNotEmpty(),
                    autoDoodleEnabled = autoDoodleEnabled,
                    engineLoaded = engineStatus.loaded,
                    busyStage = studioBusyStage,
                    vaultLinked = vaultStatus.linked,
                    onToggleAutoDoodle = { enabled ->
                        autoDoodleEnabled = enabled
                        studioPrefs.edit().putBoolean("auto_doodle_enabled", enabled).apply()
                    },
                    onHandPaperDoodle = { runStudioDoodle(triggerSource = "blank_canvas") },
                    onOpenEaselPaint = { fromChargingPrompt ->
                        runStudioPaint(triggerSource = if (fromChargingPrompt) "charging_paint" else "blank_canvas")
                    },
                    onDismissChargingPrompt = {
                        showChargingPaintPrompt = false
                        dismissedChargingThisSession = true
                    },
                    onStopStudio = {
                        paintEngine.cancelActive()
                        studioJob?.cancel()
                    },
                    onAskSolaceAboutWork = { work, bmp ->
                        scope.launch {
                            val attachPath = withContext(Dispatchers.IO) {
                                if (!work.imagePath.isNullOrBlank() && File(work.imagePath).exists()) {
                                    work.imagePath
                                } else if (bmp != null) {
                                    val dir = File(activity.filesDir, "attachments").apply { mkdirs() }
                                    val f = File(dir, "studio_${work.id}.png")
                                    FileOutputStream(f).use { fos -> bmp.compress(Bitmap.CompressFormat.PNG, 100, fos) }
                                    f.absolutePath
                                } else null
                            }
                            if (attachPath != null) {
                                pendingImagePath = attachPath
                                activeTab = SolaceTab.CHAT
                                snackbar.showSnackbar("Attached '${work.title}' — ask ${activePersona.name} what inspired it!")
                            }
                        }
                    },
                    onSaveGallery = { title, bmp ->
                        scope.launch {
                            val res = DoodleRenderer.saveToGallery(activity, title, bmp)
                            res.onSuccess { loc -> snackbar.showSnackbar("Saved to Gallery ($loc)") }
                                .onFailure { err -> snackbar.showSnackbar("Gallery save failed: ${err.message}") }
                        }
                    },
                    onSaveObsidian = { title, bmp ->
                        scope.launch {
                            val bytes = withContext(Dispatchers.Default) { DoodleRenderer.encodePngBytes(bmp) }
                            val res = vault.saveDoodleToVault(activePersona.name, title, bytes)
                            res.onSuccess { rel -> snackbar.showSnackbar("Archived to Obsidian ($rel)") }
                                .onFailure { err -> snackbar.showSnackbar("Obsidian save failed: ${err.message}") }
                        }
                    },
                    onDeleteWork = { work ->
                        db.deleteStudioWork(work.id)
                        studioWorks = db.listStudioWorks(activePersona.id)
                    },
                    onOpenModels = { activeTab = SolaceTab.MODELS },
                )

                SolaceTab.PERSONAS -> PersonaStudioScreen(
                    personas = personas,
                    activePersonaId = activePersona.id,
                    ttsLoaded = voiceStatus.ttsLoaded,
                    onSelectPersona = { p ->
                        voice.stopSpeaking()
                        activePersonaId = p.id
                        appPrefs.edit().putLong("active_persona_id", p.id).apply()
                        messages = db.listMessages(p.id)
                        activeTab = SolaceTab.CHAT
                    },
                    onSavePersona = { p ->
                        val savedId = db.upsertPersona(p)
                        personas = db.listPersonas()
                        activePersonaId = savedId
                        appPrefs.edit().putLong("active_persona_id", savedId).apply()
                        scope.launch {
                            engine.resetConversation()
                            snackbar.showSnackbar("Saved persona ${p.name}")
                        }
                    },
                    onDeletePersona = { id ->
                        db.deletePersona(id)
                        personas = db.listPersonas()
                        if (activePersonaId == id && personas.isNotEmpty()) {
                            activePersonaId = personas.first().id
                            messages = db.listMessages(activePersonaId)
                        }
                    },
                    onPreviewVoice = { voiceId, pName ->
                        voice.speakFresh("Hey there, I'm $pName. Running completely offline right on your Pixel.", voiceId)
                    },
                )

                SolaceTab.MEMORY -> MemoryVaultScreen(
                    memories = memories,
                    vaultStatus = vaultStatus,
                    activePlaybook = activePlaybook,
                    proposedPlaybook = proposedPlaybook,
                    feedbackCountLanded = feedbackList.count { it.rating > 0 },
                    feedbackCountMissed = feedbackList.count { it.rating < 0 },
                    isDistilling = isDistilling,
                    isReflecting = isReflecting,
                    canDistill = engineStatus.loaded && messages.isNotEmpty(),
                    canReflect = engineStatus.loaded && vaultStatus.linked,
                    onLinkObsidianVault = { vaultFolderPicker.launch(null) },
                    onReindexVault = {
                        scope.launch {
                            vault.reindexVault(embedder)
                            vaultStatus = vault.currentStatus()
                            activePlaybook = vault.getPlaybookText()
                            embedderStatus = embedder.currentStatus()
                            engine.resetConversation()
                            snackbar.showSnackbar("Indexed ${vaultStatus.noteCount} notes (${vaultStatus.semanticChunks} semantic vectors)")
                        }
                    },
                    onUnlinkVault = {
                        vault.unlinkVault()
                        vaultStatus = vault.currentStatus()
                        activePlaybook = ""
                        proposedPlaybook = null
                        scope.launch {
                            engine.resetConversation()
                            snackbar.showSnackbar("Obsidian vault unlinked")
                        }
                    },
                    onDistillChatToVault = { distillActiveChatToVault() },
                    onReflectAndGrow = {
                        if (isReflecting) return@MemoryVaultScreen
                        isReflecting = true
                        scope.launch {
                            val vaultMat = vault.collectReflectionMaterial()
                            val res = engine.reflectAndProposePlaybook(
                                personaName = activePersona.name,
                                currentPlaybook = vault.getPlaybookText(),
                                vaultMaterial = vaultMat,
                                localFeedback = feedbackList,
                            )
                            res.onSuccess { proposal ->
                                proposedPlaybook = proposal
                                snackbar.showSnackbar("Reflection ready! Review & approve Solace's proposed evolution.")
                            }.onFailure { err ->
                                snackbar.showSnackbar("Reflection error: ${err.message}")
                            }
                            isReflecting = false
                        }
                    },
                    onApprovePlaybook = { editedText ->
                        scope.launch {
                            val res = vault.saveApprovedPlaybook(editedText)
                            res.onSuccess { path ->
                                proposedPlaybook = null
                                activePlaybook = vault.getPlaybookText()
                                vaultStatus = vault.currentStatus()
                                engine.resetConversation()
                                snackbar.showSnackbar("Evolution approved! Saved to $path (active next message).")
                            }.onFailure { err ->
                                snackbar.showSnackbar("Save failed: ${err.message}")
                            }
                        }
                    },
                    onRejectPlaybook = {
                        proposedPlaybook = null
                        scope.launch { snackbar.showSnackbar("Proposal discarded — current Playbook kept.") }
                    },
                    onSearchVaultHybrid = { q -> vault.retrieveHybrid(q, topK = 4, embedder = embedder) },
                    embedderStatus = embedderStatus,
                    onAddMemory = { cat, content ->
                        db.addMemory(cat, content, pinned = true)
                        memories = db.listMemories()
                        scope.launch {
                            vault.appendToCoreMemory(cat, content)
                            engine.resetConversation()
                        }
                    },
                    onTogglePin = { m ->
                        db.toggleMemoryPinned(m.id, !m.pinned)
                        memories = db.listMemories()
                        scope.launch { engine.resetConversation() }
                    },
                    onDeleteMemory = { id ->
                        db.deleteMemory(id)
                        memories = db.listMemories()
                        scope.launch { engine.resetConversation() }
                    },
                    onExportMarkdown = {
                        runCatching {
                            val exportDir = File(activity.filesDir, "exports")
                            val mdFile = db.exportMemoryVaultMarkdown(exportDir)
                            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", mdFile)
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = "text/markdown"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                putExtra(Intent.EXTRA_SUBJECT, "Solace Memory Vault")
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            activity.startActivity(Intent.createChooser(share, "Export Solace Memory Vault (.md)"))
                        }.onFailure { e ->
                            scope.launch { snackbar.showSnackbar("Export failed: ${e.message}") }
                        }
                    },
                )

                SolaceTab.MODELS -> ModelHubScreen(
                    ramInfo = ramInfo,
                    engineStatus = engineStatus,
                    voiceStatus = voiceStatus,
                    embedderStatus = embedderStatus,
                    installedEmbedFileNames = installedEmbedNames,
                    installedPaintFileNames = installedPaintNames,
                    knowledgePacks = knowledgePacks,
                    knowledgeAdbHint = knowledgeBase.getAdbPushHint(),
                    kokoroInstalled = kokoroInstalled,
                    whisperInstalled = whisperInstalled,
                    preferredBackend = preferredBackend,
                    installedModels = installedModels,
                    adbHint = modelManager.getAdbPushHint(),
                    downloadLabel = downloadLabel,
                    downloadProgress = downloadProgress,
                    downloadDetail = downloadDetail,
                    hfToken = hfToken,
                    onHfTokenChange = { hfToken = it },
                    onBackendChange = { b ->
                        preferredBackend = b
                        appPrefs.edit().putString("preferred_backend", b.name).apply()
                    },
                    onLoadModel = { m ->
                        scope.launch {
                            engineStatus = engineStatus.copy(loading = true, error = null)
                            val res = engine.loadModel(m.file, preferredBackend, enableVision = m.supportsVision)
                            engineStatus = res.getOrElse { err ->
                                EngineStatus(loaded = false, loading = false, error = err.message ?: "Load failed")
                            }
                            ramInfo = modelManager.getDeviceRamInfo()
                            if (engineStatus.loaded) {
                                snackbar.showSnackbar("Loaded ${m.name} on ${engineStatus.activeBackend}")
                            }
                        }
                    },
                    onUnloadModel = {
                        scope.launch {
                            engine.unload()
                            engineStatus = engine.currentStatus()
                            ramInfo = modelManager.getDeviceRamInfo()
                            snackbar.showSnackbar("Engine unloaded — RAM freed")
                        }
                    },
                    onDeleteModel = { m ->
                        scope.launch {
                            if (engineStatus.modelPath == m.file.absolutePath) {
                                engine.unload()
                                engineStatus = engine.currentStatus()
                            }
                            modelManager.deleteModel(m.file)
                            installedModels = modelManager.listInstalledModels()
                            ramInfo = modelManager.getDeviceRamInfo()
                        }
                    },
                    onImportLocalModel = { modelImporter.launch(arrayOf("*/*")) },
                    onDownloadCatalog = { cat ->
                        downloadJob?.cancel()
                        downloadLabel = "Downloading ${cat.title}..."
                        downloadProgress = 0f
                        downloadDetail = "Connecting..."
                        downloadJob = scope.launch {
                            val res = modelManager.downloadModel(
                                urlStr = cat.downloadUrl,
                                targetFileName = cat.defaultFileName,
                                hfToken = hfToken.ifBlank { null },
                            ) { dl, total ->
                                downloadProgress = if (total > 0L) dl.toFloat() / total.toFloat() else null
                                downloadDetail = if (total > 0L) "${formatBytes(dl)} / ${formatBytes(total)}" else formatBytes(dl)
                            }
                            downloadLabel = null
                            downloadProgress = null
                            downloadDetail = null
                            res.onSuccess { f ->
                                installedModels = modelManager.listInstalledModels()
                                snackbar.showSnackbar("Downloaded ${f.name}! Tap Load to activate.")
                            }.onFailure { e ->
                                if (e !is CancellationException) {
                                    snackbar.showSnackbar(e.message ?: "Download failed")
                                }
                            }
                        }
                    },
                    onDownloadEmbedModel = { spec ->
                        downloadJob?.cancel()
                        downloadLabel = "Downloading ${spec.title}..."
                        downloadProgress = 0f
                        downloadDetail = "Connecting to Hugging Face..."
                        downloadJob = scope.launch {
                            val res = modelManager.downloadEmbedModel(spec, hfToken.ifBlank { null }) { dl, total ->
                                downloadProgress = if (total > 0L) dl.toFloat() / total.toFloat() else null
                                downloadDetail = if (total > 0L) "${formatBytes(dl)} / ${formatBytes(total)}" else formatBytes(dl)
                            }
                            downloadLabel = null
                            downloadProgress = null
                            downloadDetail = null
                            res.onSuccess { file ->
                                installedEmbedNames = ModelManager.EMBED_MODELS.filter { modelManager.isEmbedModelInstalled(it.fileName) }.map { it.fileName }.toSet()
                                embedderStatus = embedderStatus.copy(loading = true)
                                val loadRes = embedder.loadModel(file)
                                embedderStatus = embedder.currentStatus()
                                loadRes.onSuccess {
                                    if (vaultStatus.linked) {
                                        vault.reindexVault(embedder)
                                        vaultStatus = vault.currentStatus()
                                        embedderStatus = embedder.currentStatus()
                                    }
                                    ramInfo = modelManager.getDeviceRamInfo()
                                    snackbar.showSnackbar("Semantic Recall active (${embedderStatus.activeBackend})! Indexed ${vaultStatus.semanticChunks} vectors.")
                                }.onFailure { err ->
                                    snackbar.showSnackbar("Embedder load error: ${err.message}")
                                }
                            }.onFailure { e ->
                                if (e !is CancellationException) {
                                    snackbar.showSnackbar(e.message ?: "EmbeddingGemma download failed")
                                }
                            }
                        }
                    },
                    onLoadEmbedModel = { spec ->
                        scope.launch {
                            val file = File(modelManager.getEmbedModelsDir(), spec.fileName)
                            embedderStatus = embedderStatus.copy(loading = true)
                            val res = embedder.loadModel(file)
                            embedderStatus = embedder.currentStatus()
                            res.onSuccess {
                                if (vaultStatus.linked) {
                                    vault.reindexVault(embedder)
                                    vaultStatus = vault.currentStatus()
                                    embedderStatus = embedder.currentStatus()
                                }
                                ramInfo = modelManager.getDeviceRamInfo()
                                snackbar.showSnackbar("EmbeddingGemma active on ${embedderStatus.activeBackend}!")
                            }.onFailure { err ->
                                snackbar.showSnackbar("Load error: ${err.message}")
                            }
                        }
                    },
                    onUnloadEmbedModel = {
                        scope.launch {
                            embedder.unload()
                            embedderStatus = embedder.currentStatus()
                            ramInfo = modelManager.getDeviceRamInfo()
                            snackbar.showSnackbar("EmbeddingGemma unloaded (BM25 recall remains active)")
                        }
                    },
                    onDeleteEmbedModel = { spec ->
                        scope.launch {
                            if (embedderStatus.modelName == spec.fileName) {
                                embedder.unload()
                                embedderStatus = embedder.currentStatus()
                            }
                            modelManager.deleteEmbedModel(spec.fileName)
                            installedEmbedNames = ModelManager.EMBED_MODELS.filter { modelManager.isEmbedModelInstalled(it.fileName) }.map { it.fileName }.toSet()
                            ramInfo = modelManager.getDeviceRamInfo()
                        }
                    },
                    onDownloadPaintModel = { spec ->
                        downloadJob?.cancel()
                        downloadLabel = "Downloading ${spec.title}..."
                        downloadProgress = 0f
                        downloadDetail = "Connecting to Hugging Face..."
                        downloadJob = scope.launch {
                            val res = modelManager.downloadPaintModel(spec) { dl, total ->
                                downloadProgress = if (total > 0L) dl.toFloat() / total.toFloat() else null
                                downloadDetail = if (total > 0L) "${formatBytes(dl)} / ${formatBytes(total)}" else formatBytes(dl)
                            }
                            downloadLabel = null
                            downloadProgress = null
                            downloadDetail = null
                            res.onSuccess {
                                installedPaintNames = ModelManager.PAINT_MODELS.filter { modelManager.isPaintModelInstalled(it.fileName) }.map { it.fileName }.toSet()
                                snackbar.showSnackbar("${spec.title} ready! Tap Paint in Chat to use it.")
                            }.onFailure { e ->
                                if (e !is CancellationException) {
                                    snackbar.showSnackbar(e.message ?: "Painter download failed")
                                }
                            }
                        }
                    },
                    onDeletePaintModel = { spec ->
                        modelManager.deletePaintModel(spec.fileName)
                        installedPaintNames = ModelManager.PAINT_MODELS.filter { modelManager.isPaintModelInstalled(it.fileName) }.map { it.fileName }.toSet()
                        if (installedPaintNames.isEmpty()) paintMode = false
                        ramInfo = modelManager.getDeviceRamInfo()
                    },
                    onImportKnowledgePack = { knowledgePackImporter.launch(arrayOf("*/*")) },
                    onToggleKnowledgePack = { pack, enabled ->
                        knowledgeBase.setPackEnabled(pack.fileName, enabled)
                        scope.launch { knowledgePacks = knowledgeBase.listPacks() }
                    },
                    onDeleteKnowledgePack = { pack ->
                        knowledgeBase.deletePack(pack.file)
                        scope.launch { knowledgePacks = knowledgeBase.listPacks() }
                    },
                    onSearchKnowledgePreview = { q -> knowledgeBase.queryOffline(q, topK = 3, embedder = embedder) },
                    onDownloadVoicePack = { vp ->
                        downloadJob?.cancel()
                        downloadLabel = "Downloading ${vp.title}..."
                        downloadProgress = 0f
                        downloadDetail = "Connecting to GitHub Releases..."
                        downloadJob = scope.launch {
                            val res = modelManager.downloadAndExtractVoicePack(vp) { stage, pct, detail ->
                                scope.launch(Dispatchers.Main) {
                                    downloadLabel = stage
                                    downloadProgress = pct
                                    downloadDetail = detail
                                }
                            }
                            downloadLabel = null
                            downloadProgress = null
                            downloadDetail = null
                            res.onSuccess { dir ->
                                kokoroInstalled = modelManager.isVoicePackInstalled("kokoro")
                                whisperInstalled = modelManager.isVoicePackInstalled("whisper")
                                val loadRes = if (vp.id == "kokoro") voice.loadKokoro(dir) else voice.loadWhisper(dir)
                                voiceStatus = voice.currentStatus()
                                ramInfo = modelManager.getDeviceRamInfo()
                                loadRes.onSuccess {
                                    snackbar.showSnackbar("${vp.title} ready!")
                                    if (vp.id == "kokoro") {
                                        voice.speakFresh("Hey! Kokoro neural voice is online and running locally.", activePersona.voiceId)
                                    }
                                }.onFailure { err ->
                                    snackbar.showSnackbar("Load error: ${err.message}")
                                }
                            }.onFailure { e ->
                                if (e !is CancellationException) {
                                    snackbar.showSnackbar(e.message ?: "Voice pack download failed")
                                }
                            }
                        }
                    },
                    onLoadVoicePack = { vp ->
                        scope.launch {
                            val dir = modelManager.getVoicePackDir(vp.folderName)
                            val res = if (vp.id == "kokoro") voice.loadKokoro(dir) else voice.loadWhisper(dir)
                            voiceStatus = voice.currentStatus()
                            ramInfo = modelManager.getDeviceRamInfo()
                            res.onSuccess { snackbar.showSnackbar("${vp.title} active!") }
                                .onFailure { err -> snackbar.showSnackbar("Load error: ${err.message}") }
                        }
                    },
                    onDeleteVoicePack = { vp ->
                        scope.launch {
                            if (vp.id == "kokoro") voice.unloadTts() else voice.unloadStt()
                            modelManager.deleteVoicePack(vp.folderName)
                            kokoroInstalled = modelManager.isVoicePackInstalled("kokoro")
                            whisperInstalled = modelManager.isVoicePackInstalled("whisper")
                            voiceStatus = voice.currentStatus()
                            ramInfo = modelManager.getDeviceRamInfo()
                        }
                    },
                    onTestKokoroVoice = {
                        voice.speakFresh("Hey there! I'm ${activePersona.name}, speaking completely offline from your Pixel ten Pro.", activePersona.voiceId)
                    },
                    onCancelDownload = { downloadJob?.cancel() },
                    onRefreshModels = {
                        installedModels = modelManager.listInstalledModels()
                        kokoroInstalled = modelManager.isVoicePackInstalled("kokoro")
                        whisperInstalled = modelManager.isVoicePackInstalled("whisper")
                        ramInfo = modelManager.getDeviceRamInfo()
                    },
                )
            }
        }
    }

    if (showClearDialog) {
        val canJournalFirst = vaultStatus.linked && engineStatus.loaded && !isDistilling
        fun performClearChat() {
            genJob?.cancel()
            voice.stopSpeaking()
            streamingText = null
            streamingSources = null
            doodleMode = false
            paintMode = false
            webMode = false
            db.clearMessages(activePersona.id)
            messages = emptyList()
            scope.launch { engine.resetConversation() }
        }
        Dialog(onDismissRequest = { showClearDialog = false }) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = SolaceColors.Card,
                border = BorderStroke(1.dp, SolaceColors.Border),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Clear Conversation?", color = SolaceColors.Text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(
                        text = if (canJournalFirst) {
                            "Save this chat's 50/50 takeaways to your Obsidian Journal before clearing so ${activePersona.name} remembers it?"
                        } else {
                            "This clears the visible messages for ${activePersona.name} and starts a fresh context window."
                        },
                        color = SolaceColors.Muted,
                        fontSize = 12.sp,
                    )
                    if (canJournalFirst) {
                        Button(
                            onClick = {
                                showClearDialog = false
                                val lastKey = "last_journaled_msg_id_${activePersona.id}"
                                val lastSavedId = appPrefs.getLong(lastKey, 0L)
                                val unjournaled = messages.filter { it.id > lastSavedId && (it.role == "user" || it.role == "assistant") }
                                if (unjournaled.isEmpty()) {
                                    performClearChat()
                                    scope.launch { snackbar.showSnackbar("Already journaled — cleared chat!") }
                                    return@Button
                                }
                                val maxId = unjournaled.maxOf { it.id }
                                isDistilling = true
                                scope.launch {
                                    val res = engine.distillConversationToBullets(activePersona.name, unjournaled)
                                    res.onSuccess { bullets ->
                                        val w = vault.appendJournalEntry(activePersona.name, bullets)
                                        vaultStatus = vault.currentStatus()
                                        w.onSuccess { rel ->
                                            appPrefs.edit().putLong(lastKey, maxId).apply()
                                            performClearChat()
                                            snackbar.showSnackbar("Journaled ($rel) & cleared chat!")
                                        }.onFailure { err ->
                                            snackbar.showSnackbar("Journal failed (chat kept): ${err.message}")
                                        }
                                    }.onFailure { err ->
                                        snackbar.showSnackbar("Journal failed (chat kept): ${err.message}")
                                    }
                                    isDistilling = false
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFA78BFA)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Journal to Obsidian & Clear", color = SolaceColors.Bg, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { showClearDialog = false }) {
                            Text("Cancel", color = SolaceColors.Muted, fontSize = 12.sp)
                        }
                        Spacer(Modifier.width(6.dp))
                        TextButton(
                            onClick = {
                                showClearDialog = false
                                performClearChat()
                            }
                        ) {
                            Text("Just Clear", color = SolaceColors.Crimson, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}
