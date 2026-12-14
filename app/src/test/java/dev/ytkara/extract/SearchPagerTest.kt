package dev.ytkara.extract

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchPagerTest {
    private fun songs(range: IntRange) = range.map { SearchResult("https://www.youtube.com/watch?v=$it", "Song $it") }

    /** YouTube pages of [perPage] songs, [pages] of them, with a continuation token between. */
    private fun pages(perPage: Int, pages: Int): suspend (String?) -> SearchPage = { token ->
        val page = token?.toInt() ?: 0
        val first = page * perPage + 1
        SearchPage(songs(first until first + perPage), if (page + 1 < pages) "${page + 1}" else null)
    }

    @Test fun handsOutFifteenAtATime() = runTest {
        val pager = SearchPager(pages(perPage = 12, pages = 4)) // 48 songs, pages smaller than a batch
        assertEquals((1..15).map { "Song $it" }, pager.next().map { it.title })
        assertEquals((16..30).map { "Song $it" }, pager.next().map { it.title })
        assertEquals(15, pager.next().size)
        assertEquals(listOf("Song 46", "Song 47", "Song 48"), pager.next().map { it.title })
        assertFalse(pager.hasMore)
        assertTrue(pager.next().isEmpty())
    }

    @Test fun dropsSongsSeenOnEarlierPages() = runTest {
        val pager = SearchPager { token -> if (token == null) SearchPage(songs(1..10), "2") else SearchPage(songs(6..20), null) }
        val all = pager.next() + pager.next()
        assertEquals(20, all.size)
        assertEquals(20, all.map { it.url }.toSet().size)
    }

    @Test fun stopsWhenYouTubeKeepsSendingNothing() = runTest {
        assertTrue(SearchPager { SearchPage(emptyList(), "again") }.next().isEmpty())
    }

    @Test fun phoneBatchFillsFromPagesAndReturnsTheNextToken() = runTest {
        val fetch = pages(perPage = 12, pages = 4)
        // Two 12-song pages to reach 15; all 24 come back, since nothing is kept between calls.
        val first = SearchBatches.batch(null, fetch)
        assertEquals((1..24).map { "Song $it" }, first.results.map { it.title })
        assertEquals("2", first.next)
        val last = SearchBatches.batch(first.next, fetch)
        assertEquals(24, last.results.size)
        assertNull(last.next)
    }

    @Test fun phoneBatchGivesUpAfterFourEmptyPages() = runTest {
        var fetches = 0
        val batch = SearchBatches.batch(null) { fetches++; SearchPage(emptyList(), "again") }
        assertTrue(batch.results.isEmpty())
        assertEquals("again", batch.next)
        assertEquals(SearchBatches.MAX_FETCHES_PER_BATCH, fetches)
    }
}
