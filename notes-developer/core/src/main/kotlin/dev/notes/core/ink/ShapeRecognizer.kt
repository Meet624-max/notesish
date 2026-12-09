package dev.notes.core.ink

import dev.notes.core.geometry.Geo
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

class RecognizedShape(val kind: ShapeKind, val pts: FloatArray)

/**
 * Hold-to-draw shape correction. Recognises lines, axis-aligned ellipses/circles, triangles,
 * rectangles (axis-aligned or rotated) and generic quadrilaterals. Anything else returns null
 * and the stroke stays freehand. Thresholds are heuristics that need tuning on real handwriting.
 */
object ShapeRecognizer {
    fun recognize(xy: FloatArray): RecognizedShape? {
        val n = xy.size / 2
        if (n < 8) return null
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for (i in 0 until n) {
            minX = minOf(minX, xy[i * 2]); maxX = maxOf(maxX, xy[i * 2])
            minY = minOf(minY, xy[i * 2 + 1]); maxY = maxOf(maxY, xy[i * 2 + 1])
        }
        val diag = hypot(maxX - minX, maxY - minY)
        if (diag < 20f) return null
        val len = Geo.pathLength(xy)
        val gap = hypot(xy[0] - xy[(n - 1) * 2], xy[1] - xy[(n - 1) * 2 + 1])

        if (gap >= 0.18f * len) return recogniseLine(xy, n, len)

        val pts = resampleClosed(xy, 64)
        val m = pts.size / 2
        var cx = 0f
        var cy = 0f
        for (i in 0 until m) { cx += pts[i * 2]; cy += pts[i * 2 + 1] }
        cx /= m; cy /= m

        recogniseEllipse(pts, minX, minY, maxX, maxY)?.let { return it }

        // Rotate so index 0 is the point farthest from the centroid (a corner for polygons).
        var best = 0
        var bestD = -1f
        for (i in 0 until m) {
            val d = hypot(pts[i * 2] - cx, pts[i * 2 + 1] - cy)
            if (d > bestD) { bestD = d; best = i }
        }
        val rot = FloatArray(m * 2 + 2)
        for (i in 0 until m) {
            val src = (best + i) % m
            rot[i * 2] = pts[src * 2]
            rot[i * 2 + 1] = pts[src * 2 + 1]
        }
        rot[m * 2] = rot[0]
        rot[m * 2 + 1] = rot[1]

        val keep = BooleanArray(m + 1)
        keep[0] = true
        keep[m] = true
        rdp(rot, 0, m, 0.07f * diag, keep)
        val corners = ArrayList<Float>()
        for (i in 0 until m) if (keep[i]) { corners.add(rot[i * 2]); corners.add(rot[i * 2 + 1]) }
        val k = corners.size / 2
        val c = corners.toFloatArray()
        return when (k) {
            3 -> RecognizedShape(ShapeKind.TRIANGLE, c)
            4 -> recogniseQuad(c)
            else -> null
        }
    }

    private fun recogniseLine(xy: FloatArray, n: Int, len: Float): RecognizedShape? {
        val x1 = xy[0]
        val y1 = xy[1]
        val x2 = xy[(n - 1) * 2]
        val y2 = xy[(n - 1) * 2 + 1]
        val chord = hypot(x2 - x1, y2 - y1)
        if (chord < 20f || chord < 0.85f * len) return null
        var maxDev = 0f
        for (i in 0 until n) maxDev = maxOf(maxDev, Geo.distToSegment(xy[i * 2], xy[i * 2 + 1], x1, y1, x2, y2))
        if (maxDev > 0.05f * chord) return null
        return RecognizedShape(ShapeKind.LINE, floatArrayOf(x1, y1, x2, y2))
    }

    private fun recogniseEllipse(pts: FloatArray, minX: Float, minY: Float, maxX: Float, maxY: Float): RecognizedShape? {
        val a = (maxX - minX) / 2f
        val b = (maxY - minY) / 2f
        if (a < 6f || b < 6f) return null
        val cx = (minX + maxX) / 2f
        val cy = (minY + maxY) / 2f
        val m = pts.size / 2
        var sum = 0f
        var sum2 = 0f
        for (i in 0 until m) {
            val nx = (pts[i * 2] - cx) / a
            val ny = (pts[i * 2 + 1] - cy) / b
            val r = sqrt(nx * nx + ny * ny)
            sum += r
            sum2 += r * r
        }
        val mean = sum / m
        val std = sqrt(maxOf(sum2 / m - mean * mean, 0f))
        if (std > 0.10f || mean < 0.85f || mean > 1.15f) return null
        return RecognizedShape(ShapeKind.ELLIPSE, floatArrayOf(cx, cy, cx + a, cy, cx, cy + b))
    }

    private fun recogniseQuad(c: FloatArray): RecognizedShape {
        // Interior angles and opposite side ratios.
        val side = FloatArray(4)
        val ang = FloatArray(4)
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            side[i] = hypot(c[j * 2] - c[i * 2], c[j * 2 + 1] - c[i * 2 + 1])
        }
        for (i in 0 until 4) {
            val p = (i + 3) % 4
            val q = (i + 1) % 4
            val ax = c[p * 2] - c[i * 2]
            val ay = c[p * 2 + 1] - c[i * 2 + 1]
            val bx = c[q * 2] - c[i * 2]
            val by = c[q * 2 + 1] - c[i * 2 + 1]
            val cosA = (ax * bx + ay * by) / (hypot(ax, ay) * hypot(bx, by) + 1e-6f)
            ang[i] = Math.toDegrees(kotlin.math.acos(cosA.coerceIn(-1f, 1f).toDouble())).toFloat()
        }
        val rectangular = ang.all { abs(it - 90f) < 25f } &&
            minOf(side[0], side[2]) / maxOf(side[0], side[2]) > 0.7f &&
            minOf(side[1], side[3]) / maxOf(side[1], side[3]) > 0.7f
        if (!rectangular) return RecognizedShape(ShapeKind.POLYGON, c)

        // Orientation: circular mean of side angles modulo 90 degrees.
        var sx = 0f
        var sy = 0f
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            val th = atan2(c[j * 2 + 1] - c[i * 2 + 1], c[j * 2] - c[i * 2])
            sx += cos(4f * th)
            sy += sin(4f * th)
        }
        var theta = atan2(sy, sx) / 4f
        if (abs(theta) < Math.toRadians(8.0).toFloat()) theta = 0f
        val cs = cos(theta)
        val sn = sin(theta)
        var minU = Float.MAX_VALUE; var maxU = -Float.MAX_VALUE
        var minV = Float.MAX_VALUE; var maxV = -Float.MAX_VALUE
        for (i in 0 until 4) {
            val u = c[i * 2] * cs + c[i * 2 + 1] * sn
            val v = -c[i * 2] * sn + c[i * 2 + 1] * cs
            minU = minOf(minU, u); maxU = maxOf(maxU, u)
            minV = minOf(minV, v); maxV = maxOf(maxV, v)
        }
        val us = floatArrayOf(minU, maxU, maxU, minU)
        val vs = floatArrayOf(minV, minV, maxV, maxV)
        val out = FloatArray(8)
        for (i in 0 until 4) {
            out[i * 2] = us[i] * cs - vs[i] * sn
            out[i * 2 + 1] = us[i] * sn + vs[i] * cs
        }
        return RecognizedShape(ShapeKind.RECT, out)
    }

    /** Resamples a closed path (implicitly closed last->first) to [count] evenly spaced points. */
    fun resampleClosed(xy: FloatArray, count: Int): FloatArray {
        val n = xy.size / 2
        val px = FloatArray(n + 1) { xy[(it % n) * 2] }
        val py = FloatArray(n + 1) { xy[(it % n) * 2 + 1] }
        val cum = FloatArray(n + 1)
        for (i in 1..n) cum[i] = cum[i - 1] + hypot(px[i] - px[i - 1], py[i] - py[i - 1])
        val total = cum[n]
        val out = FloatArray(count * 2)
        if (total < 1e-6f) return out
        var seg = 1
        for (k in 0 until count) {
            val target = total * k / count
            while (seg < n && cum[seg] < target) seg++
            val span = cum[seg] - cum[seg - 1]
            val t = if (span < 1e-9f) 0f else (target - cum[seg - 1]) / span
            out[k * 2] = px[seg - 1] + (px[seg] - px[seg - 1]) * t
            out[k * 2 + 1] = py[seg - 1] + (py[seg] - py[seg - 1]) * t
        }
        return out
    }

    private fun rdp(p: FloatArray, lo: Int, hi: Int, eps: Float, keep: BooleanArray) {
        if (hi <= lo + 1) return
        var idx = -1
        var maxD = 0f
        for (i in lo + 1 until hi) {
            val d = Geo.distToSegment(p[i * 2], p[i * 2 + 1], p[lo * 2], p[lo * 2 + 1], p[hi * 2], p[hi * 2 + 1])
            if (d > maxD) { maxD = d; idx = i }
        }
        if (idx >= 0 && maxD > eps) {
            keep[idx] = true
            rdp(p, lo, idx, eps, keep)
            rdp(p, idx, hi, eps, keep)
        }
    }
}
