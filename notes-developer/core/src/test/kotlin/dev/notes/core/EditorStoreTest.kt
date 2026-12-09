package dev.notes.core

import dev.notes.core.edit.Commands
import dev.notes.core.edit.JournalSink
import dev.notes.core.edit.PageEditor
import dev.notes.core.geometry.Affine
import dev.notes.core.geometry.Rect
import dev.notes.core.ink.BrushKind
import dev.notes.core.ink.ImageElement
import dev.notes.core.ink.ShapeElement
import dev.notes.core.ink.ShapeKind
import dev.notes.core.ink.Stroke
import dev.notes.core.ink.TextElement
import dev.notes.core.model.NotebookManifest
import dev.notes.core.model.Op
import dev.notes.core.model.Page
import dev.notes.core.model.PageSize
import dev.notes.core.model.PageTemplate
import dev.notes.core.model.Templates
import dev.notes.core.store.CorruptDataException
import dev.notes.core.store.Journal
import dev.notes.core.store.ManifestCodec
import dev.notes.core.store.PageCodec
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import java.io.ByteArrayOutputStream

class EditorStoreTest {
    private fun stroke(id: Long, x: Float = 0f): Stroke {
        val pts = FloatArray(3 * Stroke.STRIDE)
        for (i in 0 until 3) {
            pts[i * Stroke.STRIDE] = x + i * 10f
            pts[i * Stroke.STRIDE + 1] = i * 5f
            pts[i * Stroke.STRIDE + 2] = 0.5f
            pts[i * Stroke.STRIDE + 4] = i * 8f
        }
        return Stroke(id, BrushKind.FOUNTAIN, 0xFF112233.toInt(), 3f, 1f, 0.9f, 0.2f, pts)
    }

    private fun newPage() = Page(1, PageSize.A4, PageTemplate.RULED)

    @Test fun addUndoRedo() {
        val page = newPage()
        val ed = PageEditor(page)
        val s = stroke(page.allocateId())
        ed.execute(Commands.add(listOf(s)))
        assertEquals(1, page.elementCount)
        assertTrue(ed.undo())
        assertEquals(0, page.elementCount)
        assertTrue(ed.canRedo)
        assertTrue(ed.redo())
        assertEquals(1, page.elementCount)
        ed.execute(Commands.add(listOf(stroke(page.allocateId()))))
        assertFalse("new edit clears redo", ed.canRedo)
    }

    @Test fun transformIsReversible() {
        val page = newPage()
        val ed = PageEditor(page)
        val s = stroke(page.allocateId())
        ed.execute(Commands.add(listOf(s)))
        val t = Affine.rotate(0.5f, 5f, 5f).then(Affine.scale(2f, 2f)).then(Affine.translate(30f, 40f))
        ed.execute(Commands.transform(page, listOf(s.id), t))
        val moved = page[s.id] as Stroke
        assertEquals(6f, moved.width, 1e-3f)
        ed.undo()
        val back = page[s.id] as Stroke
        for (i in s.points.indices) assertEquals(s.points[i], back.points[i], 1e-2f)
        assertEquals(3f, back.width, 1e-3f)
    }

    @Test fun lockedElementsAreProtected() {
        val page = newPage()
        val ed = PageEditor(page)
        val s = stroke(page.allocateId())
        ed.execute(Commands.add(listOf(s)))
        ed.execute(Commands.setLocked(page, listOf(s.id), true))
        assertNull(Commands.remove(page, listOf(s.id)))
        assertNull(Commands.transform(page, listOf(s.id), Affine.translate(5f, 5f)))
        ed.execute(Commands.setLocked(page, listOf(s.id), false))
        assertTrue(Commands.remove(page, listOf(s.id)) != null)
    }

    @Test fun groupIsOneUndoStep() {
        val page = newPage()
        val ed = PageEditor(page)
        val a = stroke(page.allocateId())
        val b = stroke(page.allocateId(), 100f)
        ed.execute(Commands.add(listOf(a, b)))
        ed.beginGroup()
        ed.execute(Commands.remove(page, listOf(a.id)))
        ed.execute(Commands.remove(page, listOf(b.id)))
        ed.endGroup("Erase")
        assertEquals(0, page.elementCount)
        ed.undo()
        assertEquals(2, page.elementCount)
        ed.undo()
        assertEquals(0, page.elementCount)
    }

    @Test fun duplicateAndReplace() {
        val page = newPage()
        val ed = PageEditor(page)
        val s = stroke(page.allocateId())
        ed.execute(Commands.add(listOf(s)))
        ed.execute(Commands.duplicate(page, listOf(s.id), 20f, 20f))
        assertEquals(2, page.elementCount)
        val recoloured = Stroke(s.id, s.brush, 0xFFFF0000.toInt(), s.width, s.opacity, s.pressureSensitivity, s.tiltSensitivity, s.points)
        ed.execute(Commands.replace(page, listOf(s.id), listOf(recoloured)))
        assertEquals(0xFFFF0000.toInt(), (page[s.id] as Stroke).color)
        ed.undo()
        assertEquals(0xFF112233.toInt(), (page[s.id] as Stroke).color)
    }

    @Test fun dirtyRectCoversChange() {
        val page = newPage()
        val ed = PageEditor(page)
        var dirty = Rect.EMPTY
        ed.onChange = { dirty = dirty.union(it) }
        val s = stroke(page.allocateId())
        ed.execute(Commands.add(listOf(s)))
        assertTrue(dirty.contains(10f, 5f))
    }

    private fun mixedPage(): Page {
        val page = newPage()
        val ed = PageEditor(page)
        ed.execute(Commands.add(listOf(
            stroke(page.allocateId()),
            ShapeElement(page.allocateId(), ShapeKind.ELLIPSE, floatArrayOf(50f, 50f, 80f, 50f, 50f, 70f), 0xFF000000.toInt(), 2f, 1f, 0x11223344),
            TextElement(page.allocateId(), "नमस्ते hello", 14f, 0xFF000000.toInt(), Rect(0f, 0f, 100f, 20f), Affine.translate(10f, 10f)),
            ImageElement(page.allocateId(), "assets/a.png", Rect(0f, 0f, 200f, 100f), Affine.IDENTITY, "caption"),
        )))
        return page
    }

    @Test fun snapshotRoundTrip() {
        val page = mixedPage()
        val copy = PageCodec.decode(PageCodec.encode(page))
        assertEquals(page.elementCount, copy.elementCount)
        assertEquals(page.nextId, copy.nextId)
        assertEquals(page.template, copy.template)
        val text = copy.elements.filterIsInstance<TextElement>().single()
        assertEquals("नमस्ते hello", text.text)
        val st = copy.elements.filterIsInstance<Stroke>().single()
        assertEquals(0.9f, st.pressureSensitivity, 0f)
    }

    @Test fun corruptSnapshotIsRejectedNotAccepted() {
        val bytes = PageCodec.encode(mixedPage())
        bytes[bytes.size - 3] = (bytes[bytes.size - 3] + 1).toByte()
        try {
            PageCodec.decode(bytes)
            fail("expected CorruptDataException")
        } catch (e: CorruptDataException) {
            // expected
        }
    }

    /** Simulates autosave: snapshot, then every edit appended to a journal; then a crash. */
    @Test fun journalReplayRestoresEditsAfterCrash() {
        val page = newPage()
        val snapshot = PageCodec.encode(page)
        val log = ByteArrayOutputStream()
        log.write(Journal.header())
        val sink = JournalSink { ops: List<Op> -> log.write(Journal.encodeRecord(ops)) }
        val ed = PageEditor(page, sink)
        val a = stroke(page.allocateId())
        val b = stroke(page.allocateId(), 50f)
        ed.execute(Commands.add(listOf(a)))
        ed.execute(Commands.add(listOf(b)))
        ed.execute(Commands.transform(page, listOf(a.id), Affine.translate(7f, 9f)))
        ed.undo() // undo is journaled too
        ed.execute(Commands.remove(page, listOf(b.id)))

        val restored = PageCodec.decode(snapshot)
        val parsed = Journal.parse(log.toByteArray())
        assertFalse(parsed.truncated)
        Journal.replay(restored, parsed.batches)
        assertEquals(page.elementCount, restored.elementCount)
        val ra = restored[a.id] as Stroke
        assertEquals(a.points[0], ra.points[0], 1e-3f)
        assertTrue(restored[b.id] == null)
        assertEquals(page.nextId, restored.nextId)
    }

    @Test fun tornJournalTailIsDroppedWithoutLosingEarlierEdits() {
        val page = newPage()
        val log = ByteArrayOutputStream()
        log.write(Journal.header())
        val ed = PageEditor(page, JournalSink { ops: List<Op> -> log.write(Journal.encodeRecord(ops)) })
        ed.execute(Commands.add(listOf(stroke(page.allocateId()))))
        ed.execute(Commands.add(listOf(stroke(page.allocateId(), 40f))))
        val full = log.toByteArray()
        val cut = full.copyOf(full.size - 11) // power loss in the middle of the last record
        val parsed = Journal.parse(cut)
        assertTrue(parsed.truncated)
        assertEquals(1, parsed.batches.size)
        val restored = newPage()
        Journal.replay(restored, parsed.batches)
        assertEquals(1, restored.elementCount)
        // A flipped bit in the last record is also detected.
        val flipped = full.copyOf()
        flipped[flipped.size - 5] = (flipped[flipped.size - 5] + 1).toByte()
        assertEquals(1, Journal.parse(flipped).batches.size)
    }

    @Test fun manifestOpsAndCodec() {
        var m = NotebookManifest(false, listOf(1L))
        val (m2, p2) = m.addPage()
        val (m3, p3) = m2.addPage(afterId = 1L)
        assertEquals(listOf(1L, p3, p2), m3.pageIds)
        m = m3.movePage(0, 2)
        assertEquals(listOf(p3, p2, 1L), m.pageIds)
        m = m.toggleBookmark(p2)
        val decoded = ManifestCodec.decode(ManifestCodec.encode(m))
        assertEquals(m.pageIds, decoded.pageIds)
        assertEquals(m.bookmarks, decoded.bookmarks)
        assertEquals(m.nextPageId, decoded.nextPageId)
        assertEquals(m.defaultPaper, decoded.defaultPaper)
        assertEquals(1, NotebookManifest(false, listOf(5L)).deletePage(5L).pageIds.size) // never zero pages
    }

    @Test fun templatesProduceGeometry() {
        val ruled = Templates.lines(PageTemplate.RULED, 0f, 0f, 595f, 842f, true)
        assertTrue(ruled.minor.size >= 4 * 20)
        val dots = Templates.lines(PageTemplate.DOTTED, 0f, 0f, 200f, 200f, true)
        assertTrue(dots.dots.size > 20)
        val infinite = Templates.lines(PageTemplate.GRID, -500f, -500f, 500f, 500f, false)
        assertTrue(infinite.major.isNotEmpty() && infinite.minor.isNotEmpty())
        assertEquals(0, Templates.lines(PageTemplate.BLANK, 0f, 0f, 595f, 842f, true).minor.size)
        for (t in PageTemplate.entries) Templates.lines(t, 0f, 0f, 595f, 842f, true)
    }
}
