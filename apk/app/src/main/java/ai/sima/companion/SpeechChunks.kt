package ai.sima.companion

/** Split already-readable speech, never raw command JSON. Decimal values stay intact. */
internal fun speechChunks(text: String): List<String> =
    text
        .trim()
        .split(Regex("(?<=[.!?])\\s+"))
        .map(String::trim)
        .filter(String::isNotEmpty)
        .flatMap { sentence ->
            // Keep short sentences intact. Long answers can begin playing after
            // one natural clause; never cut a number, word, or unpunctuated phrase.
            val chunks = mutableListOf<String>()
            var remaining = sentence
            while (remaining.length > 120) {
                val boundary =
                    Regex("[,;:]\\s+").findAll(remaining).firstOrNull {
                        val end = it.range.first + 1
                        end in 45..140 &&
                            remaining.substring(0, end).split(Regex("\\s+")).size >= 7 &&
                            remaining.substring(it.range.last + 1).trim().length >= 30
                    } ?: break
                chunks += remaining.substring(0, boundary.range.first + 1)
                remaining = remaining.substring(boundary.range.last + 1)
            }
            chunks + remaining
        }
