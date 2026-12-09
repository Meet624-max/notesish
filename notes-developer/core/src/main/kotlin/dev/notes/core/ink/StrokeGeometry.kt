package dev.notes.core.ink

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Converts sampled strokes into filled outline polygons for any 2D renderer. */
object StrokeGeometry {
    private const val CAP_SEGMENTS = 6
    private const val DOT_SEGMENTS = 12

    private class FloatList(cap: Int) {
        var a = FloatArray(cap)
        var n = 0
        fun add(x: Float, y: Float) {
            if (n + 2 > a.size) a = a.copyOf(a.size * 2)
            a[n++] = x
            a[n++] = y
        }
        fun toArray(): FloatArray = a.copyOf(n)
    }

    fun widths(stroke: Stroke): FloatArray =
        widths(stroke.brush, stroke.width, stroke.pressureSensitivity, stroke.tiltSensitivity, stroke.points, stroke.count)

    fun widths(brush: BrushKind, baseWidth: Float, ps: Float, ts: Float, pts: FloatArray, n: Int): FloatArray {
        val w = FloatArray(n)
        if (n == 0) return w
        val prof = BrushCatalog.profile(brush)
        val s = Stroke.STRIDE
        val cum = FloatArray(n)
        for (i in 1 until n) {
            cum[i] = cum[i - 1] + hypot(pts[i * s] - pts[(i - 1) * s], pts[i * s + 1] - pts[(i - 1) * s + 1])
        }
        val total = cum[n - 1]
        val taperLen = prof.taper * min(total * 0.3f, baseWidth * 5f)
        for (i in 0 until n) {
            val o = i * s
            var wi = prof.widthAt(baseWidth, pts[o + 2], pts[o + 3], ps, ts)
            val nib = prof.nibAngle
            if (nib != null) {
                val a = max(i - 1, 0)
                val b = min(i + 1, n - 1)
                val theta = atan2(pts[b * s + 1] - pts[a * s + 1], pts[b * s] - pts[a * s])
                wi *= max(abs(sin(theta - nib)), 0.12f)
            }
            if (taperLen > 0.01f) {
                val f = min(cum[i], total - cum[i])
                if (f < taperLen) wi *= 0.35f + 0.65f * (f / taperLen)
            }
            w[i] = wi
        }
        if (n >= 3) {
            val c = w.copyOf()
            for (i in 1 until n - 1) w[i] = 0.25f * c[i - 1] + 0.5f * c[i] + 0.25f * c[i + 1]
        }
        return w
    }

    fun outline(stroke: Stroke): FloatArray =
        outline(stroke.brush, stroke.width, stroke.pressureSensitivity, stroke.tiltSensitivity, stroke.points, stroke.count)

    /** Closed polygon (x,y pairs) covering the stroke. Fill it once to avoid double-alpha overlaps. */
    fun outline(brush: BrushKind, baseWidth: Float, ps: Float, ts: Float, pts: FloatArray, n: Int): FloatArray {
        if (n <= 0) return FloatArray(0)
        val s = Stroke.STRIDE
        val w = widths(brush, baseWidth, ps, ts, pts, n)
        if (n == 1) {
            val r = max(w[0], 0.2f) / 2f
            val out = FloatList(DOT_SEGMENTS * 2)
            for (k in 0 until DOT_SEGMENTS) {
                val ang = 2f * PI_F * k / DOT_SEGMENTS
                out.add(pts[0] + r * cos(ang), pts[1] + r * sin(ang))
            }
            return out.toArray()
        }

        val dirX = FloatArray(n)
        val dirY = FloatArray(n)
        for (i in 0 until n) {
            val a = max(i - 1, 0)
            val b = min(i + 1, n - 1)
            var dx = pts[b * s] - pts[a * s]
            var dy = pts[b * s + 1] - pts[a * s + 1]
            val len = hypot(dx, dy)
            if (len < 1e-6f) {
                dx = if (i > 0) dirX[i - 1] else 1f
                dy = if (i > 0) dirY[i - 1] else 0f
            } else {
                dx /= len
                dy /= len
            }
            dirX[i] = dx
            dirY[i] = dy
        }

        val out = FloatList((n * 2 + CAP_SEGMENTS * 2) * 2)
        // Left side forward.
        for (i in 0 until n) {
            val r = max(w[i], 0.2f) / 2f
            out.add(pts[i * s] - dirY[i] * r, pts[i * s + 1] + dirX[i] * r)
        }
        // End cap, left -> right through the forward direction.
        run {
            val i = n - 1
            val r = max(w[i], 0.2f) / 2f
            val nx = -dirY[i]
            val ny = dirX[i]
            for (k in 1 until CAP_SEGMENTS) {
                val phi = PI_F * k / CAP_SEGMENTS
                out.add(
                    pts[i * s] + r * (nx * cos(phi) + dirX[i] * sin(phi)),
                    pts[i * s + 1] + r * (ny * cos(phi) + dirY[i] * sin(phi)),
                )
            }
        }
        // Right side backward.
        for (i in n - 1 downTo 0) {
            val r = max(w[i], 0.2f) / 2f
            out.add(pts[i * s] + dirY[i] * r, pts[i * s + 1] - dirX[i] * r)
        }
        // Start cap, right -> left going backwards.
        run {
            val r = max(w[0], 0.2f) / 2f
            val nx = -dirY[0]
            val ny = dirX[0]
            for (k in 1 until CAP_SEGMENTS) {
                val phi = PI_F * k / CAP_SEGMENTS
                out.add(
                    pts[0] + r * (-nx * cos(phi) - dirX[0] * sin(phi)),
                    pts[1] + r * (-ny * cos(phi) - dirY[0] * sin(phi)),
                )
            }
        }
        return out.toArray()
    }
}

/** Polyline helpers for shapes, shared by renderer and hit-testing. */
object ShapeGeometry {
    /** Polyline of the shape outline; closed shapes are NOT repeated at the end. */
    fun polyline(shape: ShapeElement, ellipseSegments: Int = 64): FloatArray {
        if (shape.kind != ShapeKind.ELLIPSE) return shape.pts
        val cx = shape.pts[0]
        val cy = shape.pts[1]
        val ax = shape.pts[2] - cx
        val ay = shape.pts[3] - cy
        val bx = shape.pts[4] - cx
        val by = shape.pts[5] - cy
        val out = FloatArray(ellipseSegments * 2)
        for (k in 0 until ellipseSegments) {
            val t = 2f * PI_F * k / ellipseSegments
            val c = cos(t)
            val s = sin(t)
            out[k * 2] = cx + ax * c + bx * s
            out[k * 2 + 1] = cy + ay * c + by * s
        }
        return out
    }

    /** Three points (left wing, tip, right wing) of an arrow head, or null for non-arrows. */
    fun arrowHead(shape: ShapeElement): FloatArray? {
        if (shape.kind != ShapeKind.ARROW || shape.pts.size < 4) return null
        val x1 = shape.pts[0]
        val y1 = shape.pts[1]
        val x2 = shape.pts[2]
        val y2 = shape.pts[3]
        val len = hypot(x2 - x1, y2 - y1)
        if (len < 1e-3f) return null
        val dx = (x2 - x1) / len
        val dy = (y2 - y1) / len
        val head = max(10f, shape.width * 4f).coerceAtMost(len * 0.6f)
        val spread = 0.5f
        val c = cos(spread)
        val s = sin(spread)
        // Rotate the reversed direction by +/- spread.
        val bx = -dx
        val by = -dy
        return floatArrayOf(
            x2 + head * (bx * c - by * s), y2 + head * (bx * s + by * c),
            x2, y2,
            x2 + head * (bx * c + by * s), y2 + head * (-bx * s + by * c),
        )
    }
}
