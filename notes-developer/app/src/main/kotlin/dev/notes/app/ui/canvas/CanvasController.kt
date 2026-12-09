package dev.notes.app.ui.canvas

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.notes.app.NotesApp
import dev.notes.app.ink.CanvasTool
import dev.notes.app.ink.InkCanvasView
import dev.notes.app.ink.StylusObservations
import dev.notes.core.edit.Commands
import dev.notes.core.edit.PageEditor
import dev.notes.core.ink.BrushKind
import dev.notes.core.ink.BrushSpec
import dev.notes.core.ink.EraserMode
import dev.notes.core.ink.ShapeKind
import dev.notes.core.library.LibraryEntry
import dev.notes.core.model.NotebookManifest
import dev.notes.core.model.PageTemplate
import dev.notes.core.store.CorruptDataException
import dev.notes.core.store.PageSession

/**
 * Owns one open notebook: the current page session, page navigation, tool state and autosave.
 * Everything the UI shows is Compose state; the drawing itself stays inside [InkCanvasView].
 */
class CanvasController(private val app: NotesApp, entry: LibraryEntry, initialPage: Int = 0) : InkCanvasView.Listener {
    private val store = app.store
    val settings = app.settings
    val bookId = entry.id
    val title = entry.title
    val infinite = entry.kind == dev.notes.core.library.EntryKind.NOTEBOOK_INFINITE

    var manifest by mutableStateOf(NotebookManifest(infinite, listOf(1L)))
        private set
    var pageIndex by mutableIntStateOf(0)
        private set
    var canUndo by mutableStateOf(false); private set
    var canRedo by mutableStateOf(false); private set
    var selectionCount by mutableIntStateOf(0); private set
    var selectionLocked by mutableStateOf(false); private set
    var zoom by mutableFloatStateOf(1f); private set
    var loadError by mutableStateOf<String?>(null); private set
    var saveWarning by mutableStateOf<String?>(null)
    var recoveredNotice by mutableStateOf(false)
    var stylus by mutableStateOf(StylusObservations()); private set
    var pendingText by mutableStateOf<Pair<Float, Float>?>(null)
    var canPaste by mutableStateOf(false); private set
    /** Set after a page delete; the page files are kept until the notebook closes so this can be undone. */
    var undoDelete by mutableStateOf<Pair<NotebookManifest, Long>?>(null); private set

    // ---- tools
    var tool by mutableStateOf(CanvasTool.PEN); private set
    var brushKind by mutableStateOf(settings.lastBrushKind); private set
    val specs = mutableStateMapOf<BrushKind, BrushSpec>()
    val presets = mutableStateListOf<BrushSpec?>()
    val customColors = mutableStateListOf<Int>()
    var shapeKind by mutableStateOf(ShapeKind.RECT); private set
    var eraserMode by mutableStateOf(EraserMode.STROKE); private set
    var eraserSizeDp by mutableFloatStateOf(14f); private set

    val brush: BrushSpec get() = specs.getValue(brushKind)

    private var view: InkCanvasView? = null
    private var session: PageSession? = null
    private var editor: PageEditor? = null
    private val deletedPageIds = LinkedHashSet<Long>()

    val pageCount: Int get() = manifest.pageIds.size
    val currentPageId: Long get() = manifest.pageIds.getOrElse(pageIndex) { 1L }
    val isBookmarked: Boolean get() = currentPageId in manifest.bookmarks
    val currentTemplate: PageTemplate get() = session?.page?.template ?: manifest.defaultTemplate

    init {
        for (k in BrushKind.entries) specs[k] = settings.loadBrush(k)
        presets.addAll(settings.loadPresets())
        customColors.addAll(settings.loadCustomColors())
        try {
            manifest = store.loadManifest(bookId)
            openPage(initialPage.coerceIn(0, (manifest.pageIds.size - 1).coerceAtLeast(0)))
        } catch (e: CorruptDataException) {
            loadError = "This notebook could not be read. Its files were left untouched so they can be recovered."
        }
    }

    // ------------------------------------------------------------------ view binding
    fun attach(v: InkCanvasView) {
        view = v
        v.listener = this
        pushTools()
        session?.let { v.bind(it.page, editor!!) }
    }

    fun detach(v: InkCanvasView) {
        if (view === v) { v.unbind(); v.listener = null; view = null }
    }

    private fun pushTools() {
        val v = view ?: return
        v.tool = tool
        v.brush = brush
        v.shapeKind = shapeKind
        v.eraserMode = eraserMode
        v.eraserSizeDp = eraserSizeDp
    }

    // ------------------------------------------------------------------ page lifecycle
    fun openPage(index: Int) {
        if (loadError != null) return
        val i = index.coerceIn(0, manifest.pageIds.lastIndex)
        closeSession()
        try {
            val s = store.openPage(bookId, manifest.pageIds[i], manifest)
            val ed = PageEditor(s.page, s.journal)
            session = s; editor = ed; pageIndex = i
            if (s.recovery.recovered) recoveredNotice = true
            view?.bind(s.page, ed)
            refreshHistory()
        } catch (e: CorruptDataException) {
            loadError = "Page ${i + 1} could not be read. Its files were left untouched."
        }
    }

    private fun closeSession() {
        session?.let { runCatching { it.checkpoint() }; it.close() }
        session = null; editor = null
    }

    /** Persist everything now (called when the app is paused). */
    fun flush() {
        session?.let {
            runCatching { it.checkpoint() }
            if (it.writeFailed) saveWarning = "Autosave is failing. Free up storage space."
        }
    }

    fun close() {
        flush()
        closeSession()
        // Pages deleted during this session are only now removed from disk.
        for (id in deletedPageIds) if (id !in manifest.pageIds) store.deletePageFiles(bookId, id)
        deletedPageIds.clear()
        view?.let { detach(it) }
    }

    private fun refreshHistory() {
        canUndo = editor?.canUndo == true
        canRedo = editor?.canRedo == true
    }

    fun undo() { editor?.undo(); refreshHistory() }
    fun redo() { editor?.redo(); refreshHistory() }

    // ------------------------------------------------------------------ InkCanvasView.Listener
    override fun onHistoryChanged() {
        refreshHistory()
        session?.let {
            it.maybeCheckpoint()
            if (it.writeFailed && saveWarning == null) saveWarning = "Autosave is failing. Free up storage space."
        }
    }

    override fun onSelectionChanged(count: Int, allLocked: Boolean) {
        selectionCount = count; selectionLocked = allLocked
        canPaste = view?.canPaste() == true
    }

    override fun onRequestText(pageX: Float, pageY: Float) { pendingText = pageX to pageY }

    override fun onStylusObserved(obs: StylusObservations) { stylus = obs; app.stylusObs = obs }

    override fun onViewportChanged(scale: Float) { zoom = scale }

    // ------------------------------------------------------------------ tools
    fun selectTool(t: CanvasTool) { tool = t; pushTools() }

    fun selectBrush(kind: BrushKind) {
        brushKind = kind; settings.lastBrushKind = kind
        tool = CanvasTool.PEN
        pushTools()
    }

    fun updateBrush(spec: BrushSpec) {
        specs[spec.kind] = spec
        settings.saveBrush(spec)
        pushTools()
    }

    fun setColor(color: Int) = updateBrush(brush.copy(color = color))

    fun addCustomColor(color: Int) {
        customColors.remove(color); customColors.add(color)
        while (customColors.size > 24) customColors.removeAt(0)
        settings.saveCustomColors(customColors.toList())
    }

    fun applyPreset(slot: Int) {
        val p = presets.getOrNull(slot) ?: return
        brushKind = p.kind; settings.lastBrushKind = p.kind
        specs[p.kind] = p; settings.saveBrush(p)
        tool = CanvasTool.PEN
        pushTools()
    }

    fun savePreset(slot: Int) {
        if (slot !in presets.indices) return
        presets[slot] = brush
        settings.savePreset(slot, brush)
    }

    fun clearPreset(slot: Int) {
        if (slot !in presets.indices) return
        presets[slot] = null
        settings.savePreset(slot, null)
    }

    fun setShape(k: ShapeKind) { shapeKind = k; tool = CanvasTool.SHAPE; pushTools() }
    fun setEraser(mode: EraserMode) { eraserMode = mode; tool = CanvasTool.ERASER; pushTools() }
    fun setEraserSize(dp: Float) { eraserSizeDp = dp; pushTools() }

    // ------------------------------------------------------------------ selection actions
    fun deleteSelection() { view?.deleteSelection() }
    fun duplicateSelection() { view?.duplicateSelection() }
    fun copySelection() { view?.copySelection(); canPaste = view?.canPaste() == true }
    fun paste() { view?.paste() }
    fun lockSelection(lock: Boolean) { view?.setSelectionLocked(lock) }
    fun recolorSelection(color: Int) { view?.recolorSelection(color) }
    fun clearSelection() { view?.clearSelection() }

    fun commitText(text: String) {
        val at = pendingText ?: return
        pendingText = null
        view?.addText(text, at.first, at.second, brush.color)
    }

    fun fitPage() { view?.fitPage() }

    // ------------------------------------------------------------------ page management
    fun goTo(i: Int) { if (i != pageIndex && i in manifest.pageIds.indices) openPage(i) }

    fun addPage() {
        val (m, id) = manifest.addPage(afterId = currentPageId)
        manifest = m
        store.saveManifest(bookId, m)
        openPage(m.pageIds.indexOf(id))
    }

    fun duplicatePage() {
        val cur = session ?: return
        val (m, newId) = manifest.addPage(afterId = currentPageId)
        try {
            val s2 = store.openPage(bookId, newId, m)
            val ed2 = PageEditor(s2.page, s2.journal)
            s2.page.paper = cur.page.paper
            ed2.execute(Commands.setTemplate(s2.page, cur.page.template))
            ed2.execute(Commands.add(cur.page.elements.map { it.withId(s2.page.allocateId()) }))
            s2.checkpoint(); s2.close()
        } catch (e: CorruptDataException) {
            saveWarning = "Could not duplicate the page."
            return
        }
        manifest = m
        store.saveManifest(bookId, m)
        openPage(m.pageIds.indexOf(newId))
    }

    fun deletePage() {
        if (pageCount <= 1 || infinite) return
        val before = manifest
        val id = currentPageId
        val next = manifest.deletePage(id)
        manifest = next
        store.saveManifest(bookId, next)
        deletedPageIds.add(id)
        undoDelete = before to id
        openPage(pageIndex.coerceAtMost(next.pageIds.lastIndex))
    }

    fun undoPageDelete() {
        val (before, id) = undoDelete ?: return
        undoDelete = null
        deletedPageIds.remove(id)
        manifest = before
        store.saveManifest(bookId, before)
        openPage(before.pageIds.indexOf(id))
    }

    fun dismissUndoDelete() { undoDelete = null }

    fun movePage(delta: Int) {
        val to = pageIndex + delta
        if (to !in manifest.pageIds.indices) return
        val m = manifest.movePage(pageIndex, to)
        manifest = m
        store.saveManifest(bookId, m)
        pageIndex = to
    }

    fun toggleBookmark() {
        val m = manifest.toggleBookmark(currentPageId)
        manifest = m
        store.saveManifest(bookId, m)
    }

    fun setTemplate(t: PageTemplate) {
        val s = session ?: return
        editor?.execute(Commands.setTemplate(s.page, t))
    }

    fun applyTemplateToAll(t: PageTemplate) {
        val m = manifest.copy(defaultTemplate = t)
        manifest = m
        store.saveManifest(bookId, m)
        for ((i, pid) in m.pageIds.withIndex()) {
            if (i == pageIndex) { setTemplate(t); continue }
            try {
                val s = store.openPage(bookId, pid, m)
                PageEditor(s.page, s.journal).execute(Commands.setTemplate(s.page, t))
                s.checkpoint(); s.close()
            } catch (e: CorruptDataException) {
                saveWarning = "Page ${i + 1} could not be updated."
            }
        }
    }

    fun inputMetrics() = view?.metrics
}
