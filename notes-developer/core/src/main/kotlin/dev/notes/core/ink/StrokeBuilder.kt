package dev.notes.core.ink

import kotlin.math.abs
import kotlin.math.max

/** Speed-adaptive low-pass filter (Casiez et al., "1 euro filter"). Time in seconds. */
class OneEuroFilter(
    private val minCutoff: Float,
    private val beta: Float,
    private val dCutoff: Float = 1f,
) {
    private var has = false
    private var prev = 0f
    private var prevD = 0f
    private var prevT = 0f

    private fun alpha(cutoff: Float, dt: Float): Float {
        val tau = 1f / (2f * PI_F * cutoff)
        return 1f / (1f + tau / dt)
    }

    fun filter(x: Float, tSec: Float): Float {
        if (!has) {
            has = true
            prev = x
            prevD = 0f
            prevT = tSec
            return x
        }
        val dt = max(tSec - prevT, 1e-4f)
        val dx = (x - prev) / dt
        val edx = prevD + alpha(dCutoff, dt) * (dx - prevD)
        val cutoff = minCutoff + beta * abs(edx)
        val res = prev + alpha(cutoff, dt) * (x - prev)
        prev = res
        prevD = edx
        prevT = tSec
        return res
    }
}

/**
 * Incrementally builds one stroke from raw pointer samples. Pure logic, no Android types, so it
 * can be unit-tested and reused by any renderer. Call [add] for every sample (including
 * historical ones) and [finish] on pointer-up.
 */
class StrokeBuilder(
    val spec: BrushSpec,
    /** False for fingers and passive styluses: pressure is then fixed, never invented. */
    private val pressureAvailable: Boolean = true,
    private val minSpacing: Float = 0.5f,
) {
    private var buf = FloatArray(Stroke.STRIDE * 128)
    var count = 0
        private set

    private val useFilter = spec.stabilisation > 0.01f
    private val cutoff = 40f + (1.5f - 40f) * spec.stabilisation.coerceIn(0f, 1f)
    private val fx = OneEuroFilter(cutoff, 0.02f)
    private val fy = OneEuroFilter(cutoff, 0.02f)

    private var smoothedP = -1f
    private var rawX = 0f
    private var rawY = 0f
    private var rawP = 1f
    private var rawTilt = 0f
    private var rawT = 0f
    private var pendingRaw = false

    /** Returns true if a point was stored (false when dropped for being too close). */
    fun add(x: Float, y: Float, pressure: Float, tilt: Float, tMs: Long): Boolean {
        val p = if (!pressureAvailable) 1f else pressure.coerceIn(0f, 1f)
        smoothedP = if (smoothedP < 0f) p else smoothedP + (1f - 0.6f * spec.smoothing) * (p - smoothedP)
        rawX = x; rawY = y; rawP = smoothedP; rawTilt = tilt; rawT = tMs.toFloat()

        val sx = if (useFilter) fx.filter(x, tMs / 1000f) else x
        val sy = if (useFilter) fy.filter(y, tMs / 1000f) else y
        if (count > 0) {
            val dx = sx - buf[(count - 1) * Stroke.STRIDE]
            val dy = sy - buf[(count - 1) * Stroke.STRIDE + 1]
            if (dx * dx + dy * dy < minSpacing * minSpacing) {
                pendingRaw = true
                return false
            }
        }
        append(sx, sy, smoothedP, tilt, tMs.toFloat())
        pendingRaw = false
        return true
    }

    private fun append(x: Float, y: Float, p: Float, tilt: Float, t: Float) {
        if ((count + 1) * Stroke.STRIDE > buf.size) buf = buf.copyOf(buf.size * 2)
        val o = count * Stroke.STRIDE
        buf[o] = x; buf[o + 1] = y; buf[o + 2] = p; buf[o + 3] = tilt; buf[o + 4] = t
        count++
    }

    /** Current points (copy). Safe to render while the stroke is still in progress. */
    fun snapshot(): FloatArray = buf.copyOf(count * Stroke.STRIDE)

    /** Direct access for renderers that only read the first [count] samples. */
    fun rawBuffer(): FloatArray = buf

    /**
     * Linear extrapolation of the pen tip [aheadMs] into the future from the last two stored
     * points. Used only for a transient on-screen tip; never stored in the stroke.
     */
    fun predictTip(aheadMs: Float): FloatArray? {
        if (count < 2) return null
        val s = Stroke.STRIDE
        val a = (count - 2) * s
        val b = (count - 1) * s
        val dt = buf[b + 4] - buf[a + 4]
        if (dt < 1f) return null
        val k = aheadMs.coerceAtMost(24f) / dt
        return floatArrayOf(buf[b] + (buf[b] - buf[a]) * k, buf[b + 1] + (buf[b + 1] - buf[a + 1]) * k)
    }

    /** Ends the stroke, making sure it reaches the last real pointer position. */
    fun finish(): FloatArray {
        if (count > 0 && (pendingRaw || useFilter)) {
            val o = (count - 1) * Stroke.STRIDE
            val dx = rawX - buf[o]
            val dy = rawY - buf[o + 1]
            if (dx * dx + dy * dy > 0.01f) append(rawX, rawY, rawP, rawTilt, rawT)
        }
        return snapshot()
    }
}
