package dev.notes.core.model

import kotlin.math.ceil
import kotlin.math.floor

/** Paper decoration for a region. All coordinates are page points. */
class TemplateGeometry(
    /** x1,y1,x2,y2 quadruples drawn with a thin line. */
    val minor: FloatArray,
    /** x1,y1,x2,y2 quadruples drawn with a stronger line. */
    val major: FloatArray,
    /** x,y pairs drawn as dots. */
    val dots: FloatArray,
)

object Templates {
    private const val MM = 2.8346457f

    private class Acc {
        val minor = ArrayList<Float>()
        val major = ArrayList<Float>()
        val dots = ArrayList<Float>()
        fun h(list: ArrayList<Float>, x1: Float, x2: Float, y: Float) { list.add(x1); list.add(y); list.add(x2); list.add(y) }
        fun v(list: ArrayList<Float>, x: Float, y1: Float, y2: Float) { list.add(x); list.add(y1); list.add(x); list.add(y2) }
        fun build() = TemplateGeometry(minor.toFloatArray(), major.toFloatArray(), dots.toFloatArray())
    }

    /**
     * Lines for the visible region (l,t,r,b). For fixed pages pass (0,0,w,h) and bounded = true;
     * for infinite canvases pass the visible rectangle and bounded = false so the pattern tiles.
     */
    fun lines(template: PageTemplate, l: Float, t: Float, r: Float, b: Float, bounded: Boolean): TemplateGeometry {
        val acc = Acc()
        when (template) {
            PageTemplate.BLANK -> Unit
            PageTemplate.RULED -> {
                val sp = 28f
                var y = if (bounded) 56f else floor(t / sp) * sp
                while (y <= b) { if (y >= t) acc.h(acc.minor, l, r, y); y += sp }
                if (bounded) acc.v(acc.major, 60f, t, b)
            }
            PageTemplate.GRID -> grid(acc, l, t, r, b, 20f, 5, bounded)
            PageTemplate.DOTTED -> {
                val sp = 20f
                var y = ceil(t / sp) * sp
                while (y <= b) {
                    var x = ceil(l / sp) * sp
                    while (x <= r) { acc.dots.add(x); acc.dots.add(y); x += sp }
                    y += sp
                }
            }
            PageTemplate.GRAPH -> grid(acc, l, t, r, b, 5f * MM, 5, bounded)
            PageTemplate.ENGINEERING -> {
                grid(acc, l, t, r, b, 5f * MM, 5, bounded)
                if (bounded) {
                    val m = 20f
                    acc.h(acc.major, m, r - m, m); acc.h(acc.major, m, r - m, b - m)
                    acc.v(acc.major, m, m, b - m); acc.v(acc.major, r - m, m, b - m)
                }
            }
            PageTemplate.CORNELL -> {
                if (bounded) {
                    val cue = r * 0.28f
                    val summary = b * 0.8f
                    acc.h(acc.major, l, r, 70f)
                    acc.v(acc.major, cue, 70f, summary)
                    acc.h(acc.major, l, r, summary)
                    var y = 98f
                    while (y < summary) { acc.h(acc.minor, cue, r, y); y += 28f }
                } else grid(acc, l, t, r, b, 28f, 1000, false)
            }
            PageTemplate.MUSIC -> {
                if (bounded) {
                    var top = 70f
                    while (top + 36f < b - 50f) {
                        for (k in 0 until 5) acc.h(acc.minor, 40f, r - 40f, top + k * 9f)
                        top += 76f
                    }
                } else grid(acc, l, t, r, b, 20f, 5, false)
            }
            PageTemplate.PLANNER -> {
                if (bounded) {
                    acc.h(acc.major, l, r, 80f)
                    acc.v(acc.major, r / 2f, 80f, b)
                    val rows = 7
                    val rowH = (b - 120f) / rows
                    for (k in 0..rows) acc.h(acc.minor, l, r, 100f + k * rowH)
                } else grid(acc, l, t, r, b, 28f, 1000, false)
            }
        }
        return acc.build()
    }

    private fun grid(acc: Acc, l: Float, t: Float, r: Float, b: Float, sp: Float, majorEvery: Int, bounded: Boolean) {
        var i = floor(t / sp).toInt()
        var y = i * sp
        while (y <= b) {
            if (y >= t) acc.h(if (i % majorEvery == 0) acc.major else acc.minor, l, r, y)
            i++; y = i * sp
        }
        i = floor(l / sp).toInt()
        var x = i * sp
        while (x <= r) {
            if (x >= l) acc.v(if (i % majorEvery == 0) acc.major else acc.minor, x, t, b)
            i++; x = i * sp
        }
    }
}
