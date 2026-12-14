package dev.ytkara

import dev.ytkara.queue.QueueRepository
import dev.ytkara.queue.VideoMeta
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class KaraSessionTest {
    @Test fun remembersSingersMostRecentFirst() = runTest {
        val repo = QueueRepository(backgroundScope, { VideoMeta("t", null, null, 1) })
        val session = KaraSession(repo, backgroundScope)
        val meta = VideoMeta("Song", null, null, 200)
        repo.add("u1", "Ana", 0, meta)
        runCurrent()
        repo.add("u2", " Ben ", 0, meta)
        repo.add("u3", "", 0, meta)
        runCurrent()
        assertEquals(listOf("Ben", "Ana"), session.recentSingers())

        session.rememberSinger("Ana")
        session.rememberSinger("  ")
        assertEquals(listOf("Ana", "Ben"), session.recentSingers())

        // Names stay after their songs leave the queue.
        repo.state.value.queue.forEach { repo.remove(it.id) }
        runCurrent()
        assertEquals(listOf("Ana", "Ben"), session.recentSingers())
    }

    @Test fun phoneSkipNeedsTheSongPlaying() = runTest {
        val session = KaraSession(QueueRepository(backgroundScope, { VideoMeta("t", null, null, 1) }), backgroundScope)
        assertFalse(session.skipFromPhone("e0"))
    }
}
