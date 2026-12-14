package dev.ytkara.queue

import dev.ytkara.extract.SearchResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Each singer's saved songs, kept on the TV so they outlast the phone browser's storage and the
 * TV's address changing. Singers are told apart by name only (no accounts): "ana" and " Ana " are
 * the same list. Safe from any thread.
 */
class FavoritesStore(
    saved: String? = null,
    private val save: (String) -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
) {
    @Serializable
    private data class Book(val songs: List<SearchResult>, val updated: Long)

    private val lock = Any()
    private val books: MutableMap<String, Book> = saved
        ?.let { runCatching { json.decodeFromString(booksSerializer, it) }.getOrNull() }
        .orEmpty()
        .toMutableMap()

    /** Newest first. */
    fun songs(singer: String): List<SearchResult> = synchronized(lock) {
        key(singer)?.let { books[it]?.songs }.orEmpty()
    }

    /** Saves [song] at the top of [singer]'s list (moving it there if it's already saved). */
    fun add(song: SearchResult, singer: String): List<SearchResult> = synchronized(lock) {
        val key = key(singer) ?: return emptyList()
        val songs = listOf(song) + books[key]?.songs.orEmpty().filter { it.url != song.url }
        books[key] = Book(songs.take(MAX_PER_SINGER), now())
        persist(keeping = key)
        books[key]?.songs.orEmpty()
    }

    fun remove(url: String, singer: String): List<SearchResult> = synchronized(lock) {
        val key = key(singer) ?: return emptyList()
        val book = books[key] ?: return emptyList()
        val songs = book.songs.filter { it.url != url }
        if (songs.isEmpty()) books.remove(key) else books[key] = Book(songs, now())
        persist(keeping = key)
        books[key]?.songs.orEmpty()
    }

    private fun persist(keeping: String) {
        var data = json.encodeToString(booksSerializer, books.toMap())
        // Over the size limit: drop whole lists, oldest first, never the one just changed.
        while (data.length > MAX_BYTES) {
            val oldest = books.filterKeys { it != keeping }.minByOrNull { it.value.updated }?.key ?: break
            books.remove(oldest)
            data = json.encodeToString(booksSerializer, books.toMap())
        }
        save(data)
    }

    companion object {
        const val MAX_PER_SINGER = 200
        /** Keeps the saved file small on the stick; the lists changed longest ago go first. */
        const val MAX_BYTES = 400_000
        private val json = Json { ignoreUnknownKeys = true }
        private val booksSerializer = MapSerializer(String.serializer(), Book.serializer())

        /** The name a list is filed under, or null when there's no name. */
        fun key(singer: String): String? {
            val words = singer.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
            return words.ifEmpty { null }?.take(QueueRepository.MAX_SINGER)?.lowercase()
        }
    }
}
