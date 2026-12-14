package dev.ytkara.server

import android.content.res.AssetManager
import android.util.Log
import dev.ytkara.KaraSession
import dev.ytkara.Phase
import dev.ytkara.extract.BlocklistStore
import dev.ytkara.extract.Genre
import dev.ytkara.extract.GenreDto
import dev.ytkara.extract.SearchBatches
import dev.ytkara.extract.SearchResult
import dev.ytkara.extract.SearchService
import dev.ytkara.extract.YouTubeUrls
import dev.ytkara.player.PlayerSnapshot
import dev.ytkara.player.Reaction
import dev.ytkara.queue.FavoritesStore
import dev.ytkara.queue.QueueEntry
import dev.ytkara.queue.VideoMeta
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.cors.routing.CORS
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.RoutingCall
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.FileNotFoundException

@Serializable
data class AddRequest(
    val url: String,
    val singer: String? = null,
    val key: Int? = null,
    // From a search result: when title is given the entry skips the metadata lookup.
    val title: String? = null,
    val channel: String? = null,
    val thumb: String? = null,
    val durationSec: Long? = null,
)

@Serializable
data class SearchResponse(
    val results: List<SearchResult>,
    /** Pass as `page` for more results; left out when there are no more. */
    val next: String? = null,
)

@Serializable
data class GenresResponse(val genres: List<GenreDto>)

/** Skips the song playing, if it's still the one with this entry id. */
@Serializable
data class SkipRequest(val id: String)

/** Saves a song to a singer's favorites; the song's fields are those of a search result. */
@Serializable
data class FavoriteRequest(
    val singer: String,
    val url: String,
    val title: String,
    val channel: String? = null,
    val thumb: String? = null,
    val durationSec: Long? = null,
)

/** A singer's favorites, newest first. */
@Serializable
data class FavoritesResponse(val favorites: List<SearchResult>)

@Serializable
data class BlockTermRequest(val term: String)

/** The blocked words, sorted. */
@Serializable
data class BlocklistResponse(val terms: List<String>)

@Serializable
data class UpdateRequest(val singer: String? = null, val key: Int? = null)

@Serializable
data class MoveRequest(val index: Int)

@Serializable
data class UpNextDto(val entryId: String, val secondsLeft: Int)

@Serializable
data class StateResponse(
    val version: Long,
    /** idle | upnext | playing */
    val phase: String,
    val upNext: UpNextDto? = null,
    val nowPlaying: QueueEntry? = null,
    val player: PlayerSnapshot? = null,
    val queue: List<QueueEntry>,
)

@Serializable
data class ErrorResponse(val error: String)

/**
 * The LAN API and the web UI (served from assets/web). The routes and JSON match the Apple TV
 * app's, so phones and other frontends work with either TV.
 */
class KaraServer(
    private val session: KaraSession,
    private val assets: AssetManager,
    private val port: Int = PORT,
) {
    private var server: EmbeddedServer<*, *>? = null

    fun start() {
        if (server != null) return
        server = embeddedServer(CIO, port = port, host = "0.0.0.0") {
            install(ContentNegotiation) {
                json(Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false })
            }
            install(CORS) {
                anyHost()
                allowMethod(HttpMethod.Patch)
                allowMethod(HttpMethod.Delete)
                allowHeader(HttpHeaders.ContentType)
            }
            routing {
                get("/api/state") {
                    val q = session.repo.state.value
                    val withPlayer = call.request.queryParameters["player"] == "1"
                    if (!withPlayer && call.request.queryParameters["since"]?.toLongOrNull() == q.version) {
                        call.respond(HttpStatusCode.NotModified)
                        return@get
                    }
                    val phase = session.phase.value
                    call.respond(
                        StateResponse(
                            version = q.version,
                            phase = when (phase) {
                                Phase.Idle -> "idle"
                                is Phase.UpNext -> "upnext"
                                is Phase.Playing -> "playing"
                            },
                            upNext = (phase as? Phase.UpNext)?.let { UpNextDto(it.entry.id, it.secondsLeft) },
                            nowPlaying = q.nowPlaying,
                            player = if (withPlayer && q.nowPlaying != null) session.player.value else null,
                            queue = q.queue,
                        ),
                    )
                }
                post("/api/queue") {
                    val req = call.receive<AddRequest>()
                    val url = YouTubeUrls.normalize(req.url)
                        ?: return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("That isn't a YouTube video link"))
                    val meta = req.title?.takeIf { it.isNotBlank() }?.let {
                        VideoMeta(it.take(200), req.channel, req.thumb, req.durationSec ?: 0)
                    }
                    try {
                        call.respond(HttpStatusCode.Created, session.repo.add(url, req.singer, req.key, meta))
                    } catch (e: IllegalArgumentException) {
                        call.respond(HttpStatusCode.Conflict, ErrorResponse(e.message ?: "Can't add"))
                    }
                }
                get("/api/search") {
                    val params = call.request.queryParameters
                    // A `genre` (by name, from /api/genres) narrows the search, or is the search when no `q`.
                    val q = SearchService.withGenre(params["q"].orEmpty(), Genre.named(params["genre"]))
                    if (q.isEmpty()) return@get call.respond(HttpStatusCode.BadRequest, ErrorResponse("Type something to search for"))
                    val karaoke = params["karaoke"] != "0"
                    // `page` is the `next` of the previous reply; a reply without `next` is the last.
                    val token = params["page"]?.takeIf { it.isNotEmpty() }
                    val batch = try {
                        SearchBatches.batch(token, session.searchPage(q, karaoke))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: SearchService.BadTokenException) {
                        return@get call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message!!))
                    } catch (e: Throwable) {
                        Log.w("ytkara", "search failed for '$q'", e)
                        return@get call.respond(HttpStatusCode.BadGateway, ErrorResponse("YouTube search failed"))
                    }
                    call.respond(SearchResponse(batch.results, batch.next))
                }
                get("/api/genres") {
                    call.respond(GenresResponse(Genre.all.map { GenreDto(it.name, it.emoji, it.hue) }))
                }
                post("/api/skip") {
                    val req = call.receive<SkipRequest>()
                    if (withContext(Dispatchers.Main) { session.skipFromPhone(req.id) }) {
                        call.respond(HttpStatusCode.NoContent)
                    } else {
                        call.respond(HttpStatusCode.Conflict, ErrorResponse("That song isn't playing anymore"))
                    }
                }
                post("/api/react/{reaction}") {
                    val reaction = Reaction.of(call.parameters["reaction"]) ?: return@post call.notFound()
                    withContext(Dispatchers.Main) { session.react(reaction) }
                    call.respond(HttpStatusCode.NoContent)
                }
                // GET lists ?singer='s favorites, POST saves one, DELETE removes ?singer=&url=.
                // Each answers with the singer's whole list.
                get("/api/favorites") {
                    val singer = call.request.queryParameters["singer"].orEmpty()
                    call.respond(FavoritesResponse(session.favorites.songs(singer)))
                }
                post("/api/favorites") {
                    val req = call.receive<FavoriteRequest>()
                    if (FavoritesStore.key(req.singer) == null) {
                        return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("Type your name first"))
                    }
                    val url = YouTubeUrls.normalize(req.url)
                        ?: return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("That isn't a YouTube video link"))
                    val title = req.title.trim().take(200)
                    if (title.isEmpty()) return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("A song needs a title"))
                    val song = SearchResult(url, title, req.channel, req.thumb, req.durationSec ?: 0)
                    call.respond(FavoritesResponse(withContext(Dispatchers.IO) { session.favorites.add(song, req.singer) }))
                }
                delete("/api/favorites") {
                    val params = call.request.queryParameters
                    val url = params["url"]?.let(YouTubeUrls::normalize).orEmpty()
                    val singer = params["singer"].orEmpty()
                    call.respond(FavoritesResponse(withContext(Dispatchers.IO) { session.favorites.remove(url, singer) }))
                }
                // GET lists the blocked words, POST {"term"} adds one, DELETE ?term= removes one.
                // Each answers with the whole list.
                get("/api/blocklist") {
                    call.respond(BlocklistResponse(session.blocklist.terms))
                }
                post("/api/blocklist") {
                    val req = call.receive<BlockTermRequest>()
                    try {
                        call.respond(BlocklistResponse(session.blocklist.add(req.term)))
                    } catch (e: BlocklistStore.Failure) {
                        call.respond(if (e.full) HttpStatusCode.Conflict else HttpStatusCode.BadRequest, ErrorResponse(e.message!!))
                    }
                }
                delete("/api/blocklist") {
                    call.respond(BlocklistResponse(session.blocklist.remove(call.request.queryParameters["term"].orEmpty())))
                }
                patch("/api/queue/{id}") {
                    val req = call.receive<UpdateRequest>()
                    val entry = session.repo.update(call.parameters["id"]!!, req.singer, req.key)
                    if (entry != null) call.respond(entry) else call.notFound()
                }
                post("/api/queue/{id}/move") {
                    val req = call.receive<MoveRequest>()
                    if (session.repo.move(call.parameters["id"]!!, req.index)) {
                        call.respond(HttpStatusCode.NoContent)
                    } else {
                        call.notFound()
                    }
                }
                delete("/api/queue/{id}") {
                    if (session.repo.remove(call.parameters["id"]!!)) {
                        call.respond(HttpStatusCode.NoContent)
                    } else {
                        call.notFound()
                    }
                }
                get("/{path...}") {
                    val path = call.parameters.getAll("path").orEmpty().joinToString("/").ifEmpty { "index.html" }
                    if (".." in path) return@get call.notFound()
                    val bytes = try {
                        assets.open("web/$path").use { it.readBytes() }
                    } catch (_: FileNotFoundException) {
                        return@get call.notFound()
                    }
                    call.respondBytes(bytes, contentTypeOf(path))
                }
            }
        }.start(wait = false)
        Log.i("ytkara", "web server listening on :$port")
    }

    fun stop() {
        server?.stop(500, 1_000)
        server = null
    }

    private suspend fun RoutingCall.notFound() = respond(HttpStatusCode.NotFound, ErrorResponse("Not found"))

    private fun contentTypeOf(path: String): ContentType = when (path.substringAfterLast('.', "")) {
        "html" -> ContentType.Text.Html
        "css" -> ContentType.Text.CSS
        "js" -> ContentType.Text.JavaScript
        "svg" -> ContentType.Image.SVG
        "png" -> ContentType.Image.PNG
        "json", "webmanifest" -> ContentType.Application.Json
        else -> ContentType.Application.OctetStream
    }

    companion object {
        const val PORT = 8080
    }
}
