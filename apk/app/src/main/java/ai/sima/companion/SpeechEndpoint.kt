package ai.sima.companion

/** Small PCM energy gate, not a speech recognizer. All durations use captured samples. */
internal class SpeechEndpoint(
    private val sampleRate: Int = 16000,
    private val sensitivityScale: Double = 1.0,
) {
    private var elapsed = 0
    private var voiced = 0
    private var quiet = 0
    private var noise = 8.0
    var lastRms = 0.0
        private set

    var lastThreshold = 45.0
        private set

    var maxRms = 0.0
        private set

    var activeSamples = 0
        private set

    val elapsedMs
        get() = elapsed * 1000 / sampleRate

    val qualifyingMs
        get() = voiced * 1000 / sampleRate

    val activeMs
        get() = activeSamples * 1000 / sampleRate

    val noiseEstimate
        get() = noise

    val hasSpeech: Boolean
        get() = voiced >= sampleRate * 240 / 1000

    var finished = false
        private set

    fun accept(pcm: ByteArray, count: Int) {
        var sum = 0.0
        val samples = count / 2
        if (samples == 0 || finished) return
        for (i in 0 until samples * 2 step 2) {
            val value =
                ((pcm[i].toInt() and 255) or (pcm[i + 1].toInt() shl 8)).toShort().toDouble()
            sum += value * value
        }
        val rms = kotlin.math.sqrt(sum / samples)
        elapsed += samples
        lastRms = rms
        lastThreshold = maxOf(45.0, noise * 2.5) * sensitivityScale
        maxRms = maxOf(maxRms, rms)
        val active = rms >= lastThreshold
        if (active) activeSamples += samples
        if (active) {
            voiced += samples
            quiet = 0
        } else {
            quiet += samples
            if (!hasSpeech) {
                noise = noise * .95 + rms * .05
                if (quiet >= sampleRate / 5) voiced = 0 // Ignore isolated clicks.
            }
        }
        finished =
            (hasSpeech && quiet >= sampleRate * 900 / 1000) ||
                (!hasSpeech && elapsed >= sampleRate * 7) ||
                elapsed >= sampleRate * 20
    }
}
