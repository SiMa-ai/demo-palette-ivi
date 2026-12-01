package ai.sima.companion

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.*
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

fun pcmWav(pcm: ByteArray, rate: Int = 16000): ByteArray {
    val b = ByteBuffer.allocate(44 + pcm.size).order(ByteOrder.LITTLE_ENDIAN)
    b.put("RIFF".toByteArray()).putInt(36 + pcm.size).put("WAVEfmt ".toByteArray())
    b.putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
    b.put("data".toByteArray()).putInt(pcm.size).put(pcm)
    return b.array()
}

data class EnergyReading(
    val rms: Double,
    val threshold: Double,
    val peak: Double,
    val qualifyingMs: Int,
    val elapsedMs: Int,
    val speech: Boolean,
)

interface SpeechAudio {
    fun configureVad(enabled: Boolean, requireEchoCancellation: Boolean = false) {}

    fun energyMonitor(scale: Double, listener: ((EnergyReading) -> Unit)?) {}

    fun listeningCues(enabled: Boolean, volume: Float) {}

    suspend fun recordForWake(detected: suspend (Long) -> Unit): ByteArray =
        error("Local wake detector unavailable")

    suspend fun record(): ByteArray

    suspend fun recordWithUpdates(update: (ByteArray?, Float) -> Unit): ByteArray = record()

    suspend fun play(bytes: ByteArray, volume: Float, onStart: () -> Unit = {})

    fun stopRecording()

    fun stopPlayback()

    fun close()

    fun release()
}

class LocalAudio(private val context: Context) : SpeechAudio {
    private val playbackThread = android.os.HandlerThread("NeatRide-audio").apply { start() }
    private val playbackHandler = android.os.Handler(playbackThread.looper)
    @Volatile private var useVad = false
    @Volatile private var requireAec = false

    override fun configureVad(enabled: Boolean, requireEchoCancellation: Boolean) {
        useVad = enabled
        requireAec = requireEchoCancellation
    }

    @Volatile private var recording = false
    private var player: MediaPlayer? = null
    @Volatile private var energyScale = 1.0
    @Volatile private var energyListener: ((EnergyReading) -> Unit)? = null

    override fun energyMonitor(scale: Double, listener: ((EnergyReading) -> Unit)?) {
        energyScale = scale
        energyListener = listener
    }

    private var cuesEnabled = true
    private var cueVolume = .65f

    override fun listeningCues(enabled: Boolean, volume: Float) {
        cuesEnabled = enabled
        cueVolume = volume
    }

    private fun cue(start: Boolean) {
        if (!cuesEnabled || cueVolume <= 0f) return
        runCatching {
            val tone = ToneGenerator(AudioManager.STREAM_MUSIC, (cueVolume * 45).toInt())
            tone.startTone(
                if (start) ToneGenerator.TONE_PROP_BEEP else ToneGenerator.TONE_PROP_BEEP2,
                80,
            )
            playbackHandler.postDelayed({ tone.release() }, 150)
        }
    }

    override fun stopRecording() {
        recording = false
    }

    override fun stopPlayback() {
        playbackHandler.post {
            player?.release()
            player = null
        }
    }

    override suspend fun record(): ByteArray = recordWithUpdates { _, _ -> }

    override suspend fun recordForWake(detected: suspend (Long) -> Unit): ByteArray =
        capture({ _, _ -> }, detected)

    override suspend fun recordWithUpdates(update: (ByteArray?, Float) -> Unit): ByteArray =
        capture(update, null)

    private suspend fun capture(
        update: (ByteArray?, Float) -> Unit,
        wake: (suspend (Long) -> Unit)?,
    ): ByteArray =
        withContext(Dispatchers.IO) {
            check(
                context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
            ) {
                "Microphone permission is required"
            }
            val size =
                AudioRecord.getMinBufferSize(
                        16000,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                    )
                    .coerceAtLeast(4096)
            val recorder =
                AudioRecord.Builder()
                    .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(16000)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .build()
                    )
                    .setBufferSizeInBytes(size)
                    .build()
            var aec: AcousticEchoCanceler? = null
            var ns: NoiseSuppressor? = null
            var detector: LocalWakeDetector? = null
            var vad: LocalVad? = null
            try {
                check(recorder.state == AudioRecord.STATE_INITIALIZED) {
                    "Microphone is unavailable"
                }
                if (AcousticEchoCanceler.isAvailable())
                    aec =
                        AcousticEchoCanceler.create(recorder.audioSessionId)?.apply {
                            enabled = true
                        }
                if (NoiseSuppressor.isAvailable())
                    ns = NoiseSuppressor.create(recorder.audioSessionId)?.apply { enabled = true }
                check(!requireAec || aec?.enabled == true) {
                    "Barge-in requires active echo cancellation on this microphone route."
                }
                if (useVad || wake != null) vad = LocalVad(context)
                if (wake != null) detector = LocalWakeDetector(context)
                var waitingForWake = wake != null
                val preRoll = java.util.ArrayDeque<ByteArray>()
                var preRollBytes = 0
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(640)
                val endpoint = SpeechEndpoint(sensitivityScale = energyScale)
                var nextEnergyLog = 200
                var windowMaxRms = 0.0
                val energyId = android.os.SystemClock.elapsedRealtime()
                android.util.Log.i(
                    "NeatRideEnergy",
                    "start id=$energyId aec=${aec?.enabled} ns=${ns?.enabled}",
                )
                var nextPreview = 64000
                recording = true
                cue(true)
                // Finish the short start cue before capturing so it cannot become speech.
                if (cuesEnabled && cueVolume > 0f) kotlinx.coroutines.delay(100)
                if (!recording) return@withContext ByteArray(0)
                recorder.startRecording()
                // Tap to start; finish after speech followed by silence, or a second tap.
                while (recording && output.size() < 16000 * 2 * 20) {
                    currentCoroutineContext().ensureActive()
                    val count = recorder.read(buffer, 0, buffer.size)
                    check(count >= 0) { "Microphone read failed" }
                    if (count > 0) {
                        vad?.accept(buffer, count)
                        if (waitingForWake) {
                            preRoll.addLast(buffer.copyOf(count))
                            preRollBytes += count
                            while (preRollBytes > 48000) preRollBytes -= preRoll.removeFirst().size
                            val start = android.os.SystemClock.elapsedRealtime()
                            if (detector!!.accept(buffer, count) && vad?.recentSpeech == true) {
                                val computeMs = android.os.SystemClock.elapsedRealtime() - start
                                android.util.Log.i(
                                    "NeatRideWake",
                                    "detected engine=sherpa computeMs=$computeMs aec=${aec?.enabled}",
                                )
                                wake?.invoke(computeMs)
                                vad?.reset()
                                waitingForWake = false
                                for (chunk in preRoll) {
                                    output.write(chunk)
                                    endpoint.accept(chunk, chunk.size)
                                    vad?.accept(chunk, chunk.size)
                                }
                                preRoll.clear()
                            }
                            continue
                        }
                        output.write(buffer, 0, count)
                        endpoint.accept(buffer, count)
                        windowMaxRms = maxOf(windowMaxRms, endpoint.lastRms)
                        if (endpoint.elapsedMs >= nextEnergyLog || endpoint.finished) {
                            android.util.Log.i(
                                "NeatRideEnergy",
                                "id=$energyId ms=${endpoint.elapsedMs} rms=${endpoint.lastRms.toInt()} windowMax=${windowMaxRms.toInt()} threshold=${endpoint.lastThreshold.toInt()} noise=${endpoint.noiseEstimate.toInt()} qualifyingMs=${endpoint.qualifyingMs} speech=${endpoint.hasSpeech}",
                            )
                            energyListener?.invoke(
                                EnergyReading(
                                    endpoint.lastRms,
                                    endpoint.lastThreshold,
                                    endpoint.maxRms,
                                    endpoint.qualifyingMs,
                                    endpoint.elapsedMs,
                                    endpoint.hasSpeech,
                                )
                            )
                            nextEnergyLog = endpoint.elapsedMs + 200
                            windowMaxRms = 0.0
                        }
                        var peak = 0
                        for (i in 0 until count - 1 step 2) {
                            val sample =
                                ((buffer[i].toInt() and 255) or (buffer[i + 1].toInt() shl 8))
                                    .toShort()
                                    .toInt()
                            peak = maxOf(peak, kotlin.math.abs(sample))
                        }
                        val preview =
                            if (output.size() >= nextPreview) {
                                nextPreview += 64000
                                pcmWav(output.toByteArray())
                            } else null
                        update(preview, (peak / 10000f).coerceIn(0f, 1f))
                        if (vad?.finished ?: endpoint.finished) break
                    }
                }
                android.util.Log.i(
                    "NeatRideEnergy",
                    "end id=$energyId ms=${endpoint.elapsedMs} maxRms=${endpoint.maxRms.toInt()} activeMs=${endpoint.activeMs} qualifyingMs=${endpoint.qualifyingMs} speech=${endpoint.hasSpeech}",
                )
                android.util.Log.i(
                    "NeatRideAudio",
                    "Capture complete: speech=${endpoint.hasSpeech}, durationMs=${output.size() / 32}, auto=${endpoint.finished}",
                )
                if (vad?.hasSpeech ?: endpoint.hasSpeech) pcmWav(output.toByteArray())
                else ByteArray(0)
            } finally {
                recording = false
                runCatching { recorder.stop() }
                vad?.close()
                detector?.close()
                aec?.release()
                ns?.release()
                recorder.release()
                cue(false)
            }
        }

    override suspend fun play(bytes: ByteArray, volume: Float, onStart: () -> Unit) =
        withContext(Dispatchers.IO) {
            stopPlayback()
            val file = java.io.File(context.cacheDir, "neatride-${UUID.randomUUID()}.wav")
            withContext(Dispatchers.IO) { file.writeBytes(bytes) }
            kotlinx.coroutines.suspendCancellableCoroutine<Unit> { continuation ->
                playbackHandler.post {
                    if (!continuation.isActive) {
                        file.delete()
                        return@post
                    }
                    val media = MediaPlayer()
                    player = media
                    fun finish(error: Boolean) {
                        if (player === media) player = null
                        runCatching { media.release() }
                        file.delete()
                        if (continuation.isActive) {
                            if (error)
                                continuation.resumeWith(
                                    Result.failure(IllegalStateException("Audio playback failed"))
                                )
                            else continuation.resumeWith(Result.success(Unit))
                        }
                    }
                    continuation.invokeOnCancellation {
                        playbackHandler.post {
                            if (player === media) player = null
                            runCatching { media.release() }
                            file.delete()
                        }
                    }
                    media.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    media.setVolume(volume, volume)
                    media.setOnCompletionListener { finish(false) }
                    media.setOnErrorListener { _, _, _ ->
                        finish(true)
                        true
                    }
                    media.setOnPreparedListener {
                        onStart()
                        it.start()
                    }
                    runCatching {
                        media.setDataSource(file.absolutePath)
                        media.prepareAsync()
                    }
                        .onFailure { finish(true) }
                }
            }
        }

    override fun close() {
        stopRecording()
        stopPlayback()
    }

    override fun release() {
        stopRecording()
        playbackHandler.post {
            player?.release()
            player = null
            playbackThread.quitSafely()
        }
    }
}
