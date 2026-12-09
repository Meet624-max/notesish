package dev.notes.core.store

import dev.notes.core.geometry.Affine
import dev.notes.core.geometry.Rect
import dev.notes.core.ink.BrushKind
import dev.notes.core.ink.Element
import dev.notes.core.ink.ImageElement
import dev.notes.core.ink.ShapeElement
import dev.notes.core.ink.ShapeKind
import dev.notes.core.ink.Stroke
import dev.notes.core.ink.TextElement
import dev.notes.core.model.AddElements
import dev.notes.core.model.NotebookManifest
import dev.notes.core.model.Op
import dev.notes.core.model.Page
import dev.notes.core.model.PageSize
import dev.notes.core.model.PageTemplate
import dev.notes.core.model.RemoveElements
import dev.notes.core.model.SetLocked
import dev.notes.core.model.SetTemplate
import dev.notes.core.model.TransformElements
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.util.zip.CRC32

class CorruptDataException(message: String) : Exception(message)

private const val MAX_FLOATS = 20_000_000
private const val MAX_ITEMS = 5_000_000

internal fun DataOutputStream.writeText(s: String) {
    val b = s.toByteArray(Charsets.UTF_8)
    writeInt(b.size)
    write(b)
}

internal fun DataInputStream.readText(): String {
    val n = readInt()
    if (n < 0 || n > 64 * 1024 * 1024) throw CorruptDataException("bad string length $n")
    val b = ByteArray(n)
    readFully(b)
    return String(b, Charsets.UTF_8)
}

internal fun DataOutputStream.writeFloats(a: FloatArray) {
    writeInt(a.size)
    for (v in a) writeFloat(v)
}

internal fun DataInputStream.readFloats(): FloatArray {
    val n = readInt()
    if (n < 0 || n > MAX_FLOATS) throw CorruptDataException("bad float count $n")
    return FloatArray(n) { readFloat() }
}

internal fun DataOutputStream.writeAffine(t: Affine) {
    writeFloat(t.a); writeFloat(t.b); writeFloat(t.c); writeFloat(t.d); writeFloat(t.tx); writeFloat(t.ty)
}

internal fun DataInputStream.readAffine() =
    Affine(readFloat(), readFloat(), readFloat(), readFloat(), readFloat(), readFloat())

internal fun DataOutputStream.writeRect(r: Rect) {
    writeFloat(r.left); writeFloat(r.top); writeFloat(r.right); writeFloat(r.bottom)
}

internal fun DataInputStream.readRect() = Rect(readFloat(), readFloat(), readFloat(), readFloat())

internal fun DataOutputStream.writeIds(ids: List<Long>) {
    writeInt(ids.size)
    for (id in ids) writeLong(id)
}

internal fun DataInputStream.readIds(): List<Long> {
    val n = readInt()
    if (n < 0 || n > MAX_ITEMS) throw CorruptDataException("bad id count $n")
    return List(n) { readLong() }
}

object ElementCodec {
    private const val T_STROKE = 1
    private const val T_SHAPE = 2
    private const val T_TEXT = 3
    private const val T_IMAGE = 4

    fun write(out: DataOutputStream, e: Element) {
        when (e) {
            is Stroke -> {
                out.writeByte(T_STROKE)
                out.writeLong(e.id); out.writeBoolean(e.locked)
                out.writeByte(e.brush.id); out.writeInt(e.color)
                out.writeFloat(e.width); out.writeFloat(e.opacity)
                out.writeFloat(e.pressureSensitivity); out.writeFloat(e.tiltSensitivity)
                out.writeFloats(e.points)
            }
            is ShapeElement -> {
                out.writeByte(T_SHAPE)
                out.writeLong(e.id); out.writeBoolean(e.locked)
                out.writeByte(e.kind.id); out.writeInt(e.color)
                out.writeFloat(e.width); out.writeFloat(e.opacity); out.writeInt(e.fill)
                out.writeFloats(e.pts)
            }
            is TextElement -> {
                out.writeByte(T_TEXT)
                out.writeLong(e.id); out.writeBoolean(e.locked)
                out.writeText(e.text); out.writeFloat(e.fontSize); out.writeInt(e.color)
                out.writeRect(e.box); out.writeAffine(e.at)
            }
            is ImageElement -> {
                out.writeByte(T_IMAGE)
                out.writeLong(e.id); out.writeBoolean(e.locked)
                out.writeText(e.assetPath); out.writeText(e.caption)
                out.writeRect(e.box); out.writeAffine(e.at)
            }
        }
    }

    fun read(inp: DataInputStream): Element {
        return when (val type = inp.readUnsignedByte()) {
            T_STROKE -> {
                val id = inp.readLong(); val locked = inp.readBoolean()
                val brush = BrushKind.fromId(inp.readUnsignedByte()); val color = inp.readInt()
                val w = inp.readFloat(); val op = inp.readFloat()
                val ps = inp.readFloat(); val ts = inp.readFloat()
                val pts = inp.readFloats()
                if (pts.size % Stroke.STRIDE != 0) throw CorruptDataException("stroke length")
                Stroke(id, brush, color, w, op, ps, ts, pts, locked)
            }
            T_SHAPE -> {
                val id = inp.readLong(); val locked = inp.readBoolean()
                val kind = ShapeKind.fromId(inp.readUnsignedByte()); val color = inp.readInt()
                val w = inp.readFloat(); val op = inp.readFloat(); val fill = inp.readInt()
                ShapeElement(id, kind, inp.readFloats(), color, w, op, fill, locked)
            }
            T_TEXT -> {
                val id = inp.readLong(); val locked = inp.readBoolean()
                val text = inp.readText(); val fs = inp.readFloat(); val color = inp.readInt()
                TextElement(id, text, fs, color, inp.readRect(), inp.readAffine(), locked)
            }
            T_IMAGE -> {
                val id = inp.readLong(); val locked = inp.readBoolean()
                val path = inp.readText(); val caption = inp.readText()
                ImageElement(id, path, inp.readRect(), inp.readAffine(), caption, locked)
            }
            else -> throw CorruptDataException("unknown element type $type")
        }
    }
}

/** Full page snapshot: magic, version, body length, CRC32, body. */
object PageCodec {
    private const val MAGIC = 0x4E445047 // "NDPG"
    private const val VERSION = 1

    fun encode(page: Page): ByteArray {
        val body = ByteArrayOutputStream()
        DataOutputStream(body).use { o ->
            o.writeLong(page.id)
            o.writeFloat(page.paper.width); o.writeFloat(page.paper.height); o.writeText(page.paper.label)
            o.writeByte(page.template.id); o.writeBoolean(page.infinite)
            o.writeLong(page.nextId)
            o.writeInt(page.elementCount)
            for (e in page.elements) ElementCodec.write(o, e)
        }
        return frame(MAGIC, VERSION, body.toByteArray())
    }

    fun decode(bytes: ByteArray): Page {
        val body = unframe(bytes, MAGIC, VERSION)
        try {
            DataInputStream(ByteArrayInputStream(body)).use { i ->
                val id = i.readLong()
                val paper = PageSize(i.readFloat(), i.readFloat(), i.readText())
                val template = PageTemplate.fromId(i.readUnsignedByte())
                val infinite = i.readBoolean()
                val nextId = i.readLong()
                val count = i.readInt()
                if (count < 0 || count > MAX_ITEMS) throw CorruptDataException("bad element count")
                val page = Page(id, paper, template, infinite)
                val els = ArrayList<Element>(count)
                repeat(count) { els.add(ElementCodec.read(i)) }
                // Restore through the public op path so nextId handling stays in one place.
                page.apply(AddElements(els))
                page.restoreNextId(nextId)
                return page
            }
        } catch (e: EOFException) {
            throw CorruptDataException("truncated page")
        }
    }

    internal fun frame(magic: Int, version: Int, body: ByteArray): ByteArray {
        val crc = CRC32().also { it.update(body) }.value.toInt()
        val bos = ByteArrayOutputStream(body.size + 16)
        DataOutputStream(bos).use { o ->
            o.writeInt(magic); o.writeInt(version); o.writeInt(body.size); o.writeInt(crc); o.write(body)
        }
        return bos.toByteArray()
    }

    internal fun unframe(bytes: ByteArray, magic: Int, version: Int): ByteArray {
        if (bytes.size < 16) throw CorruptDataException("too short")
        val i = DataInputStream(ByteArrayInputStream(bytes))
        if (i.readInt() != magic) throw CorruptDataException("bad magic")
        val v = i.readInt()
        if (v > version) throw CorruptDataException("written by newer version $v")
        val len = i.readInt()
        val crc = i.readInt()
        if (len < 0 || len != bytes.size - 16) throw CorruptDataException("bad length")
        val body = bytes.copyOfRange(16, bytes.size)
        val actual = CRC32().also { it.update(body) }.value.toInt()
        if (actual != crc) throw CorruptDataException("checksum mismatch")
        return body
    }
}

object ManifestCodec {
    private const val MAGIC = 0x4E444D46 // "NDMF"
    private const val VERSION = 1

    fun encode(m: NotebookManifest): ByteArray {
        val body = ByteArrayOutputStream()
        DataOutputStream(body).use { o ->
            o.writeBoolean(m.infinite)
            o.writeIds(m.pageIds)
            o.writeIds(m.bookmarks.toList())
            o.writeByte(m.defaultTemplate.id)
            o.writeFloat(m.defaultPaper.width); o.writeFloat(m.defaultPaper.height); o.writeText(m.defaultPaper.label)
            o.writeLong(m.nextPageId)
        }
        return PageCodec.frame(MAGIC, VERSION, body.toByteArray())
    }

    fun decode(bytes: ByteArray): NotebookManifest {
        val body = PageCodec.unframe(bytes, MAGIC, VERSION)
        try {
            DataInputStream(ByteArrayInputStream(body)).use { i ->
                val infinite = i.readBoolean()
                val pages = i.readIds()
                val marks = i.readIds().toSet()
                val tpl = PageTemplate.fromId(i.readUnsignedByte())
                val paper = PageSize(i.readFloat(), i.readFloat(), i.readText())
                return NotebookManifest(infinite, pages, marks, tpl, paper, i.readLong())
            }
        } catch (e: EOFException) {
            throw CorruptDataException("truncated manifest")
        }
    }
}

/**
 * Append-only edit log used for autosave and crash recovery. One record per executed command
 * (or undo/redo), each with its own length and CRC, so a torn final write is detected and
 * dropped without losing earlier edits.
 */
object Journal {
    private const val MAGIC = 0x4E444A4C // "NDJL"
    private const val VERSION = 1
    private const val T_ADD = 1
    private const val T_REMOVE = 2
    private const val T_TRANSFORM = 3
    private const val T_LOCK = 4
    private const val T_TEMPLATE = 5

    class Parsed(val batches: List<List<Op>>, val validLength: Int, val truncated: Boolean)

    fun header(): ByteArray {
        val bos = ByteArrayOutputStream()
        DataOutputStream(bos).use { it.writeInt(MAGIC); it.writeInt(VERSION) }
        return bos.toByteArray()
    }

    fun encodeRecord(ops: List<Op>): ByteArray {
        val payload = ByteArrayOutputStream()
        DataOutputStream(payload).use { o ->
            o.writeInt(ops.size)
            for (op in ops) writeOp(o, op)
        }
        val p = payload.toByteArray()
        val crc = CRC32().also { it.update(p) }.value.toInt()
        val bos = ByteArrayOutputStream(p.size + 8)
        DataOutputStream(bos).use { it.writeInt(p.size); it.writeInt(crc); it.write(p) }
        return bos.toByteArray()
    }

    /** Reads as many intact records as possible; stops at the first damaged or partial one. */
    fun parse(bytes: ByteArray): Parsed {
        if (bytes.size < 8) return Parsed(emptyList(), 0, bytes.isNotEmpty())
        val head = DataInputStream(ByteArrayInputStream(bytes))
        if (head.readInt() != MAGIC) throw CorruptDataException("bad journal magic")
        head.readInt()
        var pos = 8
        val batches = ArrayList<List<Op>>()
        while (pos + 8 <= bytes.size) {
            val h = DataInputStream(ByteArrayInputStream(bytes, pos, 8))
            val len = h.readInt()
            val crc = h.readInt()
            if (len < 0 || pos + 8 + len > bytes.size) break
            val payload = bytes.copyOfRange(pos + 8, pos + 8 + len)
            if (CRC32().also { it.update(payload) }.value.toInt() != crc) break
            val ops = try {
                readOps(payload)
            } catch (e: Exception) {
                break
            }
            batches.add(ops)
            pos += 8 + len
        }
        return Parsed(batches, pos, pos < bytes.size)
    }

    fun replay(page: Page, batches: List<List<Op>>) {
        for (batch in batches) for (op in batch) page.apply(op)
    }

    private fun readOps(payload: ByteArray): List<Op> {
        DataInputStream(ByteArrayInputStream(payload)).use { i ->
            val n = i.readInt()
            if (n < 0 || n > MAX_ITEMS) throw CorruptDataException("bad op count")
            return List(n) { readOp(i) }
        }
    }

    private fun writeOp(o: DataOutputStream, op: Op) {
        when (op) {
            is AddElements -> {
                o.writeByte(T_ADD); o.writeInt(op.elements.size)
                for (e in op.elements) ElementCodec.write(o, e)
            }
            is RemoveElements -> { o.writeByte(T_REMOVE); o.writeIds(op.ids) }
            is TransformElements -> { o.writeByte(T_TRANSFORM); o.writeIds(op.ids); o.writeAffine(op.transform) }
            is SetLocked -> { o.writeByte(T_LOCK); o.writeIds(op.ids); o.writeBoolean(op.locked) }
            is SetTemplate -> { o.writeByte(T_TEMPLATE); o.writeByte(op.template.id) }
        }
    }

    private fun readOp(i: DataInputStream): Op = when (val t = i.readUnsignedByte()) {
        T_ADD -> {
            val n = i.readInt()
            if (n < 0 || n > MAX_ITEMS) throw CorruptDataException("bad element count")
            AddElements(List(n) { ElementCodec.read(i) })
        }
        T_REMOVE -> RemoveElements(i.readIds())
        T_TRANSFORM -> TransformElements(i.readIds(), i.readAffine())
        T_LOCK -> SetLocked(i.readIds(), i.readBoolean())
        T_TEMPLATE -> SetTemplate(PageTemplate.fromId(i.readUnsignedByte()))
        else -> throw CorruptDataException("unknown op $t")
    }
}
