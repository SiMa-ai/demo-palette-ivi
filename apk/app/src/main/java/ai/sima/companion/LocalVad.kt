package ai.sima.companion

import android.content.Context
import com.k2fsa.sherpa.onnx.*

/** Silero on the same echo-processed PCM used by the wake detector. */
internal class LocalVad(context: Context) : AutoCloseable {
    private val vad =
        Vad(
            context.assets,
            VadModelConfig(
                sileroVadModelConfig =
                    SileroVadModelConfig(
                        model = "wake/silero_vad.onnx",
                        threshold = .5f,
                        minSilenceDuration = .65f,
                        minSpeechDuration = .16f,
                        windowSize = 512,
                        maxSpeechDuration = 20f,
                    ),
                numThreads = 1,
            ),
        )
    var speech = false
        private set

    var hasSpeech = false
        private set

    var elapsedMs = 0
        private set

    private var lastSpeechMs = -10000
    val recentSpeech
        get() = elapsedMs - lastSpeechMs <= 500

    val finished
        get() = (hasSpeech && !speech) || (!hasSpeech && elapsedMs >= 7000)

    fun accept(bytes: ByteArray, count: Int) {
        val pcm =
            FloatArray(count / 2) { i ->
                ((bytes[2 * i].toInt() and 255) or (bytes[2 * i + 1].toInt() shl 8)).toShort() /
                    32768f
            }
        vad.acceptWaveform(pcm)
        elapsedMs += count / 32
        speech = vad.isSpeechDetected()
        if (speech) {
            hasSpeech = true
            lastSpeechMs = elapsedMs
        }
        while (!vad.empty()) vad.pop()
    }

    fun reset() {
        vad.reset()
        speech = false
        hasSpeech = false
        elapsedMs = 0
        lastSpeechMs = -10000
    }

    override fun close() = vad.release()
}
