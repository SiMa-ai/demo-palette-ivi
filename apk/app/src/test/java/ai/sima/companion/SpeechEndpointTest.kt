package ai.sima.companion

import org.junit.Assert.*
import org.junit.Test

class SpeechEndpointTest {
    private fun feed(gate: SpeechEndpoint, ms: Int, amplitude: Int) {
        val pcm = ByteArray(640)
        for (i in 0 until 320) {
            val value = if (i % 2 == 0) amplitude else -amplitude
            pcm[i * 2] = value.toByte()
            pcm[i * 2 + 1] = (value shr 8).toByte()
        }
        repeat(ms / 20) { gate.accept(pcm, pcm.size) }
    }

    @Test
    fun sensitivityChangesEnergyGateWithoutChangingMinimumSpeechDuration() {
        val normal = SpeechEndpoint()
        feed(normal, 500, 35)
        assertFalse(normal.hasSpeech)
        val sensitive = SpeechEndpoint(sensitivityScale = .6)
        feed(sensitive, 220, 35)
        assertFalse(sensitive.hasSpeech)
        feed(sensitive, 20, 35)
        assertTrue(sensitive.hasSpeech)
        val noisy = SpeechEndpoint(sensitivityScale = 1.4)
        feed(noisy, 400, 50)
        assertFalse(noisy.hasSpeech)
    }

    @Test
    fun submitsAfterSpeechAndPause() {
        val gate = SpeechEndpoint()
        feed(gate, 400, 1200)
        feed(gate, 880, 0)
        assertTrue(gate.hasSpeech)
        assertFalse(gate.finished)
        feed(gate, 20, 0)
        assertTrue(gate.finished)
    }

    @Test
    fun continuedSpeechResetsPause() {
        val gate = SpeechEndpoint()
        feed(gate, 400, 1200)
        feed(gate, 600, 0)
        feed(gate, 400, 1200)
        feed(gate, 600, 0)
        assertFalse(gate.finished)
        feed(gate, 300, 0)
        assertTrue(gate.finished)
    }

    @Test
    fun silenceTimesOutWithoutSpeech() {
        val gate = SpeechEndpoint()
        feed(gate, 7000, 15)
        assertTrue(gate.finished)
        assertFalse(gate.hasSpeech)
    }

    @Test
    fun isolatedClickDoesNotSubmit() {
        val gate = SpeechEndpoint()
        feed(gate, 20, 5000)
        feed(gate, 6980, 0)
        assertTrue(gate.finished)
        assertFalse(gate.hasSpeech)
    }

    @Test
    fun quietMicrophoneSpeechStillSubmits() {
        val gate = SpeechEndpoint()
        feed(gate, 400, 10)
        feed(gate, 500, 85)
        feed(gate, 900, 10)
        assertTrue(gate.hasSpeech)
        assertTrue(gate.finished)
    }

    @Test
    fun continuousSoundHasBoundedRecording() {
        val gate = SpeechEndpoint()
        feed(gate, 20000, 1200)
        assertTrue(gate.finished)
    }
}
