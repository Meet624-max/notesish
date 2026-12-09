package dev.notes.core.edit

import dev.notes.core.geometry.Affine
import dev.notes.core.geometry.Rect
import dev.notes.core.ink.Element
import dev.notes.core.model.AddElements
import dev.notes.core.model.Op
import dev.notes.core.model.Page
import dev.notes.core.model.PageTemplate
import dev.notes.core.model.RemoveElements
import dev.notes.core.model.SetLocked
import dev.notes.core.model.SetTemplate
import dev.notes.core.model.TransformElements

/** A reversible edit: replaying [forward] does it, replaying [inverse] undoes it. */
class Command(val label: String, val forward: List<Op>, val inverse: List<Op>)

/** Receives every effect that reaches the page (including undo/redo) for durable storage. */
fun interface JournalSink {
    fun append(ops: List<Op>)
}

/**
 * Factories capture whatever prior state is needed to build the inverse. Locked elements are
 * never moved, removed or replaced; the factories silently skip them.
 */
object Commands {
    fun add(elements: List<Element>): Command? {
        if (elements.isEmpty()) return null
        return Command("Add", listOf(AddElements(elements)), listOf(RemoveElements(elements.map { it.id })))
    }

    fun remove(page: Page, ids: Collection<Long>): Command? {
        val victims = ids.mapNotNull { page[it] }.filter { !it.locked }
        if (victims.isEmpty()) return null
        return Command("Delete", listOf(RemoveElements(victims.map { it.id })), listOf(AddElements(victims)))
    }

    fun transform(page: Page, ids: Collection<Long>, t: Affine, label: String = "Transform"): Command? {
        val inv = t.inverse() ?: return null
        val movable = ids.filter { page[it]?.locked == false }
        if (movable.isEmpty()) return null
        return Command(label, listOf(TransformElements(movable, t)), listOf(TransformElements(movable, inv)))
    }

    fun setLocked(page: Page, ids: Collection<Long>, locked: Boolean): Command? {
        val changing = ids.filter { page[it]?.locked == !locked }
        if (changing.isEmpty()) return null
        return Command(
            if (locked) "Lock" else "Unlock",
            listOf(SetLocked(changing, locked)),
            listOf(SetLocked(changing, !locked)),
        )
    }

    /** Replaces elements (style change, precision erase). New elements may reuse ids. */
    fun replace(page: Page, oldIds: Collection<Long>, replacements: List<Element>, label: String = "Edit"): Command? {
        val olds = oldIds.mapNotNull { page[it] }.filter { !it.locked }
        if (olds.isEmpty()) return null
        return Command(
            label,
            listOf(RemoveElements(olds.map { it.id }), AddElements(replacements)),
            listOf(RemoveElements(replacements.map { it.id }), AddElements(olds)),
        )
    }

    fun duplicate(page: Page, ids: Collection<Long>, dx: Float, dy: Float): Command? {
        val copies = ids.mapNotNull { page[it] }
            .map { it.withId(page.allocateId()).withLocked(false).transformed(Affine.translate(dx, dy)) }
        return add(copies)?.let { Command("Duplicate", it.forward, it.inverse) }
    }

    fun setTemplate(page: Page, template: PageTemplate): Command? {
        if (page.template == template) return null
        return Command("Template", listOf(SetTemplate(template)), listOf(SetTemplate(page.template)))
    }
}

/**
 * Applies commands to a page with unlimited-depth (bounded by [maxUndo]) undo/redo and
 * reports a dirty rectangle so renderers can invalidate only what changed.
 */
class PageEditor(
    val page: Page,
    var journal: JournalSink? = null,
    private val maxUndo: Int = 1000,
) {
    private val undoStack = ArrayDeque<Command>()
    private val redoStack = ArrayDeque<Command>()
    private var group: MutableList<Command>? = null

    /** Called after every change with the affected area. */
    var onChange: ((Rect) -> Unit)? = null

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun execute(cmd: Command?) {
        if (cmd == null) return
        val dirty = applyOps(cmd.forward)
        journal?.append(cmd.forward)
        val g = group
        if (g != null) {
            g.add(cmd)
        } else {
            push(cmd)
        }
        onChange?.invoke(dirty)
    }

    private fun push(cmd: Command) {
        undoStack.addLast(cmd)
        redoStack.clear()
        while (undoStack.size > maxUndo) undoStack.removeFirst()
    }

    /** Everything executed until [endGroup] becomes one undo step (e.g. a whole eraser drag). */
    fun beginGroup() {
        if (group == null) group = ArrayList()
    }

    fun endGroup(label: String) {
        val g = group ?: return
        group = null
        if (g.isEmpty()) return
        val forward = g.flatMap { it.forward }
        val inverse = g.reversed().flatMap { it.inverse }
        push(Command(label, forward, inverse))
    }

    fun undo(): Boolean {
        val cmd = undoStack.removeLastOrNull() ?: return false
        val dirty = applyOps(cmd.inverse)
        journal?.append(cmd.inverse)
        redoStack.addLast(cmd)
        onChange?.invoke(dirty)
        return true
    }

    fun redo(): Boolean {
        val cmd = redoStack.removeLastOrNull() ?: return false
        val dirty = applyOps(cmd.forward)
        journal?.append(cmd.forward)
        undoStack.addLast(cmd)
        onChange?.invoke(dirty)
        return true
    }

    private fun applyOps(ops: List<Op>): Rect {
        var dirty = Rect.EMPTY
        for (op in ops) dirty = dirty.union(page.apply(op))
        return dirty
    }
}
