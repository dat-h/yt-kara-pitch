package dev.ytkara.extract

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import java.util.Base64

@Serializable
data class SearchResult(
    val url: String,
    val title: String,
    val channel: String? = null,
    val thumb: String? = null,
    val durationSec: Long = 0,
)

/** One YouTube page of songs, and the token for the page after it (null on the last). */
data class SearchPage(val results: List<SearchResult>, val next: String?)

/** YouTube video search. [page] blocks; run it off the main thread. */
object SearchService {
    private const val MAX_DURATION_SEC = 15 * 60L

    /**
     * One page of a search, as songs, leaving out titles [blocked] has words of. [token] is null
     * for the first page, then a [SearchPage.next]. The TV's and the phone's searches both go
     * through here.
     */
    fun page(query: String, addKaraoke: Boolean, token: String?, blocked: BlockFilter): SearchPage {
        val handler = YoutubeSearchQueryHandlerFactory.getInstance()
            .fromQuery(buildQuery(query, addKaraoke), listOf(YoutubeSearchQueryHandlerFactory.VIDEOS), "")
        val (items, nextPage) = if (token == null) {
            val info = SearchInfo.getInfo(ServiceList.YouTube, handler)
            info.relatedItems to info.nextPage
        } else {
            val more = SearchInfo.getMoreItems(ServiceList.YouTube, handler, decodeToken(token))
            more.items to more.nextPage
        }
        return SearchPage(blocked.apply(songs(items)), nextPage?.takeIf { Page.isValid(it) }?.let(::encodeToken))
    }

    /** The songs on one page of results, without duplicates. */
    private fun songs(items: List<InfoItem>): List<SearchResult> = items
        .filterIsInstance<StreamInfoItem>()
        .filter { keep(it.duration, it.streamType) }
        .mapNotNull { item ->
            val url = YouTubeUrls.normalize(item.url) ?: return@mapNotNull null
            SearchResult(url, item.name, item.uploaderName, StreamResolver.thumbOf(item.thumbnails), item.duration)
        }
        .distinctBy { it.url }

    /** Appends "karaoke" unless it's off or the person already typed it. */
    fun buildQuery(query: String, addKaraoke: Boolean): String {
        val q = query.trim().replace(Regex("\\s+"), " ")
        return if (addKaraoke && !q.contains("karaoke", ignoreCase = true)) "$q karaoke" else q
    }

    /**
     * The typed words plus the genre's term, skipping the term when it's already typed.
     * With nothing typed, the genre alone is the search.
     */
    fun withGenre(query: String, genre: Genre?): String {
        val q = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        if (genre == null || q.contains(genre.term, ignoreCase = true)) return q
        return if (q.isEmpty()) genre.term else "$q ${genre.term}"
    }

    /** Songs only: no live streams, nothing over 15 minutes (full albums, compilations). */
    fun keep(durationSec: Long, type: StreamType): Boolean =
        type != StreamType.LIVE_STREAM && type != StreamType.AUDIO_LIVE_STREAM &&
            durationSec in 1..MAX_DURATION_SEC

    // A YouTube search continuation is a fixed endpoint URL plus YouTube's token, so the phone can
    // carry it around as one opaque string.
    private fun encodeToken(page: Page): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString("${page.url}\n${page.id}".toByteArray())

    private fun decodeToken(token: String): Page {
        val text = try {
            String(Base64.getUrlDecoder().decode(token))
        } catch (e: IllegalArgumentException) {
            throw BadTokenException()
        }
        val url = text.substringBefore('\n', "")
        val id = text.substringAfter('\n', "")
        if (url.isEmpty() || id.isEmpty()) throw BadTokenException()
        return Page(url, id)
    }

    class BadTokenException : IllegalArgumentException("That isn't a search page token")
}

/**
 * Pages of a search, gathered into batches of at least [PAGE_SIZE] songs. A YouTube page has
 * about 20 videos, fewer once live streams, long videos and blocked words are dropped, so a batch
 * can take more than one page.
 */
object SearchBatches {
    const val PAGE_SIZE = 15
    /** Gives up on a batch after this many pages, in case YouTube keeps sending nothing usable. */
    const val MAX_FETCHES_PER_BATCH = 4

    /**
     * One batch for the phone, whose searches the server doesn't keep: from [token] (null for the
     * first), YouTube pages until there are [PAGE_SIZE] songs, the pages run out, or
     * [MAX_FETCHES_PER_BATCH] is reached. It returns every song on those pages, not just
     * [PAGE_SIZE], since nothing can wait for the next call; the phone drops songs it already has.
     */
    suspend fun batch(token: String?, fetch: suspend (token: String?) -> SearchPage): SearchPage {
        var next = token
        val seen = HashSet<String>()
        val results = ArrayList<SearchResult>()
        var fetches = 0
        do {
            val page = fetch(next)
            next = page.next
            fetches++
            page.results.filterTo(results) { seen.add(it.url) }
        } while (results.size < PAGE_SIZE && next != null && fetches < MAX_FETCHES_PER_BATCH)
        return SearchPage(results, next)
    }
}

/**
 * Hands out one TV search's results [SearchBatches.PAGE_SIZE] at a time, fetching YouTube pages
 * as it goes; any extras wait for the next batch.
 */
class SearchPager(private val fetch: suspend (token: String?) -> SearchPage) {
    private val mutex = Mutex()
    private var token: String? = null
    private var started = false
    private val seen = HashSet<String>()
    private val buffer = ArrayDeque<SearchResult>()

    val hasMore: Boolean get() = !started || token != null || buffer.isNotEmpty()
    val isLoading: Boolean get() = mutex.isLocked

    /** The next batch, or nothing when the results have run out or a batch is already loading. */
    suspend fun next(): List<SearchResult> {
        if (!mutex.tryLock()) return emptyList()
        try {
            if (!hasMore) return emptyList()
            var fetches = 0
            while (buffer.size < SearchBatches.PAGE_SIZE && (!started || token != null) &&
                fetches < SearchBatches.MAX_FETCHES_PER_BATCH
            ) {
                val page = fetch(token)
                started = true
                token = page.next
                fetches++
                page.results.filterTo(buffer) { seen.add(it.url) }
            }
            return List(minOf(SearchBatches.PAGE_SIZE, buffer.size)) { buffer.removeFirst() }
        } finally {
            mutex.unlock()
        }
    }
}
