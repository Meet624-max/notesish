package dev.notes.app.ink.live

/*
 * STATUS: WRITTEN BUT NOT COMPILED OR RUN. This container has no Android SDK and no network for
 * Gradle, so every androidx.ink call below follows the published 1.0.0 documentation and MUST be
 * verified on first compile (see docs/ANDROID_INK.md "Overloads to confirm").
 *
 * Design: Jetpack Ink's InProgressStrokesView owns the wet (in-progress) ink on a front-buffered
 * surface; our existing InkCanvasView keeps drawing dry (committed) ink. Strokes finished by the
 * view are converted to core Stroke elements and committed through PageEditor, which journals them.
 */

import android.content.Context
import android.view.MotionEvent
import android.view.View
import androidx.ink.authoring.InProgressStrokeId
import androidx.ink.authoring.InProgressStrokesView
import androidx.ink.brush.Brush
import androidx.ink.brush.StockBrushes
import androidx.input.motionprediction.MotionEventPredictor
import dev.notes.core.input.InputArbiter
import dev.notes.core.input.Pointer
import dev.notes.core.input.PressureGate
import dev.notes.core.input.Route

class LiveInkLayer(context: Context) : InProgressStrokesView(context) {

    interface Host {
        fun navigate(event: MotionEvent)      // finger pan / zoom
        fun brush(): Brush                    // current brush (colour, size)
        fun onStrokeFinished(stroke: androidx.ink.strokes.Stroke)
    }

    var host: Host? = null
    val arbiter = InputArbiter()
    private val pressure = PressureGate()
    private val predictor: MotionEventPredictor = MotionEventPredictor.newInstance(this)
    private val active = HashMap<Int, InProgressStrokeId>()   // pointerId -> stroke

    init {
        // Ask the system to deliver events without batching to the vsync boundary.
        requestUnbufferedDispatch(MotionEvent.SOURCE_STYLUS)
        addFinishedStrokesListener(object : androidx.ink.authoring.InProgressStrokesFinishedListener {
            override fun onStrokesFinished(strokes: Map<InProgressStrokeId, androidx.ink.strokes.Stroke>) {
                strokes.values.forEach { host?.onStrokeFinished(it) }
                removeFinishedStrokes(strokes.keys)   // hand off to the dry layer only after commit
            }
        })
    }

    private fun kind(e: MotionEvent, i: Int) = when (e.getToolType(i)) {
        MotionEvent.TOOL_TYPE_STYLUS -> Pointer.STYLUS
        MotionEvent.TOOL_TYPE_ERASER -> Pointer.ERASER
        MotionEvent.TOOL_TYPE_FINGER -> Pointer.FINGER
        MotionEvent.TOOL_TYPE_MOUSE -> Pointer.MOUSE
        else -> Pointer.UNKNOWN
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        predictor.record(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                when (arbiter.route(kind(e, i), e.eventTime, active.isNotEmpty())) {
                    Route.DRAW -> {
                        pressure.observe(e.getPressure(i))
                        val id = startStroke(e, e.getPointerId(i), host!!.brush())
                        active[e.getPointerId(i)] = id
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    Route.NAVIGATE -> host?.navigate(e)
                    Route.IGNORE -> Unit
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (active.isEmpty()) { host?.navigate(e); return true }
                arbiter.penActivity(e.eventTime)
                val predicted = predictor.predict()          // temporary, never stored
                for ((pid, id) in active) addToStroke(e, pid, id, predicted)
                predicted?.recycle()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val pid = e.getPointerId(e.actionIndex)
                active.remove(pid)?.let { finishStroke(e, pid, it) } ?: host?.navigate(e)
            }
            MotionEvent.ACTION_CANCEL -> {          // palm rejection by the system: discard, do not commit
                active.forEach { (pid, id) -> cancelStroke(id, e) }
                active.clear()
            }
        }
        return true
    }

    companion object {
        fun defaultBrush(argb: Int, sizePx: Float): Brush =
            Brush.createWithColorIntArgb(StockBrushes.pressurePenLatest, argb, sizePx, 0.1f)
    }
}
