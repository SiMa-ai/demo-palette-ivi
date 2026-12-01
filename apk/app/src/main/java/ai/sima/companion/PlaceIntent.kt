package ai.sima.companion

internal object PlaceIntent {
    fun category(text: String): String? {
        val value = text.lowercase().replace('’', '\'').trim()
        if (Regex("\\b(don't|do not|no|not)\\b").containsMatchIn(value)) return null
        val request =
            Regex("\\b(find|search|nearby|nearest|near me|stop for|grab|where|looking for)\\b")
                .containsMatchIn(value)
        if (!request) return null
        return when {
            Regex("\\b(coffee|cafe|cafes|café|cafés|coffeehouse)\\b").containsMatchIn(value) ->
                "cafe"
            Regex("\\b(restaurant|restaurants|lunch|dinner|food)\\b").containsMatchIn(value) ->
                "restaurant"
            Regex("\\b(gas station|gas stations|fuel)\\b").containsMatchIn(value) -> "fuel"
            Regex("\\b(charger|chargers|charging station|charging stations)\\b")
                .containsMatchIn(value) -> "charging_station"
            else -> null
        }
    }

    fun selection(text: String): Int? =
        when (text.lowercase().trim().trimEnd('.', '!')) {
            "the first one",
            "first one",
            "take me to the first one",
            "option one" -> 0
            "the second one",
            "second one",
            "take me to the second one",
            "option two" -> 1
            "the third one",
            "third one",
            "take me to the third one",
            "option three" -> 2
            "the fourth one",
            "fourth one",
            "option four" -> 3
            "the fifth one",
            "fifth one",
            "option five" -> 4
            else -> null
        }
}
