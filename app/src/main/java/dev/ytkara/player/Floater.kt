package dev.ytkara.player

import kotlin.random.Random

/** One emoji drifting up the TV screen after a phone sends a reaction. */
data class Floater(
    val id: Long,
    val emoji: String,
    /** Start position as a fraction of the screen (0…1 each way, from the top left). */
    val x: Float,
    val y: Float,
    /** Milliseconds after the press before it shows, so a burst doesn't appear all at once. */
    val delayMs: Int,
    /** Font size in sp. */
    val size: Float,
) {
    companion object {
        const val LIFETIME_MS = 3_000L
        /** Emojis per press, so one press reads as a small burst. */
        const val PER_PRESS = 3
        /** Share of floaters kept to the side bands, away from the lyrics in the middle. */
        const val SIDE_SHARE = 0.85f
        /** Width of each side band, as a fraction of the screen. */
        const val SIDE_BAND = 0.2f

        private var nextId = 0L

        fun emojis(reaction: Reaction): List<String> = when (reaction) {
            Reaction.CLAP -> listOf("👏")
            Reaction.OVATION -> listOf("🙌", "🎉", "👏")
            Reaction.BOO -> listOf("👎", "🍅")
            Reaction.LAUGH -> listOf("😂", "🤣")
        }

        /**
         * A burst for one press: mostly in the side bands, now and then across the top, where
         * karaoke lyrics rarely sit.
         */
        fun burst(reaction: Reaction, random: Random = Random.Default): List<Floater> {
            val emojis = emojis(reaction)
            return List(PER_PRESS) { index ->
                val x: Float
                val y: Float
                if (random.nextFloat() < SIDE_SHARE) {
                    val offset = random.between(0.04f, SIDE_BAND)
                    x = if (random.nextBoolean()) offset else 1 - offset
                    y = random.between(0.35f, 0.9f)
                } else {
                    x = random.between(SIDE_BAND, 1 - SIDE_BAND)
                    y = random.between(0.22f, 0.32f)
                }
                Floater(
                    id = synchronized(this) { nextId++ },
                    emoji = emojis[index % emojis.size],
                    x = x,
                    y = y,
                    delayMs = index * 180 + random.nextInt(0, 100),
                    // tvOS draws these at 84…120 pt on a 1920-wide screen; the stick is 960 dp wide.
                    size = random.between(42f, 60f),
                )
            }
        }

        private fun Random.between(from: Float, to: Float) = from + nextFloat() * (to - from)
    }
}
