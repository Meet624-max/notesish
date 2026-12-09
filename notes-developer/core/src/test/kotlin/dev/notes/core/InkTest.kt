package dev.notes.core

import dev.notes.core.geometry.Affine
import dev.notes.core.geometry.Rect
import dev.notes.core.ink.BrushKind
import dev.notes.core.ink.BrushSpec
import dev.notes.core.ink.Eraser
import dev.notes.core.ink.ScribbleDetector
import dev.notes.core.ink.ShapeKind
import dev.notes.core.ink.ShapeRecognizer
import dev.notes.core.ink.Stroke
import dev.notes.core.ink.StrokeBuilder
import dev.notes.core.ink.StrokeGeometry
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.util.Random
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class InkTest {
    private fun line(brush: BrushKind, x0: Float, x1: Float, n: Int, pressure: Float = 1f, width: Float = 4f): Stroke {
        val pts = FloatArray(n * Stroke.STRIDE)
        for (i in 0 until n) {
            val o = i * Stroke.STRIDE
            pts[o] = x0 + (x1 - x0) * i / (n - 1)
            pts[o + 2] = pressure
            pts[o + 4] = i * 8f
        }
        return Stroke(1, brush, 0xFF000000.toInt(), width, 1f, 0f, 0f, pts)
    }

    @Test fun affineInverseRoundTrips() {
        val t = Affine.rotate(0.7f, 30f, 40f).then(Affine.scale(1.5f, 1.5f, 10f, 5f)).then(Affine.translate(12f, -7f))
        val inv = t.inverse()!!
        val x = t.mapX(33f, 21f)
        val y = t.mapY(33f, 21f)
        assertEquals(33f, inv.mapX(x, y), 1e-3f)
        assertEquals(21f, inv.mapY(x, y), 1e-3f)
        assertNull(Affine(0f, 0f, 0f, 0f, 1f, 1f).inverse())
    }

    @Test fun outlineOfHorizontalLineHasExpectedExtent() {
        val s = line(BrushKind.BALLPOINT, 0f, 100f, 20)
        val o = StrokeGeometry.outline(s)
        val r = Rect.of(o)
        assertEquals(-2f, r.top, 0.25f)
        assertEquals(2f, r.bottom, 0.25f)
        assertEquals(-2f, r.left, 0.25f)
        assertEquals(102f, r.right, 0.25f)
    }

    @Test fun pressureChangesWidthOnlyWhenSensitive() {
        val ins = Stroke(1, BrushKind.FOUNTAIN, 0, 4f, 1f, 1f, 0f, line(BrushKind.FOUNTAIN, 0f, 100f, 20, 0.1f).points)
        val full = Stroke(1, BrushKind.FOUNTAIN, 0, 4f, 1f, 1f, 0f, line(BrushKind.FOUNTAIN, 0f, 100f, 20, 1f).points)
        val wLow = StrokeGeometry.widths(ins)[10]
        val wHigh = StrokeGeometry.widths(full)[10]
        assertTrue("$wLow < $wHigh", wLow < wHigh * 0.6f)
        val flat = Stroke(1, BrushKind.FOUNTAIN, 0, 4f, 1f, 0f, 0f, line(BrushKind.FOUNTAIN, 0f, 100f, 20, 0.1f).points)
        assertEquals(StrokeGeometry.widths(flat)[10], 4f, 1e-3f)
    }

    @Test fun calligraphyWidthDependsOnDirection() {
        val horiz = line(BrushKind.CALLIGRAPHY, 0f, 100f, 20, width = 10f)
        val vertPts = FloatArray(20 * Stroke.STRIDE)
        for (i in 0 until 20) {
            vertPts[i * Stroke.STRIDE + 1] = i * 5f
            vertPts[i * Stroke.STRIDE + 2] = 1f
        }
        val vert = Stroke(2, BrushKind.CALLIGRAPHY, 0, 10f, 1f, 0f, 0f, vertPts)
        val wh = StrokeGeometry.widths(horiz)[10]
        val wv = StrokeGeometry.widths(vert)[10]
        // Nib at 45 degrees: horizontal and vertical are equal; a 45-degree stroke would be thinnest.
        assertEquals(wh, wv, 0.5f)
        val diagPts = FloatArray(20 * Stroke.STRIDE)
        for (i in 0 until 20) {
            diagPts[i * Stroke.STRIDE] = i * 5f
            diagPts[i * Stroke.STRIDE + 1] = i * 5f
            diagPts[i * Stroke.STRIDE + 2] = 1f
        }
        val wd = StrokeGeometry.widths(Stroke(3, BrushKind.CALLIGRAPHY, 0, 10f, 1f, 0f, 0f, diagPts))[10]
        assertTrue("diagonal thinner: $wd vs $wh", wd < wh * 0.5f)
    }

    @Test fun builderStabilisationReducesJitterAndReachesEnd() {
        val rnd = Random(7)
        val raw = FloatArray(60)
        for (i in 0 until 60) raw[i] = (rnd.nextFloat() - 0.5f) * 3f
        fun run(stab: Float): FloatArray {
            val b = StrokeBuilder(BrushSpec.default(BrushKind.BALLPOINT).copy(stabilisation = stab), minSpacing = 0.01f)
            for (i in 0 until 60) b.add(i * 3f, raw[i], 1f, 0f, i * 8L)
            return b.finish()
        }
        fun rms(p: FloatArray): Float {
            var s = 0f
            val n = p.size / Stroke.STRIDE
            for (i in 0 until n) s += p[i * Stroke.STRIDE + 1] * p[i * Stroke.STRIDE + 1]
            return kotlin.math.sqrt(s / n)
        }
        val none = run(0f)
        val heavy = run(0.9f)
        assertTrue("jitter ${rms(heavy)} < ${rms(none)}", rms(heavy) < rms(none) * 0.7f)
        assertEquals(59 * 3f, heavy[heavy.size - Stroke.STRIDE], 1e-3f)
        assertEquals(raw[0], none[1], 1e-6f)
    }

    @Test fun builderNeverInventsPressure() {
        val b = StrokeBuilder(BrushSpec.default(BrushKind.FOUNTAIN), pressureAvailable = false)
        b.add(0f, 0f, 0.2f, 0f, 0); b.add(10f, 0f, 0.3f, 0f, 8)
        val p = b.finish()
        assertEquals(1f, p[Stroke.IP], 0f)
        assertEquals(1f, p[Stroke.STRIDE + Stroke.IP], 0f)
    }

    @Test fun precisionEraserSplitsStroke() {
        val s = line(BrushKind.BALLPOINT, 0f, 100f, 11)
        var id = 100L
        val pieces = Eraser.precisionErase(s, 50f, 0f, 5f) { id++ }!!
        assertEquals(2, pieces.size)
        for (p in pieces) for (i in 0 until p.count) {
            assertTrue(hypot(p.x(i) - 50f, p.y(i)) > 5f)
        }
        assertNull(Eraser.precisionErase(s, 50f, 40f, 5f) { id++ })
    }

    @Test fun wholeStrokeHitTest() {
        val s = line(BrushKind.BALLPOINT, 0f, 100f, 11)
        assertTrue(Eraser.hits(s, 40f, 3f, 2f))
        assertTrue(!Eraser.hits(s, 40f, 30f, 2f))
    }

    @Test fun scribbleDetection() {
        val zig = ArrayList<Float>()
        for (k in 0 until 12) { zig.add(if (k % 2 == 0) 0f else 40f); zig.add(k * 4f) }
        // Densify so sampling resembles real input.
        val dense = ArrayList<Float>()
        for (k in 1 until 12) {
            for (s in 0 until 10) {
                val t = s / 10f
                dense.add(zig[(k - 1) * 2] + (zig[k * 2] - zig[(k - 1) * 2]) * t)
                dense.add(zig[(k - 1) * 2 + 1] + (zig[k * 2 + 1] - zig[(k - 1) * 2 + 1]) * t)
            }
        }
        assertTrue(ScribbleDetector.isScribble(dense.toFloatArray()))

        val circle = FloatArray(200)
        for (i in 0 until 100) { circle[i * 2] = 50f * cos(i * 0.0628f); circle[i * 2 + 1] = 50f * sin(i * 0.0628f) }
        assertTrue(!ScribbleDetector.isScribble(circle))
        val straight = FloatArray(100) { if (it % 2 == 0) it * 3f else 0f }
        assertTrue(!ScribbleDetector.isScribble(straight))
    }

    private fun noisy(points: List<Pair<Float, Float>>, jitter: Float, seed: Long = 3): FloatArray {
        val r = Random(seed)
        val out = FloatArray(points.size * 2)
        points.forEachIndexed { i, p ->
            out[i * 2] = p.first + (r.nextFloat() - 0.5f) * jitter
            out[i * 2 + 1] = p.second + (r.nextFloat() - 0.5f) * jitter
        }
        return out
    }

    private fun polygonPath(corners: List<Pair<Float, Float>>, perSide: Int): List<Pair<Float, Float>> {
        val out = ArrayList<Pair<Float, Float>>()
        for (i in corners.indices) {
            val a = corners[i]; val b = corners[(i + 1) % corners.size]
            for (k in 0 until perSide) out.add(a.first + (b.first - a.first) * k / perSide to a.second + (b.second - a.second) * k / perSide)
        }
        out.add(corners[0].first + 2f to corners[0].second + 1f) // pen lands slightly off the start
        return out
    }

    @Test fun recognisesCircleAsEllipse() {
        val pts = (0..80).map { 100f + 60f * cos(it * 0.0785f) to 100f + 60f * sin(it * 0.0785f) }
        val r = ShapeRecognizer.recognize(noisy(pts, 3f))
        assertNotNull(r)
        assertEquals(ShapeKind.ELLIPSE, r!!.kind)
        assertEquals(60f, r.pts[2] - r.pts[0], 6f)
    }

    @Test fun recognisesRectangle() {
        val r = ShapeRecognizer.recognize(noisy(polygonPath(listOf(10f to 10f, 210f to 10f, 210f to 130f, 10f to 130f), 25), 3f))
        assertNotNull(r)
        assertEquals(ShapeKind.RECT, r!!.kind)
        assertEquals(8, r.pts.size)
    }

    @Test fun recognisesTriangle() {
        val r = ShapeRecognizer.recognize(noisy(polygonPath(listOf(100f to 10f, 190f to 150f, 10f to 150f), 30), 3f))
        assertNotNull(r)
        assertEquals(ShapeKind.TRIANGLE, r!!.kind)
    }

    @Test fun recognisesStraightLineButNotACurve() {
        val straight = (0..40).map { it * 5f to 20f + it * 0.5f }
        assertEquals(ShapeKind.LINE, ShapeRecognizer.recognize(noisy(straight, 1.5f))!!.kind)
        val arc = (0..40).map { it * 5f to 60f * sin(it * 0.08f) }
        assertNull(ShapeRecognizer.recognize(noisy(arc, 1.5f)))
    }
}
