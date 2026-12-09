package dev.notes.core.ink

import dev.notes.core.geometry.Geo
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

enum class EraserMode { STROKE, PRECISION, OBJECT }

object Eraser {
    /** True if the eraser circle touches the element. */
    fun hits(e: Element, cx: Float, cy: Float, r: Float): Boolean {
        if (!e.bounds.inflate(r).contains(cx, cy)) return false
        return when (e) {
            is Stroke -> strokeHit(e, cx, cy, r)
            is ShapeElement -> shapeHit(e, cx, cy, r)
            is TextElement, is ImageElement -> true // inside inflated bounds
        }
    }

    private fun strokeHit(s: Stroke, cx: Float, cy: Float, r: Float): Boolean {
        val n = s.count
        val reach = r + s.width / 2f
        if (n == 1) return hypot(cx - s.x(0), cy - s.y(0)) <= reach
        for (i in 1 until n) {
            if (Geo.distToSegment(cx, cy, s.x(i - 1), s.y(i - 1), s.x(i), s.y(i)) <= reach) return true
        }
        return false
    }

    private fun shapeHit(s: ShapeElement, cx: Float, cy: Float, r: Float): Boolean {
        val poly = ShapeGeometry.polyline(s)
        val n = poly.size / 2
        val reach = r + s.width / 2f
        for (i in 1 until n) {
            if (Geo.distToSegment(cx, cy, poly[(i - 1) * 2], poly[(i - 1) * 2 + 1], poly[i * 2], poly[i * 2 + 1]) <= reach) return true
        }
        if (s.kind.closed && n > 2) {
            if (Geo.distToSegment(cx, cy, poly[(n - 1) * 2], poly[(n - 1) * 2 + 1], poly[0], poly[1]) <= reach) return true
        }
        return false
    }

    /** Inserts points so that no gap exceeds [maxGap]; interpolates every channel. */
    fun densify(points: FloatArray, maxGap: Float): FloatArray {
        val s = Stroke.STRIDE
        val n = points.size / s
        if (n < 2) return points
        val out = ArrayList<Float>(points.size * 2)
        for (i in 0 until n) {
            if (i > 0) {
                val ax = points[(i - 1) * s]
                val ay = points[(i - 1) * s + 1]
                val bx = points[i * s]
                val by = points[i * s + 1]
                val d = hypot(bx - ax, by - ay)
                val steps = (d / maxGap).toInt()
                for (k in 1..steps) {
                    val t = k.toFloat() / (steps + 1)
                    for (c in 0 until s) {
                        out.add(points[(i - 1) * s + c] + (points[i * s + c] - points[(i - 1) * s + c]) * t)
                    }
                }
            }
            for (c in 0 until s) out.add(points[i * s + c])
        }
        return out.toFloatArray()
    }

    /**
     * Erases the part of a stroke inside the circle. Returns null if untouched, otherwise the
     * surviving pieces (possibly empty) with fresh ids from [newId].
     */
    fun precisionErase(stroke: Stroke, cx: Float, cy: Float, r: Float, newId: () -> Long): List<Stroke>? {
        if (!strokeHit(stroke, cx, cy, r)) return null
        val s = Stroke.STRIDE
        val dense = densify(stroke.points, max(r * 0.5f, 0.5f))
        val n = dense.size / s
        val reach = r + stroke.width * 0.25f
        val pieces = ArrayList<Stroke>()
        var runStart = -1
        fun flush(endExclusive: Int) {
            if (runStart >= 0 && endExclusive - runStart >= 2) {
                pieces.add(stroke.withPoints(newId(), dense.copyOfRange(runStart * s, endExclusive * s)))
            }
            runStart = -1
        }
        for (i in 0 until n) {
            val erased = hypot(dense[i * s] - cx, dense[i * s + 1] - cy) <= reach
            if (erased) flush(i) else if (runStart < 0) runStart = i
        }
        flush(n)
        return pieces
    }
}

object ScribbleDetector {
    /**
     * Heuristic for scribble-to-erase: a short, dense zig-zag with several sharp reversals.
     * [xy] are x,y pairs.
     */
    fun isScribble(xy: FloatArray): Boolean {
        if (xy.size < 12) return false
        // Resample so that jitter between close samples does not count as a reversal.
        val minStep = 4f
        val rx = ArrayList<Float>()
        val ry = ArrayList<Float>()
        rx.add(xy[0]); ry.add(xy[1])
        var i = 2
        while (i + 1 < xy.size) {
            if (hypot(xy[i] - rx.last(), xy[i + 1] - ry.last()) >= minStep) {
                rx.add(xy[i]); ry.add(xy[i + 1])
            }
            i += 2
        }
        if (rx.size < 6) return false
        var turns = 0
        var path = 0f
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for (k in 0 until rx.size) {
            minX = minOf(minX, rx[k]); maxX = maxOf(maxX, rx[k])
            minY = minOf(minY, ry[k]); maxY = maxOf(maxY, ry[k])
            if (k >= 1) path += hypot(rx[k] - rx[k - 1], ry[k] - ry[k - 1])
            if (k >= 2) {
                val ax = rx[k - 1] - rx[k - 2]
                val ay = ry[k - 1] - ry[k - 2]
                val bx = rx[k] - rx[k - 1]
                val by = ry[k] - ry[k - 1]
                val cosA = (ax * bx + ay * by) / (hypot(ax, ay) * hypot(bx, by) + 1e-6f)
                if (cosA < -0.3f) turns++
            }
        }
        val diag = hypot(maxX - minX, maxY - minY)
        return turns >= 4 && diag > 1f && path / diag > 3f && abs(maxX - minX) + abs(maxY - minY) > 20f
    }
}
