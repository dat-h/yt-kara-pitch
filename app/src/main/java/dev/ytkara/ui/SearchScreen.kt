package dev.ytkara.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key as KeyCode
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import dev.ytkara.KaraSession
import dev.ytkara.extract.Genre
import dev.ytkara.extract.SearchPager
import dev.ytkara.extract.SearchResult
import dev.ytkara.extract.SearchService
import dev.ytkara.queue.VideoMeta
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private sealed interface SearchState {
    data object Empty : SearchState
    data object Loading : SearchState
    data class Results(val items: List<SearchResult>) : SearchState
    data class Failed(val message: String) : SearchState
}

private const val COLUMNS = 5

/**
 * Full-screen search on the TV, driven by the remote. Drawn over whatever is playing (the song
 * keeps going); Back closes the add dialog first, then the screen. Songs added here are ready at
 * once, and search stays open. A genre tile narrows the search to that genre, or browses it when
 * nothing is typed. Results load 15 at a time as the remote reaches the bottom.
 */
@Composable
fun SearchScreen(session: KaraSession, phoneUrl: String?, onClose: () -> Unit) {
    val queue by session.repo.state.collectAsState()
    var query by remember { mutableStateOf("") }
    var karaoke by remember { mutableStateOf(true) }
    var genre by remember { mutableStateOf<Genre?>(null) }
    var state by remember { mutableStateOf<SearchState>(SearchState.Empty) }
    var pager by remember { mutableStateOf<SearchPager?>(null) }
    /** The next batch is loading, after reaching the bottom of the results. */
    var loadingMore by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<SearchResult?>(null) }
    var blockedWordsOpen by remember { mutableStateOf(false) }
    /** Counts searches that came back with songs, to focus the first one (not on loading more). */
    var freshResults by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    var searchJob by remember { mutableStateOf<Job?>(null) }
    val keyboard = LocalSoftwareKeyboardController.current
    val fieldFocus = remember { FocusRequester() }
    val firstResultFocus = remember { FocusRequester() }
    val grid = rememberLazyGridState()

    fun runSearch() {
        val q = SearchService.withGenre(query, genre)
        searchJob?.cancel()
        loadingMore = false
        if (q.isEmpty()) {
            // The last genre was cleared with nothing typed: back to the start.
            pager = null
            state = SearchState.Empty
            return
        }
        keyboard?.hide()
        state = SearchState.Loading
        grid.requestScrollToItem(0)
        val p = session.searchPager(q, karaoke)
        pager = p
        searchJob = scope.launch {
            state = try {
                SearchState.Results(p.next())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                SearchState.Failed("Search didn't work. Check the connection and try again.")
            }
            if ((state as? SearchState.Results)?.items?.isNotEmpty() == true) freshResults++
        }
    }

    /** Adds the next batch to the results. A failure keeps what's shown; reaching the bottom again retries. */
    fun loadMore() {
        val p = pager ?: return
        if (loadingMore || state !is SearchState.Results || !p.hasMore || p.isLoading) return
        loadingMore = true
        searchJob = scope.launch {
            try {
                val more = p.next()
                val shown = state
                if (pager === p && shown is SearchState.Results) state = SearchState.Results(shown.items + more)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
            } finally {
                if (pager === p) loadingMore = false
            }
        }
    }

    BackHandler(onBack = onClose)
    LaunchedEffect(freshResults) { if (freshResults > 0) firstResultFocus.requestFocus() }
    // Focus starts on the field; OK opens the keyboard (like Select on the Apple TV).
    LaunchedEffect(Unit) { fieldFocus.requestFocus() }
    // The last row coming into view loads the next batch. The search and the item count are part
    // of the key, so a new search, or a batch too short to scroll the bottom away, asks again.
    LaunchedEffect(grid) {
        snapshotFlow {
            val info = grid.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            val atBottom = info.totalItemsCount > 0 && last >= info.totalItemsCount - COLUMNS
            Triple(pager, state is SearchState.Results && atBottom, info.totalItemsCount)
        }.collect { (_, ready, _) -> if (ready) loadMore() }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Kara.Background)
    ) {
        Ticker(queue, phoneUrl)
        Column(Modifier.padding(start = 40.dp, end = 40.dp, top = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Search songs", color = Kara.Text, fontSize = 22.sp, fontWeight = FontWeight.Black)
                Spacer(Modifier.weight(1f))
                Text("Back to close", color = Kara.TextDim, fontSize = 13.sp)
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TvTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = "Song or artist",
                    imeAction = ImeAction.Search,
                    onSubmit = ::runSearch,
                    modifier = Modifier.weight(1f).focusRequester(fieldFocus),
                    fontSize = 20.sp,
                )
                Spacer(Modifier.width(12.dp))
                FocusPill(if (karaoke) "+ karaoke  ✓" else "+ karaoke", selected = karaoke) {
                    karaoke = !karaoke
                    if (state is SearchState.Results) runSearch()
                }
                Spacer(Modifier.width(12.dp))
                FocusPill("Search", selected = false, onClick = ::runSearch)
                Spacer(Modifier.width(12.dp))
                // The blocked words, which keep videos out of the results.
                FocusPill("⊘", selected = false) { blockedWordsOpen = true }
            }
            // One row of genre tiles. OK picks a genre and searches; OK on the picked one clears it.
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(vertical = 10.dp, horizontal = 4.dp),
            ) {
                items(Genre.all, key = { it.name }) { g ->
                    GenreTile(g, selected = genre == g) {
                        genre = if (genre == g) null else g
                        runSearch()
                    }
                }
            }

            when (val s = state) {
                SearchState.Empty -> Hint("Type a song or artist, or pick a genre.")
                SearchState.Loading -> Hint("Searching…")
                is SearchState.Failed -> Column {
                    Hint(s.message)
                    Spacer(Modifier.height(12.dp))
                    FocusPill("Retry", selected = false, onClick = ::runSearch)
                }
                is SearchState.Results -> if (s.items.isEmpty()) {
                    Hint("No songs found. Try different words.")
                } else {
                    // Clipped, unlike the genre row: cards scrolled up must not draw over the tiles.
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(COLUMNS),
                        state = grid,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        contentPadding = PaddingValues(8.dp),
                        modifier = Modifier.clipToBounds(),
                    ) {
                        itemsIndexed(s.items, key = { _, r -> r.url }) { i, r ->
                            ResultCard(
                                r,
                                onClick = { picked = r },
                                modifier = if (i == 0) Modifier.focusRequester(firstResultFocus) else Modifier,
                            )
                        }
                        if (loadingMore) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Text(
                                    "Loading more…", color = Kara.TextDim, fontSize = 16.sp,
                                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    picked?.let { result ->
        QuickAddDialog(
            result = result,
            singers = remember(result) { session.recentSingers() },
            onNewName = session::rememberSinger,
            onAdd = { singer, key ->
                scope.launch {
                    try {
                        session.repo.add(result.url, singer, key, VideoMeta(result.title, result.channel, result.thumb, result.durationSec))
                    } catch (e: IllegalArgumentException) {
                        session.notify(e.message ?: "Couldn't add that song")
                    }
                    picked = null
                }
            },
            onDismiss = { picked = null },
        )
    }

    if (blockedWordsOpen) {
        BlockedWordsDialog(session.blocklist) { changed ->
            blockedWordsOpen = false
            if (changed && state is SearchState.Results) runSearch()
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, color = Kara.TextDim, fontSize = 18.sp, modifier = Modifier.padding(top = 16.dp))
}

@Composable
private fun GenreTile(genre: Genre, selected: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.08f else 1f, label = "tileScale")
    val shape = RoundedCornerShape(10.dp)
    val hue = genre.hue * 360f
    Row(
        Modifier
            .scale(scale)
            .onFocusChanged { focused = it.isFocused }
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(Color.hsv(hue, 0.7f, 0.75f), Color.hsv(hue, 0.8f, 0.45f)),
                ),
            )
            .then(
                when {
                    focused -> Modifier.border(3.dp, Kara.Accent, shape)
                    selected -> Modifier.border(3.dp, Color.White, shape)
                    else -> Modifier
                },
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(genre.emoji, fontSize = 20.sp)
        Text(genre.name, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        if (selected) Text("✓", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Black)
    }
}

@Composable
private fun ResultCard(result: SearchResult, onClick: () -> Unit, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.06f else 1f, label = "cardScale")
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier
            .scale(scale)
            .onFocusChanged { focused = it.isFocused }
            .clip(shape)
            .background(if (focused) Kara.SurfaceHigh else Kara.Surface)
            .then(if (focused) Modifier.border(3.dp, Kara.Accent, shape) else Modifier)
            .clickable(onClick = onClick),
    ) {
        Box {
            AsyncImage(
                model = result.thumb,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Kara.SurfaceHigh),
            )
            if (result.durationSec > 0) {
                Text(
                    formatDuration(result.durationSec),
                    color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(5.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.Black.copy(alpha = 0.75f))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
        }
        Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            Text(
                result.title, color = Kara.Text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 15.sp,
                modifier = Modifier.height(30.dp),
            )
            result.channel?.let {
                Text(it, color = Kara.TextDim, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** A focusable rounded button that lights up under the D-pad. */
@Composable
fun FocusPill(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(50)
    Text(
        text,
        color = if (focused) Kara.Background else Kara.Text,
        fontSize = 18.sp,
        fontWeight = FontWeight.Bold,
        modifier = modifier
            .onFocusChanged { focused = it.isFocused }
            .clip(shape)
            .then(
                when {
                    focused -> Modifier.background(Kara.Accent)
                    selected -> Modifier.background(Kara.SurfaceHigh).border(2.dp, Kara.Pink, shape)
                    else -> Modifier.background(Kara.SurfaceHigh)
                },
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
    )
}

fun formatDuration(sec: Long): String = "%d:%02d".format(sec / 60, sec % 60)

