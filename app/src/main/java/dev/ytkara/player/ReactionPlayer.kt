package dev.ytkara.player

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaMetadataRetriever
import android.media.SoundPool
import android.os.SystemClock
import android.util.Log
import dev.ytkara.R

/** An audience reaction a phone can send, played over the song. */
enum class Reaction(val id: String) {
    CLAP("clap"), OVATION("ovation"), BOO("boo"), LAUGH("laugh");

    companion object {
        fun of(id: String?): Reaction? = entries.firstOrNull { it.id == id }
    }
}

/**
 * Plays reaction sounds from `res/raw` (real crowd recordings, see `docs/reaction-sounds.md`) on
 * top of whatever is playing. They don't go through ExoPlayer, so the key never changes them, and
 * SoundPool doesn't take audio focus, so the song keeps playing. Up to [COPIES] of each overlap so
 * quick presses from several phones don't cut each other off; more are dropped, which keeps a
 * burst of presses from piling up into noise. Safe from any thread.
 */
class ReactionPlayer(context: Context) {
    private val pool = SoundPool.Builder()
        .setMaxStreams(COPIES * Reaction.entries.size)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build(),
        )
        .build()

    private class Sound(val soundId: Int, val durationMs: Long) {
        /** When each playing copy finishes, by the uptime clock. */
        val endsAt = ArrayList<Long>()
    }

    private val sounds: Map<Reaction, Sound> = Reaction.entries.associateWith { r ->
        val res = rawOf(r)
        Sound(pool.load(context, res, 1), durationOf(context, res))
    }

    fun play(reaction: Reaction) {
        val sound = sounds.getValue(reaction)
        synchronized(sound) {
            val now = SystemClock.uptimeMillis()
            sound.endsAt.removeAll { it <= now }
            if (sound.endsAt.size >= COPIES) return
            // 0 means not loaded yet (a press in the first moment after launch): drop it.
            if (pool.play(sound.soundId, VOLUME, VOLUME, 1, 0, 1f) == 0) return
            sound.endsAt += now + sound.durationMs
        }
    }

    private fun rawOf(reaction: Reaction) = when (reaction) {
        Reaction.CLAP -> R.raw.reaction_clap
        Reaction.OVATION -> R.raw.reaction_ovation
        Reaction.BOO -> R.raw.reaction_boo
        Reaction.LAUGH -> R.raw.reaction_laugh
    }

    private fun durationOf(context: Context, res: Int): Long = try {
        context.resources.openRawResourceFd(res).use { fd ->
            MediaMetadataRetriever().run {
                try {
                    setDataSource(fd.fileDescriptor, fd.startOffset, fd.length)
                    extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                } finally {
                    release()
                }
            }
        } ?: DEFAULT_DURATION_MS
    } catch (e: Exception) {
        Log.w("ytkara", "couldn't read the length of a reaction sound", e)
        DEFAULT_DURATION_MS
    }

    companion object {
        const val COPIES = 3
        const val VOLUME = 0.8f
        private const val DEFAULT_DURATION_MS = 6_000L
    }
}
