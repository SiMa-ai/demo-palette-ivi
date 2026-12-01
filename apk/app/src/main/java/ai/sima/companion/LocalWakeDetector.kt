package ai.sima.companion

import android.content.Context
import com.k2fsa.sherpa.onnx.*

/** Streaming acoustic keyword spotting. No STT, network, or car-action interpretation. */
internal class LocalWakeDetector(context: Context) : AutoCloseable {
    private val root = "wake"
    private val detector =
        KeywordSpotter(
            context.assets,
            KeywordSpotterConfig(
                modelConfig =
                    OnlineModelConfig(
                        transducer =
                            OnlineTransducerModelConfig(
                                encoder = "$root/encoder.onnx",
                                decoder = "$root/decoder.onnx",
                                joiner = "$root/joiner.onnx",
                            ),
                        tokens = "$root/tokens.txt",
                        numThreads = 1,
                        provider = "cpu",
                    ),
                keywordsFile = "$root/keywords.txt",
                keywordsThreshold = .25f,
                keywordsScore = 1.5f,
                numTrailingBlanks = 1,
            ),
        )
    private val stream = detector.createStream()

    fun accept(bytes: ByteArray, count: Int): Boolean {
        val samples =
            FloatArray(count / 2) { i ->
                ((bytes[i * 2].toInt() and 255) or (bytes[i * 2 + 1].toInt() shl 8)).toShort() /
                    32768f
            }
        stream.acceptWaveform(samples, 16000)
        while (detector.isReady(stream)) {
            detector.decode(stream)
            if (detector.getResult(stream).keyword.isNotEmpty()) {
                detector.reset(stream)
                return true
            }
        }
        return false
    }

    override fun close() {
        stream.release()
        detector.release()
    }
}
