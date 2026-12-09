package dev.notes.core.input

/**
 * Pure-Kotlin decision logic for "who owns this gesture": stylus draws, fingers navigate,
 * and touches shortly after a pen are treated as palm. No Android types so it is unit-testable
 * on the JVM. The caller feeds it tool type + time and acts on the returned [Route].
 */
enum class Pointer { STYLUS, ERASER, FINGER, MOUSE, UNKNOWN }
enum class Route { DRAW, NAVIGATE, IGNORE }

class InputArbiter(
    private val palmWindowMs: Long = 700,
    var fingerDraws: Boolean = false,
) {
    private var lastPenMs = Long.MIN_VALUE / 2
    var stylusSeen = false
        private set

    /** Call for every ACTION_DOWN / pointer-down. [activePenGesture] is true while a pen stroke is in progress. */
    fun route(p: Pointer, nowMs: Long, activePenGesture: Boolean): Route = when (p) {
        Pointer.STYLUS, Pointer.ERASER -> { stylusSeen = true; lastPenMs = nowMs; Route.DRAW }
        Pointer.MOUSE -> Route.DRAW
        Pointer.FINGER, Pointer.UNKNOWN ->
            if (activePenGesture || nowMs - lastPenMs < palmWindowMs) Route.IGNORE
            else if (fingerDraws && !stylusSeen) Route.DRAW
            else Route.NAVIGATE
    }

    /** Keep the palm window alive while the pen hovers or moves. */
    fun penActivity(nowMs: Long) { lastPenMs = nowMs }
}

/** Pressure is only trusted when the hardware has reported something other than a constant. */
class PressureGate {
    private var first = Float.NaN
    var varies = false
        private set
    fun observe(p: Float) {
        if (first.isNaN()) first = p else if (kotlin.math.abs(p - first) > 0.02f) varies = true
    }
    /** Real pressure if proven, otherwise null (the renderer then uses constant width). */
    fun value(p: Float): Float? = if (varies) p else null
}
