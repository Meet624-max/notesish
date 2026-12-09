package dev.notes.core

import dev.notes.core.edit.Commands
import dev.notes.core.edit.PageEditor
import dev.notes.core.geometry.Affine
import dev.notes.core.geometry.Rect
import dev.notes.core.ink.BrushKind
import dev.notes.core.ink.Stroke
import dev.notes.core.ink.TextElement
import dev.notes.core.library.EntryKind
import dev.notes.core.library.LibraryEntry
import dev.notes.core.model.NotebookManifest
import dev.notes.core.model.Page
import dev.notes.core.model.PageSize
import dev.notes.core.model.PageTemplate
import dev.notes.core.store.CorruptDataException
import dev.notes.core.store.NotebookStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class NotebookStoreTest {
    private lateinit var dir: File
    private lateinit var store: NotebookStore

    @Before fun setUp() {
        dir = Files.createTempDirectory("nd-store").toFile()
        store = NotebookStore(dir)
    }

    @After fun tearDown() { dir.deleteRecursively() }

    private fun stroke(id: Long, x: Float = 0f): Stroke {
        val pts = FloatArray(4 * Stroke.STRIDE)
        for (i in 0 until 4) {
            pts[i * Stroke.STRIDE] = x + i * 8f
            pts[i * Stroke.STRIDE + 1] = i * 3f
            pts[i * Stroke.STRIDE + 2] = 0.6f
        }
        return Stroke(id, BrushKind.FOUNTAIN, 0xFF000000.toInt(), 3f, 1f, 0.9f, 0f, pts)
    }

    private fun newBook(id: String = "book-1", title: String = "Test"): Pair<LibraryEntry, NotebookManifest> {
        val m = NotebookManifest(false, listOf(1L), defaultPaper = PageSize.A4, defaultTemplate = PageTemplate.RULED)
        val e = LibraryEntry(id, null, EntryKind.NOTEBOOK_PAGED, title, 100L, 100L)
        return store.createNotebook(e, m) to m
    }

    @Test fun createdNotebookIsListedAndReloadable() {
        val (e, m) = newBook()
        assertEquals(listOf("book-1"), store.entries().map { it.id })
        assertEquals(1, e.pageCount)
        assertTrue(e.sizeBytes > 0)
        assertEquals(m.pageIds, store.loadManifest("book-1").pageIds)
        val s = store.openPage("book-1", 1L, m)
        assertFalse(s.recovery.createdFresh)
        assertFalse(s.recovery.recovered)
        assertEquals(PageTemplate.RULED, s.page.template)
        s.close()
    }

    @Test fun editsSurviveProcessDeathViaJournal() {
        val (_, m) = newBook()
        val s = store.openPage("book-1", 1L, m)
        val ed = PageEditor(s.page, s.journal)
        val a = stroke(s.page.allocateId())
        ed.execute(Commands.add(listOf(a)))
        ed.execute(Commands.add(listOf(stroke(s.page.allocateId(), 50f))))
        ed.execute(Commands.transform(s.page, listOf(a.id), Affine.translate(5f, 5f)))
        // Process dies here: no checkpoint, no close, only what the OS already has.

        val s2 = NotebookStore(dir).openPage("book-1", 1L, m)
        assertTrue(s2.recovery.recovered)
        assertEquals(3, s2.recovery.replayedBatches)
        assertEquals(2, s2.page.elementCount)
        assertEquals(5f, (s2.page[a.id] as Stroke).points[0], 1e-3f)
        s2.close()

        // Recovery compacts, so a third open replays nothing and still has the data.
        val s3 = NotebookStore(dir).openPage("book-1", 1L, m)
        assertFalse(s3.recovery.recovered)
        assertEquals(2, s3.page.elementCount)
        s3.close()
    }

    @Test fun tornJournalTailLosesOnlyTheLastEdit() {
        val (_, m) = newBook()
        val s = store.openPage("book-1", 1L, m)
        val ed = PageEditor(s.page, s.journal)
        ed.execute(Commands.add(listOf(stroke(s.page.allocateId()))))
        ed.execute(Commands.add(listOf(stroke(s.page.allocateId(), 40f))))
        s.sync()
        val jr = dir.walkTopDown().first { it.name.endsWith(".jrnl") }
        jr.writeBytes(jr.readBytes().let { it.copyOf(it.size - 9) })

        val s2 = NotebookStore(dir).openPage("book-1", 1L, m)
        assertTrue(s2.recovery.droppedDamagedTail)
        assertEquals(1, s2.page.elementCount)
        // After recovery new edits append to a clean journal and survive another crash.
        val ed2 = PageEditor(s2.page, s2.journal)
        ed2.execute(Commands.add(listOf(stroke(s2.page.allocateId(), 90f))))
        val s3 = NotebookStore(dir).openPage("book-1", 1L, m)
        assertEquals(2, s3.page.elementCount)
        s3.close(); s2.close()
    }

    @Test fun checkpointThenCrashDoesNotDoubleApplyTransforms() {
        val (_, m) = newBook()
        val s = store.openPage("book-1", 1L, m)
        val ed = PageEditor(s.page, s.journal)
        val a = stroke(s.page.allocateId())
        ed.execute(Commands.add(listOf(a)))
        ed.execute(Commands.transform(s.page, listOf(a.id), Affine.translate(10f, 0f)))
        s.checkpoint()
        ed.execute(Commands.transform(s.page, listOf(a.id), Affine.translate(0f, 7f)))
        val s2 = NotebookStore(dir).openPage("book-1", 1L, m)
        val moved = s2.page[a.id] as Stroke
        assertEquals(10f, moved.points[0], 1e-3f) // moved once in x, not twice
        assertEquals(7f, moved.points[1], 1e-3f)
        s2.close(); s.close()
    }

    @Test fun corruptNewestSnapshotFallsBackWithoutLosingEdits() {
        val (_, m) = newBook()
        val s = store.openPage("book-1", 1L, m)
        val ed = PageEditor(s.page, s.journal)
        ed.execute(Commands.add(listOf(stroke(s.page.allocateId()))))
        s.checkpoint() // epoch 1
        ed.execute(Commands.add(listOf(stroke(s.page.allocateId(), 30f))))
        s.checkpoint() // epoch 2; epoch 1 files are retained
        s.close()
        val newest = dir.walkTopDown().filter { it.name.endsWith(".2.page") }.single()
        newest.writeBytes(ByteArray(40) { 7 })

        val s2 = NotebookStore(dir).openPage("book-1", 1L, m)
        assertTrue(s2.recovery.usedOlderSnapshot)
        assertEquals(2, s2.page.elementCount)
        s2.close()
    }

    @Test fun unreadablePageThrowsAndLeavesFilesAlone() {
        val (_, m) = newBook()
        val f = dir.walkTopDown().first { it.name.endsWith(".page") }
        f.writeBytes(ByteArray(64) { 1 })
        try {
            store.openPage("book-1", 1L, m)
            fail("expected CorruptDataException")
        } catch (e: CorruptDataException) {
            assertTrue(f.exists())
        }
    }

    @Test fun manifestFallsBackToBackupThenToPageFiles() {
        val (_, m) = newBook()
        val (m2, newId) = m.addPage()
        store.saveManifest("book-1", m2) // creates manifest.bin.bak of the first version
        store.openPage("book-1", newId, m2).close()
        val mf = File(store.bookDir("book-1"), "manifest.bin")
        mf.writeBytes(ByteArray(30) { 9 })
        assertEquals(listOf(1L), store.loadManifest("book-1").pageIds) // backup
        File(store.bookDir("book-1"), "manifest.bin.bak").delete()
        assertEquals(listOf(1L, newId), store.loadManifest("book-1").pageIds) // rebuilt from page files
    }

    @Test fun searchTextSidecarIsWritten() {
        val (_, m) = newBook()
        val s = store.openPage("book-1", 1L, m)
        PageEditor(s.page, s.journal).execute(
            Commands.add(listOf(TextElement(s.page.allocateId(), "Trial balance", 14f, 0, Rect(0f, 0f, 90f, 20f)))),
        )
        s.checkpoint()
        assertEquals("Trial balance\n", store.pageText("book-1", 1L))
        s.close()
    }

    @Test fun assetsAreCopiedSanitisedAndConfined() {
        newBook()
        val rel = store.addAsset("book-1", "../../evil name?.png", ByteArrayInputStream(byteArrayOf(1, 2, 3)))
        assertEquals("assets/evil_name_.png", rel)
        assertNotNull(store.assetFile("book-1", rel))
        assertNull(store.assetFile("book-1", "../../entries/book-1.entry"))
        val rel2 = store.addAsset("book-1", "evil name?.png", ByteArrayInputStream(byteArrayOf(4)))
        assertEquals("assets/evil_name_-1.png", rel2)
    }

    @Test fun exportImportRoundTrip() {
        val (e, m) = newBook(title = "नोट्स")
        val s = store.openPage("book-1", 1L, m)
        PageEditor(s.page, s.journal).execute(Commands.add(listOf(stroke(s.page.allocateId()))))
        s.checkpoint(); s.close()
        store.addAsset("book-1", "pic.png", ByteArrayInputStream(byteArrayOf(9, 9)))
        val zip = ByteArrayOutputStream()
        store.exportNotebook(store.entries().single(), zip)

        val imported = store.importNotebook(ByteArrayInputStream(zip.toByteArray()), "book-2", now = 999L)
        assertEquals("नोट्स", imported.title)
        assertEquals(100L, imported.createdAt)
        assertEquals(999L, imported.modifiedAt)
        assertEquals(setOf("book-1", "book-2"), store.entries().map { it.id }.toSet())
        val s2 = store.openPage("book-2", 1L, store.loadManifest("book-2"))
        assertEquals(1, s2.page.elementCount)
        assertNotNull(store.assetFile("book-2", "assets/pic.png"))
        s2.close()
        assertEquals(e.title, imported.title)
    }

    @Test fun importRejectsZipSlipAndGarbage() {
        val bad = ByteArrayOutputStream()
        ZipOutputStream(bad).use { z ->
            z.putNextEntry(ZipEntry("entry.bin")); z.write(ByteArray(40)); z.closeEntry()
            z.putNextEntry(ZipEntry("book/../../escape.txt")); z.write("x".toByteArray()); z.closeEntry()
        }
        try {
            store.importNotebook(ByteArrayInputStream(bad.toByteArray()), "book-x", 1L)
            fail("expected CorruptDataException")
        } catch (e: CorruptDataException) {
            assertFalse(File(dir, "escape.txt").exists())
            assertFalse(File(dir.parentFile, "escape.txt").exists())
            assertFalse(store.bookDir("book-x").exists())
        }
        try {
            store.importNotebook(ByteArrayInputStream(ByteArray(100) { 3 }), "book-y", 1L)
            fail("expected CorruptDataException")
        } catch (e: CorruptDataException) {
            assertFalse(store.bookDir("book-y").exists())
        }
    }

    @Test fun unreadableEntryIsReportedNotDeleted() {
        newBook()
        File(dir, "entries/junk.entry").writeBytes(ByteArray(10))
        assertEquals(1, store.entries().size)
        assertEquals(listOf("junk.entry"), store.unreadableEntries)
        assertTrue(File(dir, "entries/junk.entry").exists())
    }

    @Test fun unsafeIdsAreRejected() {
        try {
            store.bookDir("../x")
            fail("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            // expected
        }
    }

    @Test fun deleteBookRemovesEverything() {
        newBook()
        store.deleteBook("book-1")
        assertTrue(store.entries().isEmpty())
        assertFalse(store.bookDir("book-1").exists())
    }

    @Test fun pageDefaultsComeFromManifest() {
        val m = NotebookManifest(true, listOf(1L), defaultPaper = PageSize.LETTER, defaultTemplate = PageTemplate.DOTTED)
        store.createNotebook(LibraryEntry("book-i", null, EntryKind.NOTEBOOK_INFINITE, "Inf", 1, 1), m)
        val s = store.openPage("book-i", 1L, m)
        assertTrue(s.page.infinite)
        assertEquals(PageTemplate.DOTTED, s.page.template)
        assertEquals(PageSize.LETTER.width, s.page.paper.width, 0f)
        s.close()
        assertTrue(Page(1, PageSize.A4).elementCount == 0)
    }

    @Test fun backupAndRestoreAllAsNewNotebooks() {
        newBook("book-1", "First")
        newBook("book-2", "Second")
        val out = ByteArrayOutputStream()
        val tmp = File(dir, "tmp")
        store.exportAll(store.entries(), out, tmp)
        var n = 0
        val report = store.importAll(ByteArrayInputStream(out.toByteArray()), { "restored-${n++}" }, now = 5L, tmpDir = tmp)
        assertEquals(2, report.imported.size)
        assertEquals(0, report.failed)
        assertEquals(4, store.entries().size)
        assertEquals(setOf("First", "Second"), report.imported.map { it.title }.toSet())
        assertTrue(tmp.listFiles().orEmpty().isEmpty())
        // Originals untouched.
        assertNotNull(store.entries().firstOrNull { it.id == "book-1" })
    }

    @Test fun restoreSkipsDamagedMembersAndKeepsGoodOnes() {
        newBook("book-1", "Good")
        val tmp = File(dir, "tmp")
        val good = ByteArrayOutputStream()
        store.exportAll(store.entries(), good, tmp)
        val mixed = ByteArrayOutputStream()
        ZipOutputStream(mixed).use { z ->
            z.putNextEntry(ZipEntry("notebooks/bad.ndnb")); z.write(ByteArray(50) { 4 }); z.closeEntry()
            java.util.zip.ZipInputStream(ByteArrayInputStream(good.toByteArray())).use { zi ->
                val e = zi.nextEntry
                z.putNextEntry(ZipEntry(e.name)); zi.copyTo(z); z.closeEntry()
            }
        }
        var n = 0
        val r = store.importAll(ByteArrayInputStream(mixed.toByteArray()), { "r-${n++}" }, 1L, tmp)
        assertEquals(1, r.imported.size)
        assertEquals(1, r.failed)
    }

    @Test fun duplicateGetsNewIdTitleAndCreationTime() {
        val (e, m) = newBook("book-1", "Original")
        val s = store.openPage("book-1", 1L, m)
        PageEditor(s.page, s.journal).execute(Commands.add(listOf(stroke(s.page.allocateId()))))
        s.checkpoint(); s.close()
        val copy = store.duplicateNotebook(store.entries().single(), "book-2", "Original copy", now = 777L, tmpDir = File(dir, "tmp"))
        assertEquals("Original copy", copy.title)
        assertEquals(777L, copy.createdAt)
        assertEquals(e.createdAt, store.entries().first { it.id == "book-1" }.createdAt)
        val s2 = store.openPage("book-2", 1L, store.loadManifest("book-2"))
        assertEquals(1, s2.page.elementCount)
        s2.close()
    }
}
