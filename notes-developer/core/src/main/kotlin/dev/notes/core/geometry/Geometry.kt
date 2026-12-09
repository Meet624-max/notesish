package dev.notes.core.geometry

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class Pt(val x: Float, val y: Float)

/** Axis-aligned rectangle. [EMPTY] is the identity for [union]. */
data class Rect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val isEmpty: Boolean get() = right < left || bottom < top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f

    fun union(o: Rect): Rect =
        Rect(min(left, o.left), min(top, o.top), max(right, o.right), max(bottom, o.bottom))

    fun inflate(d: Float): Rect = if (isEmpty) this else Rect(left - d, top - d, right + d, bottom + d)

    fun intersects(o: Rect): Boolean =
        !isEmpty && !o.isEmpty && left <= o.right && o.left <= right && top <= o.bottom && o.top <= bottom

    fun contains(x: Float, y: Float): Boolean = x >= left && x <= right && y >= top && y <= bottom

    /** Bounding box of this rectangle after [t] is applied. */
    fun mapped(t: Affine): Rect {
        if (isEmpty) return this
        val xs = floatArrayOf(left, right, right, left)
        val ys = floatArrayOf(top, top, bottom, bottom)
        var r = EMPTY
        for (i in 0 until 4) {
            val x = t.mapX(xs[i], ys[i])
            val y = t.mapY(xs[i], ys[i])
            r = r.union(Rect(x, y, x, y))
        }
        return r
    }

    companion object {
        val EMPTY = Rect(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY)
        val ALL = Rect(-1e9f, -1e9f, 1e9f, 1e9f)

        fun of(points: FloatArray, stride: Int = 2, count: Int = points.size / stride): Rect {
            var l = Float.POSITIVE_INFINITY
            var t = Float.POSITIVE_INFINITY
            var r = Float.NEGATIVE_INFINITY
            var b = Float.NEGATIVE_INFINITY
            for (i in 0 until count) {
                val x = points[i * stride]
                val y = points[i * stride + 1]
                if (x < l) l = x
                if (x > r) r = x
                if (y < t) t = y
                if (y > b) b = y
            }
            return Rect(l, t, r, b)
        }
    }
}

/**
 * 2D affine transform: x' = a*x + c*y + tx ; y' = b*x + d*y + ty.
 */
data class Affine(
    val a: Float, val b: Float, val c: Float, val d: Float, val tx: Float, val ty: Float,
) {
    fun mapX(x: Float, y: Float): Float = a * x + c * y + tx
    fun mapY(x: Float, y: Float): Float = b * x + d * y + ty

    /** Mean linear scale; used to scale stroke widths under a transform. */
    val scaleFactor: Float get() = sqrt(abs(a * d - b * c))

    /** Apply this transform first, then [o]. */
    fun then(o: Affine): Affine = Affine(
        a = o.a * a + o.c * b,
        b = o.b * a + o.d * b,
        c = o.a * c + o.c * d,
        d = o.b * c + o.d * d,
        tx = o.a * tx + o.c * ty + o.tx,
        ty = o.b * tx + o.d * ty + o.ty,
    )

    fun inverse(): Affine? {
        val det = a * d - b * c
        if (abs(det) < 1e-9f) return null
        val ia = d / det
        val ib = -b / det
        val ic = -c / det
        val id = a / det
        return Affine(ia, ib, ic, id, -(ia * tx + ic * ty), -(ib * tx + id * ty))
    }

    companion object {
        val IDENTITY = Affine(1f, 0f, 0f, 1f, 0f, 0f)
        fun translate(dx: Float, dy: Float) = Affine(1f, 0f, 0f, 1f, dx, dy)
        fun scale(sx: Float, sy: Float, px: Float = 0f, py: Float = 0f) =
            Affine(sx, 0f, 0f, sy, px - sx * px, py - sy * py)

        fun rotate(rad: Float, px: Float = 0f, py: Float = 0f): Affine {
            val cs = kotlin.math.cos(rad)
            val sn = kotlin.math.sin(rad)
            return Affine(cs, sn, -sn, cs, px - cs * px + sn * py, py - sn * px - cs * py)
        }
    }
}

object Geo {
    fun distToSegment(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax
        val dy = by - ay
        val len2 = dx * dx + dy * dy
        if (len2 < 1e-12f) return hypot(px - ax, py - ay)
        val t = (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0f, 1f)
        return hypot(px - (ax + t * dx), py - (ay + t * dy))
    }

    /** Even-odd point-in-polygon. [poly] is x,y pairs. */
    fun pointInPolygon(x: Float, y: Float, poly: FloatArray): Boolean {
        val n = poly.size / 2
        if (n < 3) return false
        var inside = false
        var j = n - 1
        for (i in 0 until n) {
            val xi = poly[i * 2]
            val yi = poly[i * 2 + 1]
            val xj = poly[j * 2]
            val yj = poly[j * 2 + 1]
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }

    fun pathLength(xy: FloatArray): Float {
        var s = 0f
        var i = 2
        while (i + 1 < xy.size) {
            s += hypot(xy[i] - xy[i - 2], xy[i + 1] - xy[i - 1])
            i += 2
        }
        return s
    }
}
