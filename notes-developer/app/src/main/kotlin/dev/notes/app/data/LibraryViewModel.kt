package dev.notes.app.data

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.notes.core.library.EntryKind
import dev.notes.core.library.LibraryEntry
import dev.notes.core.library.LibrarySort
import dev.notes.core.library.Naming
import dev.notes.core.library.Trash
import dev.notes.core.model.NotebookManifest
import dev.notes.core.model.PageSize
import dev.notes.core.model.PageTemplate
import dev.notes.core.search.HitKind
import dev.notes.core.search.IndexedDoc
import dev.notes.core.search.SearchHit
import dev.notes.core.search.SearchIndex
import dev.notes.core.store.NotebookStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.ZoneId
import java.util.UUID

enum class Section(val label: String) { ALL("Library"), RECENT("Recent"), PINNED("Pinned"), FAVOURITES("Favourites"), TRASH("Recently deleted") }

class LibraryViewModel(app: Application) : AndroidViewModel(app) {
    val store: NotebookStore = (app as dev.notes.app.NotesApp).store
    val settings: Settings = app.settings

    private val index = SearchIndex()

    var entries by mutableStateOf<List<LibraryEntry>>(emptyList()); private set
    var section by mutableStateOf(Section.ALL)
    var folderId by mutableStateOf<String?>(null)
    var tagFilter by mutableStateOf<String?>(null)
    var query by mutableStateOf("")
        private set
    var hits by mutableStateOf<List<SearchHit>>(emptyList()); private set
    var selection by mutableStateOf<Set<String>>(emptySet())
    var message by mutableStateOf<String?>(null)
    var loaded by mutableStateOf(false); private set

    private val tmpDir get() = File(getApplication<Application>().cacheDir, "tmp")

    init { refresh(reindex = true) }

    private fun io(block: suspend () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            try { block() } catch (e: Exception) { message = "Something went wrong: ${e.message ?: e.javaClass.simpleName}" }
        }
    }

    fun refresh(reindex: Boolean = false) = io {
        val all = store.entries()
        withContext(Dispatchers.Main) { entries = all; loaded = true }
        if (store.unreadableEntries.isNotEmpty()) message = "${store.unreadableEntries.size} library item(s) could not be read and were left untouched."
        // Expired trash is purged here; nothing is deleted without having sat in "Recently deleted" first.
        for (e in Trash.expired(all, System.currentTimeMillis())) purgeNow(e)
        if (reindex) rebuildIndex(all)
    }

    // ------------------------------------------------------------------ derived lists
    val tags: List<String> get() = entries.filter { !it.isDeleted }.flatMap { it.tags }.distinct().sorted()

    val visible: List<LibraryEntry>
        get() {
            val live = entries.filter { !it.isDeleted }
            val base = when (section) {
                Section.ALL -> if (tagFilter != null) live.filter { tagFilter in it.tags } else live.filter { it.parentId == folderId }
                Section.RECENT -> live.filter { !it.isFolder && it.openedAt > 0 }.sortedByDescending { it.openedAt }.take(30)
                Section.PINNED -> live.filter { it.pinned }
                Section.FAVOURITES -> live.filter { it.favorite }
                Section.TRASH -> entries.filter { it.isDeleted }
            }
            return if (section == Section.RECENT) base else LibrarySort.sort(base, settings.sort)
        }

    val pinnedStrip: List<LibraryEntry>
        get() = if (section == Section.ALL && folderId == null && tagFilter == null)
            LibrarySort.sort(entries.filter { it.pinned && !it.isDeleted }, settings.sort) else emptyList()

    val breadcrumb: List<LibraryEntry>
        get() {
            val out = ArrayList<LibraryEntry>()
            var cur = folderId
            while (cur != null) {
                val e = entries.firstOrNull { it.id == cur } ?: break
                out.add(0, e); cur = e.parentId
            }
            return out
        }

    val totalBytes: Long get() = entries.filter { !it.isFolder }.sumOf { it.sizeBytes }
    val freeBytes: Long get() = getApplication<Application>().filesDir.usableSpace

    fun entry(id: String) = entries.firstOrNull { it.id == id }

    // ------------------------------------------------------------------ create / change
    private fun now() = System.currentTimeMillis()

    fun createNotebook(prefix: String, infinite: Boolean, template: PageTemplate, paper: PageSize, landscape: Boolean, onCreated: (LibraryEntry) -> Unit) = io {
        val t = now()
        val id = UUID.randomUUID().toString()
        val size = if (landscape) paper.landscape() else paper
        val manifest = NotebookManifest(infinite, listOf(1L), defaultTemplate = template, defaultPaper = size)
        val entry = LibraryEntry(
            id = id, parentId = if (section == Section.ALL) folderId else null,
            kind = if (infinite) EntryKind.NOTEBOOK_INFINITE else EntryKind.NOTEBOOK_PAGED,
            title = Naming.defaultTitle(prefix.trim().ifEmpty { "Notes" }, t, ZoneId.systemDefault()),
            createdAt = t, modifiedAt = t, openedAt = t, pageCount = 1,
        )
        val saved = store.createNotebook(entry, manifest)
        reindexNotebook(saved)
        withContext(Dispatchers.Main) { entries = entries + saved; onCreated(saved) }
    }

    fun createFolder(name: String) = io {
        val t = now()
        val e = LibraryEntry(UUID.randomUUID().toString(), if (section == Section.ALL) folderId else null, EntryKind.FOLDER, name.trim().ifEmpty { "Folder" }, t, t)
        store.putEntry(e)
        withContext(Dispatchers.Main) { entries = entries + e }
        index.upsert(IndexedDoc("folder:${e.id}", e.id, e.title, 0, HitKind.FOLDER, e.title))
    }

    fun update(e: LibraryEntry) = io {
        store.putEntry(e)
        withContext(Dispatchers.Main) { entries = entries.map { if (it.id == e.id) e else it } }
        if (e.isFolder) index.upsert(IndexedDoc("folder:${e.id}", e.id, e.title, 0, HitKind.FOLDER, e.title)) else reindexTitle(e)
    }

    fun rename(e: LibraryEntry, title: String) = update(Naming.rename(e, title, now()))
    fun togglePin(e: LibraryEntry) = update(e.copy(pinned = !e.pinned))
    fun toggleFavourite(e: LibraryEntry) = update(e.copy(favorite = !e.favorite))
    fun setTags(e: LibraryEntry, tags: List<String>) = update(e.copy(tags = tags.map { it.trim() }.filter { it.isNotEmpty() }.distinct()))

    fun move(ids: Set<String>, target: String?) = io {
        // Never move a folder into itself or one of its descendants.
        fun descendants(id: String): Set<String> = entries.filter { it.parentId == id }.flatMap { setOf(it.id) + descendants(it.id) }.toSet()
        val updated = ArrayList<LibraryEntry>()
        for (id in ids) {
            val e = entry(id) ?: continue
            if (e.isFolder && target != null && (target == id || target in descendants(id))) continue
            val moved = e.copy(parentId = target, modifiedAt = now())
            store.putEntry(moved); updated.add(moved)
        }
        withContext(Dispatchers.Main) { entries = entries.map { old -> updated.firstOrNull { it.id == old.id } ?: old }; selection = emptySet() }
    }

    fun bulkRename(pattern: String, startAt: Int) = io {
        val chosen = visible.filter { it.id in selection }
        val renamed = Naming.bulkRename(chosen, pattern, startAt, now())
        renamed.forEach { store.putEntry(it) }
        withContext(Dispatchers.Main) { entries = entries.map { old -> renamed.firstOrNull { it.id == old.id } ?: old }; selection = emptySet() }
        renamed.filter { !it.isFolder }.forEach { reindexTitle(it) }
    }

    fun duplicate(ids: Set<String>) = io {
        val made = ArrayList<LibraryEntry>()
        for (id in ids) {
            val e = entry(id) ?: continue
            if (e.isFolder) continue
            made.add(store.duplicateNotebook(e, UUID.randomUUID().toString(), e.title + " copy", now(), tmpDir))
        }
        withContext(Dispatchers.Main) { entries = entries + made; selection = emptySet() }
        made.forEach { reindexNotebook(it) }
    }

    /** Soft delete. Folders take their contents with them; everything stays recoverable for 30 days. */
    fun trash(ids: Set<String>) = io {
        val t = now()
        fun withChildren(id: String): Set<String> = setOf(id) + entries.filter { it.parentId == id }.flatMap { withChildren(it.id) }
        val all = ids.flatMap { withChildren(it) }.toSet()
        val updated = all.mapNotNull { entry(it) }.map { it.copy(deletedAt = t, pinned = false) }
        updated.forEach { store.putEntry(it); index.removeNotebook(it.id) }
        withContext(Dispatchers.Main) { entries = entries.map { old -> updated.firstOrNull { it.id == old.id } ?: old }; selection = emptySet() }
        message = "Moved to Recently deleted. Kept for ${Trash.RETENTION_DAYS} days."
    }

    fun restore(ids: Set<String>) = io {
        val updated = ids.mapNotNull { entry(it) }.map { e ->
            // If the parent folder is gone or still deleted, restore to the top level.
            val parentOk = e.parentId == null || entry(e.parentId)?.isDeleted == false
            e.copy(deletedAt = 0L, parentId = if (parentOk) e.parentId else null)
        }
        updated.forEach { store.putEntry(it) }
        withContext(Dispatchers.Main) { entries = entries.map { old -> updated.firstOrNull { it.id == old.id } ?: old }; selection = emptySet() }
        updated.filter { !it.isFolder }.forEach { reindexNotebook(it) }
    }

    fun deleteForever(ids: Set<String>) = io {
        for (id in ids) entry(id)?.let { purgeNow(it) }
        withContext(Dispatchers.Main) { selection = emptySet() }
    }

    private suspend fun purgeNow(e: LibraryEntry) {
        if (e.isFolder) store.removeEntryFile(e.id) else store.deleteBook(e.id)
        index.removeNotebook(e.id)
        withContext(Dispatchers.Main) { entries = entries.filter { it.id != e.id } }
    }

    fun opened(e: LibraryEntry) = io {
        val updated = e.copy(openedAt = now())
        store.putEntry(updated)
        withContext(Dispatchers.Main) { entries = entries.map { if (it.id == e.id) updated else it } }
    }

    /** Called when a notebook is closed so size, page count and search text stay current. */
    fun notebookClosed(id: String) = io {
        val e = entry(id) ?: return@io
        val manifest = try { store.loadManifest(id) } catch (_: Exception) { return@io }
        val updated = e.copy(sizeBytes = store.dirSize(id), pageCount = manifest.pageIds.size, modifiedAt = maxOf(e.modifiedAt, now()))
        store.putEntry(updated)
        withContext(Dispatchers.Main) { entries = entries.map { if (it.id == id) updated else it } }
        reindexNotebook(updated)
    }

    // ------------------------------------------------------------------ import / export (Storage Access Framework)
    fun exportNotebook(e: LibraryEntry, target: Uri) = io {
        getApplication<Application>().contentResolver.openOutputStream(target, "w")?.use { store.exportNotebook(e, it) }
            ?: throw java.io.IOException("Could not open the destination")
        message = "Exported \"${e.title}\"."
    }

    fun backupAll(target: Uri) = io {
        val toSave = entries.filter { !it.isFolder && !it.isDeleted }
        getApplication<Application>().contentResolver.openOutputStream(target, "w")?.use { store.exportAll(toSave, it, tmpDir) }
            ?: throw java.io.IOException("Could not open the destination")
        message = "Backed up ${toSave.size} notebook(s)."
    }

    /** Accepts a single-notebook export or a full backup; both become new notebooks. */
    fun restoreFrom(source: Uri) = io {
        val cr = getApplication<Application>().contentResolver
        val bytes = cr.openInputStream(source)?.use { it.readBytes() } ?: throw java.io.IOException("Could not read the file")
        val imported = ArrayList<LibraryEntry>()
        var failed = 0
        try {
            imported.add(store.importNotebook(bytes.inputStream(), UUID.randomUUID().toString(), now()))
        } catch (single: Exception) {
            val r = store.importAll(bytes.inputStream(), { UUID.randomUUID().toString() }, now(), tmpDir)
            imported.addAll(r.imported); failed = r.failed
            if (r.imported.isEmpty() && failed == 0) throw java.io.IOException("This file is not a Notes Developer export or backup.")
        }
        withContext(Dispatchers.Main) { entries = entries + imported }
        imported.forEach { reindexNotebook(it) }
        message = "Restored ${imported.size} notebook(s)" + if (failed > 0) ", $failed could not be restored." else "."
    }

    // ------------------------------------------------------------------ search
    fun search(q: String) {
        query = q
        hits = if (q.isBlank()) emptyList() else index.search(q, 60).filter { h -> entry(h.doc.notebookId)?.isDeleted != true }
    }

    private fun rebuildIndex(all: List<LibraryEntry>) {
        for (e in all) if (!e.isDeleted) {
            if (e.isFolder) index.upsert(IndexedDoc("folder:${e.id}", e.id, e.title, 0, HitKind.FOLDER, e.title)) else reindexNotebook(e)
        }
    }

    private fun reindexTitle(e: LibraryEntry) {
        index.upsert(IndexedDoc("title:${e.id}", e.id, e.title, 0, HitKind.TITLE, e.title))
        if (e.tags.isNotEmpty()) index.upsert(IndexedDoc("tags:${e.id}", e.id, e.title, 0, HitKind.TAG, e.tags.joinToString(" ")))
        else index.remove("tags:${e.id}")
    }

    private fun reindexNotebook(e: LibraryEntry) {
        reindexTitle(e)
        val m = try { store.loadManifest(e.id) } catch (_: Exception) { return }
        for ((i, pid) in m.pageIds.withIndex()) {
            val text = store.pageText(e.id, pid)
            val key = "page:${e.id}:$pid"
            if (text.isNullOrBlank()) index.remove(key) else index.upsert(IndexedDoc(key, e.id, e.title, i + 1, HitKind.TEXT, text))
        }
    }
}
