package com.vaehl.solace

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.util.Log
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

data class KokoroVoice(
    val id: String,
    val sid: Int,
    val label: String,
    val style: String,
)

data class VoiceStatus(
    val ttsLoaded: Boolean = false,
    val ttsSpeakers: Int = 0,
    val sttLoaded: Boolean = false,
    val isSpeaking: Boolean = false,
    val isListening: Boolean = false,
    val error: String? = null,
)

class VoiceEngine(private val context: Context) {

    companion object {
        // Kokoro en-v0_19 11 built-in voices (sid 0..10)
        val KOKORO_VOICES = listOf(
            KokoroVoice("af_bella",    1, "Bella (US F)",    "Warm & expressive"),
            KokoroVoice("af_sky",      4, "Sky (US F)",      "Bright & friendly"),
            KokoroVoice("af_sarah",    3, "Sarah (US F)",    "Soft & calm"),
            KokoroVoice("af_nicole",   2, "Nicole (US F)",   "Intimate & smooth"),
            KokoroVoice("af",          0, "Solace (US F)",   "Balanced neutral"),
            KokoroVoice("bf_emma",     7, "Emma (UK F)",     "Crisp British"),
            KokoroVoice("bf_isabella", 8, "Isabella (UK F)", "Warm British"),
            KokoroVoice("am_michael",  6, "Michael (US M)",  "Grounded co-pilot"),
            KokoroVoice("am_adam",     5, "Adam (US M)",     "Deep narrator"),
            KokoroVoice("bm_george",   9, "George (UK M)",   "Dry British"),
            KokoroVoice("bm_lewis",   10, "Lewis (UK M)",    "Calm British"),
        )

        fun resolveSpeakerId(voiceId: String, maxSpeakers: Int): Int {
            val found = KOKORO_VOICES.firstOrNull { it.id == voiceId }
            val sid = when {
                found != null -> found.sid
                voiceId == "af_heart" -> 1 // map Phase 1 default -> Bella (warmest en-v0_19 voice)
                else -> 1
            }
            return if (maxSpeakers > 0) sid.coerceIn(0, maxSpeakers - 1) else sid
        }

        fun cleanTextForSpeech(raw: String): String {
            return raw
                .replace(Regex("```[\\s\\S]*?```"), " code block. ")
                .replace(Regex("[*_`#~>|\\[\\]]"), "")
                .replace(Regex("\\s+"), " ")
                .trim()
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val ttsMutex = Mutex()
    private val sttMutex = Mutex()

    private var tts: OfflineTts? = null
    private var stt: OfflineRecognizer? = null

    @Volatile private var currentTrack: AudioTrack? = null
    private val speakingFlag = AtomicBoolean(false)
    private val stopSpeechFlag = AtomicBoolean(false)
    private val listeningFlag = AtomicBoolean(false)

    private var speechChannel = Channel<Pair<String, Int>>(Channel.UNLIMITED)
    private var speechWorkerJob: Job? = null

    private var recordJob: Job? = null
    private val recordedSamples = mutableListOf<FloatArray>()
    private val recordLock = Any()

    var onStatusChanged: ((VoiceStatus) -> Unit)? = null
    var onMicLevel: ((Float) -> Unit)? = null

    fun currentStatus(error: String? = null): VoiceStatus = VoiceStatus(
        ttsLoaded = tts != null,
        ttsSpeakers = runCatching { tts?.numSpeakers() ?: 0 }.getOrDefault(0),
        sttLoaded = stt != null,
        isSpeaking = speakingFlag.get(),
        isListening = listeningFlag.get(),
        error = error,
    )

    private fun notifyStatus(err: String? = null) {
        onStatusChanged?.invoke(currentStatus(err))
    }

    // ---- KOKORO-82M INT8 TTS ----
    suspend fun loadKokoro(kokoroDir: File): Result<VoiceStatus> = withContext(Dispatchers.IO) {
        ttsMutex.withLock {
            runCatching {
                val root = findDirContaining(kokoroDir, "tokens.txt")
                    ?: error("Kokoro files not found in ${kokoroDir.absolutePath}")
                val modelFile = File(root, "model.int8.onnx").takeIf { it.exists() }
                    ?: File(root, "model.onnx").takeIf { it.exists() }
                    ?: error("Kokoro model.int8.onnx missing")
                val voicesFile = File(root, "voices.bin").takeIf { it.exists() }
                    ?: error("Kokoro voices.bin missing")
                val tokensFile = File(root, "tokens.txt")
                val espeakDir = File(root, "espeak-ng-data").takeIf { it.exists() }
                    ?: error("Kokoro espeak-ng-data missing")

                runCatching { tts?.release() }
                tts = null

                val kokoroCfg = OfflineTtsKokoroModelConfig(
                    model = modelFile.absolutePath,
                    voices = voicesFile.absolutePath,
                    tokens = tokensFile.absolutePath,
                    dataDir = espeakDir.absolutePath,
                )
                val cfg = OfflineTtsConfig(
                    model = OfflineTtsModelConfig(
                        kokoro = kokoroCfg,
                        numThreads = 4,
                        debug = false,
                        provider = "cpu",
                    ),
                )
                tts = OfflineTts(assetManager = null, config = cfg)
                ensureSpeechWorker()
                val st = currentStatus()
                notifyStatus()
                st
            }
        }
    }

    suspend fun unloadTts() = withContext(Dispatchers.IO) {
        stopSpeaking()
        ttsMutex.withLock {
            runCatching { tts?.release() }
            tts = null
            notifyStatus()
        }
    }

    private fun ensureSpeechWorker() {
        if (speechWorkerJob?.isActive == true) return
        speechWorkerJob = scope.launch {
            for ((sentence, sid) in speechChannel) {
                if (stopSpeechFlag.get()) continue
                val clean = cleanTextForSpeech(sentence)
                if (clean.isBlank()) continue
                val engine = tts ?: continue
                speakingFlag.set(true)
                notifyStatus()
                try {
                    val safeSid = sid.coerceIn(0, (engine.numSpeakers() - 1).coerceAtLeast(0))
                    val audio = engine.generate(text = clean, sid = safeSid, speed = 1.0f)
                    if (audio.samples.isEmpty()) {
                        Log.w("SolaceVoice", "Kokoro returned 0 samples for: $clean")
                        notifyStatus("Kokoro returned empty audio")
                    } else if (!stopSpeechFlag.get()) {
                        playFloatPcm(audio.samples, audio.sampleRate)
                    }
                } catch (t: Throwable) {
                    Log.e("SolaceVoice", "Kokoro TTS error", t)
                    notifyStatus("Voice error: ${t.message}")
                } finally {
                    speakingFlag.set(false)
                    notifyStatus()
                }
            }
        }
    }

    fun enqueueSpeech(text: String, voiceId: String) {
        val engine = tts ?: return
        stopSpeechFlag.set(false)
        ensureSpeechWorker()
        val sid = resolveSpeakerId(voiceId, engine.numSpeakers())
        speechChannel.trySend(text to sid)
    }

    fun speakFresh(text: String, voiceId: String) {
        stopSpeaking()
        stopSpeechFlag.set(false)
        // Split into natural sentence chunks for fast time-to-first-audio
        val chunks = splitSentences(text)
        for (c in chunks) {
            enqueueSpeech(c, voiceId)
        }
    }

    fun stopSpeaking() {
        stopSpeechFlag.set(true)
        while (speechChannel.tryReceive().isSuccess) {
            // drain queued sentences
        }
        val tr = currentTrack
        currentTrack = null
        runCatching {
            tr?.pause()
            tr?.flush()
            tr?.stop()
            tr?.release()
        }
        speakingFlag.set(false)
        notifyStatus()
    }

    private fun playFloatPcm(samples: FloatArray, sampleRate: Int) {
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_FLOAT,
        ).coerceAtLeast(4096)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        currentTrack = track
        try {
            track.play()
            var offset = 0
            val chunkSize = 2048
            while (offset < samples.size && !stopSpeechFlag.get()) {
                val len = minOf(chunkSize, samples.size - offset)
                val written = track.write(samples, offset, len, AudioTrack.WRITE_BLOCKING)
                if (written <= 0) break
                offset += written
            }
            if (!stopSpeechFlag.get()) {
                // Brief tail drain so the last syllable never clips
                Thread.sleep(140L)
            }
        } finally {
            if (currentTrack === track) currentTrack = null
            runCatching {
                track.stop()
                track.release()
            }
        }
    }

    private fun splitSentences(text: String): List<String> {
        val clean = cleanTextForSpeech(text)
        if (clean.length <= 140) return listOf(clean)
        val out = mutableListOf<String>()
        val parts = clean.split(Regex("(?<=[.!?])\\s+"))
        val cur = StringBuilder()
        for (p in parts) {
            if (cur.length + p.length > 180 && cur.isNotEmpty()) {
                out.add(cur.toString().trim())
                cur.clear()
            }
            if (cur.isNotEmpty()) cur.append(' ')
            cur.append(p)
        }
        if (cur.isNotEmpty()) out.add(cur.toString().trim())
        return out
    }

    // ---- WHISPER BASE.EN INT8 STT ----
    suspend fun loadWhisper(whisperDir: File): Result<VoiceStatus> = withContext(Dispatchers.IO) {
        sttMutex.withLock {
            runCatching {
                val root = findDirContainingSuffix(whisperDir, "-tokens.txt")
                    ?: error("Whisper files not found in ${whisperDir.absolutePath}")
                val files = root.listFiles()?.toList().orEmpty()
                val encoder = files.firstOrNull { it.name.endsWith("encoder.int8.onnx") }
                    ?: files.firstOrNull { it.name.endsWith("encoder.onnx") }
                    ?: error("Whisper encoder onnx missing")
                val decoder = files.firstOrNull { it.name.endsWith("decoder.int8.onnx") }
                    ?: files.firstOrNull { it.name.endsWith("decoder.onnx") }
                    ?: error("Whisper decoder onnx missing")
                val tokens = files.firstOrNull { it.name.endsWith("tokens.txt") }
                    ?: error("Whisper tokens.txt missing")

                runCatching { stt?.release() }
                stt = null

                val cfg = OfflineRecognizerConfig(
                    featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                    modelConfig = OfflineModelConfig(
                        whisper = OfflineWhisperModelConfig(
                            encoder = encoder.absolutePath,
                            decoder = decoder.absolutePath,
                            language = "en",
                            task = "transcribe",
                        ),
                        tokens = tokens.absolutePath,
                        numThreads = 4,
                        debug = false,
                        provider = "cpu",
                    ),
                )
                stt = OfflineRecognizer(assetManager = null, config = cfg)
                val st = currentStatus()
                notifyStatus()
                st
            }
        }
    }

    suspend fun unloadStt() = withContext(Dispatchers.IO) {
        cancelListening()
        sttMutex.withLock {
            runCatching { stt?.release() }
            stt = null
            notifyStatus()
        }
    }

    @SuppressLint("MissingPermission")
    fun startListening(): Boolean {
        if (stt == null || listeningFlag.get()) return false
        stopSpeaking()
        synchronized(recordLock) { recordedSamples.clear() }
        listeningFlag.set(true)
        notifyStatus()

        recordJob = scope.launch {
            val sampleRate = 16000
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(3200)

            val recorder = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2,
            )
            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                listeningFlag.set(false)
                notifyStatus("Microphone failed to initialize")
                runCatching { recorder.release() }
                return@launch
            }

            val shortBuf = ShortArray(1600) // 100 ms chunks
            try {
                recorder.startRecording()
                while (isActive && listeningFlag.get()) {
                    val read = recorder.read(shortBuf, 0, shortBuf.size)
                    if (read > 0) {
                        val floats = FloatArray(read)
                        var sumSq = 0.0
                        for (i in 0 until read) {
                            val v = shortBuf[i] / 32768.0f
                            floats[i] = v
                            sumSq += v * v
                        }
                        val rms = sqrt(sumSq / read).toFloat().coerceIn(0f, 1f)
                        onMicLevel?.invoke((rms * 4.5f).coerceIn(0f, 1f))
                        synchronized(recordLock) {
                            // Cap recording at ~30s (300 chunks)
                            if (recordedSamples.size < 300) {
                                recordedSamples.add(floats)
                            }
                        }
                    }
                }
            } finally {
                runCatching {
                    recorder.stop()
                    recorder.release()
                }
                onMicLevel?.invoke(0f)
            }
        }
        return true
    }

    fun cancelListening() {
        listeningFlag.set(false)
        recordJob?.cancel()
        recordJob = null
        synchronized(recordLock) { recordedSamples.clear() }
        notifyStatus()
    }

    suspend fun stopListeningAndTranscribe(): Result<String> = withContext(Dispatchers.IO) {
        listeningFlag.set(false)
        recordJob?.join()
        recordJob = null
        notifyStatus()

        val pcm: FloatArray = synchronized(recordLock) {
            val total = recordedSamples.sumOf { it.size }
            val merged = FloatArray(total)
            var pos = 0
            for (chunk in recordedSamples) {
                System.arraycopy(chunk, 0, merged, pos, chunk.size)
                pos += chunk.size
            }
            recordedSamples.clear()
            merged
        }

        if (pcm.size < 3200) {
            return@withContext Result.failure(IllegalStateException("Recording too short — hold or speak a bit longer."))
        }

        sttMutex.withLock {
            runCatching {
                val rec = stt ?: error("Whisper STT not loaded")
                val stream = rec.createStream()
                try {
                    stream.acceptWaveform(pcm, 16000)
                    rec.decode(stream)
                    rec.getResult(stream).text.trim()
                } finally {
                    stream.release()
                }
            }
        }
    }

    // ---- DIRECTORY HELPERS ----
    private fun findDirContaining(dir: File, fileName: String): File? {
        if (!dir.exists()) return null
        if (File(dir, fileName).exists()) return dir
        dir.listFiles()?.forEach { child ->
            if (child.isDirectory) {
                val found = findDirContaining(child, fileName)
                if (found != null) return found
            }
        }
        return null
    }

    private fun findDirContainingSuffix(dir: File, suffix: String): File? {
        if (!dir.exists()) return null
        if (dir.listFiles()?.any { it.isFile && it.name.endsWith(suffix) } == true) return dir
        dir.listFiles()?.forEach { child ->
            if (child.isDirectory) {
                val found = findDirContainingSuffix(child, suffix)
                if (found != null) return found
            }
        }
        return null
    }
}
