package dev.ytkara.queue

import dev.ytkara.extract.SearchResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FavoritesStoreTest {
    private fun song(n: Int, title: String = "Song $n") = SearchResult("https://www.youtube.com/watch?v=song$n", title, durationSec = 200)

    @Test fun namesMatchIgnoringCaseAndSpaces() {
        val store = FavoritesStore()
        store.add(song(1), "  Ana   Maria ")
        assertEquals(listOf("Song 1"), store.songs("ana maria").map { it.title })
        assertTrue(store.songs("Ana").isEmpty())
        assertTrue(store.add(song(2), "   ").isEmpty())
        assertNull(FavoritesStore.key(" \n "))
    }

    @Test fun newestFirstAndNoDuplicates() {
        val store = FavoritesStore()
        store.add(song(1), "Ana")
        store.add(song(2), "Ana")
        assertEquals(listOf("Song 1 again", "Song 2"), store.add(song(1, "Song 1 again"), "Ana").map { it.title })
        assertEquals(listOf("Song 1 again"), store.remove(song(2).url, "ANA").map { it.title })
        assertTrue(store.remove(song(1).url, "ana").isEmpty())
    }

    @Test fun keepsAtMostTheLimitPerSinger() {
        val store = FavoritesStore()
        for (n in 1..FavoritesStore.MAX_PER_SINGER + 5) store.add(song(n), "Ana")
        val list = store.songs("Ana")
        assertEquals(FavoritesStore.MAX_PER_SINGER, list.size)
        assertEquals("Song ${FavoritesStore.MAX_PER_SINGER + 5}", list.first().title)
    }

    @Test fun savedListsComeBack() {
        var saved: String? = null
        val first = FavoritesStore(save = { saved = it })
        first.add(song(1), "Ana")
        first.add(song(2), "Ben")
        val again = FavoritesStore(saved)
        assertEquals(listOf("Song 1"), again.songs("ana").map { it.title })
        assertEquals(listOf("Song 2"), again.songs("ben").map { it.title })
        assertTrue(FavoritesStore("junk").songs("ana").isEmpty())
    }

    @Test fun dropsTheOldestListsWhenTooBig() {
        var clock = 0L
        val store = FavoritesStore(now = { ++clock })
        val long = "x".repeat(190)
        // About 300 bytes a song: 30 singers × 60 songs is well over the limit.
        for (singer in 0 until 30) {
            for (n in 0 until 60) store.add(song(singer * 100 + n, long), "Singer $singer")
        }
        assertTrue(store.songs("Singer 0").isEmpty())
        assertEquals(60, store.songs("Singer 29").size)
    }
}
