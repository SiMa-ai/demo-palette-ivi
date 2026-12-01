package ai.sima.companion

import org.junit.Assert.*
import org.junit.Test

class SpeechChunksTest {
    @Test
    fun separatesSentencesWithoutLosingContent() {
        assertEquals(
            listOf("Washer fluid is low.", "Check your tires!", "Anything else?"),
            speechChunks("Washer fluid is low. Check your tires! Anything else?"),
        )
    }

    @Test
    fun preservesDecimalsAndFinalUnpunctuatedText() {
        assertEquals(
            listOf("Pressure is 35.5 psi.", "Battery is 78%"),
            speechChunks("Pressure is 35.5 psi. Battery is 78%"),
        )
        assertTrue(speechChunks("   ").isEmpty())
    }

    @Test
    fun longReplyStartsAtNaturalClauseAndPreservesEveryWord() {
        val text =
            "Your front tires are at 35.5 PSI and your rear tires are at 36 PSI, while the washer fluid is low and the tires need inspection."
        val chunks = speechChunks(text)
        assertEquals(2, chunks.size)
        assertEquals(text, chunks.joinToString(" "))
        assertTrue(chunks[0].endsWith("36 PSI,"))
    }

    @Test
    fun neverSplitsThousandsOrShortListsOrUnpunctuatedText() {
        for (text in
            listOf(
                "Your range is 1,234 miles.",
                "Front left, front right, rear left, rear right.",
                "This is a long reply without a natural clause boundary ".repeat(4).trim(),
            )) assertEquals(listOf(text), speechChunks(text))
    }
}
