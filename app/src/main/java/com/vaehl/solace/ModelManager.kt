package com.vaehl.solace

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class EmbedModelSpec(
    val id: String,
    val title: String,
    val subtitle: String,
    val approxSize: String,
    val fileName: String,
    val downloadUrl: String,
)

data class PaintModelSpec(
    val id: String,
    val title: String,
    val subtitle: String,
    val approxSize: String,
    val fileName: String,
    val downloadUrl: String,
    val defaultSteps: Int,
    val defaultCfg: Float,
    val defaultNegative: String,
    val recommended: Boolean = false,
)

data class VoicePackSpec(
    val id: String,
    val title: String,
    val subtitle: String,
    val approxSize: String,
    val folderName: String,
    val downloadUrl: String,
)

data class CatalogModel(
    val id: String,
    val title: String,
    val subtitle: String,
    val approxSizeGb: String,
    val supportsVision: Boolean,
    val recommendedForPixel10Pro: Boolean,
    val huggingFaceRepo: String,
    val defaultFileName: String,
    val downloadUrl: String,
)

data class InstalledModel(
    val file: File,
    val name: String,
    val sizeBytes: Long,
    val supportsVision: Boolean,
)

data class DeviceRamInfo(
    val totalMb: Long,
    val availMb: Long,
    val lowMemory: Boolean,
)

class ModelManager(private val context: Context) {

    companion object {
        val EMBED_MODELS = listOf(
            EmbedModelSpec(
                id = "embed-gemma-universal",
                title = "EmbeddingGemma 270M (GPU/CPU)",
                subtitle = "True semantic Obsidian recall on GPU/CPU — matches meaning even with zero shared words",
                approxSize = "157 MB",
                fileName = "embeddinggemma-2-text-270m.litertlm",
                downloadUrl = "https://huggingface.co/litert-community/embeddinggemma-2-text-270m-litert-lm/resolve/main/embeddinggemma-2-text-270m.litertlm",
            ),
        )

        val PAINT_MODELS = listOf(
            PaintModelSpec(
                id = "sd-turbo-q8",
                title = "SD-Turbo Q8_0 (Fast · 4 Steps)",
                subtitle = "Recommended for Pixel 10 Pro — crisp 512x512 offline paintings in just 4 steps",
                approxSize = "2.02 GB",
                fileName = "sd_turbo-f16-q8_0.gguf",
                downloadUrl = "https://huggingface.co/Green-Sky/SD-Turbo-GGUF/resolve/main/sd_turbo-f16-q8_0.gguf",
                defaultSteps = 4,
                defaultCfg = 1.0f,
                defaultNegative = "",
                recommended = true,
            ),
            PaintModelSpec(
                id = "sd15-q8",
                title = "Stable Diffusion 1.5 Q8_0 (Classic · 16 Steps)",
                subtitle = "Smallest painter pack — warm classic SD 1.5 painterly style (slower, 16 steps)",
                approxSize = "1.76 GB",
                fileName = "stable-diffusion-v1-5-pruned-emaonly-Q8_0.gguf",
                downloadUrl = "https://huggingface.co/second-state/stable-diffusion-v1-5-GGUF/resolve/main/stable-diffusion-v1-5-pruned-emaonly-Q8_0.gguf",
                defaultSteps = 16,
                defaultCfg = 7.0f,
                defaultNegative = "blurry, deformed, bad anatomy, low quality, watermark, text",
                recommended = false,
            ),
        )

        val VOICE_PACKS = listOf(
            VoicePackSpec(
                id = "kokoro",
                title = "Kokoro-82M INT8 (11 Natural Voices)",
                subtitle = "Real-time neural TTS — Bella, Sky, Sarah, Nicole, Emma, Michael & more (100% offline)",
                approxSize = "~99 MB",
                folderName = "kokoro",
                downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kokoro-int8-en-v0_19.tar.bz2",
            ),
            VoicePackSpec(
                id = "whisper",
                title = "Whisper base.en INT8 (Offline Ears)",
                subtitle = "100% offline English speech-to-text — works even in Airplane mode",
                approxSize = "~112 MB",
                folderName = "whisper",
                downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-base.en.tar.bz2",
            ),
        )

        val CATALOG = listOf(
            CatalogModel(
                id = "gemma4-e4b",
                title = "Gemma 4 E4B (Multimodal)",
                subtitle = "Sweet spot for Pixel 10 Pro (16 GB) — sharp reasoning + native image vision",
                approxSizeGb = "~3.6 GB",
                supportsVision = true,
                recommendedForPixel10Pro = true,
                huggingFaceRepo = "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm",
                defaultFileName = "gemma-4-E4B-it.litertlm",
                downloadUrl = "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/main/gemma-4-E4B-it.litertlm",
            ),
            CatalogModel(
                id = "gemma4-e2b",
                title = "Gemma 4 E2B (Fast Multimodal)",
                subtitle = "Ultra-fast responses + vision, leaves extra RAM for Phase 2 Whisper + Kokoro voice",
                approxSizeGb = "~2.2 GB",
                supportsVision = true,
                recommendedForPixel10Pro = true,
                huggingFaceRepo = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm",
                defaultFileName = "gemma-4-E2B-it.litertlm",
                downloadUrl = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm",
            ),
            CatalogModel(
                id = "gemma3n-e2b",
                title = "Gemma 3n E2B (LiteRT-LM)",
                subtitle = "Compact multimodal fallback for fast offline chat & photo understanding",
                approxSizeGb = "~2.0 GB",
                supportsVision = true,
                recommendedForPixel10Pro = false,
                huggingFaceRepo = "https://huggingface.co/google/gemma-3n-E2B-it-litert-lm",
                defaultFileName = "gemma-3n-E2B-it-int4.litertlm",
                downloadUrl = "https://huggingface.co/google/gemma-3n-E2B-it-litert-lm/resolve/main/gemma-3n-E2B-it-int4.litertlm",
            ),
        )
    }

    fun getModelsDir(): File {
        val ext = context.getExternalFilesDir("models")
        val dir = ext ?: File(context.filesDir, "models")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getAdbPushHint(): String {
        return "adb push <model>.litertlm /sdcard/Android/data/${context.packageName}/files/models/"
    }

    fun listInstalledModels(): List<InstalledModel> {
        val dirs = listOfNotNull(context.getExternalFilesDir("models"), File(context.filesDir, "models")).distinctBy { it.absolutePath }
        val found = mutableListOf<InstalledModel>()
        for (d in dirs) {
            if (!d.exists()) continue
            d.listFiles()?.forEach { f ->
                if (f.isFile && (f.name.endsWith(".litertlm", ignoreCase = true) || f.name.endsWith(".task", ignoreCase = true))) {
                    val lower = f.name.lowercase()
                    val vision = lower.contains("gemma-4") || lower.contains("gemma4") || lower.contains("gemma-3n") || lower.contains("gemma3n") || lower.contains("vision") || lower.contains("e2b") || lower.contains("e4b")
                    found.add(
                        InstalledModel(
                            file = f,
                            name = f.name,
                            sizeBytes = f.length(),
                            supportsVision = vision,
                        )
                    )
                }
            }
        }
        return found.sortedByDescending { it.sizeBytes }
    }

    fun deleteModel(file: File): Boolean {
        return runCatching { file.delete() }.getOrDefault(false)
    }

    fun getDeviceRamInfo(): DeviceRamInfo {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(mi)
        return DeviceRamInfo(
            totalMb = mi.totalMem / (1024L * 1024L),
            availMb = mi.availMem / (1024L * 1024L),
            lowMemory = mi.lowMemory,
        )
    }

    suspend fun importModelFromUri(
        uri: Uri,
        onProgress: (copiedBytes: Long, totalBytes: Long) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            var fileName = "imported_model.litertlm"
            var totalBytes = -1L
            context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                if (c.moveToFirst()) {
                    if (nameIdx >= 0) fileName = c.getString(nameIdx) ?: fileName
                    if (sizeIdx >= 0) totalBytes = c.getLong(sizeIdx)
                }
            }
            if (!fileName.endsWith(".litertlm", ignoreCase = true) && !fileName.endsWith(".task", ignoreCase = true)) {
                fileName = "$fileName.litertlm"
            }
            val dest = File(getModelsDir(), fileName)
            val part = File(getModelsDir(), "$fileName.part")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(part).use { output ->
                    val buf = ByteArray(256 * 1024)
                    var copied = 0L
                    var lastReport = 0L
                    while (isActive) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                        copied += read
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 150L) {
                            onProgress(copied, totalBytes)
                            lastReport = now
                        }
                    }
                    if (!isActive) {
                        part.delete()
                        error("Import cancelled")
                    }
                    onProgress(copied, totalBytes)
                }
            } ?: error("Unable to open selected file")
            if (dest.exists()) dest.delete()
            if (!part.renameTo(dest)) error("Failed to finalize model file")
            dest
        }
    }

    suspend fun downloadModel(
        urlStr: String,
        targetFileName: String,
        hfToken: String? = null,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanName = targetFileName.trim().ifEmpty { "model.litertlm" }
            val dest = File(getModelsDir(), cleanName)
            val part = File(getModelsDir(), "$cleanName.part")

            var currentUrl = urlStr.trim()
            var redirects = 0
            var conn: HttpURLConnection
            while (true) {
                conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 20_000
                    readTimeout = 30_000
                    setRequestProperty("User-Agent", "Solace-Android/0.1")
                    if (!hfToken.isNullOrBlank()) {
                        setRequestProperty("Authorization", "Bearer ${hfToken.trim()}")
                    }
                }
                val code = conn.responseCode
                if (code in 301..308 && redirects < 6) {
                    val loc = conn.getHeaderField("Location") ?: error("Redirect missing Location header")
                    conn.disconnect()
                    currentUrl = URL(URL(currentUrl), loc).toString()
                    redirects++
                } else if (code in 200..299) {
                    break
                } else if (code == 401 || code == 403) {
                    conn.disconnect()
                    error("HTTP $code — This Hugging Face repo requires accepting the Gemma license & pasting a free HF read token (or download via browser and tap Import).")
                } else {
                    conn.disconnect()
                    error("HTTP $code downloading model. Verify URL or download in browser and tap Import.")
                }
            }

            try {
                val totalBytes = conn.contentLengthLong
                conn.inputStream.use { input ->
                    FileOutputStream(part).use { output ->
                        val buf = ByteArray(256 * 1024)
                        var copied = 0L
                        var lastReport = 0L
                        while (isActive) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            copied += read
                            val now = System.currentTimeMillis()
                            if (now - lastReport >= 150L) {
                                onProgress(copied, totalBytes)
                                lastReport = now
                            }
                        }
                        if (!isActive) {
                            part.delete()
                            error("Download cancelled")
                        }
                        onProgress(copied, totalBytes)
                    }
                }
            } finally {
                conn.disconnect()
            }

            if (dest.exists()) dest.delete()
            if (!part.renameTo(dest)) error("Failed to save downloaded model")
            dest
        }
    }

    // ---- SEMANTIC EMBEDDING MODELS (LOOP 3: EMBEDDINGGEMMA) ----
    fun getEmbedModelsDir(): File {
        val dir = File(getModelsDir(), "embed")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getInstalledEmbedModel(): File? {
        val dir = getEmbedModelsDir()
        // Auto-clean deprecated NPU-only AOT file so startup auto-load never trips on it.
        dir.listFiles()?.forEach { f ->
            if (f.isFile && f.name.contains("Tensor_G5", ignoreCase = true)) {
                runCatching { f.delete() }
            }
        }
        return dir.listFiles()
            ?.filter {
                it.isFile &&
                    it.name.endsWith(".litertlm", ignoreCase = true) &&
                    !it.name.contains("Tensor_G5", ignoreCase = true) &&
                    it.length() > 1_000_000L
            }
            ?.firstOrNull()
    }

    fun isEmbedModelInstalled(fileName: String): Boolean {
        val f = File(getEmbedModelsDir(), fileName)
        return f.exists() && f.length() > 1_000_000L
    }

    fun deleteEmbedModel(fileName: String): Boolean {
        return runCatching { File(getEmbedModelsDir(), fileName).delete() }.getOrDefault(false)
    }

    suspend fun downloadEmbedModel(
        spec: EmbedModelSpec,
        hfToken: String? = null,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val dest = File(getEmbedModelsDir(), spec.fileName)
            val part = File(getEmbedModelsDir(), "${spec.fileName}.part")

            var currentUrl = spec.downloadUrl
            var redirects = 0
            var conn: HttpURLConnection
            while (true) {
                conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 20_000
                    readTimeout = 30_000
                    setRequestProperty("User-Agent", "Solace-Android/0.3")
                    if (!hfToken.isNullOrBlank()) {
                        setRequestProperty("Authorization", "Bearer ${hfToken.trim()}")
                    }
                }
                val code = conn.responseCode
                if (code in 301..308 && redirects < 6) {
                    val loc = conn.getHeaderField("Location") ?: error("Redirect missing Location")
                    conn.disconnect()
                    currentUrl = URL(URL(currentUrl), loc).toString()
                    redirects++
                } else if (code in 200..299) {
                    break
                } else if (code == 401 || code == 403) {
                    conn.disconnect()
                    error("HTTP $code — Accept Gemma license on Hugging Face and paste a read token.")
                } else {
                    conn.disconnect()
                    error("HTTP $code downloading ${spec.title}")
                }
            }

            try {
                val totalBytes = conn.contentLengthLong
                conn.inputStream.use { input ->
                    FileOutputStream(part).use { output ->
                        val buf = ByteArray(256 * 1024)
                        var copied = 0L
                        var lastReport = 0L
                        while (isActive) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            copied += read
                            val now = System.currentTimeMillis()
                            if (now - lastReport >= 150L) {
                                onProgress(copied, totalBytes)
                                lastReport = now
                            }
                        }
                        if (!isActive) {
                            part.delete()
                            error("Cancelled")
                        }
                        onProgress(copied, totalBytes)
                    }
                }
            } finally {
                conn.disconnect()
            }

            if (dest.exists()) dest.delete()
            if (!part.renameTo(dest)) error("Failed to save embedding model")
            dest
        }
    }

    // ---- ON-DEVICE PAINTER MODELS (STABLE DIFFUSION GGUF VIA LLMEDGE) ----
    fun getPaintModelsDir(): File {
        val dir = File(getModelsDir(), "paint")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getInstalledPaintModel(): Pair<File, PaintModelSpec>? {
        val dir = getPaintModelsDir()
        for (spec in PAINT_MODELS) {
            val f = File(dir, spec.fileName)
            if (f.exists() && f.isFile && f.length() > 100_000_000L) {
                return f to spec
            }
        }
        val anyGguf = dir.listFiles()?.firstOrNull {
            it.isFile && (it.name.endsWith(".gguf", ignoreCase = true) || it.name.endsWith(".safetensors", ignoreCase = true)) && it.length() > 100_000_000L
        } ?: return null
        val fallbackSpec = if (anyGguf.name.contains("turbo", ignoreCase = true)) PAINT_MODELS.first() else PAINT_MODELS.last()
        return anyGguf to fallbackSpec
    }

    fun isPaintModelInstalled(fileName: String): Boolean {
        val f = File(getPaintModelsDir(), fileName)
        return f.exists() && f.length() > 100_000_000L
    }

    fun deletePaintModel(fileName: String): Boolean {
        return runCatching { File(getPaintModelsDir(), fileName).delete() }.getOrDefault(false)
    }

    suspend fun downloadPaintModel(
        spec: PaintModelSpec,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val dest = File(getPaintModelsDir(), spec.fileName)
            val part = File(getPaintModelsDir(), "${spec.fileName}.part")

            var currentUrl = spec.downloadUrl
            var redirects = 0
            var conn: HttpURLConnection
            while (true) {
                conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 20_000
                    readTimeout = 45_000
                    setRequestProperty("User-Agent", "Solace-Android/0.5")
                }
                val code = conn.responseCode
                if (code in 301..308 && redirects < 6) {
                    val loc = conn.getHeaderField("Location") ?: error("Redirect missing Location")
                    conn.disconnect()
                    currentUrl = URL(URL(currentUrl), loc).toString()
                    redirects++
                } else if (code in 200..299) {
                    break
                } else {
                    conn.disconnect()
                    error("HTTP $code downloading ${spec.title}")
                }
            }

            try {
                val totalBytes = conn.contentLengthLong
                conn.inputStream.use { input ->
                    FileOutputStream(part).use { output ->
                        val buf = ByteArray(256 * 1024)
                        var copied = 0L
                        var lastReport = 0L
                        while (isActive) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            copied += read
                            val now = System.currentTimeMillis()
                            if (now - lastReport >= 150L) {
                                onProgress(copied, totalBytes)
                                lastReport = now
                            }
                        }
                        if (!isActive) {
                            part.delete()
                            error("Download cancelled")
                        }
                        onProgress(copied, totalBytes)
                    }
                }
            } finally {
                conn.disconnect()
            }

            if (dest.exists()) dest.delete()
            if (!part.renameTo(dest)) error("Failed to save painter model")
            dest
        }
    }

    // ---- VOICE PACKS (KOKORO TTS + WHISPER STT) ----
    fun getVoicePackDir(folderName: String): File {
        val root = File(getModelsDir(), "voice/$folderName")
        if (!root.exists()) root.mkdirs()
        return root
    }

    fun isVoicePackInstalled(folderName: String): Boolean {
        val dir = File(getModelsDir(), "voice/$folderName")
        if (!dir.exists()) return false
        return when (folderName) {
            "kokoro" -> dir.walkTopDown().any { it.isFile && it.name == "voices.bin" }
            "whisper" -> dir.walkTopDown().any { it.isFile && it.name.endsWith("tokens.txt") }
            else -> false
        }
    }

    fun deleteVoicePack(folderName: String): Boolean {
        val dir = File(getModelsDir(), "voice/$folderName")
        return runCatching { dir.deleteRecursively() }.getOrDefault(false)
    }

    suspend fun downloadAndExtractVoicePack(
        pack: VoicePackSpec,
        onStatus: (stage: String, progress: Float?, detail: String) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val targetDir = getVoicePackDir(pack.folderName)
            val archiveFile = File(getModelsDir(), "${pack.id}_tmp.tar.bz2")
            if (archiveFile.exists()) archiveFile.delete()

            // Step 1: Download .tar.bz2
            var currentUrl = pack.downloadUrl
            var redirects = 0
            var conn: HttpURLConnection
            while (true) {
                conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 20_000
                    readTimeout = 30_000
                    setRequestProperty("User-Agent", "Solace-Android/0.2")
                }
                val code = conn.responseCode
                if (code in 301..308 && redirects < 8) {
                    val loc = conn.getHeaderField("Location") ?: error("Redirect missing Location")
                    conn.disconnect()
                    currentUrl = URL(URL(currentUrl), loc).toString()
                    redirects++
                } else if (code in 200..299) {
                    break
                } else {
                    conn.disconnect()
                    error("HTTP $code downloading ${pack.title}")
                }
            }

            try {
                val totalBytes = conn.contentLengthLong
                conn.inputStream.use { input ->
                    FileOutputStream(archiveFile).use { output ->
                        val buf = ByteArray(128 * 1024)
                        var copied = 0L
                        var lastReport = 0L
                        while (isActive) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            copied += read
                            val now = System.currentTimeMillis()
                            if (now - lastReport >= 150L) {
                                val pct = if (totalBytes > 0L) (copied.toFloat() / totalBytes.toFloat()) * 0.8f else null
                                val det = if (totalBytes > 0L) "${formatBytes(copied)} / ${formatBytes(totalBytes)}" else formatBytes(copied)
                                onStatus("Downloading ${pack.title}...", pct, det)
                                lastReport = now
                            }
                        }
                        if (!isActive) {
                            archiveFile.delete()
                            error("Cancelled")
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }

            // Step 2: Extract .tar.bz2 safely into targetDir
            onStatus("Extracting ${pack.title}...", 0.85f, "Unpacking neural weights...")
            targetDir.deleteRecursively()
            targetDir.mkdirs()
            val canonicalTarget = targetDir.canonicalPath

            var extractedCount = 0
            FileInputStream(archiveFile).use { fis ->
                BufferedInputStream(fis, 128 * 1024).use { bis ->
                    BZip2CompressorInputStream(bis).use { bz2 ->
                        TarArchiveInputStream(bz2).use { tar ->
                            val buf = ByteArray(64 * 1024)
                            while (isActive) {
                                val entry = tar.nextEntry ?: break
                                val outFile = File(targetDir, entry.name)
                                if (!outFile.canonicalPath.startsWith(canonicalTarget)) {
                                    continue // guard against zip-slip
                                }
                                if (entry.isDirectory) {
                                    outFile.mkdirs()
                                } else {
                                    outFile.parentFile?.mkdirs()
                                    FileOutputStream(outFile).use { fos ->
                                        while (true) {
                                            val r = tar.read(buf)
                                            if (r <= 0) break
                                            fos.write(buf, 0, r)
                                        }
                                    }
                                    extractedCount++
                                    if (extractedCount % 25 == 0) {
                                        onStatus("Extracting ${pack.title}...", 0.92f, "$extractedCount files unpacked...")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            archiveFile.delete()
            if (!isActive) error("Extraction cancelled")
            targetDir
        }
    }
}
