package dev.ytkara.extract

import kotlinx.serialization.Serializable

/** A music genre the TV and phone searches can be narrowed to. Its [term] is added to the YouTube query. */
data class Genre(
    val name: String,
    /** Words added to the query; tuned for what finds karaoke versions of that genre. */
    val term: String,
    val emoji: String,
    /** Tile color, as a hue from 0 to 1. */
    val hue: Float,
) {
    companion object {
        val all = listOf(
            Genre("Pop", "pop", "🎤", 0.92f),
            Genre("Rock", "rock", "🎸", 0.0f),
            Genre("Country", "country", "🤠", 0.08f),
            Genre("R&B", "r&b soul", "🎷", 0.75f),
            Genre("Hip-Hop", "hip hop rap", "🎧", 0.6f),
            Genre("Ballads", "ballad love song", "💖", 0.97f),
            Genre("Disney", "disney", "🏰", 0.55f),
            Genre("Broadway", "broadway musical", "🎭", 0.82f),
            Genre("Latin", "latin", "💃", 0.04f),
            Genre("K-Pop", "k-pop", "🌟", 0.88f),
            Genre("Jazz", "jazz standards", "🎺", 0.12f),
            Genre("Duets", "duet", "👫", 0.3f),
        )

        fun named(name: String?): Genre? = all.firstOrNull { it.name == name }
    }
}

/** A genre tile for the phone. Its name is what `/api/search?genre=` takes. */
@Serializable
data class GenreDto(val name: String, val emoji: String, val hue: Float)
