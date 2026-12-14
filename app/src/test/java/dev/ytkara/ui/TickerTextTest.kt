package dev.ytkara.ui

import dev.ytkara.queue.QueueEntry
import org.junit.Assert.assertEquals
import org.junit.Test

class TickerTextTest {
    private val gap = TickerText.GAP

    @Test fun formatsNextThreeSongs() {
        val entries = listOf(
            QueueEntry(id = "1", url = "u", title = "Dancing Queen", singer = "Sam", presetKey = 2),
            QueueEntry(id = "2", url = "u", title = "Bohemian Rhapsody"),
            QueueEntry(id = "3", url = "u", title = "Africa", singer = "Kim", presetKey = -1),
            QueueEntry(id = "4", url = "u", title = "Not shown"),
        )
        assertEquals(
            "1. Sam — Dancing Queen (Key +2)${gap}2. Bohemian Rhapsody${gap}3. Kim — Africa (Key −1)",
            TickerText.text(null, entries),
        )
    }

    @Test fun putsTheSongPlayingNowFirst() {
        val now = QueueEntry(id = "0", url = "u", title = "Hello", singer = "Ana", presetKey = -2)
        val next = listOf(QueueEntry(id = "1", url = "u", title = "Africa"))
        assertEquals("Now: Ana — Hello (Key −2)${gap}1. Africa", TickerText.text(now, next))
        assertEquals("Now: Ana — Hello (Key −2)", TickerText.text(now, emptyList()))
        assertEquals("", TickerText.text(null, emptyList()))
    }

    @Test fun marksRankSingerAndTitleForColoring() {
        val now = QueueEntry(id = "0", url = "u", title = "Hello", singer = "Ana", presetKey = -2)
        val runs = TickerText.runs(now, listOf(QueueEntry(id = "1", url = "u", title = "Africa")))
        fun of(part: TickerText.Part) = runs.filter { it.part == part }.map { it.text }
        assertEquals(listOf("Now: ", "1. "), of(TickerText.Part.RANK))
        assertEquals(listOf("Ana"), of(TickerText.Part.SINGER))
        assertEquals(listOf("Hello", "Africa"), of(TickerText.Part.TITLE))
        val colors = listOf(TickerText.Part.RANK, TickerText.Part.SINGER, TickerText.Part.TITLE).map(TickerText::color)
        assertEquals(3, colors.toSet().size)
    }
}
