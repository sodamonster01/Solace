package com.vaehl.solace

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

object SolaceColors {
    val Bg = Color(0xFF0B0F17)
    val Card = Color(0xFF121926)
    val CardHi = Color(0xFF1A2436)
    val Border = Color(0xFF233044)
    val Emerald = Color(0xFF34D399)
    val Cyan = Color(0xFF38BDF8)
    val Amber = Color(0xFFF59E0B)
    val Crimson = Color(0xFFF87171)
    val Text = Color(0xFFE6EDF7)
    val Muted = Color(0xFF8B9AB0)
}

fun parseHexColor(hex: String, fallback: Color = SolaceColors.Emerald): Color {
    return runCatching {
        Color(android.graphics.Color.parseColor(hex))
    }.getOrDefault(fallback)
}

fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val gb = bytes / (1024.0 * 1024.0 * 1024.0)
    if (gb >= 1.0) return String.format(Locale.US, "%.2f GB", gb)
    val mb = bytes / (1024.0 * 1024.0)
    if (mb >= 1.0) return String.format(Locale.US, "%.1f MB", mb)
    return String.format(Locale.US, "%.0f KB", bytes / 1024.0)
}

@Composable
fun solaceFieldColors(accent: Color = SolaceColors.Emerald) = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = accent,
    unfocusedBorderColor = SolaceColors.Border,
    focusedTextColor = SolaceColors.Text,
    unfocusedTextColor = SolaceColors.Text,
    cursorColor = accent,
    focusedContainerColor = SolaceColors.Card,
    unfocusedContainerColor = SolaceColors.Card,
)

// =========================================================================
// 1. CHAT & VISION SCREEN
// =========================================================================
@Composable
fun ChatScreen(
    persona: Persona,
    messages: List<ChatMessage>,
    streamingText: String?,
    streamingSources: String? = null,
    isGenerating: Boolean,
    engineStatus: EngineStatus,
    voiceStatus: VoiceStatus,
    micLevel: Float,
    pendingImagePath: String?,
    vaultLinked: Boolean = false,
    doodleMode: Boolean = false,
    paintMode: Boolean = false,
    webMode: Boolean = false,
    paintingStage: String? = null,
    webLookupLabel: String? = null,
    showChargingPaintPrompt: Boolean = false,
    onAcceptChargingPaint: () -> Unit = {},
    onDismissChargingPaint: () -> Unit = {},
    onCancelDoodleMode: () -> Unit = {},
    onCancelPaintMode: () -> Unit = {},
    onCancelWebMode: () -> Unit = {},
    onInspectPainting: (String) -> Unit = {},
    onSend: (String) -> Unit,
    onSendDoodle: (String) -> Unit = onSend,
    onStop: () -> Unit,
    onMicClick: () -> Unit,
    onStopSpeaking: () -> Unit,
    onSpeakMessage: (String) -> Unit,
    onSaveDoodleGallery: (title: String, bitmap: Bitmap) -> Unit = { _, _ -> },
    onSaveDoodleVault: (title: String, bitmap: Bitmap) -> Unit = { _, _ -> },
    onRateMessage: (msgId: Long, landed: Boolean, text: String) -> Unit,
    ratedMessages: Map<Long, Boolean>,
    onPickPhoto: () -> Unit,
    onTakePhoto: () -> Unit,
    onClearPendingImage: () -> Unit,
    onPinMemory: (String) -> Unit,
    onOpenModels: () -> Unit,
) {
    val accent = parseHexColor(persona.accentHex)
    var inputText by remember { mutableStateOf("") }
    var lightboxDoodle by remember { mutableStateOf<Pair<String, Bitmap>?>(null) }
    val initialLastIdx = (messages.size - 1).coerceAtLeast(0)
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialLastIdx)
    var hasSnappedInitial by remember(persona.id) { mutableStateOf(false) }

    LaunchedEffect(messages.size, streamingText?.length, paintingStage, webLookupLabel) {
        val total = messages.size +
            (if (streamingText != null) 1 else 0) +
            (if (paintingStage != null) 1 else 0) +
            (if (webLookupLabel != null) 1 else 0)
        if (total > 0) {
            if (!hasSnappedInitial) {
                hasSnappedInitial = true
                runCatching { listState.scrollToItem(total - 1, Int.MAX_VALUE) }
            } else {
                runCatching { listState.animateScrollToItem(total - 1) }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (showChargingPaintPrompt && !isGenerating) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF1D152B))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Charging — let ${persona.name} paint in Studio?",
                    color = Color(0xFFA78BFA),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "Paint",
                    color = SolaceColors.Emerald,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clickable { onAcceptChargingPaint() }
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
                Text(
                    text = "Later",
                    color = SolaceColors.Muted,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .clickable { onDismissChargingPaint() }
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }
        }
        if (!engineStatus.loaded) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .clickable { onOpenModels() },
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1F190D)),
                border = BorderStroke(1.dp, SolaceColors.Amber.copy(alpha = 0.65f)),
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (engineStatus.loading) "Loading on-device model..." else "No On-Device Model Loaded",
                            color = SolaceColors.Amber,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                        )
                        Text(
                            text = "Tap to open Models Hub and load a Gemma 4 .litertlm pack (100% offline).",
                            color = SolaceColors.Text.copy(alpha = 0.85f),
                            fontSize = 11.sp,
                        )
                    }
                    if (engineStatus.loading) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = SolaceColors.Amber)
                    } else {
                        Text("MODELS ->", color = SolaceColors.Amber, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    }
                }
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (messages.isEmpty() && streamingText == null) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 48.dp, start = 16.dp, end = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(CircleShape)
                                .background(accent.copy(alpha = 0.16f))
                                .border(1.5.dp, accent, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (persona.name.equals("Solace", ignoreCase = true)) {
                                Image(
                                    painter = painterResource(id = R.drawable.solace_avatar),
                                    contentDescription = "Solace",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize().clip(CircleShape),
                                )
                            } else {
                                Text(
                                    text = persona.name.take(1).uppercase(),
                                    color = accent,
                                    fontSize = 24.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Text(persona.name, color = SolaceColors.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        Text(persona.tagline, color = SolaceColors.Muted, fontSize = 12.sp)
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = "100% private on-device · Attach a photo, talk, or ask for a doodle.",
                            color = SolaceColors.Muted.copy(alpha = 0.85f),
                            fontSize = 11.sp,
                        )
                        Spacer(Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = SolaceColors.Card,
                                border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
                                modifier = Modifier.clickable {
                                    if (!isGenerating) onSendDoodle("Doodle a cozy little campfire under a starry sky!")
                                },
                            ) {
                                Text(
                                    text = "Doodle a campfire",
                                    color = accent,
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = SolaceColors.Card,
                                border = BorderStroke(1.dp, SolaceColors.Border),
                                modifier = Modifier.clickable {
                                    if (!isGenerating) onSendDoodle("Sketch a sleepy cat curled up in a sunbeam!")
                                },
                            ) {
                                Text(
                                    text = "Sketch a sleepy cat",
                                    color = SolaceColors.Text,
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                }
            }

            items(messages, key = { it.id }) { msg ->
                ChatBubble(
                    msg = msg,
                    personaName = persona.name,
                    accent = accent,
                    canSpeak = voiceStatus.ttsLoaded,
                    vaultLinked = vaultLinked,
                    rated = ratedMessages[msg.id],
                    onSpeak = onSpeakMessage,
                    onRate = { landed -> onRateMessage(msg.id, landed, msg.text) },
                    onPinMemory = onPinMemory,
                    onZoomDoodle = { title, bmp -> lightboxDoodle = title to bmp },
                    onSaveDoodleGallery = onSaveDoodleGallery,
                    onSaveDoodleVault = onSaveDoodleVault,
                    onInspectPainting = onInspectPainting,
                )
            }

            if (webLookupLabel != null) {
                item(key = "web_lookup") {
                    Card(
                        modifier = Modifier.fillMaxWidth().widthIn(max = 320.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF0E1D24)),
                        border = BorderStroke(1.dp, SolaceColors.Cyan.copy(alpha = 0.65f)),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = SolaceColors.Cyan,
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = webLookupLabel,
                                color = SolaceColors.Cyan,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                            )
                        }
                    }
                }
            }

            if (paintingStage != null) {
                item(key = "painting_progress") {
                    Card(
                        modifier = Modifier.fillMaxWidth().widthIn(max = 332.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF1A1426)),
                        border = BorderStroke(1.dp, Color(0xFFA78BFA).copy(alpha = 0.7f)),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = Color(0xFFA78BFA),
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = "${persona.name}'s Paint Easel",
                                    color = Color(0xFFA78BFA),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                )
                                Text(
                                    text = paintingStage,
                                    color = SolaceColors.Text,
                                    fontSize = 11.sp,
                                )
                            }
                        }
                    }
                }
            }

            if (streamingText != null) {
                item(key = "streaming") {
                    ChatBubble(
                        msg = ChatMessage(
                            id = -1L,
                            personaId = persona.id,
                            role = "assistant",
                            text = streamingText.ifEmpty { "..." },
                            sources = streamingSources,
                        ),
                        personaName = persona.name,
                        accent = accent,
                        isStreaming = true,
                        canSpeak = false,
                        vaultLinked = vaultLinked,
                        onSpeak = {},
                        onPinMemory = {},
                    )
                }
            }
        }

        // Live Voice Activity Strip (Listening mic bar OR Speaking indicator)
        if (voiceStatus.isListening) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF281014))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Listening (Whisper)...", color = SolaceColors.Crimson, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Spacer(Modifier.width(10.dp))
                LinearProgressIndicator(
                    progress = { micLevel.coerceIn(0.05f, 1f) },
                    modifier = Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)),
                    color = SolaceColors.Emerald,
                    trackColor = SolaceColors.Bg,
                )
                Spacer(Modifier.width(8.dp))
                Text("Tap Done to send", color = SolaceColors.Muted, fontSize = 10.sp)
            }
        } else if (voiceStatus.isSpeaking) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SolaceColors.CardHi)
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${persona.name} is speaking...", color = accent, fontWeight = FontWeight.Bold, fontSize = 11.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = onStopSpeaking) {
                    Text("Stop Voice", color = SolaceColors.Crimson, fontSize = 11.sp)
                }
            }
        }

        // Attached photo preview strip
        if (!pendingImagePath.isNullOrBlank()) {
            val bmp by produceState<Bitmap?>(initialValue = null, pendingImagePath) {
                value = withContext(Dispatchers.IO) { ImageUtils.decodeThumbnail(pendingImagePath, 240) }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SolaceColors.Card)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (bmp != null) {
                    Image(
                        bitmap = bmp!!.asImageBitmap(),
                        contentDescription = "Attached photo",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .border(1.dp, accent, RoundedCornerShape(6.dp)),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text("Photo attached for Vision", color = accent, fontSize = 12.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = onClearPendingImage) {
                    Text("Remove", color = SolaceColors.Crimson, fontSize = 11.sp)
                }
            }
        }

        // Web / Doodle / Paint mode armed banner (one-shot for next prompt)
        if (doodleMode || paintMode || webMode) {
            val bannerBg = when {
                webMode -> Color(0xFF0E1D24)
                paintMode -> Color(0xFF1D152B)
                else -> Color(0xFF241C0D)
            }
            val bannerAccent = when {
                webMode -> SolaceColors.Cyan
                paintMode -> Color(0xFFA78BFA)
                else -> SolaceColors.Amber
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(bannerBg)
                    .padding(horizontal = 12.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = when {
                        webMode -> "Web Search ON — next prompt checks live Wikipedia, News & HN"
                        paintMode -> "Paint Mode ON — next prompt asks ${persona.name} to paint (512x512 offline)"
                        else -> "Doodle Mode ON — next prompt asks ${persona.name} to sketch"
                    },
                    color = bannerAccent,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "Off",
                    color = SolaceColors.Muted,
                    fontSize = 11.sp,
                    modifier = Modifier
                        .clickable {
                            when {
                                webMode -> onCancelWebMode()
                                paintMode -> onCancelPaintMode()
                                else -> onCancelDoodleMode()
                            }
                        }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }

        // Composer bar
        val modeAccent = when {
            webMode -> SolaceColors.Cyan
            paintMode -> Color(0xFFA78BFA)
            doodleMode -> SolaceColors.Amber
            else -> accent
        }
        Surface(
            color = SolaceColors.Card,
            border = BorderStroke(1.dp, if (doodleMode || paintMode || webMode) modeAccent.copy(alpha = 0.7f) else SolaceColors.Border),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = onTakePhoto,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                    border = BorderStroke(1.dp, SolaceColors.Border),
                    modifier = Modifier.height(40.dp),
                ) {
                    Text("Cam", color = SolaceColors.Cyan, fontSize = 10.sp)
                }
                Spacer(Modifier.width(3.dp))
                OutlinedButton(
                    onClick = onPickPhoto,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                    border = BorderStroke(1.dp, SolaceColors.Border),
                    modifier = Modifier.height(40.dp),
                ) {
                    Text("Img", color = SolaceColors.Cyan, fontSize = 10.sp)
                }
                Spacer(Modifier.width(3.dp))
                Button(
                    onClick = onMicClick,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (voiceStatus.isListening) SolaceColors.Crimson else SolaceColors.CardHi
                    ),
                    border = BorderStroke(1.dp, if (voiceStatus.isListening) SolaceColors.Crimson else SolaceColors.Emerald),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier.height(40.dp),
                ) {
                    Text(
                        text = if (voiceStatus.isListening) "Done" else "Mic",
                        color = if (voiceStatus.isListening) SolaceColors.Bg else SolaceColors.Emerald,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp,
                    )
                }
                Spacer(Modifier.width(5.dp))
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = {
                        Text(
                            text = when {
                                webMode -> "Ask ${persona.name} (live web)..."
                                paintMode -> "What should ${persona.name} paint?"
                                doodleMode -> "What should ${persona.name} doodle?"
                                else -> "Message ${persona.name}..."
                            },
                            color = if (doodleMode || paintMode || webMode) modeAccent.copy(alpha = 0.85f) else SolaceColors.Muted,
                            fontSize = 12.sp,
                        )
                    },
                    modifier = Modifier.weight(1f),
                    maxLines = 4,
                    colors = solaceFieldColors(modeAccent),
                )
                Spacer(Modifier.width(5.dp))
                if (isGenerating) {
                    Button(
                        onClick = onStop,
                        colors = ButtonDefaults.buttonColors(containerColor = SolaceColors.Crimson),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        modifier = Modifier.height(44.dp),
                    ) {
                        Text("Stop", color = SolaceColors.Bg, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                } else {
                    Button(
                        onClick = {
                            val txt = inputText.trim()
                            if (txt.isNotEmpty() || !pendingImagePath.isNullOrBlank()) {
                                inputText = ""
                                onSend(txt)
                            }
                        },
                        enabled = (inputText.isNotBlank() || !pendingImagePath.isNullOrBlank()),
                        colors = ButtonDefaults.buttonColors(containerColor = modeAccent),
                        contentPadding = PaddingValues(horizontal = 14.dp),
                        modifier = Modifier.height(44.dp),
                    ) {
                        Text(
                            text = when {
                                webMode -> "Web"
                                paintMode -> "Paint"
                                doodleMode -> "Draw"
                                else -> "Send"
                            },
                            color = SolaceColors.Bg,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                        )
                    }
                }
            }
        }
    }

    val zoomed = lightboxDoodle
    if (zoomed != null) {
        val (zoomTitle, zoomBmp) = zoomed
        Dialog(
            onDismissRequest = { lightboxDoodle = null },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                shape = RoundedCornerShape(16.dp),
                color = SolaceColors.Card,
                border = BorderStroke(1.dp, accent.copy(alpha = 0.65f)),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = zoomTitle,
                            color = SolaceColors.Text,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { lightboxDoodle = null }) {
                            Text("Close", color = SolaceColors.Muted, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Image(
                        bitmap = zoomBmp.asImageBitmap(),
                        contentDescription = zoomTitle,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .border(1.dp, SolaceColors.Border, RoundedCornerShape(10.dp)),
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    ) {
                        OutlinedButton(
                            onClick = { onSaveDoodleGallery(zoomTitle, zoomBmp) },
                            border = BorderStroke(1.dp, SolaceColors.Cyan),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text("Save PNG", color = SolaceColors.Cyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        if (vaultLinked) {
                            Button(
                                onClick = { onSaveDoodleVault(zoomTitle, zoomBmp) },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFA78BFA)),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text("Save to Obsidian", color = SolaceColors.Bg, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatBubble(
    msg: ChatMessage,
    personaName: String,
    accent: Color,
    isStreaming: Boolean = false,
    canSpeak: Boolean = false,
    vaultLinked: Boolean = false,
    rated: Boolean? = null,
    onSpeak: (String) -> Unit = {},
    onRate: (Boolean) -> Unit = {},
    onPinMemory: (String) -> Unit,
    onZoomDoodle: (title: String, bitmap: Bitmap) -> Unit = { _, _ -> },
    onSaveDoodleGallery: (title: String, bitmap: Bitmap) -> Unit = { _, _ -> },
    onSaveDoodleVault: (title: String, bitmap: Bitmap) -> Unit = { _, _ -> },
    onInspectPainting: (String) -> Unit = {},
) {
    val isUser = msg.role == "user"
    val isSystem = msg.role == "system"
    val bg = when {
        isSystem -> Color(0xFF1F1316)
        isUser -> accent.copy(alpha = 0.16f)
        else -> SolaceColors.Card
    }
    val border = when {
        isSystem -> SolaceColors.Crimson.copy(alpha = 0.55f)
        isUser -> accent.copy(alpha = 0.55f)
        else -> SolaceColors.Border
    }

    val segments = remember(msg.text, isStreaming, isUser, isSystem) {
        if (!isUser && !isSystem) {
            DoodleParser.parseMessageSegments(msg.text, isStreaming = isStreaming)
        } else {
            emptyList()
        }
    }
    val hasDoodle = segments.any { it is MessageSegment.DoodlePart || it is MessageSegment.SketchingInProgress }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        Card(
            modifier = Modifier.widthIn(max = if (hasDoodle) 332.dp else 310.dp),
            colors = CardDefaults.cardColors(containerColor = bg),
            border = BorderStroke(1.dp, border),
            shape = RoundedCornerShape(12.dp),
        ) {
            Column(modifier = Modifier.padding(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (isUser) "You" else if (isSystem) "Engine" else personaName,
                        color = if (isUser) accent else if (isSystem) SolaceColors.Crimson else SolaceColors.Cyan,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    if (isStreaming) {
                        Spacer(Modifier.width(6.dp))
                        val statusWord = if (segments.any { it is MessageSegment.SketchingInProgress }) "sketching..." else "typing..."
                        Text(statusWord, color = SolaceColors.Muted, fontSize = 10.sp)
                    } else if (!isUser && !isSystem && msg.latencyMs > 0L) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = String.format(Locale.US, "%.1fs · %.1f tok/s", msg.latencyMs / 1000f, msg.tokPerSec),
                            color = SolaceColors.Muted,
                            fontSize = 9.sp,
                        )
                    }
                }
                if (!msg.imagePath.isNullOrBlank()) {
                    val bmp by produceState<Bitmap?>(initialValue = null, msg.imagePath) {
                        value = withContext(Dispatchers.IO) { ImageUtils.decodeThumbnail(msg.imagePath, if (isUser) 512 else 768) }
                    }
                    if (bmp != null) {
                        val artTitle = msg.text.lines().lastOrNull()?.substringBefore(" (")?.trim()?.take(40).orEmpty().ifEmpty { "Solace Painting" }
                        Spacer(Modifier.height(6.dp))
                        Image(
                            bitmap = bmp!!.asImageBitmap(),
                            contentDescription = if (isUser) "Shared photo" else artTitle,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .let { m -> if (isUser) m.height(160.dp) else m.aspectRatio(1f) }
                                .clip(RoundedCornerShape(8.dp))
                                .border(1.dp, if (isUser) SolaceColors.Border else Color(0xFFA78BFA).copy(alpha = 0.55f), RoundedCornerShape(8.dp))
                                .clickable { onZoomDoodle(artTitle, bmp!!) },
                        )
                        if (!isUser && !isSystem) {
                            Spacer(Modifier.height(5.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Show $personaName",
                                    color = SolaceColors.Emerald,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.clickable { onInspectPainting(msg.imagePath) },
                                )
                                Text(
                                    text = "Save PNG",
                                    color = SolaceColors.Cyan,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.clickable { onSaveDoodleGallery(artTitle, bmp!!) },
                                )
                                if (vaultLinked) {
                                    Text(
                                        text = "+ Obsidian",
                                        color = Color(0xFFA78BFA),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.clickable { onSaveDoodleVault(artTitle, bmp!!) },
                                    )
                                }
                            }
                        }
                    }
                }
                if (msg.text.isNotBlank()) {
                    if (!isUser && !isSystem && hasDoodle) {
                        for (seg in segments) {
                            when (seg) {
                                is MessageSegment.TextPart -> {
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = remember(seg.text, accent) { parseSolaceMarkdown(seg.text, accent) },
                                        color = SolaceColors.Text,
                                        fontSize = 13.sp,
                                        lineHeight = 19.sp,
                                    )
                                }
                                is MessageSegment.SketchingInProgress -> {
                                    Spacer(Modifier.height(6.dp))
                                    Surface(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(10.dp),
                                        color = Color(0xFF151924),
                                        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp,
                                                color = accent,
                                            )
                                            Spacer(Modifier.width(10.dp))
                                            Column {
                                                Text(
                                                    text = if (seg.title == "Sketching...") "$personaName is sketching..." else "Sketching: ${seg.title}",
                                                    color = accent,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 12.sp,
                                                )
                                                Text(
                                                    text = if (seg.shapeCount > 0) "${seg.shapeCount} strokes drawn..." else "Picking crayons...",
                                                    color = SolaceColors.Muted,
                                                    fontSize = 10.sp,
                                                )
                                            }
                                        }
                                    }
                                }
                                is MessageSegment.DoodlePart -> {
                                    Spacer(Modifier.height(6.dp))
                                    DoodleCard(
                                        title = seg.title,
                                        svgMarkup = seg.svgMarkup,
                                        accent = accent,
                                        vaultLinked = vaultLinked,
                                        onZoom = onZoomDoodle,
                                        onSaveGallery = onSaveDoodleGallery,
                                        onSaveVault = onSaveDoodleVault,
                                    )
                                }
                            }
                        }
                    } else {
                        Spacer(Modifier.height(4.dp))
                        if (!isUser && !isSystem) {
                            Text(
                                text = remember(msg.text, accent) { parseSolaceMarkdown(msg.text, accent) },
                                color = SolaceColors.Text,
                                fontSize = 13.sp,
                                lineHeight = 19.sp,
                            )
                        } else {
                            Text(
                                text = msg.text,
                                color = SolaceColors.Text,
                                fontSize = 13.sp,
                                lineHeight = 19.sp,
                            )
                        }
                    }
                }
                // Source Attribution Chips (Vault / Offline Wiki / Live Web)
                val sourceList = remember(msg.sources) {
                    msg.sources?.split("|")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
                }
                if (!isUser && !isSystem && sourceList.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        for (tag in sourceList) {
                            val chipCol = when {
                                tag.startsWith("Web:", ignoreCase = true) -> SolaceColors.Cyan
                                tag.startsWith("Wiki:", ignoreCase = true) -> SolaceColors.Emerald
                                else -> Color(0xFFA78BFA)
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = chipCol.copy(alpha = 0.12f),
                                border = BorderStroke(0.75.dp, chipCol.copy(alpha = 0.45f)),
                            ) {
                                Text(
                                    text = tag,
                                    color = chipCol,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                }
                if (!isStreaming && !isSystem && msg.text.length >= 6) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 5.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!isUser) {
                            Text(
                                text = if (rated == true) "Landed!" else "Landed",
                                color = if (rated == true) SolaceColors.Emerald else SolaceColors.Muted,
                                fontSize = 10.sp,
                                fontWeight = if (rated == true) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier.clickable { onRate(true) },
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = if (rated == false) "Missed!" else "Missed",
                                color = if (rated == false) SolaceColors.Crimson else SolaceColors.Muted,
                                fontSize = 10.sp,
                                fontWeight = if (rated == false) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier.clickable { onRate(false) },
                            )
                            Spacer(Modifier.width(10.dp))
                        }
                        if (!isUser && canSpeak) {
                            Text(
                                text = "Play",
                                color = SolaceColors.Cyan,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable { onSpeak(msg.text) },
                            )
                            Spacer(Modifier.width(10.dp))
                        }
                        Text(
                            text = "+ Memory",
                            color = SolaceColors.Muted,
                            fontSize = 10.sp,
                            modifier = Modifier.clickable { onPinMemory(msg.text.take(240)) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DoodleCard(
    title: String,
    svgMarkup: String,
    accent: Color,
    vaultLinked: Boolean,
    onZoom: (title: String, bitmap: Bitmap) -> Unit,
    onSaveGallery: (title: String, bitmap: Bitmap) -> Unit,
    onSaveVault: (title: String, bitmap: Bitmap) -> Unit,
) {
    val renderResult by produceState<Result<Bitmap>?>(initialValue = null, svgMarkup) {
        value = DoodleRenderer.renderSvgToBitmap(svgMarkup, targetWidthPx = 800)
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = Color(0xFF141822),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Sketchbook · $title",
                    color = accent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(6.dp))
            when (val res = renderResult) {
                null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(170.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFFFAF6EE)),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = accent)
                    }
                }
                else -> {
                    val bmp = res.getOrNull()
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = title,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .border(1.dp, SolaceColors.Border, RoundedCornerShape(8.dp))
                                .clickable { onZoom(title, bmp) },
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Zoom",
                                color = SolaceColors.Muted,
                                fontSize = 10.sp,
                                modifier = Modifier.clickable { onZoom(title, bmp) },
                            )
                            Text(
                                text = "Save PNG",
                                color = SolaceColors.Cyan,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable { onSaveGallery(title, bmp) },
                            )
                            if (vaultLinked) {
                                Text(
                                    text = "+ Obsidian",
                                    color = Color(0xFFA78BFA),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.clickable { onSaveVault(title, bmp) },
                                )
                            }
                        }
                    } else {
                        Text(
                            text = "Couldn't render that rough sketch (${res.exceptionOrNull()?.message?.take(60) ?: "SVG syntax"}). Ask her to redraw it!",
                            color = SolaceColors.Amber,
                            fontSize = 11.sp,
                        )
                    }
                }
            }
        }
    }
}

// =========================================================================
// 2. PERSONA STUDIO SCREEN
// =========================================================================
@Composable
fun PersonaStudioScreen(
    personas: List<Persona>,
    activePersonaId: Long,
    ttsLoaded: Boolean,
    onSelectPersona: (Persona) -> Unit,
    onSavePersona: (Persona) -> Unit,
    onDeletePersona: (Long) -> Unit,
    onPreviewVoice: (voiceId: String, personaName: String) -> Unit,
) {
    var editing by remember { mutableStateOf<Persona?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Persona Studio", color = SolaceColors.Text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text("Craft personalities, system prompts & sampling temperature.", color = SolaceColors.Muted, fontSize = 11.sp)
            }
            Button(
                onClick = {
                    editing = Persona(
                        id = 0L,
                        name = "",
                        tagline = "",
                        systemPrompt = "You are a warm, witty, private on-device AI companion.",
                        temperature = 0.8f,
                        topK = 40,
                        accentHex = "#34D399",
                        voiceId = "af_heart",
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = SolaceColors.Emerald),
            ) {
                Text("+ New", color = SolaceColors.Bg, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
        }

        if (editing != null) {
            PersonaEditorCard(
                initial = editing!!,
                ttsLoaded = ttsLoaded,
                onPreviewVoice = onPreviewVoice,
                onSave = { saved ->
                    onSavePersona(saved)
                    editing = null
                },
                onCancel = { editing = null },
            )
        }

        for (p in personas) {
            val isActive = p.id == activePersonaId
            val accent = parseHexColor(p.accentHex)
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelectPersona(p) },
                colors = CardDefaults.cardColors(containerColor = if (isActive) SolaceColors.CardHi else SolaceColors.Card),
                border = BorderStroke(if (isActive) 1.5.dp else 1.dp, if (isActive) accent else SolaceColors.Border),
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(accent.copy(alpha = 0.2f))
                                .border(1.dp, accent, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(p.name.take(1).uppercase(), color = accent, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(p.name, color = SolaceColors.Text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                if (isActive) {
                                    Spacer(Modifier.width(8.dp))
                                    Text("ACTIVE", color = accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            Text(p.tagline, color = SolaceColors.Muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        TextButton(onClick = { editing = p }) {
                            Text("Edit", color = SolaceColors.Cyan, fontSize = 12.sp)
                        }
                        if (personas.size > 1) {
                            TextButton(onClick = { onDeletePersona(p.id) }) {
                                Text("Del", color = SolaceColors.Crimson, fontSize = 12.sp)
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = p.systemPrompt,
                        color = SolaceColors.Text.copy(alpha = 0.78f),
                        fontSize = 11.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(6.dp))
                    val vMeta = VoiceEngine.KOKORO_VOICES.firstOrNull { it.id == p.voiceId }
                        ?: VoiceEngine.KOKORO_VOICES.first()
                    Text(
                        text = String.format(Locale.US, "Temp %.2f · TopK %d · Voice: %s", p.temperature, p.topK, vMeta.label),
                        color = SolaceColors.Muted,
                        fontSize = 10.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun PersonaEditorCard(
    initial: Persona,
    ttsLoaded: Boolean,
    onPreviewVoice: (voiceId: String, personaName: String) -> Unit,
    onSave: (Persona) -> Unit,
    onCancel: () -> Unit,
) {
    var name by remember(initial.id) { mutableStateOf(initial.name) }
    var tagline by remember(initial.id) { mutableStateOf(initial.tagline) }
    var prompt by remember(initial.id) { mutableStateOf(initial.systemPrompt) }
    var temp by remember(initial.id) { mutableFloatStateOf(initial.temperature) }
    var accentHex by remember(initial.id) { mutableStateOf(initial.accentHex) }
    var voiceId by remember(initial.id) { mutableStateOf(if (initial.voiceId == "af_heart") "af_bella" else initial.voiceId) }
    val accent = parseHexColor(accentHex)

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = SolaceColors.CardHi),
        border = BorderStroke(1.5.dp, accent),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = if (initial.id == 0L) "Create New Persona" else "Edit ${initial.name}",
                color = accent,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
            )
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = solaceFieldColors(accent),
            )
            OutlinedTextField(
                value = tagline,
                onValueChange = { tagline = it },
                label = { Text("Tagline") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = solaceFieldColors(accent),
            )
            OutlinedTextField(
                value = prompt,
                onValueChange = { prompt = it },
                label = { Text("System Prompt / Personality") },
                minLines = 3,
                maxLines = 6,
                modifier = Modifier.fillMaxWidth(),
                colors = solaceFieldColors(accent),
            )
            Text(
                text = String.format(Locale.US, "Creativity (Temperature): %.2f", temp),
                color = SolaceColors.Text,
                fontSize = 12.sp,
            )
            Slider(
                value = temp,
                onValueChange = { temp = it },
                valueRange = 0.1f..1.2f,
                colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Accent:", color = SolaceColors.Muted, fontSize = 12.sp)
                for (hex in SolaceDatabase.ACCENT_SWATCHES) {
                    val sw = parseHexColor(hex)
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(sw)
                            .border(
                                width = if (hex == accentHex) 2.5.dp else 1.dp,
                                color = if (hex == accentHex) Color.White else SolaceColors.Border,
                                shape = CircleShape,
                            )
                            .clickable { accentHex = hex }
                    )
                }
            }
            // Kokoro-82M Neural Voice Selector
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Kokoro Voice:", color = SolaceColors.Text, fontSize = 12.sp, modifier = Modifier.weight(1f))
                OutlinedButton(
                    onClick = { onPreviewVoice(voiceId, name.ifBlank { "Solace" }) },
                    enabled = ttsLoaded,
                    border = BorderStroke(1.dp, if (ttsLoaded) accent else SolaceColors.Border),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                ) {
                    Text(if (ttsLoaded) "Preview Voice" else "Download Kokoro in Models", color = if (ttsLoaded) accent else SolaceColors.Muted, fontSize = 10.sp)
                }
            }
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (v in VoiceEngine.KOKORO_VOICES) {
                    val sel = v.id == voiceId
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (sel) accent.copy(alpha = 0.22f) else SolaceColors.Bg,
                        border = BorderStroke(1.dp, if (sel) accent else SolaceColors.Border),
                        modifier = Modifier.clickable { voiceId = v.id },
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)) {
                            Text(v.label, color = if (sel) accent else SolaceColors.Text, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Text(v.style, color = SolaceColors.Muted, fontSize = 9.sp)
                        }
                    }
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onCancel) {
                    Text("Cancel", color = SolaceColors.Muted)
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = {
                        onSave(
                            initial.copy(
                                name = name.trim().ifEmpty { "Solace" },
                                tagline = tagline.trim().ifEmpty { "On-device companion" },
                                systemPrompt = prompt.trim().ifEmpty { initial.systemPrompt },
                                temperature = temp,
                                accentHex = accentHex,
                                voiceId = voiceId,
                            )
                        )
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = accent),
                ) {
                    Text("Save Persona", color = SolaceColors.Bg, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

// =========================================================================
// 3. MEMORY VAULT SCREEN (Live Obsidian Vault Bridge + Core Facts)
// =========================================================================
@Composable
fun MemoryVaultScreen(
    memories: List<MemoryFact>,
    vaultStatus: VaultStatus,
    activePlaybook: String,
    proposedPlaybook: String?,
    feedbackCountLanded: Int,
    feedbackCountMissed: Int,
    isDistilling: Boolean,
    isReflecting: Boolean,
    canDistill: Boolean,
    canReflect: Boolean,
    onLinkObsidianVault: () -> Unit,
    onReindexVault: () -> Unit,
    onUnlinkVault: () -> Unit,
    onDistillChatToVault: () -> Unit,
    onReflectAndGrow: () -> Unit,
    onApprovePlaybook: (String) -> Unit,
    onRejectPlaybook: () -> Unit,
    onSearchVaultHybrid: suspend (String) -> List<VaultRecallHit>,
    embedderStatus: EmbedderStatus,
    onAddMemory: (category: String, content: String) -> Unit,
    onTogglePin: (MemoryFact) -> Unit,
    onDeleteMemory: (Long) -> Unit,
    onExportMarkdown: () -> Unit,
) {
    var selectedCat by remember { mutableStateOf(SolaceDatabase.MEMORY_CATEGORIES.first()) }
    var draft by remember { mutableStateOf("") }
    var testQuery by remember { mutableStateOf("") }
    var testHits by remember { mutableStateOf<List<VaultRecallHit>>(emptyList()) }

    LaunchedEffect(testQuery, vaultStatus.lastIndexedAt, embedderStatus.loaded) {
        testHits = if (vaultStatus.linked && testQuery.trim().length >= 2) {
            onSearchVaultHybrid(testQuery)
        } else {
            emptyList()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Memory Vault", color = SolaceColors.Text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text("Infinite long-term recall via Obsidian + pinned core facts.", color = SolaceColors.Muted, fontSize = 11.sp)
            }
            OutlinedButton(
                onClick = onExportMarkdown,
                border = BorderStroke(1.dp, SolaceColors.Cyan),
            ) {
                Text("Export .md", color = SolaceColors.Cyan, fontSize = 11.sp)
            }
        }

        // Live Obsidian Vault Bridge Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = if (vaultStatus.linked) SolaceColors.CardHi else SolaceColors.Card),
            border = BorderStroke(1.dp, if (vaultStatus.linked) Color(0xFFA78BFA) else SolaceColors.Border),
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (vaultStatus.linked) "Obsidian Vault: ${vaultStatus.vaultName}" else "Obsidian Vault (Long-Term Memory)",
                        color = Color(0xFFA78BFA),
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        modifier = Modifier.weight(1f),
                    )
                    if (vaultStatus.linked) {
                        Text("LIVE", color = SolaceColors.Emerald, fontWeight = FontWeight.Bold, fontSize = 10.sp)
                    }
                }
                if (!vaultStatus.linked) {
                    Text(
                        text = "Link your Obsidian folder once. Solace automatically recalls relevant notes on every message (bypassing the 8K context limit) and journals chat takeaways to Solace/Journal/.",
                        color = SolaceColors.Muted,
                        fontSize = 11.sp,
                    )
                    Button(
                        onClick = onLinkObsidianVault,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFA78BFA)),
                    ) {
                        Text("Link Obsidian Vault Folder", color = SolaceColors.Bg, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                } else {
                    val semSummary = if (embedderStatus.loaded) {
                        " · ${vaultStatus.semanticChunks} semantic (${embedderStatus.activeBackend})"
                    } else {
                        " · BM25 keyword mode (add EmbeddingGemma in Models for Semantic)"
                    }
                    Text(
                        text = "${vaultStatus.noteCount} notes · ${vaultStatus.chunkCount} chunks$semSummary",
                        color = SolaceColors.Text.copy(alpha = 0.85f),
                        fontSize = 11.sp,
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = onDistillChatToVault,
                            enabled = canDistill && !isDistilling,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFA78BFA)),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = if (isDistilling) "Distilling..." else "Distill Chat -> Journal",
                                color = SolaceColors.Bg,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                            )
                        }
                        OutlinedButton(
                            onClick = onReindexVault,
                            border = BorderStroke(1.dp, SolaceColors.Cyan),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text("Re-index", color = SolaceColors.Cyan, fontSize = 11.sp)
                        }
                        TextButton(onClick = onLinkObsidianVault) {
                            Text("Change", color = SolaceColors.Muted, fontSize = 11.sp)
                        }
                        TextButton(onClick = onUnlinkVault) {
                            Text("Unlink", color = SolaceColors.Crimson, fontSize = 11.sp)
                        }
                    }

                    // Instant Recall Test Bar
                    OutlinedTextField(
                        value = testQuery,
                        onValueChange = { testQuery = it },
                        placeholder = { Text("Test live recall (type a topic from your vault)...", color = SolaceColors.Muted, fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        colors = solaceFieldColors(Color(0xFFA78BFA)),
                    )
                    for (hit in testHits) {
                        Surface(
                            color = SolaceColors.Bg,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, SolaceColors.Border),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "${hit.notePath}  ·  ${hit.heading}",
                                        color = Color(0xFFA78BFA),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.weight(1f),
                                    )
                                    val mCol = when (hit.mode) {
                                        "Hybrid" -> SolaceColors.Emerald
                                        "Semantic" -> SolaceColors.Cyan
                                        else -> SolaceColors.Muted
                                    }
                                    Text(
                                        text = "[${hit.mode}]",
                                        color = mCol,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                                Text(
                                    text = hit.snippet,
                                    color = SolaceColors.Text.copy(alpha = 0.85f),
                                    fontSize = 11.sp,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                if (!vaultStatus.error.isNullOrBlank()) {
                    Text(vaultStatus.error, color = SolaceColors.Crimson, fontSize = 11.sp)
                }
            }
        }

        // Recursive Self-Improvement Card (Loops 1 + 2: Feedback -> Sleep Cycle -> Approved Playbook)
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = SolaceColors.Card),
            border = BorderStroke(1.dp, if (proposedPlaybook != null) SolaceColors.Amber else SolaceColors.Emerald.copy(alpha = 0.55f)),
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Recursive Growth (Sleep Cycle)", color = SolaceColors.Emerald, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(
                            text = "$feedbackCountLanded Landed · $feedbackCountMissed Missed signals logged",
                            color = SolaceColors.Muted,
                            fontSize = 11.sp,
                        )
                    }
                    Button(
                        onClick = onReflectAndGrow,
                        enabled = canReflect && !isReflecting,
                        colors = ButtonDefaults.buttonColors(containerColor = SolaceColors.Emerald),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = if (isReflecting) "Reflecting..." else "Reflect & Grow",
                            color = SolaceColors.Bg,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                        )
                    }
                }

                if (proposedPlaybook != null) {
                    var editableProposal by remember(proposedPlaybook) { mutableStateOf(proposedPlaybook) }
                    Text(
                        text = "Proposed Evolution for Solace/Playbook.md (edit freely or approve):",
                        color = SolaceColors.Amber,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    OutlinedTextField(
                        value = editableProposal,
                        onValueChange = { editableProposal = it },
                        minLines = 4,
                        maxLines = 9,
                        modifier = Modifier.fillMaxWidth(),
                        colors = solaceFieldColors(SolaceColors.Amber),
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onRejectPlaybook) {
                            Text("Reject", color = SolaceColors.Crimson, fontSize = 12.sp)
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = { onApprovePlaybook(editableProposal) },
                            colors = ButtonDefaults.buttonColors(containerColor = SolaceColors.Emerald),
                        ) {
                            Text("Approve Evolution", color = SolaceColors.Bg, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                } else if (activePlaybook.isNotBlank()) {
                    Text("Active Self-Playbook (Solace/Playbook.md):", color = SolaceColors.Cyan, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Text(
                        text = activePlaybook,
                        color = SolaceColors.Text.copy(alpha = 0.85f),
                        fontSize = 11.sp,
                        maxLines = 8,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Text(
                        text = "Tap Landed / Missed on Solace's replies, then tap 'Reflect & Grow' so she critiques her own style and proposes smarter rules for your approval.",
                        color = SolaceColors.Muted,
                        fontSize = 11.sp,
                    )
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = SolaceColors.Card),
            border = BorderStroke(1.dp, SolaceColors.Border),
        ) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (cat in SolaceDatabase.MEMORY_CATEGORIES) {
                        val sel = cat == selectedCat
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (sel) SolaceColors.Emerald.copy(alpha = 0.2f) else SolaceColors.Bg,
                            border = BorderStroke(1.dp, if (sel) SolaceColors.Emerald else SolaceColors.Border),
                            modifier = Modifier.clickable { selectedCat = cat },
                        ) {
                            Text(
                                text = cat,
                                color = if (sel) SolaceColors.Emerald else SolaceColors.Muted,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        placeholder = { Text("Add a memory (e.g. Loves Massive Attack & Amon Tobin)", color = SolaceColors.Muted, fontSize = 12.sp) },
                        modifier = Modifier.weight(1f),
                        maxLines = 3,
                        colors = solaceFieldColors(SolaceColors.Emerald),
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            if (draft.isNotBlank()) {
                                onAddMemory(selectedCat, draft.trim())
                                draft = ""
                            }
                        },
                        enabled = draft.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = SolaceColors.Emerald),
                    ) {
                        Text("Save", color = SolaceColors.Bg, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
            }
        }

        if (memories.isEmpty()) {
            Text(
                text = "No memories saved yet. Add preferences, projects, or tap '+ Memory' on any chat message.",
                color = SolaceColors.Muted,
                fontSize = 12.sp,
                modifier = Modifier.padding(8.dp),
            )
        } else {
            for (m in memories) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = SolaceColors.Card),
                    border = BorderStroke(1.dp, if (m.pinned) SolaceColors.Emerald.copy(alpha = 0.55f) else SolaceColors.Border),
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "[${m.category}]" + if (m.pinned) " · ACTIVE IN CONTEXT" else " · archived",
                                color = if (m.pinned) SolaceColors.Emerald else SolaceColors.Muted,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(m.content, color = SolaceColors.Text, fontSize = 13.sp)
                        }
                        TextButton(onClick = { onTogglePin(m) }) {
                            Text(if (m.pinned) "Unpin" else "Pin", color = SolaceColors.Cyan, fontSize = 11.sp)
                        }
                        TextButton(onClick = { onDeleteMemory(m.id) }) {
                            Text("Del", color = SolaceColors.Crimson, fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }
}

// =========================================================================
// 4. MODEL HUB SCREEN (Pixel 10 Pro RAM Guard + LiteRT-LM Loader + Downloader)
// =========================================================================
@Composable
fun ModelHubScreen(
    ramInfo: DeviceRamInfo,
    engineStatus: EngineStatus,
    voiceStatus: VoiceStatus,
    embedderStatus: EmbedderStatus,
    installedEmbedFileNames: Set<String>,
    installedPaintFileNames: Set<String>,
    knowledgePacks: List<KnowledgePackInfo>,
    knowledgeAdbHint: String,
    kokoroInstalled: Boolean,
    whisperInstalled: Boolean,
    preferredBackend: PreferredBackend,
    installedModels: List<InstalledModel>,
    adbHint: String,
    downloadLabel: String?,
    downloadProgress: Float?,
    downloadDetail: String?,
    hfToken: String,
    onHfTokenChange: (String) -> Unit,
    onBackendChange: (PreferredBackend) -> Unit,
    onLoadModel: (InstalledModel) -> Unit,
    onUnloadModel: () -> Unit,
    onDeleteModel: (InstalledModel) -> Unit,
    onImportLocalModel: () -> Unit,
    onDownloadCatalog: (CatalogModel) -> Unit,
    onDownloadEmbedModel: (EmbedModelSpec) -> Unit,
    onLoadEmbedModel: (EmbedModelSpec) -> Unit,
    onUnloadEmbedModel: () -> Unit,
    onDeleteEmbedModel: (EmbedModelSpec) -> Unit,
    onDownloadPaintModel: (PaintModelSpec) -> Unit,
    onDeletePaintModel: (PaintModelSpec) -> Unit,
    onImportKnowledgePack: () -> Unit,
    onToggleKnowledgePack: (KnowledgePackInfo, Boolean) -> Unit,
    onDeleteKnowledgePack: (KnowledgePackInfo) -> Unit,
    onSearchKnowledgePreview: suspend (String) -> List<KnowledgeHit>,
    onDownloadVoicePack: (VoicePackSpec) -> Unit,
    onLoadVoicePack: (VoicePackSpec) -> Unit,
    onDeleteVoicePack: (VoicePackSpec) -> Unit,
    onTestKokoroVoice: () -> Unit,
    onCancelDownload: () -> Unit,
    onRefreshModels: () -> Unit,
) {
    val context = LocalContext.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Live RAM & Engine Telemetry Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = SolaceColors.Card),
            border = BorderStroke(1.dp, if (engineStatus.loaded) SolaceColors.Emerald else SolaceColors.Border),
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("On-Device Engine & RAM", color = SolaceColors.Text, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    if (engineStatus.loaded) {
                        OutlinedButton(
                            onClick = onUnloadModel,
                            border = BorderStroke(1.dp, SolaceColors.Crimson),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        ) {
                            Text("Unload", color = SolaceColors.Crimson, fontSize = 11.sp)
                        }
                    }
                }
                val usedFraction = if (ramInfo.totalMb > 0L) ((ramInfo.totalMb - ramInfo.availMb).toFloat() / ramInfo.totalMb.toFloat()).coerceIn(0f, 1f) else 0f
                LinearProgressIndicator(
                    progress = { usedFraction },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                    color = if (ramInfo.lowMemory) SolaceColors.Crimson else SolaceColors.Cyan,
                    trackColor = SolaceColors.Bg,
                )
                Text(
                    text = String.format(
                        Locale.US,
                        "RAM Free: %.1f GB / %.1f GB  ·  Engine: %s%s",
                        ramInfo.availMb / 1024.0,
                        ramInfo.totalMb / 1024.0,
                        if (engineStatus.loaded) "${engineStatus.activeBackend} (${engineStatus.modelName})" else "Idle",
                        if (engineStatus.visionEnabled) " · Vision ON" else "",
                    ),
                    color = SolaceColors.Muted,
                    fontSize = 11.sp,
                )
                if (!engineStatus.error.isNullOrBlank()) {
                    Text(engineStatus.error, color = SolaceColors.Crimson, fontSize = 11.sp)
                }

                // Backend selector chips
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (b in PreferredBackend.entries) {
                        val sel = b == preferredBackend
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (sel) SolaceColors.Cyan.copy(alpha = 0.2f) else SolaceColors.Bg,
                            border = BorderStroke(1.dp, if (sel) SolaceColors.Cyan else SolaceColors.Border),
                            modifier = Modifier.clickable { onBackendChange(b) },
                        ) {
                            Text(
                                text = b.name,
                                color = if (sel) SolaceColors.Cyan else SolaceColors.Muted,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
            }
        }

        // Active Download/Import Progress
        if (downloadLabel != null) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = SolaceColors.CardHi),
                border = BorderStroke(1.dp, SolaceColors.Cyan),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(downloadLabel, color = SolaceColors.Cyan, fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        TextButton(onClick = onCancelDownload) {
                            Text("Cancel", color = SolaceColors.Crimson, fontSize = 11.sp)
                        }
                    }
                    if (downloadProgress != null && downloadProgress >= 0f) {
                        LinearProgressIndicator(
                            progress = { downloadProgress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                            color = SolaceColors.Emerald,
                            trackColor = SolaceColors.Bg,
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                            color = SolaceColors.Emerald,
                            trackColor = SolaceColors.Bg,
                        )
                    }
                    if (!downloadDetail.isNullOrBlank()) {
                        Text(downloadDetail, color = SolaceColors.Muted, fontSize = 11.sp)
                    }
                }
            }
        }

        // Installed Local Models
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Installed Models (${installedModels.size})", color = SolaceColors.Text, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = onRefreshModels) {
                Text("Scan", color = SolaceColors.Cyan, fontSize = 11.sp)
            }
            Button(
                onClick = onImportLocalModel,
                colors = ButtonDefaults.buttonColors(containerColor = SolaceColors.Emerald),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Text("Import .litertlm", color = SolaceColors.Bg, fontWeight = FontWeight.Bold, fontSize = 11.sp)
            }
        }

        if (installedModels.isEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = SolaceColors.Card),
                border = BorderStroke(1.dp, SolaceColors.Border),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("No .litertlm model packs found yet.", color = SolaceColors.Text, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text("Download one below, tap 'Import .litertlm', or push straight from PC via USB:", color = SolaceColors.Muted, fontSize = 11.sp)
                    Text(adbHint, color = SolaceColors.Cyan, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                }
            }
        } else {
            for (m in installedModels) {
                val isLoaded = engineStatus.loaded && engineStatus.modelPath == m.file.absolutePath
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = if (isLoaded) SolaceColors.CardHi else SolaceColors.Card),
                    border = BorderStroke(1.dp, if (isLoaded) SolaceColors.Emerald else SolaceColors.Border),
                ) {
                    Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(m.name, color = SolaceColors.Text, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            Text(
                                text = "${formatBytes(m.sizeBytes)}" + if (m.supportsVision) " · Multimodal Vision" else " · Text",
                                color = if (m.supportsVision) SolaceColors.Emerald else SolaceColors.Muted,
                                fontSize = 10.sp,
                            )
                        }
                        if (isLoaded) {
                            Text("LOADED", color = SolaceColors.Emerald, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        } else {
                            Button(
                                onClick = { onLoadModel(m) },
                                enabled = !engineStatus.loading,
                                colors = ButtonDefaults.buttonColors(containerColor = SolaceColors.Cyan),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            ) {
                                Text("Load", color = SolaceColors.Bg, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                            }
                        }
                        Spacer(Modifier.width(4.dp))
                        TextButton(onClick = { onDeleteModel(m) }) {
                            Text("Del", color = SolaceColors.Crimson, fontSize = 11.sp)
                        }
                    }
                }
            }
        }

        // Curated Pixel 10 Pro Catalog
        Text("Pixel 10 Pro Recommended Packs", color = SolaceColors.Text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        OutlinedTextField(
            value = hfToken,
            onValueChange = onHfTokenChange,
            label = { Text("Optional Hugging Face Read Token (only for gated repos)", fontSize = 11.sp) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            colors = solaceFieldColors(SolaceColors.Cyan),
        )

        for (cat in ModelManager.CATALOG) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = SolaceColors.Card),
                border = BorderStroke(1.dp, if (cat.recommendedForPixel10Pro) SolaceColors.Cyan.copy(alpha = 0.45f) else SolaceColors.Border),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(cat.title, color = SolaceColors.Text, fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text(cat.approxSizeGb, color = SolaceColors.Amber, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    Text(cat.subtitle, color = SolaceColors.Muted, fontSize = 11.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                        Button(
                            onClick = { onDownloadCatalog(cat) },
                            enabled = downloadLabel == null,
                            colors = ButtonDefaults.buttonColors(containerColor = SolaceColors.Emerald),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        ) {
                            Text("Download", color = SolaceColors.Bg, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        }
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(cat.huggingFaceRepo)))
                                }
                            },
                            border = BorderStroke(1.dp, SolaceColors.Border),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text("Hugging Face", color = SolaceColors.Cyan, fontSize = 11.sp)
                        }
                    }
                }
            }
        }

        // Loop 3: Semantic Recall Embedding Packs (EmbeddingGemma 270M)
        Text("Semantic Memory Engine (Loop 3 · EmbeddingGemma)", color = SolaceColors.Text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        for (em in ModelManager.EMBED_MODELS) {
            val installed = em.fileName in installedEmbedFileNames
            val loaded = embedderStatus.loaded && embedderStatus.modelName == em.fileName
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = if (loaded) SolaceColors.CardHi else SolaceColors.Card),
                border = BorderStroke(1.dp, if (loaded) Color(0xFFA78BFA) else SolaceColors.Border),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(em.title, color = SolaceColors.Text, fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text(
                            text = if (loaded) "ACTIVE (${embedderStatus.activeBackend})" else if (installed) "INSTALLED" else em.approxSize,
                            color = if (loaded) Color(0xFFA78BFA) else SolaceColors.Amber,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Text(em.subtitle, color = SolaceColors.Muted, fontSize = 11.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                        if (!installed) {
                            Button(
                                onClick = { onDownloadEmbedModel(em) },
                                enabled = downloadLabel == null,
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFA78BFA)),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            ) {
                                Text("Download & Activate", color = SolaceColors.Bg, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                            }
                        } else {
                            if (!loaded) {
                                Button(
                                    onClick = { onLoadEmbedModel(em) },
                                    enabled = !embedderStatus.loading,
                                    colors = ButtonDefaults.buttonColors(containerColor = SolaceColors.Cyan),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                ) {
                                    Text("Load", color = SolaceColors.Bg, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                }
                            } else {
                                OutlinedButton(
                                    onClick = onUnloadEmbedModel,
                                    border = BorderStroke(1.dp, SolaceColors.Crimson),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Text("Unload", color = SolaceColors.Crimson, fontSize = 11.sp)
                                }
                            }
                            TextButton(onClick = { onDeleteEmbedModel(em) }) {
                                Text("Delete", color = SolaceColors.Crimson, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }

        // Offline Knowledge Packs (Compressed SQLite FTS5 — 0 MB extra RAM)
        var kbTestQuery by remember { mutableStateOf("") }
        val kbTestHits by produceState<List<KnowledgeHit>>(initialValue = emptyList(), kbTestQuery, knowledgePacks) {
            value = if (kbTestQuery.trim().length >= 2 && knowledgePacks.any { it.enabled }) {
                onSearchKnowledgePreview(kbTestQuery.trim())
            } else emptyList()
        }
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Offline Knowledge Packs (${knowledgePacks.size})",
                color = SolaceColors.Text,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(
                onClick = onImportKnowledgePack,
                border = BorderStroke(1.dp, SolaceColors.Cyan),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text("Import .db", color = SolaceColors.Cyan, fontWeight = FontWeight.Bold, fontSize = 11.sp)
            }
        }
        if (knowledgePacks.isEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = SolaceColors.Card),
                border = BorderStroke(1.dp, SolaceColors.Border),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("No offline knowledge packs installed yet.", color = SolaceColors.Text, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text("Drop compressed SQLite FTS5 .db packs (Wikipedia, Philosophy, Psychology, Geopolitics, Dev) for 0-RAM offline recall:", color = SolaceColors.Muted, fontSize = 11.sp)
                    Text(knowledgeAdbHint, color = SolaceColors.Cyan, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                }
            }
        } else {
            for (pack in knowledgePacks) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = if (pack.enabled) SolaceColors.CardHi else SolaceColors.Card),
                    border = BorderStroke(1.dp, if (pack.enabled) SolaceColors.Cyan else SolaceColors.Border),
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(pack.title, color = SolaceColors.Text, fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                            Text(
                                text = "${pack.articleCount} articles · ${formatBytes(pack.sizeBytes)}",
                                color = if (pack.enabled) SolaceColors.Cyan else SolaceColors.Muted,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Text(pack.domains, color = SolaceColors.Emerald, fontSize = 10.sp)
                        Text(pack.description, color = SolaceColors.Muted, fontSize = 11.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                            Button(
                                onClick = { onToggleKnowledgePack(pack, !pack.enabled) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (pack.enabled) SolaceColors.Cyan else SolaceColors.Bg
                                ),
                                border = if (!pack.enabled) BorderStroke(1.dp, SolaceColors.Border) else null,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    text = if (pack.enabled) "Active" else "Enable",
                                    color = if (pack.enabled) SolaceColors.Bg else SolaceColors.Muted,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp,
                                )
                            }
                            TextButton(onClick = { onDeleteKnowledgePack(pack) }) {
                                Text("Delete", color = SolaceColors.Crimson, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
            OutlinedTextField(
                value = kbTestQuery,
                onValueChange = { kbTestQuery = it },
                placeholder = { Text("Test instant offline FTS5 search (e.g. Stoicism, Taiwan, AI documentary)...", color = SolaceColors.Muted, fontSize = 11.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = solaceFieldColors(SolaceColors.Cyan),
            )
            for (hit in kbTestHits) {
                Surface(
                    color = SolaceColors.Bg,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, SolaceColors.Border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(8.dp)) {
                        val yr = if (hit.year > 0) " · ${hit.year}" else ""
                        Text("${hit.title} (${hit.domain}$yr)", color = SolaceColors.Cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text(hit.summary, color = SolaceColors.Text.copy(alpha = 0.85f), fontSize = 11.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }

        // Phase 3: On-Device Paint Easel (Offline Stable Diffusion GGUF via llmedge)
        Text("On-Device Paint Easel (Offline Stable Diffusion)", color = SolaceColors.Text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        for (pm in ModelManager.PAINT_MODELS) {
            val installed = pm.fileName in installedPaintFileNames
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = if (installed) SolaceColors.CardHi else SolaceColors.Card),
                border = BorderStroke(1.dp, if (installed) Color(0xFFA78BFA) else if (pm.recommended) Color(0xFFA78BFA).copy(alpha = 0.45f) else SolaceColors.Border),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(pm.title, color = SolaceColors.Text, fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text(
                            text = if (installed) "READY" else pm.approxSize,
                            color = if (installed) Color(0xFFA78BFA) else SolaceColors.Amber,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Text(pm.subtitle, color = SolaceColors.Muted, fontSize = 11.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                        if (!installed) {
                            Button(
                                onClick = { onDownloadPaintModel(pm) },
                                enabled = downloadLabel == null,
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFA78BFA)),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            ) {
                                Text("Download", color = SolaceColors.Bg, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                            }
                        } else {
                            Text(
                                text = "Tap 'Paint' in Chat to paint offline!",
                                color = Color(0xFFA78BFA),
                                fontSize = 11.sp,
                                modifier = Modifier.weight(1f).align(Alignment.CenterVertically),
                            )
                            TextButton(onClick = { onDeletePaintModel(pm) }) {
                                Text("Delete", color = SolaceColors.Crimson, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }

        // Phase 2: Offline Voice Packs (Kokoro-82M TTS + Whisper base.en STT)
        Text("Offline Voice Packs (Kokoro TTS + Whisper Ears)", color = SolaceColors.Text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        for (vp in ModelManager.VOICE_PACKS) {
            val isKokoro = vp.id == "kokoro"
            val installed = if (isKokoro) kokoroInstalled else whisperInstalled
            val loaded = if (isKokoro) voiceStatus.ttsLoaded else voiceStatus.sttLoaded
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = if (loaded) SolaceColors.CardHi else SolaceColors.Card),
                border = BorderStroke(1.dp, if (loaded) SolaceColors.Emerald else SolaceColors.Border),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(vp.title, color = SolaceColors.Text, fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text(
                            text = if (loaded) "ACTIVE" else if (installed) "INSTALLED" else vp.approxSize,
                            color = if (loaded) SolaceColors.Emerald else SolaceColors.Amber,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Text(vp.subtitle, color = SolaceColors.Muted, fontSize = 11.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                        if (!installed) {
                            Button(
                                onClick = { onDownloadVoicePack(vp) },
                                enabled = downloadLabel == null,
                                colors = ButtonDefaults.buttonColors(containerColor = SolaceColors.Emerald),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            ) {
                                Text("Download & Activate", color = SolaceColors.Bg, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                            }
                        } else {
                            if (!loaded) {
                                Button(
                                    onClick = { onLoadVoicePack(vp) },
                                    colors = ButtonDefaults.buttonColors(containerColor = SolaceColors.Cyan),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                ) {
                                    Text("Load", color = SolaceColors.Bg, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                }
                            } else if (isKokoro) {
                                OutlinedButton(
                                    onClick = onTestKokoroVoice,
                                    border = BorderStroke(1.dp, SolaceColors.Emerald),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Text("Test Voice", color = SolaceColors.Emerald, fontSize = 11.sp)
                                }
                            }
                            TextButton(onClick = { onDeleteVoicePack(vp) }) {
                                Text("Delete", color = SolaceColors.Crimson, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }

        // Phase 3 Modular Expansion Slots
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = SolaceColors.Card),
            border = BorderStroke(1.dp, SolaceColors.Border),
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Phase 3 Expansion Slots", color = SolaceColors.Muted, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                Text("• Offline Paint Easel (SD-Turbo / SD 1.5 GGUF, hot-swapped) — LIVE!", color = Color(0xFFA78BFA), fontSize = 11.sp)
                Text("• Optional Tailscale Home-PC Heavy Escalation + Waystone WoW Telemetry", color = SolaceColors.Muted, fontSize = 11.sp)
            }
        }
    }
}
