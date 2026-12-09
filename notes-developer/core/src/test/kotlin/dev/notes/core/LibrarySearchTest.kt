package dev.notes.core

import dev.notes.core.library.EntryCodec
import dev.notes.core.library.EntryKind
import dev.notes.core.library.LibraryEntry
import dev.notes.core.library.LibrarySort
import dev.notes.core.library.Naming
import dev.notes.core.library.SortKey
import dev.notes.core.library.SortSpec
import dev.notes.core.library.Trash
import dev.notes.core.search.HitKind
import dev.notes.core.search.IndexedDoc
import dev.notes.core.search.SearchIndex
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import java.time.ZoneId
import java.time.ZonedDateTime

class LibrarySearchTest {
    private fun e(id: String, title: String, created: Long = 0, modified: Long = 0, size: Long = 0, kind: EntryKind = EntryKind.NOTEBOOK_PAGED) =
        LibraryEntry(id, null, kind, title, created, modified, sizeBytes = size)

    @Test fun defaultTitleMatchesSpecExample() {
        val zone = ZoneId.of("Asia/Kolkata")
        val ms = ZonedDateTime.of(2026, 11, 25, 14, 35, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals("Accountancy Notes — 25 Nov 2026, 2:35 PM", Naming.defaultTitle("Accountancy Notes", ms, zone))
        val am = ZonedDateTime.of(2026, 1, 5, 9, 5, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals("Notes — 5 Jan 2026, 9:05 AM", Naming.defaultTitle("Notes", am, zone))
    }

    @Test fun renameKeepsCreationTimestamp() {
        val n = e("1", "Old", created = 1000, modified = 1000)
        val r = Naming.rename(n, "  New name ", now = 5000)
        assertEquals("New name", r.title)
        assertEquals(1000L, r.createdAt)
        assertEquals(5000L, r.modifiedAt)
        assertEquals("Old", Naming.rename(n, "   ", 9).title)
    }

    @Test fun bulkRename() {
        val list = listOf(e("1", "a"), e("2", "b"), e("3", "c"))
        assertEquals(listOf("Physics 1", "Physics 2", "Physics 3"), Naming.bulkRename(list, "Physics {n}", 1, 0).map { it.title })
        assertEquals(listOf("Ch 7", "Ch 8", "Ch 9"), Naming.bulkRename(list, "Ch", 7, 0).map { it.title })
    }

    @Test fun naturalNameOrder() {
        val sorted = LibrarySort.sort(listOf(e("a", "Note 10"), e("b", "note 2"), e("c", "Note 1")), SortSpec(SortKey.NAME, true))
        assertEquals(listOf("Note 1", "note 2", "Note 10"), sorted.map { it.title })
        val desc = LibrarySort.sort(sorted, SortSpec(SortKey.NAME, false))
        assertEquals(listOf("Note 10", "note 2", "Note 1"), desc.map { it.title })
    }

    @Test fun allSortKeysAndDirections() {
        val list = listOf(
            e("1", "B", created = 30, modified = 10, size = 500),
            e("2", "A", created = 10, modified = 30, size = 100),
            e("3", "C", created = 20, modified = 20, size = 900, kind = EntryKind.NOTEBOOK_INFINITE),
        )
        fun ids(k: SortKey, asc: Boolean) = LibrarySort.sort(list, SortSpec(k, asc)).map { it.id }
        assertEquals(listOf("2", "3", "1"), ids(SortKey.CREATED, true))
        assertEquals(listOf("1", "3", "2"), ids(SortKey.CREATED, false))
        assertEquals(listOf("2", "3", "1"), ids(SortKey.MODIFIED, false))
        assertEquals(listOf("2", "1", "3"), ids(SortKey.SIZE, true))
        assertEquals(listOf("3", "1", "2"), ids(SortKey.SIZE, false))
        assertEquals(listOf("2", "1", "3"), ids(SortKey.TYPE, true)) // same type ties fall back to name
    }

    @Test fun foldersStayFirst() {
        val list = listOf(e("n", "Aardvark"), e("f", "Zebra", kind = EntryKind.FOLDER))
        assertEquals("f", LibrarySort.sort(list, SortSpec(SortKey.NAME, true)).first().id)
        assertEquals("n", LibrarySort.sort(list, SortSpec(SortKey.NAME, true), foldersFirst = false).first().id)
    }

    @Test fun entryCodecRoundTrip() {
        val x = LibraryEntry("id-1", "parent", EntryKind.NOTEBOOK_INFINITE, "नोट्स — Physics", 1, 2, 3, 4, 5, true, true, 6, 7, listOf("exam", "जेईई"))
        assertEquals(x, EntryCodec.decode(EntryCodec.encode(x)))
        assertEquals(x.copy(parentId = null), EntryCodec.decode(EntryCodec.encode(x.copy(parentId = null))))
    }

    @Test fun trashExpiry() {
        val day = 24L * 3600 * 1000
        val list = listOf(
            e("a", "a").copy(deletedAt = 1),
            e("b", "b").copy(deletedAt = 40 * day),
            e("c", "c"),
        )
        assertEquals(listOf("a"), Trash.expired(list, now = 35 * day).map { it.id })
    }

    private fun doc(key: String, nb: String, page: Int, kind: HitKind, text: String) =
        IndexedDoc(key, "id-$nb", nb, page, kind, text)

    @Test fun searchFindsTitlesTextAndPrefixes() {
        val idx = SearchIndex()
        idx.upsert(doc("t1", "Accountancy Notes", 0, HitKind.TITLE, "Accountancy Notes"))
        idx.upsert(doc("p1", "Accountancy Notes", 3, HitKind.TEXT, "Journal entries and the trial balance"))
        idx.upsert(doc("p2", "Physics", 1, HitKind.TEXT, "Newton's second law and accountability"))
        val hits = idx.search("acc")
        assertEquals("t1", hits.first().doc.key) // title ranks first
        assertEquals(2, hits.size) // title + "accountability"; page text is matched, not the notebook title
        val two = idx.search("trial bal")
        assertEquals(1, two.size)
        assertEquals(3, two[0].doc.page)
        assertTrue(two[0].snippet.contains("trial balance"))
        assertTrue(idx.search("zzz").isEmpty())
    }

    @Test fun searchFoldsLatinAccentsButKeepsDevanagari() {
        val idx = SearchIndex()
        idx.upsert(doc("a", "Cafe", 1, HitKind.TEXT, "Visited the café near campus"))
        idx.upsert(doc("b", "Hindi", 1, HitKind.HANDWRITING, "आज का पाठ नमस्ते दुनिया"))
        assertEquals(1, idx.search("cafe").size)
        assertEquals(1, idx.search("CAFÉ").size)
        assertEquals(1, idx.search("नमस्ते").size)
        // Folding must not strip matras, which would make different words collide.
        assertEquals(0, idx.search("नमसत").size)
    }

    @Test fun upsertReplacesAndRemoveCleans() {
        val idx = SearchIndex()
        idx.upsert(doc("a", "N", 1, HitKind.TEXT, "alpha beta"))
        idx.upsert(doc("a", "N", 1, HitKind.TEXT, "gamma"))
        assertTrue(idx.search("alpha").isEmpty())
        assertEquals(1, idx.search("gamma").size)
        idx.removeNotebook("id-N")
        assertEquals(0, idx.size)
        assertTrue(idx.search("gamma").isEmpty())
    }
}
