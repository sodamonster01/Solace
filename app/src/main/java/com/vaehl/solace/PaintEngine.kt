package com.vaehl.solace

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import io.aatricks.llmedge.image.diffusion.GenerateParams
import io.aatricks.llmedge.image.diffusion.StableDiffusion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.random.Random

data class PaintResult(
    val file: File,
    val bitmap: Bitmap,
    val latencyMs: Long,
    val backendLabel: String,
    val steps: Int,
)

class PaintEngine(private val context: Context) {

    private val mutex = Mutex()
    @Volatile private var activeSd: StableDiffusion? = null

    fun getPaintingsDir(): File {
        val dir = File(context.filesDir, "paintings")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun cancelActive() {
        runCatching { activeSd?.cancelGeneration() }
    }

    suspend fun paint(
        modelFile: File,
        spec: PaintModelSpec,
        prompt: String,
        onStage: (String) -> Unit = {},
    ): Result<PaintResult> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                if (!modelFile.exists() || !modelFile.isFile) {
                    error("Painter model file missing: ${modelFile.name}")
                }
                val startMs = System.currentTimeMillis()
                val cpuThreads = (Runtime.getRuntime().availableProcessors() - 2).coerceIn(4, 6)
                val backendLabel = "ARM CPU (${cpuThreads}T)"
                Log.i("SolacePaint", "Starting paint: model=${modelFile.name}, threads=$cpuThreads, steps=${spec.defaultSteps}")
                onStage("Loading ${spec.title.substringBefore(" (")} on $backendLabel...")

                var sd: StableDiffusion? = null
                try {
                    // Use pure multi-threaded ARM CPU (allowVulkan = false) to avoid Imagination PowerVR
                    // Vulkan shader/fence deadlocks on Pixel 10 Pro Tensor G5.
                    sd = StableDiffusion.load(
                        context = context,
                        modelPath = modelFile.absolutePath,
                        nThreads = cpuThreads,
                        offloadToCpu = false,
                        keepClipOnCpu = true,
                        keepVaeOnCpu = true,
                        flashAttn = true,
                        vaeDecodeOnly = true,
                        sequentialLoad = false,
                        allowVulkan = false,
                    )
                    activeSd = sd

                    val loadMs = System.currentTimeMillis() - startMs
                    Log.i("SolacePaint", "Model loaded in ${loadMs}ms; running txt2img (${spec.defaultSteps} steps)...")
                    onStage("Painting 512x512 (${spec.defaultSteps} steps on $backendLabel)...")

                    val seed = Random.nextLong(1L, Int.MAX_VALUE.toLong())
                    val params = GenerateParams(
                        prompt = prompt.trim(),
                        negative = spec.defaultNegative,
                        width = 512,
                        height = 512,
                        steps = spec.defaultSteps,
                        cfgScale = spec.defaultCfg,
                        seed = seed,
                        vaeTiling = false,
                    )
                    val bitmap = sd.txt2img(params)

                    onStage("Saving painting...")
                    val outFile = File(getPaintingsDir(), "paint_${System.currentTimeMillis()}.png")
                    FileOutputStream(outFile).use { fos ->
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
                    }

                    val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                    Log.i("SolacePaint", "Painted 512x512 in ${elapsed}ms via $backendLabel -> ${outFile.name}")
                    PaintResult(
                        file = outFile,
                        bitmap = bitmap,
                        latencyMs = elapsed,
                        backendLabel = backendLabel,
                        steps = spec.defaultSteps,
                    )
                } finally {
                    activeSd = null
                    runCatching { sd?.close() }
                    Log.i("SolacePaint", "Released StableDiffusion native context")
                }
            }.onFailure { err ->
                Log.e("SolacePaint", "Paint failed: ${err.message}", err)
            }
        }
    }
}
