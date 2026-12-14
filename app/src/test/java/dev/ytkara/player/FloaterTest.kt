package dev.ytkara.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class FloaterTest {
    @Test fun burstUsesTheReactionsEmojis() {
        val random = Random(1)
        for (reaction in Reaction.entries) {
            val burst = Floater.burst(reaction, random)
            assertEquals(Floater.PER_PRESS, burst.size)
            assertTrue(burst.all { it.emoji in Floater.emojis(reaction) })
        }
    }

    @Test fun mostlyOnTheSidesAndNeverOverTheLyrics() {
        val random = Random(42)
        val floaters = (0 until 400).flatMap { Floater.burst(Reaction.LAUGH, random) }
        val band = Floater.SIDE_BAND
        val onSides = floaters.filter { it.x <= band || it.x >= 1 - band }
        assertTrue(onSides.size.toDouble() / floaters.size > 0.8)
        // The rest stay near the top, above where lyrics usually run.
        assertTrue(floaters.filter { it.x > band && it.x < 1 - band }.all { it.y < 0.33f })
        assertTrue(floaters.all { it.x in 0f..1f && it.y in 0f..1f })
        assertEquals(floaters.size, floaters.map { it.id }.toSet().size)
    }

    @Test fun reactionNames() {
        assertEquals(Reaction.CLAP, Reaction.of("clap"))
        assertEquals(null, Reaction.of("whistle"))
    }
}
