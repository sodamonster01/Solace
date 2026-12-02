package com.vaehl.solace

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun StudioScreen(
    persona: Persona,
    works: List<StudioWork>,
    isCharging: Boolean,
    hasPaintModel: Boolean,
    showChargingPaintPrompt: Boolean,
    autoDoodleEnabled: Boolean,
    engineLoaded: Boolean,
    busyStage: String?,
    vaultLinked: Boolean,
    onToggleAutoDoodle: (Boolean) -> Unit,
    onHandPaperDoodle: () -> Unit,
    onOpenEaselPaint: (fromChargingPrompt: Boolean) -> Unit,
    onDismissChargingPrompt: () -> Unit,
    onStopStudio: () -> Unit,
    onAskSolaceAboutWork: (StudioWork, Bitmap?) -> Unit,
    onSaveGallery: (title: String, bitmap: Bitmap) -> Unit,
    onSaveObsidian: (title: String, bitmap: Bitmap) -> Unit,
    onDeleteWork: (StudioWork) -> Unit,
    onOpenModels: () -> Unit,
) {
    val accent = parseHexColor(persona.accentHex)
    var lightbox by remember { mutableStateOf<Pair<String, Bitmap>?>(null) }
    var confirmUnpluggedPaint by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Studio Control Header Card
        item(key = "studio_header") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = SolaceColors.Card),
                border = BorderStroke(1.dp, accent.copy(alpha = 0.5f)),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${persona.name}'s Promptless Studio",
                                color = SolaceColors.Text,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                            )
                            Text(
                                text = if (isCharging) {
                                    "Charging · Oil Paint & SVG Doodles ready"
                                } else {
                                    "On Battery · SVG Doodles anytime (Oil Paint prompts when charging)"
                                },
                                color = if (isCharging) Color(0xFFA78BFA) else SolaceColors.Muted,
                                fontSize = 10.sp,
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (autoDoodleEnabled) SolaceColors.Emerald.copy(alpha = 0.18f) else SolaceColors.Bg,
                            border = BorderStroke(1.dp, if (autoDoodleEnabled) SolaceColors.Emerald else SolaceColors.Border),
                            modifier = Modifier.clickable { onToggleAutoDoodle(!autoDoodleEnabled) },
                        ) {
                            Text(
                                text = if (autoDoodleEnabled) "Auto-Doodle ON" else "Auto-Doodle OFF",
                                color = if (autoDoodleEnabled) SolaceColors.Emerald else SolaceColors.Muted,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }

                    Text(
                        text = "No prompts, no rules — ${persona.name} chooses her own subject from her mood, recent memories, and time of day.",
                        color = SolaceColors.Muted,
                        fontSize = 11.sp,
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onHandPaperDoodle,
                            enabled = engineLoaded && busyStage == null,
                            colors = ButtonDefaults.buttonColors(containerColor = SolaceColors.Amber),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text("Hand Her Paper (SVG)", color = SolaceColors.Bg, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        }
                        if (hasPaintModel) {
                            Button(
                                onClick = {
                                    if (isCharging) {
                                        onOpenEaselPaint(false)
                                    } else {
                                        confirmUnpluggedPaint = true
                                    }
                                },
                                enabled = busyStage == null,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isCharging) Color(0xFFA78BFA) else SolaceColors.CardHi
                                ),
                                border = if (!isCharging) BorderStroke(1.dp, Color(0xFFA78BFA).copy(alpha = 0.6f)) else null,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    text = if (isCharging) "Open Easel (SD-Turbo)" else "Open Easel",
                                    color = if (isCharging) SolaceColors.Bg else Color(0xFFA78BFA),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp,
                                )
                            }
                        } else {
                            OutlinedButton(
                                onClick = onOpenModels,
                                border = BorderStroke(1.dp, Color(0xFFA78BFA).copy(alpha = 0.6f)),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text("Get SD-Turbo", color = Color(0xFFA78BFA), fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }

        // Charging-Triggered Unprompted Oil Painting Invitation Card
        if (showChargingPaintPrompt && busyStage == null) {
            item(key = "charging_prompt") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1D152B)),
                    border = BorderStroke(1.dp, Color(0xFFA78BFA)),
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Plugged In — ${persona.name} Feels Like Painting",
                            color = Color(0xFFA78BFA),
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                        )
                        Text(
                            text = "Your phone is charging. Want to hand ${persona.name} her SD-Turbo oil paints and see what she dreams up on her own?",
                            color = SolaceColors.Text,
                            fontSize = 11.sp,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onOpenEaselPaint(true) },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFA78BFA)),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 5.dp),
                            ) {
                                Text("Let Her Paint", color = SolaceColors.Bg, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                            }
                            TextButton(onClick = onDismissChargingPrompt) {
                                Text("Not Now", color = SolaceColors.Muted, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }

        // Live Studio Creation Progress
        if (busyStage != null) {
            item(key = "studio_busy") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = SolaceColors.CardHi),
                    border = BorderStroke(1.dp, accent),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = accent,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = busyStage,
                            color = SolaceColors.Text,
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onStopStudio) {
                            Text("Stop", color = SolaceColors.Crimson, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // Empty Studio State
        if (works.isEmpty() && busyStage == null) {
            item(key = "studio_empty") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = SolaceColors.Card),
                    border = BorderStroke(1.dp, SolaceColors.Border),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text("The Studio wall is blank.", color = SolaceColors.Text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(
                            text = "Tap 'Hand Her Paper' to let ${persona.name} doodle whatever is on her mind — or leave Auto-Doodle ON and she'll pin up sketches on her own.",
                            color = SolaceColors.Muted,
                            fontSize = 11.sp,
                        )
                    }
                }
            }
        }

        // Gallery Wall of Solace's Unprompted Art
        items(works, key = { it.id }) { work ->
            StudioWorkCard(
                work = work,
                personaName = persona.name,
                accent = accent,
                vaultLinked = vaultLinked,
                onZoom = { title, bmp -> lightbox = title to bmp },
                onAskSolace = { bmp -> onAskSolaceAboutWork(work, bmp) },
                onSaveGallery = onSaveGallery,
                onSaveObsidian = onSaveObsidian,
                onDelete = { onDeleteWork(work) },
            )
        }
    }

    // Confirmation dialog when manually tapping Open Easel while unplugged
    if (confirmUnpluggedPaint) {
        Dialog(onDismissRequest = { confirmUnpluggedPaint = false }) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = SolaceColors.Card,
                border = BorderStroke(1.dp, Color(0xFFA78BFA).copy(alpha = 0.7f)),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Phone Isn't Charging", color = Color(0xFFA78BFA), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(
                        text = "SD-Turbo oil paintings use heavy CPU and temporarily pause Gemma for ~30s, so they're best while plugged in. Paint anyway on battery?",
                        color = SolaceColors.Text,
                        fontSize = 12.sp,
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { confirmUnpluggedPaint = false }) {
                            Text("Wait for Charger", color = SolaceColors.Muted, fontSize = 12.sp)
                        }
                        Spacer(Modifier.width(6.dp))
                        Button(
                            onClick = {
                                confirmUnpluggedPaint = false
                                onOpenEaselPaint(false)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFA78BFA)),
                        ) {
                            Text("Paint Anyway", color = SolaceColors.Bg, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }

    // Fullscreen Lightbox
    val zoomed = lightbox
    if (zoomed != null) {
        val (zoomTitle, zoomBmp) = zoomed
        Dialog(
            onDismissRequest = { lightbox = null },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                shape = RoundedCornerShape(16.dp),
                color = SolaceColors.Card,
                border = BorderStroke(1.dp, accent.copy(alpha = 0.7f)),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(zoomTitle, color = SolaceColors.Text, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f))
                        TextButton(onClick = { lightbox = null }) {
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
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                        OutlinedButton(
                            onClick = { onSaveGallery(zoomTitle, zoomBmp) },
                            border = BorderStroke(1.dp, SolaceColors.Cyan),
                        ) {
                            Text("Save PNG", color = SolaceColors.Cyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        if (vaultLinked) {
                            Button(
                                onClick = { onSaveObsidian(zoomTitle, zoomBmp) },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFA78BFA)),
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
private fun StudioWorkCard(
    work: StudioWork,
    personaName: String,
    accent: Color,
    vaultLinked: Boolean,
    onZoom: (title: String, bitmap: Bitmap) -> Unit,
    onAskSolace: (Bitmap?) -> Unit,
    onSaveGallery: (title: String, bitmap: Bitmap) -> Unit,
    onSaveObsidian: (title: String, bitmap: Bitmap) -> Unit,
    onDelete: () -> Unit,
) {
    val isPaint = work.kind == "paint"
    val bmp by produceState<Bitmap?>(initialValue = null, work.id, work.svgMarkup, work.imagePath) {
        value = if (isPaint && !work.imagePath.isNullOrBlank()) {
            withContext(Dispatchers.IO) { ImageUtils.decodeThumbnail(work.imagePath, 768) }
        } else if (!work.svgMarkup.isNullOrBlank()) {
            DoodleRenderer.renderSvgToBitmap(work.svgMarkup, targetWidthPx = 800).getOrNull()
        } else null
    }

    val dateStr = remember(work.createdAt) {
        SimpleDateFormat("MMM d · h:mm a", Locale.US).format(Date(work.createdAt))
    }
    val badgeLabel = when (work.triggerSource) {
        "daydream" -> "Daydream · SVG"
        "charging_paint" -> "Charging Easel · SD-Turbo"
        else -> if (isPaint) "Blank Easel · SD-Turbo" else "Blank Paper · SVG"
    }
    val borderCol = if (isPaint) Color(0xFFA78BFA).copy(alpha = 0.6f) else SolaceColors.Amber.copy(alpha = 0.5f)

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = SolaceColors.Card),
        border = BorderStroke(1.dp, borderCol),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(work.title, color = SolaceColors.Text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text("$badgeLabel · $dateStr", color = if (isPaint) Color(0xFFA78BFA) else SolaceColors.Amber, fontSize = 10.sp)
                }
                Text(
                    text = "Del",
                    color = SolaceColors.Crimson.copy(alpha = 0.8f),
                    fontSize = 10.sp,
                    modifier = Modifier.clickable { onDelete() }.padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }

            if (bmp != null) {
                Image(
                    bitmap = bmp!!.asImageBitmap(),
                    contentDescription = work.title,
                    contentScale = if (isPaint) ContentScale.Crop else ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .let { m -> if (isPaint) m.aspectRatio(1f) else m }
                        .clip(RoundedCornerShape(8.dp))
                        .border(1.dp, SolaceColors.Border, RoundedCornerShape(8.dp))
                        .clickable { onZoom(work.title, bmp!!) },
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(160.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(SolaceColors.Bg),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = accent)
                }
            }

            if (work.artistNote.isNotBlank()) {
                Text(
                    text = "\"${work.artistNote}\"",
                    color = SolaceColors.Text.copy(alpha = 0.88f),
                    fontStyle = FontStyle.Italic,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }

            if (bmp != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Ask $personaName",
                        color = SolaceColors.Emerald,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable { onAskSolace(bmp) },
                    )
                    Text(
                        text = "Save PNG",
                        color = SolaceColors.Cyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable { onSaveGallery(work.title, bmp!!) },
                    )
                    if (vaultLinked) {
                        Text(
                            text = "+ Obsidian",
                            color = Color(0xFFA78BFA),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable { onSaveObsidian(work.title, bmp!!) },
                        )
                    }
                }
            }
        }
    }
}
