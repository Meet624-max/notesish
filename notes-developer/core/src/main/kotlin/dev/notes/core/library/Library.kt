package dev.notes.core.library

import dev.notes.core.store.CorruptDataException
import dev.notes.core.store.PageCodec
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class EntryKind(val id: Int, val sortRank: Int) {
    FOLDER(0, 0), NOTEBOOK_PAGED(1, 1), NOTEBOOK_INFINITE(2, 2), PDF(3, 3);

    companion object {
        fun fromId(id: Int) = entries.firstOrNull { it.id == id } ?: NOTEBOOK_PAGED
    }
}

data class LibraryEntry(
    val id: String,
    val parentId: String?,
    val kind: EntryKind,
    val title: String,
    val createdAt: Long,
    val modifiedAt: Long,
    val openedAt: Long = 0L,
    val sizeBytes: Long = 0L,
    val pageCount: Int = 0,
    val pinned: Boolean = false,
    val favorite: Boolean = false,
    /** 0 when not deleted. Deleted entries live in "Recently deleted" until purged. */
    val deletedAt: Long = 0L,
    val customOrder: Int = 0,
    val tags: List<String> = emptyList(),
) {
    val isFolder: Boolean get() = kind == EntryKind.FOLDER
    val isDeleted: Boolean get() = deletedAt != 0L
}

enum class SortKey { CREATED, MODIFIED, NAME, SIZE, OPENED, TYPE, CUSTOM }

data class SortSpec(val key: SortKey, val ascending: Boolean) {
    companion object {
        /** Newest edits first. */
        val DEFAULT = SortSpec(SortKey.MODIFIED, ascending = false)
    }
}

object LibrarySort {
    /**
     * Ascending means: oldest first, A-Z, smallest first, least recently opened first.
     * Folders are kept ahead of notebooks unless [foldersFirst] is false.
     */
    fun sort(entries: List<LibraryEntry>, spec: SortSpec, foldersFirst: Boolean = true): List<LibraryEntry> {
        val primary: Comparator<LibraryEntry> = when (spec.key) {
            SortKey.CREATED -> compareBy { it.createdAt }
            SortKey.MODIFIED -> compareBy { it.modifiedAt }
            SortKey.SIZE -> compareBy { it.sizeBytes }
            SortKey.OPENED -> compareBy { it.openedAt }
            SortKey.CUSTOM -> compareBy { it.customOrder }
            SortKey.TYPE -> compareBy { it.kind.sortRank }
            SortKey.NAME -> Comparator { a, b -> Naming.naturalCompare(a.title, b.title) }
        }
        val directed = if (spec.ascending) primary else primary.reversed()
        val tieBreak = Comparator<LibraryEntry> { a, b -> Naming.naturalCompare(a.title, b.title) }
            .thenComparing { a, b -> a.id.compareTo(b.id) }
        var cmp = directed.thenComparing(tieBreak)
        if (foldersFirst) cmp = compareBy<LibraryEntry> { if (it.isFolder) 0 else 1 }.thenComparing(cmp)
        return entries.sortedWith(cmp)
    }
}

object Naming {
    private val STAMP = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", Locale.ENGLISH)

    /** "Accountancy Notes — 25 Nov 2026, 2:35 PM" in the given zone. */
    fun defaultTitle(prefix: String, epochMs: Long, zone: ZoneId): String =
        "$prefix — ${STAMP.format(Instant.ofEpochMilli(epochMs).atZone(zone))}"

    /** Renames without touching the creation timestamp. */
    fun rename(entry: LibraryEntry, newTitle: String, now: Long): LibraryEntry {
        val t = newTitle.trim()
        return if (t.isEmpty()) entry else entry.copy(title = t, modifiedAt = now)
    }

    /** "{n}" in [pattern] becomes the running number; without it the number is appended. */
    fun bulkRename(entries: List<LibraryEntry>, pattern: String, startAt: Int, now: Long): List<LibraryEntry> =
        entries.mapIndexed { i, e ->
            val n = (startAt + i).toString()
            val title = if (pattern.contains("{n}")) pattern.replace("{n}", n) else "$pattern $n"
            rename(e, title, now)
        }

    /** Case-insensitive comparison where digit runs compare numerically ("Note 2" < "Note 10"). */
    fun naturalCompare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                var ei = i
                while (ei < a.length && a[ei].isDigit()) ei++
                var ej = j
                while (ej < b.length && b[ej].isDigit()) ej++
                val na = a.substring(i, ei).trimStart('0')
                val nb = b.substring(j, ej).trimStart('0')
                if (na.length != nb.length) return na.length - nb.length
                val c = na.compareTo(nb)
                if (c != 0) return c
                i = ei
                j = ej
            } else {
                val c = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (c != 0) return c
                i++
                j++
            }
        }
        return (a.length - i) - (b.length - j)
    }
}

object Trash {
    const val RETENTION_DAYS = 30

    fun expired(entries: List<LibraryEntry>, now: Long, days: Int = RETENTION_DAYS): List<LibraryEntry> {
        val limit = days * 24L * 60L * 60L * 1000L
        return entries.filter { it.isDeleted && now - it.deletedAt >= limit }
    }
}

object EntryCodec {
    private const val MAGIC = 0x4E444C45 // "NDLE"
    private const val VERSION = 1

    fun encode(e: LibraryEntry): ByteArray {
        val body = ByteArrayOutputStream()
        DataOutputStream(body).use { o ->
            o.writeUTF(e.id)
            o.writeBoolean(e.parentId != null); if (e.parentId != null) o.writeUTF(e.parentId)
            o.writeByte(e.kind.id)
            o.writeUTF(e.title)
            o.writeLong(e.createdAt); o.writeLong(e.modifiedAt); o.writeLong(e.openedAt)
            o.writeLong(e.sizeBytes); o.writeInt(e.pageCount)
            o.writeBoolean(e.pinned); o.writeBoolean(e.favorite)
            o.writeLong(e.deletedAt); o.writeInt(e.customOrder)
            o.writeInt(e.tags.size); for (t in e.tags) o.writeUTF(t)
        }
        return PageCodec.frame(MAGIC, VERSION, body.toByteArray())
    }

    fun decode(bytes: ByteArray): LibraryEntry {
        val body = PageCodec.unframe(bytes, MAGIC, VERSION)
        try {
            DataInputStream(ByteArrayInputStream(body)).use { i ->
                val id = i.readUTF()
                val parent = if (i.readBoolean()) i.readUTF() else null
                val kind = EntryKind.fromId(i.readUnsignedByte())
                val title = i.readUTF()
                val created = i.readLong(); val modified = i.readLong(); val opened = i.readLong()
                val size = i.readLong(); val pages = i.readInt()
                val pinned = i.readBoolean(); val fav = i.readBoolean()
                val deleted = i.readLong(); val order = i.readInt()
                val nTags = i.readInt()
                if (nTags < 0 || nTags > 10_000) throw CorruptDataException("bad tag count")
                val tags = List(nTags) { i.readUTF() }
                return LibraryEntry(id, parent, kind, title, created, modified, opened, size, pages, pinned, fav, deleted, order, tags)
            }
        } catch (e: java.io.EOFException) {
            throw CorruptDataException("truncated entry")
        }
    }
}
