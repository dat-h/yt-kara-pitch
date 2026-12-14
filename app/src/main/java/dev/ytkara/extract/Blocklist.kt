package dev.ytkara.extract

import java.text.Normalizer
import java.util.regex.Pattern

/**
 * Words that keep a video out of search results (on the TV and the phone) when its title has
 * them, kept on the TV between launches. A term matches whole words, ignoring case and accents:
 * "live" hides "Hello (Live)" but not "Oliver", and "remix" hides "REMIX". Safe from any thread.
 */
class BlocklistStore(
    saved: List<String> = emptyList(),
    private val save: (List<String>) -> Unit = {},
) {
    class Failure(message: String, val full: Boolean = false) : Exception(message)

    private val lock = Any()

    /** Sorted, as typed (cleaned of extra spaces), one per meaning: "Live" and "live" are the same. */
    private var _terms: List<String> = saved.mapNotNull(::clean).distinctBy(::fold).sortedWith(ORDER)

    val terms: List<String> get() = synchronized(lock) { _terms }

    /** Adds [term] and returns the whole list; throws [Failure] when it's empty, too long or the list is full. */
    fun add(term: String): List<String> = synchronized(lock) {
        val t = clean(term) ?: throw Failure("Type a word to block")
        if (t.length > MAX_TERM_LENGTH) throw Failure("Keep it under $MAX_TERM_LENGTH letters")
        if (_terms.any { fold(it) == fold(t) }) return _terms
        if (_terms.size >= MAX_TERMS) throw Failure("The list is full. Remove a word first", full = true)
        _terms = (_terms + t).sortedWith(ORDER)
        save(_terms)
        _terms
    }

    fun remove(term: String): List<String> = synchronized(lock) {
        val folded = fold(clean(term).orEmpty())
        _terms = _terms.filterNot { fold(it) == folded }
        save(_terms)
        _terms
    }

    /** A snapshot for filtering a batch of results. */
    fun filter(): BlockFilter = BlockFilter(terms)

    companion object {
        const val MAX_TERMS = 100
        const val MAX_TERM_LENGTH = 40
        private val ORDER = String.CASE_INSENSITIVE_ORDER

        private fun clean(term: String): String? =
            term.trim().split(Regex("\\s+")).joinToString(" ").ifEmpty { null }

        private val MARKS = Regex("\\p{Mn}+")

        /** Lowercase, without accents, with full-width letters made plain. */
        fun fold(s: String): String = MARKS.replace(Normalizer.normalize(s, Normalizer.Form.NFKD), "").lowercase()
    }
}

/** Tells whether a title has any blocked term in it, as whole words. */
class BlockFilter(terms: List<String>) {
    // Not next to another letter or digit, so a term only matches whole words.
    private val patterns = terms.map {
        Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(BlocklistStore.fold(it)) + "(?![\\p{L}\\p{N}])")
    }

    fun blocks(title: String): Boolean {
        if (patterns.isEmpty()) return false
        val folded = BlocklistStore.fold(title)
        return patterns.any { it.matcher(folded).find() }
    }

    fun apply(results: List<SearchResult>): List<SearchResult> =
        if (patterns.isEmpty()) results else results.filterNot { blocks(it.title) }
}
