package com.vaehl.solace

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

@Composable
fun AnalyticsScreen(
    state: TelemetryUiState,
    engineStatus: EngineStatus,
    embedderStatus: EmbedderStatus,
    voiceStatus: VoiceStatus,
    onResetStats: () -> Unit,
    onClose: () -> Unit,
) {
    val hw = state.hw
    val powerColor = when {
        hw.isCharging -> SolaceColors.Emerald
        hw.powerWatts >= 5.0 -> SolaceColors.Crimson
        hw.powerWatts >= 2.5 -> SolaceColors.Amber
        else -> SolaceColors.Cyan
    }
    val thermalColor = when (hw.thermalLabel) {
        "Throttling", "Hot" -> SolaceColors.Crimson
        "Warm" -> SolaceColors.Amber
        else -> SolaceColors.Emerald
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(SolaceColors.Bg),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Header Row
        item(key = "header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Battery & Silicon Analytics", color = SolaceColors.Text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text(
                        text = "Session ${fmtDurationSec(state.sessionUptimeSec)} · Est. Drain ${String.format(Locale.US, "%.1f mAh", state.sessionTotalMah)}",
                        color = SolaceColors.Muted,
                        fontSize = 11.sp,
                    )
                }
                OutlinedButton(
                    onClick = onResetStats,
                    border = BorderStroke(1.dp, SolaceColors.Border),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text("Reset", color = SolaceColors.Amber, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(6.dp))
                TextButton(onClick = onClose) {
                    Text("Done", color = SolaceColors.Cyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        // Live Hardware Sensors + Power Sparkline Card
        item(key = "live_hw") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = SolaceColors.Card),
                border = BorderStroke(1.dp, powerColor.copy(alpha = 0.6f)),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (hw.isCharging) "CHARGING POWER" else "LIVE BATTERY DRAW",
                                color = SolaceColors.Muted,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "%.2f W  (%s%.0f mA)",
                                    hw.powerWatts,
                                    if (hw.isCharging) "+" else "-",
                                    kotlin.math.abs(hw.currentMa),
                                ),
                                color = powerColor,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = thermalColor.copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, thermalColor.copy(alpha = 0.6f)),
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                horizontalAlignment = Alignment.End,
                            ) {
                                Text(
                                    text = "${hw.batteryPct}% · ${String.format(Locale.US, "%.1f°C", hw.tempC)}",
                                    color = thermalColor,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                )
                                Text(
                                    text = hw.thermalHeadroom?.let {
                                        "${hw.thermalLabel} (${(it * 100).toInt()}% therm)"
                                    } ?: hw.thermalLabel,
                                    color = SolaceColors.Muted,
                                    fontSize = 9.sp,
                                )
                            }
                        }
                    }

                    // 3 Telemetry Tiles: Active Silicon | App CPU | Solace RAM
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MetricMiniTile(
                            label = "ACTIVE SILICON",
                            value = hw.activeSilicon,
                            sub = hw.activeEngineLabel,
                            valueColor = if (hw.activeSilicon == "Idle") SolaceColors.Muted else SolaceColors.Emerald,
                            modifier = Modifier.weight(1f),
                        )
                        MetricMiniTile(
                            label = "SOLACE CPU",
                            value = String.format(Locale.US, "%.0f%%", hw.appCpuPct),
                            sub = String.format(Locale.US, "%.2f cores", hw.appCpuCores),
                            valueColor = if (hw.appCpuPct >= 40f) SolaceColors.Amber else SolaceColors.Cyan,
                            modifier = Modifier.weight(1f),
                        )
                        MetricMiniTile(
                            label = "SOLACE RAM",
                            value = if (hw.appPssMb >= 1024L) {
                                String.format(Locale.US, "%.2f GB", hw.appPssMb / 1024.0)
                            } else "${hw.appPssMb} MB",
                            sub = String.format(Locale.US, "%.1f GB free", hw.sysAvailMb / 1024.0),
                            valueColor = Color(0xFFA78BFA),
                            modifier = Modifier.weight(1f),
                        )
                    }

                    // Live 60s Power Sparkline
                    if (state.powerHistoryWatts.size >= 2) {
                        val peakW = (state.powerHistoryWatts.maxOrNull() ?: 1f).coerceAtLeast(1.5f)
                        Text(
                            text = String.format(Locale.US, "Power History (last 60s · peak %.1f W)", peakW),
                            color = SolaceColors.Muted,
                            fontSize = 10.sp,
                        )
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(SolaceColors.Bg)
                                .padding(horizontal = 4.dp, vertical = 6.dp),
                        ) {
                            val pts = state.powerHistoryWatts
                            val maxY = peakW * 1.12f
                            val stepX = size.width / (pts.size - 1).coerceAtLeast(1)
                            val path = Path()
                            pts.forEachIndexed { idx, w ->
                                val x = idx * stepX
                                val y = size.height - ((w / maxY).coerceIn(0f, 1f) * size.height)
                                if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                            }
                            // Midline reference
                            drawLine(
                                color = Color(0xFF1F2A3C),
                                start = Offset(0f, size.height * 0.5f),
                                end = Offset(size.width, size.height * 0.5f),
                                strokeWidth = 1f,
                            )
                            drawPath(path = path, color = powerColor, style = Stroke(width = 3f))
                        }
                    }

                    // Loaded engines resident in RAM
                    val loadedList = buildList {
                        if (engineStatus.loaded) add("Gemma (${engineStatus.activeBackend})")
                        if (embedderStatus.loaded) add("Embed (${embedderStatus.activeBackend})")
                        if (voiceStatus.ttsLoaded) add("Kokoro")
                        if (voiceStatus.sttLoaded) add("Whisper")
                    }
                    Text(
                        text = "Loaded in RAM: " + if (loadedList.isEmpty()) "None" else loadedList.joinToString(" · "),
                        color = SolaceColors.Muted,
                        fontSize = 10.sp,
                    )
                }
            }
        }

        // Breakdown 1: By Engine & Silicon
        item(key = "engine_breakdown") {
            val totalMah = state.engineStats.sumOf { it.mahUsed }.coerceAtLeast(0.001)
            val totalWall = state.engineStats.sumOf { it.activeWallMs }.coerceAtLeast(1L)
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = SolaceColors.Card),
                border = BorderStroke(1.dp, SolaceColors.Border),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Battery & Time by Engine (Silicon Attribution)", color = SolaceColors.Text, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    for (eng in state.engineStats) {
                        if (eng.runs == 0 && eng.activeWallMs < 1000L) continue
                        val frac = if (state.sessionTotalMah > 0.05) {
                            (eng.mahUsed / totalMah).toFloat().coerceIn(0f, 1f)
                        } else {
                            (eng.activeWallMs.toFloat() / totalWall.toFloat()).coerceIn(0f, 1f)
                        }
                        val barCol = when {
                            eng.engineKey.contains("SD-Turbo") -> Color(0xFFA78BFA)
                            eng.engineKey.contains("Gemma") -> SolaceColors.Emerald
                            eng.engineKey.contains("Embed") -> SolaceColors.Cyan
                            eng.engineKey.contains("Kokoro") || eng.engineKey.contains("Whisper") -> SolaceColors.Amber
                            else -> SolaceColors.Muted
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(eng.engineKey, color = SolaceColors.Text, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                Text(
                                    text = "${eng.silicon} · ${String.format(Locale.US, "%.2f mAh", eng.mahUsed)}",
                                    color = barCol,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                            LinearProgressIndicator(
                                progress = { frac.coerceAtLeast(0.02f) },
                                modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                                color = barCol,
                                trackColor = SolaceColors.Bg,
                            )
                            val runPart = if (eng.runs > 0) "${eng.runs} runs · " else ""
                            val peakPart = if (eng.peakTempC > 0f) String.format(Locale.US, " · peak %.1f°C", eng.peakTempC) else ""
                            Text(
                                text = "${runPart}active ${fmtDurationSec(eng.activeWallMs / 1000L)} · CPU ${fmtDurationSec(eng.appCpuMs / 1000L)}$peakPart",
                                color = SolaceColors.Muted,
                                fontSize = 10.sp,
                            )
                        }
                    }
                }
            }
        }

        // Breakdown 2: By Tab
        item(key = "tab_breakdown") {
            val totalTabMah = state.tabStats.sumOf { it.mahUsed }.coerceAtLeast(0.001)
            val totalTabWall = state.tabStats.sumOf { it.wallMs }.coerceAtLeast(1L)
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = SolaceColors.Card),
                border = BorderStroke(1.dp, SolaceColors.Border),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Battery & CPU Activity by Tab", color = SolaceColors.Text, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    for (t in state.tabStats) {
                        val frac = if (state.sessionTotalMah > 0.05) {
                            (t.mahUsed / totalTabMah).toFloat().coerceIn(0f, 1f)
                        } else {
                            (t.wallMs.toFloat() / totalTabWall.toFloat()).coerceIn(0f, 1f)
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(t.tabName, color = SolaceColors.Text, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                Text(
                                    text = String.format(Locale.US, "%.2f mAh · %.1f W avg", t.mahUsed, t.avgWatts),
                                    color = SolaceColors.Cyan,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                            LinearProgressIndicator(
                                progress = { if (t.wallMs > 0L) frac.coerceAtLeast(0.02f) else 0f },
                                modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
                                color = SolaceColors.Cyan,
                                trackColor = SolaceColors.Bg,
                            )
                            Text(
                                text = "Screen time ${fmtDurationSec(t.wallMs / 1000L)} · App CPU ${fmtDurationSec(t.cpuMs / 1000L)}",
                                color = SolaceColors.Muted,
                                fontSize = 10.sp,
                            )
                        }
                    }
                }
            }
        }

        // Recent Operation Receipts
        if (state.recentEvents.isNotEmpty()) {
            item(key = "events_header") {
                Text("Recent Timed Operations", color = SolaceColors.Text, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
            items(state.recentEvents) { ev ->
                Surface(
                    color = SolaceColors.Card,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, SolaceColors.Border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${ev.engineKey} (${ev.silicon})",
                                color = SolaceColors.Text,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            val notePart = if (ev.note.isNotBlank()) " · ${ev.note}" else ""
                            Text(
                                text = "${ev.timeLabel}$notePart",
                                color = SolaceColors.Muted,
                                fontSize = 10.sp,
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = String.format(Locale.US, "%.1fs · %.2f mAh", ev.durationMs / 1000f, ev.mahUsed),
                                color = SolaceColors.Amber,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                            )
                            Text(
                                text = String.format(Locale.US, "%.1f°C", ev.tempC),
                                color = SolaceColors.Muted,
                                fontSize = 9.sp,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                    }
                }
            }
        }

        // Honest Sensor Transparency Footnote
        item(key = "footnote") {
            Text(
                text = "Live Watts, mA, Temp, Thermal Headroom, App CPU %, and RAM (PSS) come directly from Android hardware sensors. Unrooted Android 16 SELinux restricts raw PowerVR GPU & Tensor NPU kernel utilization %, so GPU/CPU silicon breakdown is attributed directly from Solace's active engine spans.",
                color = SolaceColors.Muted.copy(alpha = 0.8f),
                fontSize = 10.sp,
                lineHeight = 14.sp,
                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
            )
        }
    }
}

@Composable
private fun MetricMiniTile(
    label: String,
    value: String,
    sub: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = SolaceColors.Bg,
        border = BorderStroke(1.dp, SolaceColors.Border),
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            Text(label, color = SolaceColors.Muted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(2.dp))
            Text(value, color = valueColor, fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
            Text(sub, color = SolaceColors.Muted, fontSize = 9.sp, maxLines = 1)
        }
    }
}

private fun fmtDurationSec(sec: Long): String {
    if (sec < 60L) return "${sec}s"
    val m = sec / 60L
    val s = sec % 60L
    if (m < 60L) return "${m}m ${s}s"
    val h = m / 60L
    return "${h}h ${m % 60L}m"
}
