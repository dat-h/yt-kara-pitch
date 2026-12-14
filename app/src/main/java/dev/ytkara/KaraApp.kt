package dev.ytkara

import android.app.Application
import android.content.Context
import android.util.AtomicFile
import android.util.Log
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import dev.ytkara.extract.BlocklistStore
import dev.ytkara.extract.OkHttpDownloader
import dev.ytkara.extract.StreamResolver
import dev.ytkara.player.ReactionPlayer
import dev.ytkara.queue.FavoritesStore
import dev.ytkara.queue.QueueRepository
import dev.ytkara.server.KaraServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.NewPipe
import java.io.File
import java.io.IOException

class KaraApp : Application(), SingletonImageLoader.Factory {
    lateinit var session: KaraSession
        private set

    override fun onCreate() {
        super.onCreate()
        NewPipe.init(OkHttpDownloader())

        val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val repo = QueueRepository(io, resolveMeta = { url -> withContext(Dispatchers.IO) { StreamResolver.meta(url) } })
        val reactions = ReactionPlayer(this)
        session = KaraSession(
            repo,
            MainScope(),
            favorites = favoritesStore(),
            blocklist = blocklistStore(),
            playReaction = reactions::play,
        )

        val server = KaraServer(session, assets)
        io.launch { server.start() }
    }

    /** Favorites live in a JSON file, written whole on every change (it's capped at ~400 KB). */
    private fun favoritesStore(): FavoritesStore {
        val file = AtomicFile(File(filesDir, "favorites.json"))
        val saved = try {
            file.readFully().decodeToString()
        } catch (_: IOException) {
            null // none saved yet
        }
        return FavoritesStore(saved, save = { data ->
            try {
                val out = file.startWrite()
                try {
                    out.write(data.toByteArray())
                    file.finishWrite(out)
                } catch (e: IOException) {
                    file.failWrite(out)
                    throw e
                }
            } catch (e: IOException) {
                Log.w("ytkara", "couldn't save favorites", e)
            }
        })
    }

    private fun blocklistStore(): BlocklistStore {
        val prefs = getSharedPreferences("search", Context.MODE_PRIVATE)
        return BlocklistStore(
            saved = prefs.getStringSet(BLOCKLIST_KEY, null)?.toList().orEmpty(),
            save = { terms -> prefs.edit().putStringSet(BLOCKLIST_KEY, terms.toSet()).apply() },
        )
    }

    /** Search thumbnails: a small memory cache, the stick has little RAM to spare. */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .memoryCache { MemoryCache.Builder().maxSizeBytes(32L * 1024 * 1024).build() }
            .components { add(OkHttpNetworkFetcherFactory()) }
            .build()

    private companion object {
        const val BLOCKLIST_KEY = "blocklist"
    }
}
