package dev.notes.core.search

import java.text.Normalizer
import java.util.TreeMap

enum class HitKind { TITLE, FOLDER, TEXT, HANDWRITING, PDF, TRANSCRIPT, TAG, FORMULA }

/** One searchable unit: a title, a page of typed text, a page of recognised handwriting, etc. */
data class IndexedDoc(
    val key: String,
    val notebookId: String,
    val notebookTitle: String,
    /** 1-based page number, or 0 when the hit is not page-specific (titles, tags). */
    val page: Int,
    val kind: HitKind,
    val text: String,
)

data class SearchHit(val doc: IndexedDoc, val score: Int, val snippet: String)

/**
 * Small in-memory inverted index with prefix matching. Latin diacritics are folded
 * ("café" matches "cafe"); marks in other scripts (Devanagari matras etc.) are preserved.
 */
class SearchIndex {
    private val docs = HashMap<String, IndexedDoc>()
    private val docTokens = HashMap<String, Set<String>>()
    private val inverted = TreeMap<String, MutableSet<String>>()

    val size: Int get() = docs.size

    fun upsert(doc: IndexedDoc) {
        remove(doc.key)
        val tokens = tokenize(doc.text).toSet()
        docs[doc.key] = doc
        docTokens[doc.key] = tokens
        for (t in tokens) inverted.getOrPut(t) { HashSet() }.add(doc.key)
    }

    fun remove(key: String) {
        docs.remove(key)
        val tokens = docTokens.remove(key) ?: return
        for (t in tokens) {
            val set = inverted[t] ?: continue
            set.remove(key)
            if (set.isEmpty()) inverted.remove(t)
        }
    }

    fun removeNotebook(notebookId: String) {
        docs.values.filter { it.notebookId == notebookId }.map { it.key }.forEach { remove(it) }
    }

    /** All query words must match (as prefixes). Title hits rank above body hits. */
    fun search(query: String, limit: Int = 50): List<SearchHit> {
        val q = tokenize(query)
        if (q.isEmpty()) return emptyList()
        var candidates: Set<String>? = null
        val exactBonus = HashMap<String, Int>()
        for (token in q) {
            val matching = HashSet<String>()
            val tail = inverted.tailMap(token, true)
            for ((term, keys) in tail) {
                if (!term.startsWith(token)) break
                matching.addAll(keys)
                if (term == token) for (k in keys) exactBonus.merge(k, 1, Int::plus)
            }
            candidates = if (candidates == null) matching else candidates.intersect(matching)
            if (candidates.isEmpty()) return emptyList()
        }
        val hits = candidates.orEmpty().mapNotNull { key ->
            val d = docs[key] ?: return@mapNotNull null
            val kindBoost = when (d.kind) {
                HitKind.TITLE, HitKind.FOLDER -> 30
                HitKind.TAG -> 20
                else -> 0
            }
            SearchHit(d, kindBoost + 5 * (exactBonus[key] ?: 0) + q.size, snippet(d.text, q))
        }
        return hits.sortedWith(compareByDescending<SearchHit> { it.score }.thenBy { it.doc.notebookTitle }.thenBy { it.doc.page })
            .take(limit)
    }

    private fun snippet(text: String, q: List<String>): String {
        val folded = fold(text)
        var at = -1
        for (t in q) {
            val i = folded.indexOf(t)
            if (i >= 0 && (at < 0 || i < at)) at = i
        }
        if (at < 0 || folded.length != text.length) at = maxOf(at, 0)
        val start = maxOf(0, at - 40)
        val end = minOf(text.length, at + 80)
        val s = text.substring(start, end).replace('\n', ' ').trim()
        return (if (start > 0) "…" else "") + s + (if (end < text.length) "…" else "")
    }

    companion object {
        /** Lower-cases and strips combining marks that follow Latin letters. */
        fun fold(s: String): String {
            val d = Normalizer.normalize(s, Normalizer.Form.NFD)
            val sb = StringBuilder(d.length)
            var baseLatin = false
            var i = 0
            while (i < d.length) {
                val cp = d.codePointAt(i)
                i += Character.charCount(cp)
                val isMark = Character.getType(cp).let {
                    it == Character.NON_SPACING_MARK.toInt() || it == Character.COMBINING_SPACING_MARK.toInt() ||
                        it == Character.ENCLOSING_MARK.toInt()
                }
                if (isMark) {
                    if (!baseLatin) sb.appendCodePoint(cp)
                } else {
                    baseLatin = Character.UnicodeScript.of(cp) == Character.UnicodeScript.LATIN
                    sb.appendCodePoint(Character.toLowerCase(cp))
                }
            }
            return Normalizer.normalize(sb.toString(), Normalizer.Form.NFC)
        }

        fun tokenize(s: String): List<String> {
            val folded = fold(s)
            val out = ArrayList<String>()
            val cur = StringBuilder()
            var i = 0
            while (i < folded.length) {
                val cp = folded.codePointAt(i)
                i += Character.charCount(cp)
                val type = Character.getType(cp)
                val part = Character.isLetterOrDigit(cp) ||
                    type == Character.NON_SPACING_MARK.toInt() ||
                    type == Character.COMBINING_SPACING_MARK.toInt()
                if (part) cur.appendCodePoint(cp) else if (cur.isNotEmpty()) {
                    out.add(cur.toString()); cur.setLength(0)
                }
            }
            if (cur.isNotEmpty()) out.add(cur.toString())
            return out
        }
    }
}
