package ai.sima.companion

import org.junit.Assert.*
import org.junit.Test

class WakePhraseTest {
    @Test
    fun acceptsWakeAndPreservesCommandForGemma() {
        assertEquals("I'm feeling cold.", WakePhrase.command("Hey SiMa, I'm feeling cold."))
        assertEquals("", WakePhrase.command("Hey Sima!"))
        assertEquals("", WakePhrase.command("hey zima"))
        assertEquals("open my windows", WakePhrase.command("Hey Zima, open my windows"))
        assertEquals("", WakePhrase.command("hey sema"))
        assertEquals("", WakePhrase.command("hey seema"))
        assertEquals("", WakePhrase.command("Hey, SEMA."))
        assertEquals("open my windows", WakePhrase.command("Hey Seema, open my windows"))
        assertEquals("open my windows", WakePhrase.command("Hey Si Ma, open my windows"))
    }

    @Test
    fun ordinarySpeechAndMentionDoNotActivate() {
        listOf(
                "I'm cold",
                "They said hey Sima",
                "Hey Simon",
                "Hey similar",
                "Hey Zimatic",
                "They said hey Zima",
                "Sima open windows",
            )
            .forEach { assertNull(it, WakePhrase.command(it)) }
    }
}
