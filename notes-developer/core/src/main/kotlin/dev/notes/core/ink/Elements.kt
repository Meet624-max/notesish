package dev.notes.core.ink

import dev.notes.core.geometry.Affine
import dev.notes.core.geometry.Rect
import kotlin.math.sqrt

/** Anything that can live on a page. Immutable; edits replace elements by id. */
sealed class Element {
    abstract val id: Long
    abstract val locked: Boolean
    abstract val bounds: Rect
    abstract fun transformed(t: Affine): Element
    abstract fun withLocked(value: Boolean): Element
    abstract fun withId(newId: Long): Element
}

/** Packed samples: x, y, pressure, tilt(rad), t(ms since stroke start). */
class Stroke(
    override val id: Long,
    val brush: BrushKind,
    val color: Int,
    val width: Float,
    val opacity: Float,
    val pressureSensitivity: Float,
    val tiltSensitivity: Float,
    val points: FloatArray,
    override val locked: Boolean = false,
) : Element() {
    val count: Int get() = points.size / STRIDE

    override val bounds: Rect by lazy(LazyThreadSafetyMode.NONE) {
        Rect.of(points, STRIDE, count).inflate(width)
    }

    fun x(i: Int) = points[i * STRIDE + IX]
    fun y(i: Int) = points[i * STRIDE + IY]

    fun xy(): FloatArray {
        val out = FloatArray(count * 2)
        for (i in 0 until count) {
            out[i * 2] = x(i)
            out[i * 2 + 1] = y(i)
        }
        return out
    }

    override fun transformed(t: Affine): Stroke {
        val out = points.copyOf()
        var i = 0
        while (i < out.size) {
            val x = out[i + IX]
            val y = out[i + IY]
            out[i + IX] = t.mapX(x, y)
            out[i + IY] = t.mapY(x, y)
            i += STRIDE
        }
        return Stroke(id, brush, color, width * t.scaleFactor, opacity, pressureSensitivity, tiltSensitivity, out, locked)
    }

    override fun withLocked(value: Boolean) =
        Stroke(id, brush, color, width, opacity, pressureSensitivity, tiltSensitivity, points, value)

    override fun withId(newId: Long) =
        Stroke(newId, brush, color, width, opacity, pressureSensitivity, tiltSensitivity, points, locked)

    fun withPoints(newId: Long, pts: FloatArray) =
        Stroke(newId, brush, color, width, opacity, pressureSensitivity, tiltSensitivity, pts, locked)

    companion object {
        const val STRIDE = 5
        const val IX = 0
        const val IY = 1
        const val IP = 2
        const val ITILT = 3
        const val IT = 4
    }
}

enum class ShapeKind(val id: Int, val closed: Boolean) {
    LINE(0, false), ARROW(1, false), RECT(2, true), ELLIPSE(3, true),
    TRIANGLE(4, true), POLYGON(5, true), POLYLINE(6, false);

    companion object {
        fun fromId(id: Int): ShapeKind = entries.firstOrNull { it.id == id } ?: POLYLINE
    }
}

/**
 * Geometric shape stored as control points so that any affine transform keeps it exact.
 * ELLIPSE stores [centre, centre+axisA, centre+axisB]; RECT stores its four corners.
 */
class ShapeElement(
    override val id: Long,
    val kind: ShapeKind,
    val pts: FloatArray,
    val color: Int,
    val width: Float,
    val opacity: Float,
    val fill: Int = 0,
    override val locked: Boolean = false,
) : Element() {
    override val bounds: Rect by lazy(LazyThreadSafetyMode.NONE) {
        val base = if (kind == ShapeKind.ELLIPSE && pts.size >= 6) {
            val cx = pts[0]
            val cy = pts[1]
            val ax = pts[2] - cx
            val ay = pts[3] - cy
            val bx = pts[4] - cx
            val by = pts[5] - cy
            val ex = sqrt(ax * ax + bx * bx)
            val ey = sqrt(ay * ay + by * by)
            Rect(cx - ex, cy - ey, cx + ex, cy + ey)
        } else Rect.of(pts, 2, pts.size / 2)
        base.inflate(if (kind == ShapeKind.ARROW) width * 4f + 4f else width)
    }

    override fun transformed(t: Affine): ShapeElement {
        val out = pts.copyOf()
        var i = 0
        while (i + 1 < out.size) {
            val x = out[i]
            val y = out[i + 1]
            out[i] = t.mapX(x, y)
            out[i + 1] = t.mapY(x, y)
            i += 2
        }
        return ShapeElement(id, kind, out, color, width * t.scaleFactor, opacity, fill, locked)
    }

    override fun withLocked(value: Boolean) = ShapeElement(id, kind, pts, color, width, opacity, fill, value)
    override fun withId(newId: Long) = ShapeElement(newId, kind, pts, color, width, opacity, fill, locked)
}

class TextElement(
    override val id: Long,
    val text: String,
    val fontSize: Float,
    val color: Int,
    /** Local layout box; [at] places it on the page. */
    val box: Rect,
    val at: Affine = Affine.IDENTITY,
    override val locked: Boolean = false,
) : Element() {
    override val bounds: Rect get() = box.mapped(at)
    override fun transformed(t: Affine) = TextElement(id, text, fontSize, color, box, at.then(t), locked)
    override fun withLocked(value: Boolean) = TextElement(id, text, fontSize, color, box, at, value)
    override fun withId(newId: Long) = TextElement(newId, text, fontSize, color, box, at, locked)
}

class ImageElement(
    override val id: Long,
    /** Path of the original asset inside the notebook directory; the original is never modified. */
    val assetPath: String,
    val box: Rect,
    val at: Affine = Affine.IDENTITY,
    val caption: String = "",
    override val locked: Boolean = false,
) : Element() {
    override val bounds: Rect get() = box.mapped(at)
    override fun transformed(t: Affine) = ImageElement(id, assetPath, box, at.then(t), caption, locked)
    override fun withLocked(value: Boolean) = ImageElement(id, assetPath, box, at, caption, value)
    override fun withId(newId: Long) = ImageElement(newId, assetPath, box, at, caption, locked)
}
