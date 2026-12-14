package dev.ytkara

import android.util.Log
import dev.ytkara.extract.BlocklistStore
import dev.ytkara.extract.SearchPage
import dev.ytkara.extract.SearchPager
import dev.ytkara.extract.SearchService
import dev.ytkara.extract.StreamResolver
import dev.ytkara.player.Floater
import dev.ytkara.player.KaraPlayer
import dev.ytkara.player.Outcome
import dev.ytkara.player.PlayerSnapshot
import dev.ytkara.player.Reaction
import dev.ytkara.queue.FavoritesStore
import dev.ytkara.queue.QueueEntry
import dev.ytkara.queue.QueueRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

sealed interface Phase {
    data object Idle : Phase
    data class UpNext(val entry: QueueEntry, val secondsLeft: Int) : Phase
    data class Playing(val entry: QueueEntry) : Phase
}

/**
 * Runs the night: waits for a ready song, counts it in, plays it, and moves on. The activity
 * attaches a [KaraPlayer] while it is on screen; with none attached the session waits.
 * Lives on the main thread.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class KaraSession(
    val repo: QueueRepository,
    private val scope: CoroutineScope,
    /** Singers' saved songs, kept between launches. */
    val favorites: FavoritesStore = FavoritesStore(),
    /** Words that keep videos out of search results, kept between launches. */
    val blocklist: BlocklistStore = BlocklistStore(),
    /** Plays a reaction's sound over the song. */
    private val playReaction: (Reaction) -> Unit = {},
) {

    private val _phase = MutableStateFlow<Phase>(Phase.Idle)
    val phase: StateFlow<Phase> = _phase.asStateFlow()

    private val attached = MutableStateFlow<KaraPlayer?>(null)

    val player: StateFlow<PlayerSnapshot> = attached
        .flatMapLatest { it?.snapshot ?: flowOf(PlayerSnapshot()) }
        .stateIn(scope, SharingStarted.Eagerly, PlayerSnapshot())

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    /** Short notices for the TV screen. */
    val messages: SharedFlow<String> = _messages

    private val startNow = Channel<Unit>(Channel.CONFLATED)

    private val _singers = MutableStateFlow<List<String>>(emptyList())
    /**
     * Every singer seen while the app is open, most recently used first. Names stay after their
     * songs leave the queue, and go when the app quits.
     */
    val singers: StateFlow<List<String>> = _singers.asStateFlow()

    private val _floaters = MutableStateFlow<List<Floater>>(emptyList())
    /** Reaction emojis on screen now; each leaves after [Floater.LIFETIME_MS]. */
    val floaters: StateFlow<List<Floater>> = _floaters.asStateFlow()

    init {
        scope.launch { loop() }
        scope.launch {
            // Picks up names from phones, including renames, without reordering known ones.
            repo.state.collect { s ->
                (listOfNotNull(s.nowPlaying) + s.queue).map { it.singer }
                    .filter { it !in _singers.value }
                    .forEach(::rememberSinger)
            }
        }
        scope.launch { repo.added.collect { rememberSinger(it.singer) } }
    }

    fun attach(player: KaraPlayer) {
        attached.value = player
    }

    fun detach() {
        attached.value = null
    }

    /** OK on the remote during the up-next countdown. */
    fun startNow() {
        startNow.trySend(Unit)
    }

    /** Names for the TV's quick-add dialog, most recently used first. */
    fun recentSingers(limit: Int = 12): List<String> = _singers.value.take(limit)

    /** Moves [name] to the front of [singers], adding it if it's new. Empty names are ignored. */
    fun rememberSinger(name: String) {
        val clean = name.trim().take(QueueRepository.MAX_SINGER)
        if (clean.isEmpty()) return
        _singers.update { listOf(clean) + (it - clean) }
    }

    /** A phone's reaction: its sound, plus a burst of emojis that float up and leave. */
    fun react(reaction: Reaction) {
        playReaction(reaction)
        val burst = Floater.burst(reaction)
        _floaters.update { (it + burst).takeLast(MAX_FLOATERS) }
        scope.launch {
            delay(Floater.LIFETIME_MS)
            val ids = burst.mapTo(HashSet()) { it.id }
            _floaters.update { list -> list.filterNot { it.id in ids } }
        }
    }

    /**
     * Skip from a phone. It names the song it means, so a skip confirmed just as that song ended
     * doesn't skip the next one; false when that song isn't the one playing. Main thread.
     */
    fun skipFromPhone(id: String): Boolean {
        val playing = _phase.value as? Phase.Playing ?: return false
        val player = attached.value ?: return false
        if (playing.entry.id != id) return false
        notify("Skipped")
        player.skip()
        return true
    }

    /**
     * Fetches one YouTube page of a search, as songs, leaving out titles with blocked words. The
     * TV's and the phone's searches both go through here.
     */
    fun searchPage(query: String, addKaraoke: Boolean): suspend (token: String?) -> SearchPage = { token ->
        withContext(Dispatchers.IO) { SearchService.page(query, addKaraoke, token, blocklist.filter()) }
    }

    /** A TV search that loads its results a batch at a time. */
    fun searchPager(query: String, addKaraoke: Boolean) = SearchPager(searchPage(query, addKaraoke))

    fun notify(message: String) {
        _messages.tryEmit(message)
    }

    private suspend fun loop() {
        while (true) {
            val player = attached.filterNotNull().first()
            repo.state.first { it.firstReady() != null }
            if (!countIn() || attached.value !== player) continue
            val entry = repo.startNext() ?: continue
            val outcome = play(player, entry)
            if (outcome == Outcome.Released) repo.requeueNowPlaying() else repo.finishNowPlaying()
            _phase.value = Phase.Idle
        }
    }

    /** The 5 s "Up next" card. False when there is nothing left to start or the player went away. */
    private suspend fun countIn(): Boolean {
        while (startNow.tryReceive().isSuccess) Unit // drop a stale press
        for (left in COUNT_IN_SECONDS downTo 1) {
            val next = repo.state.value.firstReady()
            if (next == null || attached.value == null) {
                _phase.value = Phase.Idle
                return false
            }
            _phase.value = Phase.UpNext(next, left)
            if (withTimeoutOrNull(1_000) { startNow.receive() } != null) break
        }
        return true
    }

    private suspend fun play(player: KaraPlayer, entry: QueueEntry): Outcome {
        _phase.value = Phase.Playing(entry)
        var key = entry.presetKey
        var startMs = 0L
        for (attempt in 0..1) {
            val streams = try {
                withContext(Dispatchers.IO) { StreamResolver.streams(entry.url) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.w(TAG, "resolve failed for ${entry.url}", e)
                notify("Couldn't load “${entry.title}”. Skipping it.")
                return Outcome.Error(null, 0, e.message)
            }
            if (attached.value !== player) return Outcome.Released
            val outcome = player.play(streams, key, startMs)
            if (outcome is Outcome.Error) {
                Log.w(TAG, "playback failed for ${entry.url}: ${outcome.httpCode} ${outcome.message}")
                if (attempt == 0 && outcome.httpCode in RETRY_CODES) {
                    key = player.currentKey
                    startMs = outcome.positionMs
                    continue
                }
                notify("Couldn't play “${entry.title}”. Skipping it.")
            }
            return outcome
        }
        return Outcome.Error(null, 0, null)
    }

    companion object {
        private const val TAG = "ytkara"
        const val COUNT_IN_SECONDS = 5
        /** Oldest emojis go first past this, so a flood of presses can't fill the screen. */
        private const val MAX_FLOATERS = 36
        private val RETRY_CODES = setOf(403, 410)
    }
}
