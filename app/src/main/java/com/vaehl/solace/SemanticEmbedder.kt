package com.vaehl.solace

import android.content.Context
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.EmbeddingEngine
import com.google.ai.edge.litertlm.EmbeddingEngineConfig
import com.google.ai.edge.litertlm.EmbeddingOptions
import com.google.ai.edge.litertlm.InputData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.math.sqrt

data class EmbedderStatus(
    val loaded: Boolean = false,
    val loading: Boolean = false,
    val modelName: String? = null,
    val activeBackend: String = "None",
    val cachedVectors: Int = 0,
    val error: String? = null,
)

class SemanticEmbedder(private val context: Context) {

    private val mutex = Mutex()
    private var engine: EmbeddingEngine? = null
    private var loadedModelPath: String? = null
    private var activeBackendName: String = "None"

    private val vectorCache = HashMap<String, FloatArray>()
    private val cacheFile: File
        get() = File(context.filesDir, "solace_embed_cache_v1.bin")

    init {
        loadCacheFromDisk()
    }

    fun isLoaded(): Boolean = engine != null

    fun currentStatus(error: String? = null): EmbedderStatus = EmbedderStatus(
        loaded = engine != null,
        loading = false,
        modelName = loadedModelPath?.let { File(it).name },
        activeBackend = activeBackendName,
        cachedVectors = vectorCache.size,
        error = error,
    )

    suspend fun loadModel(modelFile: File): Result<EmbedderStatus> = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                if (!modelFile.exists() || !modelFile.isFile) {
                    error("Embedding model not found: ${modelFile.absolutePath}")
                }
                closeLocked()

                val cacheDir = File(context.cacheDir, "litertlm_embed_cache").apply { mkdirs() }.absolutePath
                val isTensorFile = modelFile.name.contains("Tensor", ignoreCase = true)
                val candidates: List<Pair<String, Backend>> = if (isTensorFile) {
                    listOf(
                        "Tensor G5 NPU" to Backend.GOOGLE_TENSOR(),
                        "GPU" to Backend.GPU(),
                        "CPU" to Backend.CPU(),
                    )
                } else {
                    listOf(
                        "GPU" to Backend.GPU(),
                        "Tensor NPU" to Backend.GOOGLE_TENSOR(),
                        "CPU" to Backend.CPU(),
                    )
                }

                var created: EmbeddingEngine? = null
                var chosen = "None"
                var lastErr: Throwable? = null

                for ((name, backend) in candidates) {
                    try {
                        val cfg = EmbeddingEngineConfig(
                            modelPath = modelFile.absolutePath,
                            backend = backend,
                            cacheDir = cacheDir,
                        )
                        val eng = EmbeddingEngine(cfg)
                        eng.initialize()
                        created = eng
                        chosen = name
                        break
                    } catch (t: Throwable) {
                        Log.w("SolaceEmbed", "Embedder init failed on $name: ${t.message}")
                        lastErr = t
                    }
                }

                if (created == null) {
                    throw (lastErr ?: IllegalStateException("Failed to initialize EmbeddingGemma"))
                }

                engine = created
                loadedModelPath = modelFile.absolutePath
                activeBackendName = chosen
                currentStatus()
            }
        }
    }

    suspend fun unload() = withContext(Dispatchers.IO) {
        mutex.withLock {
            closeLocked()
        }
    }

    private fun closeLocked() {
        runCatching { engine?.close() }
        engine = null
        loadedModelPath = null
        activeBackendName = "None"
    }

    suspend fun embedDocumentCached(cacheKey: String, title: String, text: String): FloatArray? = withContext(Dispatchers.IO) {
        synchronized(vectorCache) {
            vectorCache[cacheKey]?.let { return@withContext it }
        }
        val vec = computeNormalized("title: $title | text: ${text.take(600)}") ?: return@withContext null
        synchronized(vectorCache) {
            vectorCache[cacheKey] = vec
        }
        vec
    }

    suspend fun embedQuery(query: String): FloatArray? = withContext(Dispatchers.IO) {
        computeNormalized("task: search result | query: ${query.trim().take(320)}")
    }

    fun getCachedVector(cacheKey: String): FloatArray? {
        synchronized(vectorCache) {
            return vectorCache[cacheKey]
        }
    }

    private suspend fun computeNormalized(input: String): FloatArray? {
        return mutex.withLock {
            val eng = engine ?: return@withLock null
            runCatching {
                val resp = eng.computeEmbedding(
                    listOf(InputData.Text(input)),
                    EmbeddingOptions(normalize = true),
                )
                l2Normalize(resp.embedding)
            }.onFailure {
                Log.w("SolaceEmbed", "computeEmbedding failed: ${it.message}")
            }.getOrNull()
        }
    }

    fun persistCacheToDisk(validKeys: Set<String>? = null) {
        runCatching {
            val snapshot: List<Pair<String, FloatArray>> = synchronized(vectorCache) {
                if (validKeys != null) {
                    vectorCache.keys.retainAll(validKeys)
                }
                vectorCache.entries.map { it.key to it.value }
            }
            val tmp = File(context.filesDir, "solace_embed_cache_v1.bin.tmp")
            DataOutputStream(BufferedOutputStream(FileOutputStream(tmp))).use { out ->
                out.writeInt(1) // magic/version
                out.writeInt(snapshot.size)
                for ((k, vec) in snapshot) {
                    out.writeUTF(k)
                    out.writeInt(vec.size)
                    for (v in vec) out.writeFloat(v)
                }
            }
            if (cacheFile.exists()) cacheFile.delete()
            tmp.renameTo(cacheFile)
        }
    }

    private fun loadCacheFromDisk() {
        runCatching {
            if (!cacheFile.exists()) return
            DataInputStream(BufferedInputStream(FileInputStream(cacheFile))).use { inp ->
                val ver = inp.readInt()
                if (ver != 1) return
                val count = inp.readInt().coerceIn(0, 50_000)
                synchronized(vectorCache) {
                    for (i in 0 until count) {
                        val k = inp.readUTF()
                        val dim = inp.readInt().coerceIn(0, 4096)
                        val arr = FloatArray(dim) { inp.readFloat() }
                        vectorCache[k] = arr
                    }
                }
            }
        }
    }

    companion object {
        fun dot(a: FloatArray, b: FloatArray): Double {
            if (a.size != b.size || a.isEmpty()) return 0.0
            var sum = 0.0
            for (i in a.indices) {
                sum += a[i].toDouble() * b[i].toDouble()
            }
            return sum
        }

        private fun l2Normalize(v: FloatArray): FloatArray {
            var sumSq = 0.0
            for (x in v) sumSq += x.toDouble() * x.toDouble()
            val norm = sqrt(sumSq)
            if (norm <= 1e-9) return v
            val out = FloatArray(v.size)
            val inv = (1.0 / norm).toFloat()
            for (i in v.indices) out[i] = v[i] * inv
            return out
        }
    }
}
