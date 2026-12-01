package ai.sima.companion

internal object TripPlan {
    fun afterAddingStop(
        current: Destination,
        remaining: List<Destination>,
        arrived: Boolean,
    ): List<Destination> = if (arrived) remaining else listOf(current) + remaining

    fun navigationQuery(text: String): String? =
        Regex(
                "^(?:hey[, ]+)?(?:navigate(?: me)? to|let's go to|lets go to|take me to|drive to|start navigation to)\\s+(.+?)[.!?]*$",
                RegexOption.IGNORE_CASE,
            )
            .matchEntire(text.trim())
            ?.groupValues
            ?.get(1)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    fun stopQuery(text: String): String? =
        Regex(
                "^(?:hey[, ]+)?(?:i want to|i'd like to|can we|let's|please)?\\s*(?:stop at|stop for|make a stop at|add a stop at)\\s+(.+?)[.!?]*$",
                RegexOption.IGNORE_CASE,
            )
            .matchEntire(text.trim())
            ?.groupValues
            ?.get(1)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
}
