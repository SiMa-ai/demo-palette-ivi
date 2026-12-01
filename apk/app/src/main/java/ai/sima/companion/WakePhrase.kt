package ai.sima.companion

/** Activation only. The remainder always goes to Gemma4, never to a car-action parser. */
internal object WakePhrase {
    private val prefix =
        Regex(
            "^\\s*hey[ ,.!:;-]+(?:si[ .-]*ma|seema|sema|zima)\\b[ ,.!:;-]*",
            RegexOption.IGNORE_CASE,
        )

    fun command(text: String): String? =
        prefix.find(text)?.let { text.substring(it.range.last + 1).trim() }
}
