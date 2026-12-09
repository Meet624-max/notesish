package dev.notes.core.store

import dev.notes.core.edit.JournalSink
import dev.notes.core.ink.ImageElement
import dev.notes.core.ink.TextElement
import dev.notes.core.library.EntryCodec
import dev.notes.core.library.LibraryEntry
import dev.notes.core.model.NotebookManifest
import dev.notes.core.model.Op
import dev.notes.core.model.Page
import dev.notes.core.model.PageSize
import dev.notes.core.model.PageTemplate
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Text of a page that search can index (typed text boxes and image captions). */
object PageText {
    fun extract(page: Page): String = buildString {
        for (e in page.elements) {
            when (e) {
                is TextElement -> if (e.text.isNotBlank()) append(e.text).append('\n')
                is ImageElement -> if (e.caption.isNotBlank()) append(e.caption).append('\n')
                else -> Unit
            }
        }
    }
}

class JournalWriter internal constructor(file: File) : JournalSink, Closeable {
    private val out = FileOutputStream0(file)

    /** True once any write failed. Drawing must continue; the UI should warn the user. */
    var failed = false
        private set

    var records = 0
        private set

    init {
        try {
            if (file.length() == 0L) out.write(Journal.header())
        } catch (e: IOException) {
            failed = true
        }
    }

    override fun append(ops: List<Op>) {
        if (failed) return
        try {
            out.write(Journal.encodeRecord(ops))
            records++
        } catch (e: IOException) {
            failed = true
        }
    }

    /** Forces data to disk. Call when the app is paused or a page is closed. */
    fun sync() {
        try { out.sync() } catch (e: IOException) { failed = true }
    }

    override fun close() {
        sync()
        try { out.close() } catch (_: IOException) { }
    }

    private class FileOutputStream0(file: File) {
        private val s = java.io.FileOutputStream(file, true)
        fun write(b: ByteArray) = s.write(b)
        fun sync() = s.fd.sync()
        fun close() = s.close()
    }
}

class Recovery(
    val createdFresh: Boolean,
    val replayedBatches: Int,
    val droppedDamagedTail: Boolean,
    val usedOlderSnapshot: Boolean,
) {
    val recovered: Boolean get() = replayedBatches > 0 || droppedDamagedTail || usedOlderSnapshot
}

/**
 * One open page with durable autosave: every executed command is appended to an epoch journal;
 * [checkpoint] writes a new snapshot at epoch+1. Files are named "{page}.{epoch}.page/.jrnl" so a
 * crash at any moment leaves either (snapshot N + journal N) or snapshot N+1, never a double-apply.
 */
class PageSession internal constructor(
    private val store: NotebookStore,
    val bookId: String,
    val page: Page,
    private var epoch: Int,
    private var writer: JournalWriter,
    val recovery: Recovery,
) : Closeable {
    private var sinceCheckpoint = 0

    val journal: JournalSink = JournalSink { ops ->
        writer.append(ops)
        sinceCheckpoint++
    }

    val writeFailed: Boolean get() = writer.failed

    fun maybeCheckpoint(threshold: Int = 200) {
        if (sinceCheckpoint >= threshold) checkpoint()
    }

    fun checkpoint() {
        val next = epoch + 1
        store.writeSnapshot(bookId, page, next)
        writer.close()
        writer = store.newJournal(bookId, page.id, next)
        epoch = next
        sinceCheckpoint = 0
        store.pruneOldEpochs(bookId, page.id, keepFrom = next - 1)
    }

    fun sync() = writer.sync()

    override fun close() {
        writer.close()
    }
}

/**
 * File-based library. Layout under [root]:
 *   entries/{id}.entry                 library metadata (title, timestamps, flags)
 *   books/{id}/manifest.bin (+.bak)    page order, bookmarks, defaults
 *   books/{id}/pages/{pid}.{n}.page    snapshots; {pid}.{n}.jrnl edit journals; {pid}.txt search text
 *   books/{id}/assets/                 original imported files, never modified
 * All whole-file writes go through write-temp, fsync, atomic rename.
 */
class NotebookStore(private val root: File) {
    private val entriesDir = File(root, "entries")
    private val booksDir = File(root, "books")

    /** Entry files that could not be read; kept on disk, reported so the UI can tell the user. */
    var unreadableEntries: List<String> = emptyList()
        private set

    init {
        entriesDir.mkdirs()
        booksDir.mkdirs()
    }

    // ---------------------------------------------------------------- entries

    fun entries(): List<LibraryEntry> {
        val out = ArrayList<LibraryEntry>()
        val bad = ArrayList<String>()
        for (f in entriesDir.listFiles { x -> x.name.endsWith(".entry") }.orEmpty()) {
            try {
                out.add(EntryCodec.decode(f.readBytes()))
            } catch (e: Exception) {
                bad.add(f.name)
            }
        }
        unreadableEntries = bad
        return out
    }

    fun putEntry(e: LibraryEntry) = atomicWrite(File(entriesDir, "${safeId(e.id)}.entry"), EntryCodec.encode(e))

    fun removeEntryFile(id: String) {
        File(entriesDir, "${safeId(id)}.entry").delete()
    }

    // ---------------------------------------------------------------- notebooks

    fun bookDir(id: String) = File(booksDir, safeId(id))
    private fun pagesDir(id: String) = File(bookDir(id), "pages").also { it.mkdirs() }

    /** Creates the entry, manifest and a first blank page. */
    fun createNotebook(entry: LibraryEntry, manifest: NotebookManifest): LibraryEntry {
        bookDir(entry.id).mkdirs()
        saveManifest(entry.id, manifest)
        openPage(entry.id, manifest.pageIds.first(), manifest).close()
        val withSize = entry.copy(sizeBytes = dirSize(entry.id), pageCount = manifest.pageIds.size)
        putEntry(withSize)
        return withSize
    }

    fun saveManifest(bookId: String, m: NotebookManifest) {
        val f = File(bookDir(bookId), "manifest.bin")
        if (f.exists()) copyQuiet(f, File(bookDir(bookId), "manifest.bin.bak"))
        atomicWrite(f, ManifestCodec.encode(m))
    }

    /** Falls back to the backup, then to rebuilding the page list from the files on disk. */
    fun loadManifest(bookId: String): NotebookManifest {
        for (name in listOf("manifest.bin", "manifest.bin.bak")) {
            val f = File(bookDir(bookId), name)
            if (!f.exists()) continue
            try { return ManifestCodec.decode(f.readBytes()) } catch (_: Exception) { }
        }
        val ids = pagesDir(bookId).listFiles().orEmpty()
            .mapNotNull { PAGE_FILE.matchEntire(it.name)?.groupValues?.get(1)?.toLongOrNull() }
            .distinct().sorted()
        if (ids.isEmpty()) throw CorruptDataException("notebook has no readable manifest or pages")
        return NotebookManifest(infinite = false, pageIds = ids)
    }

    // ---------------------------------------------------------------- pages

    private fun epochs(bookId: String, pageId: Long): List<Int> =
        pagesDir(bookId).listFiles().orEmpty().mapNotNull {
            val m = PAGE_FILE.matchEntire(it.name) ?: return@mapNotNull null
            if (m.groupValues[1].toLongOrNull() == pageId) m.groupValues[2].toIntOrNull() else null
        }.sortedDescending()

    private fun pageFile(bookId: String, pageId: Long, epoch: Int) = File(pagesDir(bookId), "$pageId.$epoch.page")
    private fun journalFile(bookId: String, pageId: Long, epoch: Int) = File(pagesDir(bookId), "$pageId.$epoch.jrnl")

    internal fun writeSnapshot(bookId: String, page: Page, epoch: Int) {
        atomicWrite(pageFile(bookId, page.id, epoch), PageCodec.encode(page))
        try {
            atomicWrite(File(pagesDir(bookId), "${page.id}.txt"), PageText.extract(page).toByteArray(Charsets.UTF_8))
        } catch (_: IOException) { /* search text is derived data */ }
    }

    internal fun newJournal(bookId: String, pageId: Long, epoch: Int): JournalWriter {
        val f = journalFile(bookId, pageId, epoch)
        f.delete()
        return JournalWriter(f)
    }

    internal fun pruneOldEpochs(bookId: String, pageId: Long, keepFrom: Int) {
        for (e in epochs(bookId, pageId)) {
            if (e < keepFrom) {
                pageFile(bookId, pageId, e).delete()
                journalFile(bookId, pageId, e).delete()
            }
        }
    }

    /**
     * Opens a page, creating it if it has no files yet. Recovers from a torn journal tail, a
     * corrupt newest snapshot (falls back to the previous one) and compacts after any recovery.
     * Throws [CorruptDataException] only if no snapshot is readable at all (files are left untouched).
     */
    fun openPage(bookId: String, pageId: Long, manifest: NotebookManifest): PageSession {
        val found = epochs(bookId, pageId)
        if (found.isEmpty()) {
            val page = Page(pageId, manifest.defaultPaper, manifest.defaultTemplate, manifest.infinite)
            writeSnapshot(bookId, page, 0)
            val w = newJournal(bookId, pageId, 0)
            return PageSession(this, bookId, page, 0, w, Recovery(true, 0, false, false))
        }

        var page: Page? = null
        var epoch = -1
        var usedOlder = false
        for (e in found) {
            try {
                page = PageCodec.decode(pageFile(bookId, pageId, e).readBytes())
                epoch = e
                break
            } catch (_: CorruptDataException) {
                usedOlder = true
            } catch (_: IOException) {
                usedOlder = true
            }
        }
        if (page == null) throw CorruptDataException("page $pageId has no readable snapshot")

        var batches = 0
        var torn = false
        val jf = journalFile(bookId, pageId, epoch)
        if (jf.exists()) {
            try {
                val parsed = Journal.parse(jf.readBytes())
                Journal.replay(page, parsed.batches)
                batches = parsed.batches.size
                torn = parsed.truncated
            } catch (_: CorruptDataException) {
                torn = true
            }
        }

        val recovery = Recovery(false, batches, torn, usedOlder)
        if (batches > 0 || torn || usedOlder) {
            val next = found.first() + 1
            writeSnapshot(bookId, page, next)
            val w = newJournal(bookId, pageId, next)
            pruneOldEpochs(bookId, pageId, keepFrom = next - 1)
            return PageSession(this, bookId, page, next, w, recovery)
        }
        return PageSession(this, bookId, page, epoch, JournalWriter(jf), recovery)
    }

    fun deletePageFiles(bookId: String, pageId: Long) {
        for (f in pagesDir(bookId).listFiles().orEmpty()) {
            if (f.name.startsWith("$pageId.")) f.delete()
        }
    }

    fun pageText(bookId: String, pageId: Long): String? {
        val f = File(pagesDir(bookId), "$pageId.txt")
        return if (f.exists()) f.readText(Charsets.UTF_8) else null
    }

    // ---------------------------------------------------------------- assets

    /** Copies an imported file into the notebook. The original is never touched. Returns the relative path. */
    fun addAsset(bookId: String, suggestedName: String, input: InputStream): String {
        val dir = File(bookDir(bookId), "assets").also { it.mkdirs() }
        val clean = suggestedName.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._-]"), "_").take(80).ifEmpty { "file" }
        var target = File(dir, clean)
        var n = 1
        while (target.exists()) {
            val dot = clean.lastIndexOf('.')
            val base = if (dot > 0) clean.substring(0, dot) else clean
            val ext = if (dot > 0) clean.substring(dot) else ""
            target = File(dir, "$base-${n++}$ext")
        }
        input.use { i -> target.outputStream().use { o -> i.copyTo(o) } }
        return "assets/${target.name}"
    }

    fun assetFile(bookId: String, relativePath: String): File? {
        val f = File(bookDir(bookId), relativePath).canonicalFile
        return if (f.path.startsWith(bookDir(bookId).canonicalPath + File.separator) && f.exists()) f else null
    }

    // ---------------------------------------------------------------- housekeeping

    fun dirSize(bookId: String): Long = bookDir(bookId).walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun deleteBook(bookId: String) {
        bookDir(bookId).deleteRecursively()
        removeEntryFile(bookId)
    }

    // ---------------------------------------------------------------- native export / import

    /** Writes a ZIP containing the entry record and the whole notebook folder. */
    fun exportNotebook(entry: LibraryEntry, out: OutputStream) {
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("entry.bin"))
            zip.write(EntryCodec.encode(entry))
            zip.closeEntry()
            val base = bookDir(entry.id)
            for (f in base.walkTopDown().filter { it.isFile && !it.name.endsWith(".tmp") }) {
                val rel = f.relativeTo(base).invariantSeparatorsPath
                zip.putNextEntry(ZipEntry("book/$rel"))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    /**
     * Imports a native notebook ZIP as a new notebook (fresh id; never overwrites). Rejects path
     * traversal and oversized archives, and verifies the manifest and first page decode.
     */
    fun importNotebook(input: InputStream, newId: String, now: Long, maxBytes: Long = 4L * 1024 * 1024 * 1024): LibraryEntry {
        val target = bookDir(newId)
        var entryBytes: ByteArray? = null
        var total = 0L
        try {
            ZipInputStream(input).use { zip ->
                while (true) {
                    val ze = zip.nextEntry ?: break
                    if (ze.isDirectory) continue
                    if (ze.name == "entry.bin") {
                        entryBytes = zip.readNBytes(1024 * 1024)
                        continue
                    }
                    if (!ze.name.startsWith("book/")) continue
                    val rel = ze.name.removePrefix("book/")
                    val dest = File(target, rel).canonicalFile
                    if (!dest.path.startsWith(target.canonicalPath + File.separator)) {
                        throw CorruptDataException("archive contains an unsafe path")
                    }
                    dest.parentFile.mkdirs()
                    dest.outputStream().use { o ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = zip.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > maxBytes) throw CorruptDataException("archive is too large")
                            o.write(buf, 0, n)
                        }
                    }
                }
            }
            val eb = entryBytes ?: throw CorruptDataException("not a Notes Developer notebook")
            val original = EntryCodec.decode(eb)
            val manifest = loadManifest(newId)
            openPage(newId, manifest.pageIds.first(), manifest).close()
            val entry = original.copy(
                id = newId, parentId = null, modifiedAt = now, openedAt = 0L, deletedAt = 0L,
                sizeBytes = dirSize(newId), pageCount = manifest.pageIds.size,
            )
            putEntry(entry)
            return entry
        } catch (e: Exception) {
            target.deleteRecursively()
            if (e is CorruptDataException) throw e
            throw CorruptDataException("could not import notebook: ${e.message}")
        }
    }

    // ---------------------------------------------------------------- backup / restore / duplicate

    class ImportReport(val imported: List<LibraryEntry>, val failed: Int)

    /** Full backup: one nested native archive per notebook, so any single notebook can be recovered on its own. */
    fun exportAll(entries: List<LibraryEntry>, out: OutputStream, tmpDir: File) {
        tmpDir.mkdirs()
        ZipOutputStream(out).use { zip ->
            for (e in entries) {
                val tmp = File.createTempFile("ndnb", ".zip", tmpDir)
                try {
                    tmp.outputStream().use { exportNotebook(e, it) }
                    zip.putNextEntry(ZipEntry("notebooks/${e.id}.ndnb"))
                    tmp.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                } finally {
                    tmp.delete()
                }
            }
        }
    }

    /** Restores every notebook in a backup as a NEW notebook (never overwrites). Bad members are counted, not fatal. */
    fun importAll(input: InputStream, newId: () -> String, now: Long, tmpDir: File): ImportReport {
        tmpDir.mkdirs()
        val done = ArrayList<LibraryEntry>()
        var failed = 0
        ZipInputStream(input).use { zip ->
            while (true) {
                val ze = zip.nextEntry ?: break
                if (ze.isDirectory || !ze.name.startsWith("notebooks/") || !ze.name.endsWith(".ndnb")) continue
                val tmp = File.createTempFile("ndnb", ".zip", tmpDir)
                try {
                    tmp.outputStream().use { o ->
                        val buf = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val n = zip.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > 4L * 1024 * 1024 * 1024) throw CorruptDataException("member too large")
                            o.write(buf, 0, n)
                        }
                    }
                    done.add(tmp.inputStream().use { importNotebook(it, newId(), now) })
                } catch (e: Exception) {
                    failed++
                } finally {
                    tmp.delete()
                }
            }
        }
        return ImportReport(done, failed)
    }

    fun duplicateNotebook(source: LibraryEntry, newId: String, newTitle: String, now: Long, tmpDir: File): LibraryEntry {
        tmpDir.mkdirs()
        val tmp = File.createTempFile("dup", ".zip", tmpDir)
        try {
            tmp.outputStream().use { exportNotebook(source, it) }
            val imported = tmp.inputStream().use { importNotebook(it, newId, now) }
            val copy = imported.copy(title = newTitle, createdAt = now, modifiedAt = now, parentId = source.parentId, pinned = false)
            putEntry(copy)
            return copy
        } finally {
            tmp.delete()
        }
    }

    // ---------------------------------------------------------------- io helpers

    private fun safeId(id: String): String {
        require(id.isNotEmpty() && id.all { it.isLetterOrDigit() || it == '-' || it == '_' }) { "unsafe id" }
        return id
    }

    private fun copyQuiet(from: File, to: File) {
        try { from.copyTo(to, overwrite = true) } catch (_: IOException) { }
    }

    companion object {
        private val PAGE_FILE = Regex("^(\\d+)\\.(\\d+)\\.page$")

        fun atomicWrite(target: File, bytes: ByteArray) {
            target.parentFile?.mkdirs()
            val tmp = File(target.path + ".tmp")
            java.io.FileOutputStream(tmp).use { o ->
                o.write(bytes)
                o.fd.sync()
            }
            try {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (e: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        }
    }
}
