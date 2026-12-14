package dev.ytkara.extract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BlocklistTest {
    @Test fun matchesWholeWordsIgnoringCaseAndAccents() {
        val filter = BlockFilter(listOf("live", "Cafe del mar", "a+b"))
        assertTrue(filter.blocks("Hello (LIVE at Wembley)"))
        assertTrue(filter.blocks("live!"))
        assertFalse(filter.blocks("Oliver"))
        assertFalse(filter.blocks("Lively Up Yourself"))
        assertTrue(filter.blocks("Café Del Mar - Karaoke"))
        assertTrue(filter.blocks("Song (a+b mix)"))
        assertFalse(BlockFilter(emptyList()).blocks("anything"))
        val results = listOf("Song (Live)", "Song (Karaoke)").map { SearchResult(it, it) }
        assertEquals(listOf("Song (Karaoke)"), filter.apply(results).map { it.title })
    }

    @Test fun addsCleanSortedTermsWithoutDuplicates() {
        val store = BlocklistStore()
        store.add("  remix ")
        store.add("Live   Version")
        assertEquals(listOf("Live Version", "remix"), store.add("REMIX"))
        assertEquals("Type a word to block", assertThrows(BlocklistStore.Failure::class.java) { store.add("   ") }.message)
        assertFalse(assertThrows(BlocklistStore.Failure::class.java) { store.add("x".repeat(41)) }.full)
        assertEquals(listOf("remix"), store.remove("live  version"))
        assertEquals(listOf("remix"), store.remove("nope"))
    }

    @Test fun refusesPastTheLimit() {
        val store = BlocklistStore((1..BlocklistStore.MAX_TERMS).map { "word$it" })
        assertTrue(assertThrows(BlocklistStore.Failure::class.java) { store.add("one more") }.full)
        assertEquals(BlocklistStore.MAX_TERMS, store.add("WORD7").size)
    }

    @Test fun savedTermsComeBack() {
        var saved = emptyList<String>()
        val store = BlocklistStore(save = { saved = it })
        store.add("live")
        store.add("cover")
        assertEquals(listOf("cover", "live"), saved)
        assertEquals(listOf("cover", "live"), BlocklistStore(saved + listOf("LIVE", " ")).terms)
    }
}
