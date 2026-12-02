package com.vaehl.solace

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

data class HardwareSnapshot(
    val batteryPct: Int = 0,
    val isCharging: Boolean = false,
    val currentMa: Double = 0.0,       // positive = draining, negative = charging
    val voltageV: Double = 0.0,
    val powerWatts: Double = 0.0,      // magnitude in Watts (discharge draw when on battery)
    val tempC: Float = 0f,
    val thermalLabel: String = "Cool",
    val thermalHeadroom: Float? = null,
    val appCpuPct: Float = 0f,         // 0..100% of total device CPU cores
    val appCpuCores: Float = 0f,       // e.g. 2.4 cores
    val appPssMb: Long = 0L,
    val sysAvailMb: Long = 0L,
    val sysTotalMb: Long = 0L,
    val activeSilicon: String = "Idle",
    val activeEngineLabel: String = "Standby",
)

data class TabUsageStats(
    val tabName: String,
    val wallMs: Long = 0L,
    val cpuMs: Long = 0L,
    val mahUsed: Double = 0.0,
    val wattSeconds: Double = 0.0,
) {
    val avgWatts: Double
        get() = if (wallMs >= 1000L) wattSeconds / (wallMs / 1000.0) else 0.0
}

data class EngineUsageStats(
    val engineKey: String,
    val silicon: String,
    val runs: Int = 0,
    val activeWallMs: Long = 0L,
    val appCpuMs: Long = 0L,
    val mahUsed: Double = 0.0,
    val peakTempC: Float = 0f,
)

data class TelemetryEvent(
    val timeLabel: String,
    val engineKey: String,
    val silicon: String,
    val durationMs: Long,
    val mahUsed: Double,
    val tempC: Float,
    val note: String = "",
)

data class EngineSpan(
    val engineKey: String,
    val silicon: String,
    val startWallMs: Long,
    val startCpuMs: Long,
    val startMahCounter: Double,
    val startTempC: Float,
)

data class TelemetryUiState(
    val hw: HardwareSnapshot = HardwareSnapshot(),
    val powerHistoryWatts: List<Float> = emptyList(),
    val tabStats: List<TabUsageStats> = emptyList(),
    val engineStats: List<EngineUsageStats> = emptyList(),
    val recentEvents: List<TelemetryEvent> = emptyList(),
    val sessionUptimeSec: Long = 0L,
    val sessionTotalMah: Double = 0.0,
)

class TelemetryMonitor(private val context: Context) {

    private val lock = Any()
    private val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val numCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)

    private var sessionStartWallMs = SystemClock.elapsedRealtime()
    private var lastTickWallMs = sessionStartWallMs
    private var lastTickCpuMs = Process.getElapsedCpuTime()
    private var currentTabName = "Chat"

    // Active engine span tracking (nested/concurrent safe via stack)
    private val activeSpans = mutableListOf<EngineSpan>()
    private var cumulativeSessionMah = 0.0

    private val tabMap = LinkedHashMap<String, TabUsageStats>()
    private val engineMap = LinkedHashMap<String, EngineUsageStats>()
    private val powerHistory = ArrayDeque<Float>(64)
    private val recentEvents = ArrayDeque<TelemetryEvent>(16)

    @Volatile
    private var lastHw = HardwareSnapshot()

    init {
        seedKnownBuckets()
    }

    private fun seedKnownBuckets() {
        for (t in listOf("Chat", "Studio", "Personas", "Memory", "Models")) {
            tabMap[t] = TabUsageStats(tabName = t)
        }
        val defaultEngines = listOf(
            "Gemma 4 LLM / Vision" to "GPU",
            "SD-Turbo Paint" to "ARM CPU",
            "EmbeddingGemma" to "GPU",
            "Kokoro TTS" to "CPU (ONNX)",
            "Whisper STT" to "CPU (ONNX)",
            "Knowledge / Web" to "CPU / SQLite",
            "Idle / UI" to "RAM + Screen",
        )
        for ((k, sil) in defaultEngines) {
            engineMap[k] = EngineUsageStats(engineKey = k, silicon = sil)
        }
    }

    fun setActiveTab(tabName: String) {
        synchronized(lock) {
            tickLocked()
            currentTabName = tabName
            if (tabName !in tabMap && tabName != "Stats") {
                tabMap[tabName] = TabUsageStats(tabName = tabName)
            }
        }
    }

    fun beginSpan(engineKey: String, silicon: String): EngineSpan {
        synchronized(lock) {
            tickLocked()
            val span = EngineSpan(
                engineKey = engineKey,
                silicon = silicon,
                startWallMs = SystemClock.elapsedRealtime(),
                startCpuMs = Process.getElapsedCpuTime(),
                startMahCounter = cumulativeSessionMah,
                startTempC = lastHw.tempC,
            )
            activeSpans.add(span)
            val prev = engineMap[engineKey]
            if (prev == null) {
                engineMap[engineKey] = EngineUsageStats(engineKey = engineKey, silicon = silicon)
            } else if (prev.silicon != silicon && silicon.isNotBlank()) {
                engineMap[engineKey] = prev.copy(silicon = silicon)
            }
            return span
        }
    }

    fun endSpan(span: EngineSpan, note: String = "") {
        synchronized(lock) {
            tickLocked()
            activeSpans.remove(span)
            val durMs = (SystemClock.elapsedRealtime() - span.startWallMs).coerceAtLeast(1L)
            val cpuDelta = (Process.getElapsedCpuTime() - span.startCpuMs).coerceAtLeast(0L)
            val mahDelta = (cumulativeSessionMah - span.startMahCounter).coerceAtLeast(0.0)
            val tempNow = lastHw.tempC

            val prev = engineMap[span.engineKey] ?: EngineUsageStats(span.engineKey, span.silicon)
            engineMap[span.engineKey] = prev.copy(
                silicon = span.silicon,
                runs = prev.runs + 1,
                activeWallMs = prev.activeWallMs + durMs,
                appCpuMs = prev.appCpuMs + cpuDelta,
                mahUsed = prev.mahUsed + mahDelta,
                peakTempC = maxOf(prev.peakTempC, tempNow),
            )

            val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
            recentEvents.addFirst(
                TelemetryEvent(
                    timeLabel = ts,
                    engineKey = span.engineKey,
                    silicon = span.silicon,
                    durationMs = durMs,
                    mahUsed = mahDelta,
                    tempC = tempNow,
                    note = note,
                )
            )
            while (recentEvents.size > 14) recentEvents.removeLast()
        }
    }

    fun resetSession() {
        synchronized(lock) {
            sessionStartWallMs = SystemClock.elapsedRealtime()
            lastTickWallMs = sessionStartWallMs
            lastTickCpuMs = Process.getElapsedCpuTime()
            cumulativeSessionMah = 0.0
            tabMap.clear()
            engineMap.clear()
            powerHistory.clear()
            recentEvents.clear()
            seedKnownBuckets()
        }
    }

    fun sampleAndGetState(): TelemetryUiState {
        synchronized(lock) {
            tickLocked()
            val uptimeSec = ((SystemClock.elapsedRealtime() - sessionStartWallMs) / 1000L).coerceAtLeast(0L)
            return TelemetryUiState(
                hw = lastHw,
                powerHistoryWatts = powerHistory.toList(),
                tabStats = tabMap.values.sortedByDescending { it.mahUsed + it.wallMs / 100000.0 },
                engineStats = engineMap.values.sortedByDescending { it.mahUsed + it.activeWallMs / 100000.0 },
                recentEvents = recentEvents.toList(),
                sessionUptimeSec = uptimeSec,
                sessionTotalMah = cumulativeSessionMah,
            )
        }
    }

    private fun tickLocked() {
        val nowWall = SystemClock.elapsedRealtime()
        val nowCpu = Process.getElapsedCpuTime()
        val dtWallMs = (nowWall - lastTickWallMs).coerceAtLeast(1L)
        val dtCpuMs = (nowCpu - lastTickCpuMs).coerceAtLeast(0L)
        lastTickWallMs = nowWall
        lastTickCpuMs = nowCpu

        // Read battery telemetry
        val batIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
        val pct = if (level >= 0) ((level * 100f) / scale).toInt().coerceIn(0, 100) else 0
        val status = batIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val voltageMv = batIntent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 3900)?.coerceAtLeast(3000) ?: 3900
        val voltageV = voltageMv / 1000.0
        val tempTenths = batIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val tempC = tempTenths / 10.0f

        val rawUa = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        // Pixel devices typically report microamps (negative on discharge, positive on charge).
        // Handle occasional milliamp-reporting ROMs cleanly too.
        val absMa = if (rawUa == Int.MIN_VALUE || rawUa == 0) {
            0.0
        } else if (abs(rawUa) > 10_000) {
            abs(rawUa) / 1000.0
        } else {
            abs(rawUa).toDouble()
        }
        val signedMa = if (isCharging) -absMa else absMa
        val watts = (absMa / 1000.0) * voltageV

        // Integrate discharge mAh smoothly over dtWallMs (ignore huge sleep gaps > 15s)
        val dtSec = (dtWallMs / 1000.0).coerceAtMost(15.0)
        val dtMah = if (!isCharging && absMa > 0.0 && dtWallMs <= 15_000L) {
            absMa * (dtSec / 3600.0)
        } else 0.0
        cumulativeSessionMah += dtMah

        // Attribute interval to active Tab (exclude Stats screen from skewing Chat/Studio)
        if (currentTabName != "Stats" && dtWallMs <= 15_000L) {
            val prevT = tabMap[currentTabName] ?: TabUsageStats(currentTabName)
            tabMap[currentTabName] = prevT.copy(
                wallMs = prevT.wallMs + dtWallMs,
                cpuMs = prevT.cpuMs + dtCpuMs,
                mahUsed = prevT.mahUsed + dtMah,
                wattSeconds = prevT.wattSeconds + (if (!isCharging) watts * dtSec else 0.0),
            )
        }

        // Attribute Idle/UI when no AI engine span is running
        if (activeSpans.isEmpty() && dtWallMs <= 15_000L) {
            val idle = engineMap["Idle / UI"] ?: EngineUsageStats("Idle / UI", "RAM + Screen")
            engineMap["Idle / UI"] = idle.copy(
                activeWallMs = idle.activeWallMs + dtWallMs,
                appCpuMs = idle.appCpuMs + dtCpuMs,
                mahUsed = idle.mahUsed + dtMah,
                peakTempC = maxOf(idle.peakTempC, tempC),
            )
        }

        // Thermal status & headroom (API 30+)
        val headroom = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val h = powerManager.getThermalHeadroom(10)
                if (h.isNaN() || h < 0f) null else h
            } else null
        }.getOrNull()

        val thermalLabel = when (powerManager.currentThermalStatus) {
            PowerManager.THERMAL_STATUS_NONE -> if ((headroom ?: 0f) >= 0.85f) "Warm" else "Cool"
            PowerManager.THERMAL_STATUS_LIGHT -> "Warm"
            PowerManager.THERMAL_STATUS_MODERATE -> "Hot"
            PowerManager.THERMAL_STATUS_SEVERE,
            PowerManager.THERMAL_STATUS_CRITICAL,
            PowerManager.THERMAL_STATUS_EMERGENCY,
            PowerManager.THERMAL_STATUS_SHUTDOWN -> "Throttling"
            else -> "Cool"
        }

        // App CPU % across device cores
        val coreEquiv = (dtCpuMs.toFloat() / dtWallMs.toFloat()).coerceIn(0f, numCores.toFloat())
        val appCpuPct = ((coreEquiv / numCores.toFloat()) * 100f).coerceIn(0f, 100f)

        // Memory telemetry (Solace PSS + system RAM)
        val memInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memInfo)
        val debugMem = Debug.MemoryInfo()
        Debug.getMemoryInfo(debugMem)
        val pssMb = (debugMem.totalPss / 1024L).coerceAtLeast(0L)

        val topSpan = activeSpans.lastOrNull()
        val activeSilicon = topSpan?.silicon ?: "Idle"
        val activeEngineLabel = topSpan?.engineKey ?: "Standby"

        if (dtWallMs >= 600L || powerHistory.isEmpty()) {
            powerHistory.addLast(watts.toFloat())
            while (powerHistory.size > 60) powerHistory.removeFirst()
        }

        lastHw = HardwareSnapshot(
            batteryPct = pct,
            isCharging = isCharging,
            currentMa = signedMa,
            voltageV = voltageV,
            powerWatts = watts,
            tempC = tempC,
            thermalLabel = thermalLabel,
            thermalHeadroom = headroom,
            appCpuPct = appCpuPct,
            appCpuCores = coreEquiv,
            appPssMb = pssMb,
            sysAvailMb = memInfo.availMem / (1024L * 1024L),
            sysTotalMb = memInfo.totalMem / (1024L * 1024L),
            activeSilicon = activeSilicon,
            activeEngineLabel = activeEngineLabel,
        )
    }
}
