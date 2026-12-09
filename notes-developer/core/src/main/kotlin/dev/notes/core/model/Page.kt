package dev.notes.core.model

import dev.notes.core.geometry.Affine
import dev.notes.core.geometry.Rect
import dev.notes.core.ink.Element
import java.util.TreeMap

/** Journal-level effects. Every edit is expressed as a list of these so it can be replayed. */
sealed interface Op
class AddElements(val elements: List<Element>) : Op
class RemoveElements(val ids: List<Long>) : Op
class TransformElements(val ids: List<Long>, val transform: Affine) : Op
class SetLocked(val ids: List<Long>, val locked: Boolean) : Op
class SetTemplate(val template: PageTemplate) : Op

data class PageSize(val width: Float, val height: Float, val label: String) {
    fun landscape() = PageSize(height, width, "$label (landscape)")

    companion object {
        val A4 = PageSize(595f, 842f, "A4")
        val A5 = PageSize(420f, 595f, "A5")
        val LETTER = PageSize(612f, 792f, "Letter")
        val LEGAL = PageSize(612f, 1008f, "Legal")
        val presets = listOf(A4, A5, LETTER, LEGAL)
    }
}

enum class PageTemplate(val id: Int, val label: String) {
    BLANK(0, "Blank"), RULED(1, "Ruled"), GRID(2, "Grid"), DOTTED(3, "Dotted"),
    CORNELL(4, "Cornell"), GRAPH(5, "Graph"), ENGINEERING(6, "Engineering"),
    MUSIC(7, "Music"), PLANNER(8, "Planner");

    companion object {
        fun fromId(id: Int): PageTemplate = entries.firstOrNull { it.id == id } ?: BLANK
    }
}

/**
 * One page (or one infinite canvas). Elements are ordered by id, which is also the z-order.
 * Mutate only through [dev.notes.core.edit.PageEditor] so that undo and journaling stay correct.
 * Not thread-safe: use from one thread (the UI thread) at a time.
 */
class Page(
    val id: Long,
    var paper: PageSize,
    var template: PageTemplate = PageTemplate.RULED,
    val infinite: Boolean = false,
) {
    private val map = TreeMap<Long, Element>()

    var nextId: Long = 1L
        private set

    /** Live view in z-order. Do not mutate the page while iterating. */
    val elements: Collection<Element> get() = map.values
    val elementCount: Int get() = map.size

    operator fun get(id: Long): Element? = map[id]
    fun allocateId(): Long = nextId++

    internal fun put(e: Element) {
        map[e.id] = e
        if (e.id >= nextId) nextId = e.id + 1
    }

    /** For snapshot loading; also advances [nextId]. */
    fun restoreNextId(value: Long) {
        if (value > nextId) nextId = value
    }

    fun elementsIn(area: Rect): List<Element> = map.values.filter { it.bounds.intersects(area) }

    internal fun apply(op: Op): Rect {
        var dirty = Rect.EMPTY
        when (op) {
            is AddElements -> for (e in op.elements) {
                put(e)
                dirty = dirty.union(e.bounds)
            }
            is RemoveElements -> for (id in op.ids) {
                map.remove(id)?.let { dirty = dirty.union(it.bounds) }
            }
            is TransformElements -> for (id in op.ids) {
                val old = map[id] ?: continue
                val new = old.transformed(op.transform)
                map[id] = new
                dirty = dirty.union(old.bounds).union(new.bounds)
            }
            is SetLocked -> for (id in op.ids) {
                val old = map[id] ?: continue
                map[id] = old.withLocked(op.locked)
                dirty = dirty.union(old.bounds)
            }
            is SetTemplate -> {
                template = op.template
                dirty = Rect.ALL
            }
        }
        return dirty
    }
}

/** Ordered list of pages of a notebook plus per-notebook settings. Immutable. */
data class NotebookManifest(
    val infinite: Boolean,
    val pageIds: List<Long>,
    val bookmarks: Set<Long> = emptySet(),
    val defaultTemplate: PageTemplate = PageTemplate.RULED,
    val defaultPaper: PageSize = PageSize.A4,
    val nextPageId: Long = (pageIds.maxOrNull() ?: 0L) + 1L,
) {
    fun addPage(afterId: Long? = null): Pair<NotebookManifest, Long> {
        val id = nextPageId
        val idx = if (afterId == null) pageIds.size else pageIds.indexOf(afterId) + 1
        val list = pageIds.toMutableList().also { it.add(idx.coerceIn(0, it.size), id) }
        return copy(pageIds = list, nextPageId = id + 1) to id
    }

    fun deletePage(id: Long): NotebookManifest =
        if (pageIds.size <= 1) this else copy(pageIds = pageIds - id, bookmarks = bookmarks - id)

    fun movePage(from: Int, to: Int): NotebookManifest {
        if (from !in pageIds.indices || to !in pageIds.indices) return this
        val list = pageIds.toMutableList()
        list.add(to, list.removeAt(from))
        return copy(pageIds = list)
    }

    fun toggleBookmark(id: Long): NotebookManifest =
        copy(bookmarks = if (id in bookmarks) bookmarks - id else bookmarks + id)
}
