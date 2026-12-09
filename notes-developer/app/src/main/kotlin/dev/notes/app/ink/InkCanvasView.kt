package dev.notes.app.ink

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.MotionEvent
import android.view.View
import dev.notes.core.edit.Commands
import dev.notes.core.edit.PageEditor
import dev.notes.core.geometry.Affine
import dev.notes.core.geometry.Geo
import dev.notes.core.ink.BrushCatalog
import dev.notes.core.ink.BrushKind
import dev.notes.core.ink.BrushSpec
import dev.notes.core.ink.Element
import dev.notes.core.ink.Eraser
import dev.notes.core.ink.EraserMode
import dev.notes.core.ink.ImageElement
import dev.notes.core.ink.RecognizedShape
import dev.notes.core.ink.ScribbleDetector
import dev.notes.core.ink.ShapeElement
import dev.notes.core.ink.ShapeGeometry
import dev.notes.core.ink.ShapeKind
import dev.notes.core.ink.ShapeRecognizer
import dev.notes.core.ink.Stroke
import dev.notes.core.ink.StrokeBuilder
import dev.notes.core.ink.StrokeGeometry
import dev.notes.core.ink.TextElement
import dev.notes.core.model.Page
import dev.notes.core.model.Templates
import java.util.Random
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import dev.notes.core.geometry.Rect as PageRect

enum class CanvasTool { PEN, ERASER, LASSO, SHAPE, TEXT, HAND }
enum class FingerMode { SCROLL, DRAW, IGNORE }
enum class PaperTheme(val paper: Int, val minorLine: Int, val majorLine: Int) {
    LIGHT(0xFFFBFAF7.toInt(), 0xFFDDE1E6.toInt(), 0xFFB9C1CC.toInt()),
    DARK(0xFF1A1F26.toInt(), 0xFF2B3440.toInt(), 0xFF3B4756.toInt()),
}

data class CanvasSettings(
    val fingerMode: FingerMode = FingerMode.SCROLL,
    val holdToShape: Boolean = true,
    /** Off by default: a fast "mmm" or "www" can look like a scribble and silently remove ink. */
    val scribbleToErase: Boolean = false,
    val edgeGuardDp: Float = 20f,
    val stylusButtonTool: CanvasTool = CanvasTool.ERASER,
    val paper: PaperTheme = PaperTheme.LIGHT,
)

/** What the hardware has actually shown us so far. Nothing here is assumed from the device model. */
data class StylusObservations(
    val stylusSeen: Boolean = false,
    val pressureVaries: Boolean = false,
    val tiltSeen: Boolean = false,
    val buttonSeen: Boolean = false,
)

class InputMetrics {
    private val samples = FloatArray(256)
    private var n = 0
    fun add(ms: Float) { samples[n++ % samples.size] = ms }
    fun count() = min(n, samples.size)

    /** Event timestamp to end of our onDraw. Excludes display scan-out, so it is a lower bound of true latency. */
    fun percentile(p: Float): Float {
        val c = count()
        if (c == 0) return 0f
        val s = samples.copyOf(c).also { it.sort() }
        return s[((c - 1) * p).toInt()]
    }
}

class InkCanvasView(context: Context) : View(context) {

    interface Listener {
        fun onHistoryChanged()
        fun onSelectionChanged(count: Int, allLocked: Boolean)
        fun onRequestText(pageX: Float, pageY: Float)
        fun onStylusObserved(obs: StylusObservations)
        fun onViewportChanged(scale: Float)
    }

    var listener: Listener? = null
    var tool: CanvasTool = CanvasTool.PEN
        set(v) { if (field != v) { field = v; if (v != CanvasTool.LASSO) clearSelection(); invalidate() } }
    var brush: BrushSpec = BrushSpec.default(BrushKind.FOUNTAIN)
    var shapeKind: ShapeKind = ShapeKind.RECT
    var eraserMode: EraserMode = EraserMode.STROKE
    var eraserSizeDp: Float = 14f
    var settings: CanvasSettings = CanvasSettings()
        set(v) { field = v; cacheValid = false; invalidate() }
    /** Performance mode: skips blur glow and grain shaders on weaker devices. */
    var lowPower: Boolean = false
        set(v) { field = v; cacheValid = false; invalidate() }
    var accentColor: Int = 0xFF83AFC8.toInt()
    var deskColor: Int = 0xFF101318.toInt()
    val metrics = InputMetrics()

    private val dp = resources.displayMetrics.density
    private val main = Handler(Looper.getMainLooper())

    // ------------------------------------------------------------------ page binding
    private var page: Page? = null
    private var editor: PageEditor? = null

    fun bind(page: Page, editor: PageEditor) {
        this.page = page
        this.editor = editor
        clearSelection()
        elementPaths.clear()
        editor.onChange = { dirty -> onPageChanged(dirty) }
        cacheValid = false
        fitPage()
    }

    fun unbind() {
        editor?.onChange = null
        page = null
        editor = null
        cacheValid = false
        invalidate()
    }

    // ------------------------------------------------------------------ viewport
    private var scale = 1f
    private var panX = 0f
    private var panY = 0f
    private val viewMatrix = Matrix()
    private val invMatrix = Matrix()

    private fun updateMatrices() {
        viewMatrix.reset()
        viewMatrix.postScale(scale, scale)
        viewMatrix.postTranslate(panX, panY)
        viewMatrix.invert(invMatrix)
    }

    private fun px(sx: Float) = (sx - panX) / scale
    private fun py(sy: Float) = (sy - panY) / scale

    fun fitPage() {
        val p = page ?: return
        if (width == 0 || height == 0) return
        if (p.infinite) {
            scale = 1f; panX = width / 2f; panY = height / 2f
        } else {
            val margin = 12f * dp
            scale = ((width - 2 * margin) / p.paper.width).coerceIn(MIN_SCALE, MAX_SCALE)
            panX = (width - p.paper.width * scale) / 2f
            panY = margin
        }
        viewportChanged(exact = true)
    }

    private fun viewportChanged(exact: Boolean) {
        updateMatrices()
        if (exact) cacheValid = false
        listener?.onViewportChanged(scale)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cache?.recycle()
        cache = null
        if (w > 0 && h > 0) {
            cache = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            cacheCanvas = Canvas(cache!!)
        }
        cacheValid = false
        if (oldw == 0) fitPage() else updateMatrices()
        // Keep the system back gesture from stealing strokes that start near the screen edges.
        if (Build.VERSION.SDK_INT >= 29) setSystemGestureExclusionRects(listOf(android.graphics.Rect(0, 0, w, h)))
    }

    // ------------------------------------------------------------------ rendering cache
    private var cache: Bitmap? = null
    private var cacheCanvas: Canvas? = null
    private var cacheValid = false
    private var cacheScale = 1f
    private var cachePanX = 0f
    private var cachePanY = 0f
    private val elementPaths = WeakHashMap<Element, Path>()
    private var hiddenIds: Set<Long> = emptySet()

    private val paperPaint = Paint()
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val shapePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val multiply = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)

    /** Procedural paper-tooth mask. ALPHA_8 bitmaps are tinted by the paint colour. Needs on-device visual tuning. */
    private val grainShader: BitmapShader by lazy {
        val size = 96
        val rnd = Random(42)
        val px = ByteArray(size * size) { (90 + rnd.nextInt(166)).toByte() }
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ALPHA_8)
        bmp.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(px))
        BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }

    private fun pathFor(e: Element): Path = elementPaths.getOrPut(e) {
        when (e) {
            is Stroke -> outlinePath(StrokeGeometry.outline(e))
            is ShapeElement -> shapePath(e)
            else -> Path()
        }
    }

    private fun outlinePath(o: FloatArray): Path {
        val p = Path()
        if (o.size >= 4) {
            p.moveTo(o[0], o[1])
            var i = 2
            while (i + 1 < o.size) { p.lineTo(o[i], o[i + 1]); i += 2 }
            p.close()
        }
        return p
    }

    private fun shapePath(s: ShapeElement): Path {
        val poly = ShapeGeometry.polyline(s)
        val p = Path()
        if (poly.size >= 4) {
            p.moveTo(poly[0], poly[1])
            var i = 2
            while (i + 1 < poly.size) { p.lineTo(poly[i], poly[i + 1]); i += 2 }
            if (s.kind.closed) p.close()
        }
        ShapeGeometry.arrowHead(s)?.let { h ->
            p.moveTo(h[0], h[1]); p.lineTo(h[2], h[3]); p.lineTo(h[4], h[5])
        }
        return p
    }

    private fun withAlpha(color: Int, opacity: Float): Int {
        val a = (Color.alpha(color) * opacity.coerceIn(0f, 1f)).toInt().coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (a shl 24)
    }

    /** Draws [e] in page coordinates; the canvas must already carry the page transform. */
    private fun drawElement(c: Canvas, e: Element, forPageScale: Float) {
        when (e) {
            is Stroke -> drawStroke(c, e, pathFor(e), forPageScale)
            is ShapeElement -> {
                if (e.fill != 0) {
                    fillPaint.shader = null; fillPaint.xfermode = null
                    fillPaint.color = withAlpha(e.fill, e.opacity)
                    c.drawPath(pathFor(e), fillPaint)
                }
                shapePaint.color = withAlpha(e.color, e.opacity)
                shapePaint.strokeWidth = e.width
                c.drawPath(pathFor(e), shapePaint)
            }
            is TextElement -> {
                val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = e.color; textSize = e.fontSize }
                val w = max(e.box.width, 1f).toInt()
                val layout = StaticLayout.Builder.obtain(e.text, 0, e.text.length, tp, w)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
                c.save()
                val m = e.at
                c.concat(Matrix().apply { setValues(floatArrayOf(m.a, m.c, m.tx, m.b, m.d, m.ty, 0f, 0f, 1f)) })
                c.translate(e.box.left, e.box.top)
                layout.draw(c)
                c.restore()
            }
            is ImageElement -> {
                // Phase 1 renders a placeholder only. Image decoding/caching lands with image insertion (Phase 2).
                val b = e.bounds
                fillPaint.shader = null; fillPaint.xfermode = null
                fillPaint.color = 0x22888888
                c.drawRect(b.left, b.top, b.right, b.bottom, fillPaint)
            }
        }
    }

    private fun drawStroke(c: Canvas, s: Stroke, path: Path, pageScale: Float) {
        val prof = BrushCatalog.profile(s.brush)
        val p = fillPaint
        p.shader = null
        p.maskFilter = null
        p.xfermode = null
        p.color = withAlpha(s.color, s.opacity)
        when {
            prof.multiplyBlend -> { p.xfermode = multiply; c.drawPath(path, p) }
            prof.glow && !lowPower -> {
                p.maskFilter = BlurMaskFilter(max(s.width * 1.2f * pageScale, 1f), BlurMaskFilter.Blur.NORMAL)
                p.color = withAlpha(s.color, s.opacity * 0.7f)
                c.drawPath(path, p)
                p.maskFilter = null
                p.color = withAlpha(blendToWhite(s.color, 0.55f), s.opacity)
                c.drawPath(path, p)
            }
            prof.textured && !lowPower -> { p.shader = grainShader; c.drawPath(path, p); p.shader = null }
            else -> c.drawPath(path, p)
        }
        p.xfermode = null
    }

    private fun blendToWhite(color: Int, t: Float): Int {
        fun ch(v: Int) = (v + (255 - v) * t).toInt().coerceIn(0, 255)
        return Color.argb(Color.alpha(color), ch(Color.red(color)), ch(Color.green(color)), ch(Color.blue(color)))
    }

    private fun pageScreenRect(p: Page): RectF = RectF(
        panX, panY, panX + p.paper.width * scale, panY + p.paper.height * scale,
    )

    /** Re-renders the cache inside [dirtyPage] (null = everything). */
    private fun renderRegion(dirtyPage: PageRect?) {
        val p = page ?: return
        val c = cacheCanvas ?: return
        val full = RectF(0f, 0f, width.toFloat(), height.toFloat())
        val region: RectF
        if (dirtyPage == null) {
            region = full
        } else {
            val tl = floatArrayOf(dirtyPage.left, dirtyPage.top)
            val br = floatArrayOf(dirtyPage.right, dirtyPage.bottom)
            viewMatrix.mapPoints(tl); viewMatrix.mapPoints(br)
            region = RectF(
                tl[0].coerceIn(-1e6f, 1e6f) - 2f, tl[1].coerceIn(-1e6f, 1e6f) - 2f,
                br[0].coerceIn(-1e6f, 1e6f) + 2f, br[1].coerceIn(-1e6f, 1e6f) + 2f,
            )
            if (!region.intersect(full)) return
        }
        val settingsPaper = settings.paper

        c.save()
        c.clipRect(region)
        c.drawColor(deskColor)

        val visibleLeft = px(region.left); val visibleTop = py(region.top)
        val visibleRight = px(region.right); val visibleBottom = py(region.bottom)

        if (p.infinite) {
            paperPaint.color = settingsPaper.paper
            c.drawRect(region, paperPaint)
        } else {
            val pr = pageScreenRect(p)
            paperPaint.color = 0x33000000
            c.drawRect(pr.left + 2f * dp, pr.top + 3f * dp, pr.right + 2f * dp, pr.bottom + 3f * dp, paperPaint)
            paperPaint.color = settingsPaper.paper
            c.drawRect(pr, paperPaint)
            c.clipRect(pr)
        }

        c.save()
        c.concat(viewMatrix)
        val bounded = !p.infinite
        val tl = if (bounded) Templates.lines(p.template, 0f, 0f, p.paper.width, p.paper.height, true)
        else Templates.lines(p.template, visibleLeft, visibleTop, visibleRight, visibleBottom, false)
        val hair = max(0.6f, 1f / scale)
        linePaint.color = settingsPaper.minorLine; linePaint.strokeWidth = hair
        if (tl.minor.isNotEmpty()) c.drawLines(tl.minor, linePaint)
        linePaint.color = settingsPaper.majorLine; linePaint.strokeWidth = hair * 1.3f
        if (tl.major.isNotEmpty()) c.drawLines(tl.major, linePaint)
        if (tl.dots.isNotEmpty()) {
            dotPaint.color = settingsPaper.majorLine; dotPaint.strokeWidth = max(1.6f, 1.8f / scale)
            c.drawPoints(tl.dots, dotPaint)
        }

        val area = dirtyPage ?: PageRect(visibleLeft, visibleTop, visibleRight, visibleBottom)
        for (e in p.elements) {
            if (e.id in hiddenIds) continue
            if (!e.bounds.intersects(area)) continue
            drawElement(c, e, scale)
        }
        c.restore()
        c.restore()
    }

    private fun ensureCache() {
        if (cacheValid) return
        renderRegion(null)
        cacheValid = true
        cacheScale = scale; cachePanX = panX; cachePanY = panY
    }

    private fun onPageChanged(dirty: PageRect) {
        listener?.onHistoryChanged()
        if (dirty.isEmpty) return
        // Selection may reference elements that no longer exist after undo/erase.
        page?.let { p -> if (selectedIds.removeAll { p[it] == null }) updateSelectionBounds() }
        if (!cacheValid || cacheScale != scale || cachePanX != panX || cachePanY != panY) {
            cacheValid = false
            invalidate()
            return
        }
        renderRegion(dirty)
        invalidate()
    }

    // ------------------------------------------------------------------ drawing the frame
    private val livePath = Path()
    private val livePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val overlayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * dp }
    private val overlayFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        ensureCache()
        val bmp = cache
        if (bmp != null) {
            if (cacheScale == scale && cachePanX == panX && cachePanY == panY) {
                canvas.drawBitmap(bmp, 0f, 0f, null)
            } else {
                // During pinch/pan the cached bitmap is drawn transformed; it is re-rendered crisply afterwards.
                val s = scale / cacheScale
                canvas.save()
                canvas.translate(panX - s * cachePanX, panY - s * cachePanY)
                canvas.scale(s, s)
                canvas.drawBitmap(bmp, 0f, 0f, null)
                canvas.restore()
            }
        }

        val p = page
        canvas.save()
        canvas.concat(viewMatrix)

        // Selected elements being dragged are hidden from the cache and drawn live with the preview transform.
        if (p != null && hiddenIds.isNotEmpty()) {
            canvas.save()
            canvas.concat(affineToMatrix(previewAffine))
            for (id in hiddenIds) p[id]?.let { drawElement(canvas, it, scale) }
            canvas.restore()
        }

        // Live stroke.
        val b = builder
        if (b != null && mode == Mode.PEN) {
            val held = heldShape
            if (held != null) {
                drawRecognised(canvas, held)
            } else if (b.count > 0) {
                val s = liveStrokeSnapshot(b)
                val o = StrokeGeometry.outline(s.brush, s.width, s.pressureSensitivity, s.tiltSensitivity, s.points, s.count)
                livePath.reset()
                if (o.size >= 4) {
                    livePath.moveTo(o[0], o[1])
                    var i = 2
                    while (i + 1 < o.size) { livePath.lineTo(o[i], o[i + 1]); i += 2 }
                    livePath.close()
                }
                val prof = BrushCatalog.profile(s.brush)
                livePaint.shader = if (prof.textured && !lowPower) grainShader else null
                livePaint.xfermode = if (prof.multiplyBlend) multiply else null
                livePaint.color = withAlpha(if (prof.glow) blendToWhite(s.color, 0.55f) else s.color, s.opacity)
                canvas.drawPath(livePath, livePaint)
                livePaint.shader = null; livePaint.xfermode = null
            }
        }

        if (mode == Mode.SHAPE) shapeDrag?.let { drawShapePreview(canvas, it) }
        canvas.restore()

        // Screen-space overlays.
        if (mode == Mode.LASSO && lassoPts.size >= 4) {
            val path = Path()
            path.moveTo(lassoPts[0] * scale + panX, lassoPts[1] * scale + panY)
            var i = 2
            while (i + 1 < lassoPts.size) { path.lineTo(lassoPts[i] * scale + panX, lassoPts[i + 1] * scale + panY); i += 2 }
            overlayPaint.color = accentColor
            overlayPaint.pathEffect = DashPathEffect(floatArrayOf(8f * dp, 6f * dp), 0f)
            canvas.drawPath(path, overlayPaint)
            overlayPaint.pathEffect = null
        }
        drawSelectionOverlay(canvas)
        if (mode == Mode.ERASE && lastScreenX >= 0f) {
            overlayPaint.color = 0xAAFFFFFF.toInt()
            canvas.drawCircle(lastScreenX, lastScreenY, eraserSizeDp * dp, overlayPaint)
        }

        if (lastMoveEventTime > 0L) {
            metrics.add((SystemClock.uptimeMillis() - lastMoveEventTime).toFloat())
            lastMoveEventTime = 0L
        }
    }

    private fun liveStrokeSnapshot(b: StrokeBuilder): Stroke {
        val pts = b.rawBuffer()
        return Stroke(0, brush.kind, brush.color, brush.width, brush.opacity, effectivePressureSensitivity(), brush.tiltSensitivity, pts)
            .let { st -> LiveStroke.of(st, b.count) }
    }

    private fun effectivePressureSensitivity(): Float = if (pressureAvailableForStroke) brush.pressureSensitivity else 0f

    private fun drawRecognised(c: Canvas, r: RecognizedShape) {
        val s = shapeFromRecognised(r, 0L)
        shapePaint.color = withAlpha(s.color, s.opacity)
        shapePaint.strokeWidth = s.width
        c.drawPath(shapePath(s), shapePaint)
    }

    private fun drawShapePreview(c: Canvas, d: FloatArray) {
        val s = shapeFromDrag(d[0], d[1], d[2], d[3], 0L) ?: return
        shapePaint.color = withAlpha(s.color, 0.8f)
        shapePaint.strokeWidth = s.width
        c.drawPath(shapePath(s), shapePaint)
    }

    private fun affineToMatrix(a: Affine) = Matrix().apply {
        setValues(floatArrayOf(a.a, a.c, a.tx, a.b, a.d, a.ty, 0f, 0f, 1f))
    }

    // ------------------------------------------------------------------ input state
    private enum class Mode { IDLE, PEN, ERASE, LASSO, SELECT_DRAG, SHAPE, TEXT_TAP, PAN, PINCH, IGNORED }

    private var mode = Mode.IDLE
    private var activePointerId = -1
    private var builder: StrokeBuilder? = null
    private var pressureAvailableForStroke = true
    private var strokeDownTime = 0L
    private var heldShape: RecognizedShape? = null
    private var holdRunnable: Runnable? = null
    private var lastScreenX = -1f
    private var lastScreenY = -1f
    private var holdAnchorX = 0f
    private var holdAnchorY = 0f
    private var lastMoveEventTime = 0L
    private var lastStylusEvent = 0L
    private var stylusDown = false
    private var obs = StylusObservations()
    private var stylusButtonActive = false
    private var effectiveTool = CanvasTool.PEN

    private val lassoPts = ArrayList<Float>()
    private var shapeDrag: FloatArray? = null
    private var downX = 0f
    private var downY = 0f
    private var moved = false
    private var lastPressureMin = 1f
    private var lastPressureMax = 0f

    // pan / pinch
    private var prevMidX = 0f
    private var prevMidY = 0f
    private var prevDist = 0f

    // selection
    private val selectedIds = LinkedHashSet<Long>()
    private var selBounds: PageRect? = null
    private var previewAffine = Affine.IDENTITY
    private enum class Handle { NONE, MOVE, SCALE, ROTATE }
    private var handle = Handle.NONE
    private var anchorX = 0f
    private var anchorY = 0f
    private var startAng = 0f
    private var clipboard: List<Element> = emptyList()

    private val palmThresholdPx get() = 30f * dp

    override fun onHoverEvent(ev: MotionEvent): Boolean {
        if (ev.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS) {
            lastStylusEvent = SystemClock.uptimeMillis()
            noteStylus(ev)
        }
        return super.onHoverEvent(ev)
    }

    private fun noteStylus(ev: MotionEvent) {
        var changed = false
        var o = obs
        if (!o.stylusSeen) { o = o.copy(stylusSeen = true); changed = true }
        if (!o.tiltSeen && ev.getAxisValue(MotionEvent.AXIS_TILT) > 0.01f) { o = o.copy(tiltSeen = true); changed = true }
        if (!o.buttonSeen && (ev.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0) { o = o.copy(buttonSeen = true); changed = true }
        if (changed) { obs = o; listener?.onStylusObserved(o) }
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val p = page ?: return false
        val now = SystemClock.uptimeMillis()
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                onFirstDown(ev, p, now)
            }
            MotionEvent.ACTION_POINTER_DOWN -> onSecondDown(ev, now)
            MotionEvent.ACTION_MOVE -> onMove(ev, p)
            MotionEvent.ACTION_POINTER_UP -> onPointerUp(ev)
            MotionEvent.ACTION_UP -> { onUp(ev, p, cancelled = false) }
            MotionEvent.ACTION_CANCEL -> onUp(ev, p, cancelled = true)
        }
        return true
    }

    private fun isFingerPalm(ev: MotionEvent, i: Int): Boolean = ev.getTouchMajor(i) > palmThresholdPx

    private fun inEdgeZone(x: Float, y: Float): Boolean {
        val g = settings.edgeGuardDp * dp
        return g > 0f && (x < g || y < g || x > width - g || y > height - g)
    }

    private fun onFirstDown(ev: MotionEvent, p: Page, now: Long) {
        mode = Mode.IDLE
        activePointerId = ev.getPointerId(0)
        val type = ev.getToolType(0)
        val x = ev.getX(0); val y = ev.getY(0)
        downX = x; downY = y; moved = false
        lastScreenX = x; lastScreenY = y
        heldShape = null
        val isStylus = type == MotionEvent.TOOL_TYPE_STYLUS || type == MotionEvent.TOOL_TYPE_ERASER
        if (isStylus) {
            lastStylusEvent = now
            stylusDown = true
            noteStylus(ev)
            stylusButtonActive = (ev.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0
            effectiveTool = when {
                type == MotionEvent.TOOL_TYPE_ERASER -> CanvasTool.ERASER
                stylusButtonActive -> settings.stylusButtonTool
                else -> tool
            }
            pressureAvailableForStroke = true
            beginTool(effectiveTool, x, y, ev, 0, p)
            return
        }

        // Finger (or mouse). Palm rejection first.
        val recentStylus = stylusDown || now - lastStylusEvent < PALM_WINDOW_MS
        if (type == MotionEvent.TOOL_TYPE_FINGER && (recentStylus || isFingerPalm(ev, 0) || inEdgeZone(x, y))) {
            mode = Mode.IGNORED
            return
        }
        pressureAvailableForStroke = false
        when (settings.fingerMode) {
            FingerMode.IGNORE -> mode = Mode.IGNORED
            FingerMode.SCROLL -> { mode = Mode.PAN; prevMidX = x; prevMidY = y }
            FingerMode.DRAW -> {
                effectiveTool = if (tool == CanvasTool.HAND) CanvasTool.HAND else tool
                if (effectiveTool == CanvasTool.HAND) { mode = Mode.PAN; prevMidX = x; prevMidY = y }
                else beginTool(effectiveTool, x, y, ev, 0, p)
            }
        }
    }

    private fun beginTool(t: CanvasTool, x: Float, y: Float, ev: MotionEvent, idx: Int, p: Page) {
        val gx = px(x); val gy = py(y)
        when (t) {
            CanvasTool.PEN -> {
                mode = Mode.PEN
                strokeDownTime = ev.eventTime
                lastPressureMin = 1f; lastPressureMax = 0f
                builder = StrokeBuilder(
                    brush, pressureAvailable = pressureAvailableForStroke,
                    minSpacing = 0.6f / scale,
                )
                addSamples(ev, idx)
                scheduleHold()
            }
            CanvasTool.ERASER -> {
                mode = Mode.ERASE
                editor?.beginGroup()
                eraseAt(gx, gy)
            }
            CanvasTool.LASSO -> beginLasso(gx, gy, x, y, p)
            CanvasTool.SHAPE -> { mode = Mode.SHAPE; shapeDrag = floatArrayOf(gx, gy, gx, gy) }
            CanvasTool.TEXT -> mode = Mode.TEXT_TAP
            CanvasTool.HAND -> { mode = Mode.PAN; prevMidX = x; prevMidY = y }
        }
        invalidate()
    }

    private fun onSecondDown(ev: MotionEvent, now: Long) {
        if (ev.pointerCount < 2) return
        val stylusInvolved = (0 until ev.pointerCount).any {
            ev.getToolType(it) == MotionEvent.TOOL_TYPE_STYLUS || ev.getToolType(it) == MotionEvent.TOOL_TYPE_ERASER
        }
        if (stylusInvolved || stylusDown || now - lastStylusEvent < PALM_WINDOW_MS) return
        if (mode == Mode.IGNORED && (isFingerPalm(ev, 0) || isFingerPalm(ev, 1))) return
        // A second finger always means zoom/pan; abandon any finger-drawn stroke without committing it.
        if (mode == Mode.PEN || mode == Mode.ERASE || mode == Mode.SHAPE || mode == Mode.LASSO) cancelCurrent()
        mode = Mode.PINCH
        prevMidX = (ev.getX(0) + ev.getX(1)) / 2f
        prevMidY = (ev.getY(0) + ev.getY(1)) / 2f
        prevDist = max(hypot(ev.getX(0) - ev.getX(1), ev.getY(0) - ev.getY(1)), 1f)
    }

    private fun onMove(ev: MotionEvent, p: Page) {
        val pi = ev.findPointerIndex(activePointerId)
        when (mode) {
            Mode.PINCH -> if (ev.pointerCount >= 2) {
                val mx = (ev.getX(0) + ev.getX(1)) / 2f
                val my = (ev.getY(0) + ev.getY(1)) / 2f
                val d = max(hypot(ev.getX(0) - ev.getX(1), ev.getY(0) - ev.getY(1)), 1f)
                val newScale = (scale * d / prevDist).coerceIn(MIN_SCALE, MAX_SCALE)
                val pagePtX = (prevMidX - panX) / scale
                val pagePtY = (prevMidY - panY) / scale
                scale = newScale
                panX = mx - pagePtX * scale
                panY = my - pagePtY * scale
                prevMidX = mx; prevMidY = my; prevDist = d
                clampPan()
                viewportChanged(exact = false)
            }
            Mode.PAN -> if (pi >= 0) {
                panX += ev.getX(pi) - prevMidX
                panY += ev.getY(pi) - prevMidY
                prevMidX = ev.getX(pi); prevMidY = ev.getY(pi)
                clampPan()
                viewportChanged(exact = false)
            }
            Mode.PEN -> if (pi >= 0) {
                noteMove(ev, pi)
                addSamples(ev, pi)
                lastScreenX = ev.getX(pi); lastScreenY = ev.getY(pi)
                // Re-arm the hold timer only when the pen really travelled; hand tremor must not reset it.
                if (heldShape == null && hypot(lastScreenX - holdAnchorX, lastScreenY - holdAnchorY) > HOLD_SLOP_DP * dp) scheduleHold()
                invalidateLive()
            }
            Mode.ERASE -> if (pi >= 0) {
                noteMove(ev, pi)
                for (h in 0 until ev.historySize) eraseAt(px(ev.getHistoricalX(pi, h)), py(ev.getHistoricalY(pi, h)))
                eraseAt(px(ev.getX(pi)), py(ev.getY(pi)))
                lastScreenX = ev.getX(pi); lastScreenY = ev.getY(pi)
                invalidate()
            }
            Mode.LASSO -> if (pi >= 0) {
                noteMove(ev, pi)
                for (h in 0 until ev.historySize) { lassoPts.add(px(ev.getHistoricalX(pi, h))); lassoPts.add(py(ev.getHistoricalY(pi, h))) }
                lassoPts.add(px(ev.getX(pi))); lassoPts.add(py(ev.getY(pi)))
                invalidate()
            }
            Mode.SELECT_DRAG -> if (pi >= 0) {
                noteMove(ev, pi)
                updateSelectDrag(px(ev.getX(pi)), py(ev.getY(pi)))
                invalidate()
            }
            Mode.SHAPE -> if (pi >= 0) {
                noteMove(ev, pi)
                shapeDrag?.let { it[2] = px(ev.getX(pi)); it[3] = py(ev.getY(pi)) }
                invalidate()
            }
            Mode.TEXT_TAP -> if (pi >= 0) noteMove(ev, pi)
            else -> Unit
        }
    }

    private fun noteMove(ev: MotionEvent, pi: Int) {
        if (hypot(ev.getX(pi) - downX, ev.getY(pi) - downY) > TAP_SLOP_DP * dp) moved = true
        lastMoveEventTime = ev.eventTime
        val type = ev.getToolType(pi)
        if (type == MotionEvent.TOOL_TYPE_STYLUS) {
            noteStylus(ev)
            val pr = ev.getPressure(pi)
            lastPressureMin = min(lastPressureMin, pr); lastPressureMax = max(lastPressureMax, pr)
            if (!obs.pressureVaries && lastPressureMax - lastPressureMin > 0.05f) {
                obs = obs.copy(pressureVaries = true); listener?.onStylusObserved(obs)
            }
        }
    }

    private fun onPointerUp(ev: MotionEvent) {
        if (mode == Mode.PINCH) {
            val up = ev.actionIndex
            val remain = if (up == 0) 1 else 0
            if (ev.pointerCount > 2) return
            // Continue as a single-finger pan from the remaining pointer.
            activePointerId = ev.getPointerId(remain)
            prevMidX = ev.getX(remain); prevMidY = ev.getY(remain)
            mode = Mode.PAN
            cacheValid = false
            invalidate()
        }
    }

    private fun onUp(ev: MotionEvent, p: Page, cancelled: Boolean) {
        val canceledFlag = cancelled || (ev.flags and FLAG_CANCELED) != 0
        main.removeCallbacks(holdRunnable ?: Runnable { })
        stylusDown = false
        if (ev.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS) lastStylusEvent = SystemClock.uptimeMillis()
        val pi = ev.findPointerIndex(activePointerId).let { if (it < 0) 0 else it }
        when (mode) {
            Mode.PEN -> if (canceledFlag) cancelCurrent() else commitStroke(ev, pi, p)
            Mode.ERASE -> { editor?.endGroup("Erase"); lastScreenX = -1f }
            Mode.LASSO -> if (!canceledFlag) finishLasso(p) else lassoPts.clear()
            Mode.SELECT_DRAG -> finishSelectDrag(canceledFlag)
            Mode.SHAPE -> {
                val d = shapeDrag
                if (!canceledFlag && d != null) {
                    d[2] = px(ev.getX(pi)); d[3] = py(ev.getY(pi))
                    shapeFromDrag(d[0], d[1], d[2], d[3], p.allocateId())?.let { editor?.execute(Commands.add(listOf(it))) }
                }
                shapeDrag = null
            }
            Mode.TEXT_TAP -> if (!canceledFlag && !moved) listener?.onRequestText(px(downX), py(downY))
            Mode.PAN, Mode.PINCH -> { cacheValid = false }
            else -> Unit
        }
        mode = Mode.IDLE
        activePointerId = -1
        builder = null
        heldShape = null
        lassoPts.clear()
        invalidate()
    }

    private fun cancelCurrent() {
        main.removeCallbacks(holdRunnable ?: Runnable { })
        if (mode == Mode.ERASE) editor?.endGroup("Erase")
        builder = null; shapeDrag = null; heldShape = null; lassoPts.clear()
        if (mode == Mode.SELECT_DRAG) finishSelectDrag(true)
        mode = Mode.IDLE
        invalidate()
    }

    private fun clampPan() {
        val p = page ?: return
        if (p.infinite) return
        val keep = 80f * dp
        val pw = p.paper.width * scale
        val ph = p.paper.height * scale
        panX = panX.coerceIn(keep - pw, width - keep)
        panY = panY.coerceIn(keep - ph, height - keep)
    }

    // ------------------------------------------------------------------ pen
    private fun addSamples(ev: MotionEvent, pi: Int) {
        val b = builder ?: return
        val base = strokeDownTime
        for (h in 0 until ev.historySize) {
            b.add(
                px(ev.getHistoricalX(pi, h)), py(ev.getHistoricalY(pi, h)),
                ev.getHistoricalPressure(pi, h),
                ev.getHistoricalAxisValue(MotionEvent.AXIS_TILT, pi, h),
                ev.getHistoricalEventTime(h) - base,
            )
        }
        b.add(px(ev.getX(pi)), py(ev.getY(pi)), ev.getPressure(pi), ev.getAxisValue(MotionEvent.AXIS_TILT, pi), ev.eventTime - base)
    }

    private fun invalidateLive() {
        val b = builder ?: return
        // Dirty rectangle: the last few stored points plus the pen width.
        val n = b.count
        if (n == 0) return
        val buf = b.rawBuffer()
        var l = Float.MAX_VALUE; var t = Float.MAX_VALUE; var r = -Float.MAX_VALUE; var bt = -Float.MAX_VALUE
        for (i in max(0, n - 6) until n) {
            val sx = buf[i * Stroke.STRIDE] * scale + panX
            val sy = buf[i * Stroke.STRIDE + 1] * scale + panY
            l = min(l, sx); r = max(r, sx); t = min(t, sy); bt = max(bt, sy)
        }
        val pad = brush.width * scale * 1.5f + 6f * dp
        invalidate((l - pad).toInt(), (t - pad).toInt(), (r + pad).toInt() + 1, (bt + pad).toInt() + 1)
    }

    private fun scheduleHold() {
        holdAnchorX = lastScreenX; holdAnchorY = lastScreenY
        main.removeCallbacks(holdRunnable ?: Runnable { })
        if (!settings.holdToShape || brush.kind == BrushKind.HIGHLIGHTER || mode != Mode.PEN) return
        val r = Runnable {
            val b = builder ?: return@Runnable
            if (mode != Mode.PEN || b.count < 8) return@Runnable
            val buf = b.rawBuffer()
            val xy = FloatArray(b.count * 2) { if (it % 2 == 0) buf[(it / 2) * Stroke.STRIDE] else buf[(it / 2) * Stroke.STRIDE + 1] }
            heldShape = ShapeRecognizer.recognize(xy)
            if (heldShape != null) performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
            invalidate()
        }
        holdRunnable = r
        main.postDelayed(r, HOLD_MS)
    }

    private fun commitStroke(ev: MotionEvent, pi: Int, p: Page) {
        val b = builder ?: return
        addSamples(ev, pi)
        val pts = b.finish()
        val ed = editor ?: return
        val held = heldShape
        if (held != null) {
            ed.execute(Commands.add(listOf(shapeFromRecognised(held, p.allocateId()))))
            return
        }
        if (settings.scribbleToErase && tool == CanvasTool.PEN) {
            val xy = FloatArray(pts.size / Stroke.STRIDE * 2) { if (it % 2 == 0) pts[(it / 2) * Stroke.STRIDE] else pts[(it / 2) * Stroke.STRIDE + 1] }
            if (ScribbleDetector.isScribble(xy)) {
                scribbleErase(xy, p)
                return
            }
        }
        val ps = if (pressureAvailableForStroke) brush.pressureSensitivity else 0f
        val s = Stroke(p.allocateId(), brush.kind, brush.color, brush.width, brush.opacity, ps, brush.tiltSensitivity, pts)
        ed.execute(Commands.add(listOf(s)))
    }

    private fun scribbleErase(xy: FloatArray, p: Page) {
        val ed = editor ?: return
        val r = 6f
        val victims = LinkedHashSet<Long>()
        var i = 0
        while (i + 1 < xy.size) {
            for (e in p.elementsIn(PageRect(xy[i] - r, xy[i + 1] - r, xy[i] + r, xy[i + 1] + r))) {
                if (e is Stroke && !e.locked && Eraser.hits(e, xy[i], xy[i + 1], r)) victims.add(e.id)
            }
            i += 6
        }
        ed.execute(Commands.remove(p, victims))
    }

    // ------------------------------------------------------------------ eraser
    private fun eraseAt(gx: Float, gy: Float) {
        val p = page ?: return
        val ed = editor ?: return
        val r = eraserSizeDp * dp / scale
        val area = PageRect(gx - r - 1f, gy - r - 1f, gx + r + 1f, gy + r + 1f)
        for (e in p.elementsIn(area)) {
            if (e.locked) continue
            when (eraserMode) {
                EraserMode.STROKE -> if ((e is Stroke || e is ShapeElement) && Eraser.hits(e, gx, gy, r)) ed.execute(Commands.remove(p, listOf(e.id)))
                EraserMode.OBJECT -> if (Eraser.hits(e, gx, gy, r)) ed.execute(Commands.remove(p, listOf(e.id)))
                EraserMode.PRECISION -> when (e) {
                    is Stroke -> Eraser.precisionErase(e, gx, gy, r) { p.allocateId() }?.let { pieces ->
                        ed.execute(Commands.replace(p, listOf(e.id), pieces, "Erase"))
                    }
                    is ShapeElement -> if (Eraser.hits(e, gx, gy, r)) ed.execute(Commands.remove(p, listOf(e.id)))
                    else -> Unit
                }
            }
        }
    }

    // ------------------------------------------------------------------ shapes
    private fun shapeFromRecognised(r: RecognizedShape, id: Long) =
        ShapeElement(id, r.kind, r.pts, brush.color, brush.width, brush.opacity)

    private fun shapeFromDrag(x1: Float, y1: Float, x2: Float, y2: Float, id: Long): ShapeElement? {
        if (hypot(x2 - x1, y2 - y1) < 4f) return null
        val pts = when (shapeKind) {
            ShapeKind.LINE, ShapeKind.ARROW -> floatArrayOf(x1, y1, x2, y2)
            ShapeKind.RECT -> floatArrayOf(x1, y1, x2, y1, x2, y2, x1, y2)
            ShapeKind.ELLIPSE -> {
                val cx = (x1 + x2) / 2f; val cy = (y1 + y2) / 2f
                floatArrayOf(cx, cy, cx + abs(x2 - x1) / 2f, cy, cx, cy + abs(y2 - y1) / 2f)
            }
            ShapeKind.TRIANGLE -> floatArrayOf((x1 + x2) / 2f, y1, x2, y2, x1, y2)
            else -> return null
        }
        return ShapeElement(id, shapeKind, pts, brush.color, brush.width, brush.opacity)
    }

    // ------------------------------------------------------------------ lasso & selection
    private fun beginLasso(gx: Float, gy: Float, sx: Float, sy: Float, p: Page) {
        if (selectedIds.isNotEmpty()) {
            val h = hitHandle(sx, sy)
            if (h != Handle.NONE) { beginSelectDrag(h, gx, gy); return }
        }
        mode = Mode.LASSO
        lassoPts.clear()
        lassoPts.add(gx); lassoPts.add(gy)
    }

    private fun selectionScreenRect(): RectF? {
        val b = selBounds ?: return null
        return RectF(b.left * scale + panX, b.top * scale + panY, b.right * scale + panX, b.bottom * scale + panY)
    }

    private fun hitHandle(sx: Float, sy: Float): Handle {
        val r = selectionScreenRect() ?: return Handle.NONE
        val reach = 22f * dp
        val rot = floatArrayOf((r.left + r.right) / 2f, r.top - 28f * dp)
        if (hypot(sx - rot[0], sy - rot[1]) <= reach) return Handle.ROTATE
        val corners = arrayOf(
            floatArrayOf(r.left, r.top, r.right, r.bottom), floatArrayOf(r.right, r.top, r.left, r.bottom),
            floatArrayOf(r.right, r.bottom, r.left, r.top), floatArrayOf(r.left, r.bottom, r.right, r.top),
        )
        for (c in corners) if (hypot(sx - c[0], sy - c[1]) <= reach) {
            anchorX = px(c[2]); anchorY = py(c[3])
            return Handle.SCALE
        }
        return if (r.contains(sx, sy)) Handle.MOVE else Handle.NONE
    }

    private fun beginSelectDrag(h: Handle, gx: Float, gy: Float) {
        val p = page ?: return
        if (selectedIds.any { p[it]?.locked == true }) {
            // Locked content cannot be transformed; treat the touch as a tap on empty space.
            mode = Mode.LASSO; lassoPts.clear(); lassoPts.add(gx); lassoPts.add(gy); return
        }
        handle = h
        mode = Mode.SELECT_DRAG
        downGX = gx; downGY = gy
        val b = selBounds!!
        if (h == Handle.ROTATE) {
            anchorX = b.centerX; anchorY = b.centerY
            startAng = atan2(gy - anchorY, gx - anchorX)
        }
        hiddenIds = LinkedHashSet(selectedIds)
        previewAffine = Affine.IDENTITY
        cacheValid = false
    }

    private var downGX = 0f
    private var downGY = 0f

    private fun updateSelectDrag(gx: Float, gy: Float) {
        previewAffine = when (handle) {
            Handle.MOVE -> Affine.translate(gx - downGX, gy - downGY)
            Handle.SCALE -> {
                val d0 = max(hypot(downGX - anchorX, downGY - anchorY), 1f)
                val s = (hypot(gx - anchorX, gy - anchorY) / d0).coerceIn(0.1f, 10f)
                Affine.scale(s, s, anchorX, anchorY)
            }
            Handle.ROTATE -> Affine.rotate(atan2(gy - anchorY, gx - anchorX) - startAng, anchorX, anchorY)
            Handle.NONE -> Affine.IDENTITY
        }
    }

    private fun finishSelectDrag(cancelled: Boolean) {
        val p = page
        val t = previewAffine
        hiddenIds = emptySet()
        previewAffine = Affine.IDENTITY
        handle = Handle.NONE
        cacheValid = false
        if (!cancelled && p != null && t != Affine.IDENTITY) {
            editor?.execute(Commands.transform(p, selectedIds.toList(), t, "Transform"))
            updateSelectionBounds()
        }
        invalidate()
    }

    private fun finishLasso(p: Page) {
        if (!moved && lassoPts.size <= 4) {
            // Tap: select the topmost element under the finger, or clear.
            val gx = px(downX); val gy = py(downY)
            val r = 10f * dp / scale
            val hit = p.elements.lastOrNull { Eraser.hits(it, gx, gy, r) }
            selectedIds.clear()
            if (hit != null) selectedIds.add(hit.id)
            updateSelectionBounds()
            return
        }
        val poly = lassoPts.toFloatArray()
        if (poly.size < 6) return
        val picked = LinkedHashSet<Long>()
        val area = PageRect.of(poly)
        for (e in p.elementsIn(area)) {
            val inside = when (e) {
                is Stroke -> {
                    var cnt = 0
                    for (i in 0 until e.count) if (Geo.pointInPolygon(e.x(i), e.y(i), poly)) cnt++
                    cnt * 2 >= e.count
                }
                else -> Geo.pointInPolygon(e.bounds.centerX, e.bounds.centerY, poly)
            }
            if (inside) picked.add(e.id)
        }
        selectedIds.clear(); selectedIds.addAll(picked)
        updateSelectionBounds()
    }

    private fun updateSelectionBounds() {
        val p = page
        if (p == null || selectedIds.isEmpty()) {
            selBounds = null
        } else {
            var r = PageRect.EMPTY
            for (id in selectedIds) p[id]?.let { r = r.union(it.bounds) }
            selBounds = if (r.isEmpty) null else r
        }
        val allLocked = p != null && selectedIds.isNotEmpty() && selectedIds.all { p[it]?.locked == true }
        listener?.onSelectionChanged(selectedIds.size, allLocked)
        invalidate()
    }

    private fun drawSelectionOverlay(c: Canvas) {
        val r = selectionScreenRect() ?: return
        if (mode == Mode.SELECT_DRAG) {
            val b = selBounds!!
            val m = affineToMatrix(previewAffine)
            val rf = RectF(b.left, b.top, b.right, b.bottom)
            val pts = floatArrayOf(rf.left, rf.top, rf.right, rf.top, rf.right, rf.bottom, rf.left, rf.bottom)
            m.mapPoints(pts)
            viewMatrix.mapPoints(pts)
            val path = Path().apply {
                moveTo(pts[0], pts[1]); lineTo(pts[2], pts[3]); lineTo(pts[4], pts[5]); lineTo(pts[6], pts[7]); close()
            }
            overlayPaint.color = accentColor
            c.drawPath(path, overlayPaint)
            return
        }
        overlayPaint.color = accentColor
        overlayPaint.pathEffect = DashPathEffect(floatArrayOf(8f * dp, 5f * dp), 0f)
        c.drawRect(r, overlayPaint)
        overlayPaint.pathEffect = null
        overlayFill.color = accentColor
        val rad = 5f * dp
        for ((x, y) in listOf(r.left to r.top, r.right to r.top, r.right to r.bottom, r.left to r.bottom)) c.drawCircle(x, y, rad, overlayFill)
        val rx = (r.left + r.right) / 2f
        c.drawLine(rx, r.top, rx, r.top - 28f * dp, overlayPaint)
        c.drawCircle(rx, r.top - 28f * dp, rad, overlayFill)
    }

    // ------------------------------------------------------------------ selection actions (called by the UI)
    fun clearSelection() {
        if (selectedIds.isEmpty() && selBounds == null) return
        selectedIds.clear(); updateSelectionBounds()
    }

    fun hasSelection() = selectedIds.isNotEmpty()

    fun deleteSelection() {
        val p = page ?: return
        editor?.execute(Commands.remove(p, selectedIds.toList()))
        selectedIds.clear(); updateSelectionBounds()
    }

    fun duplicateSelection() {
        val p = page ?: return
        val ids = selectedIds.toList()
        val ed = editor ?: return
        val before = p.nextId
        ed.execute(Commands.duplicate(p, ids, 16f, 16f))
        selectedIds.clear()
        p.elements.filter { it.id >= before }.forEach { selectedIds.add(it.id) }
        updateSelectionBounds()
    }

    fun setSelectionLocked(locked: Boolean) {
        val p = page ?: return
        editor?.execute(Commands.setLocked(p, selectedIds.toList(), locked))
        updateSelectionBounds()
    }

    fun copySelection() {
        val p = page ?: return
        clipboard = selectedIds.mapNotNull { p[it] }
    }

    fun canPaste() = clipboard.isNotEmpty()

    fun paste() {
        val p = page ?: return
        if (clipboard.isEmpty()) return
        val copies = clipboard.map { it.withId(p.allocateId()).withLocked(false).transformed(Affine.translate(20f, 20f)) }
        editor?.execute(Commands.add(copies))
        selectedIds.clear(); copies.forEach { selectedIds.add(it.id) }
        updateSelectionBounds()
    }

    fun recolorSelection(color: Int) {
        val p = page ?: return
        val olds = selectedIds.mapNotNull { p[it] }.filter { !it.locked }
        val news = olds.map { e ->
            when (e) {
                is Stroke -> Stroke(e.id, e.brush, color, e.width, e.opacity, e.pressureSensitivity, e.tiltSensitivity, e.points, e.locked)
                is ShapeElement -> ShapeElement(e.id, e.kind, e.pts, color, e.width, e.opacity, e.fill, e.locked)
                is TextElement -> TextElement(e.id, e.text, e.fontSize, color, e.box, e.at, e.locked)
                else -> e
            }
        }
        editor?.execute(Commands.replace(p, olds.map { it.id }, news, "Colour"))
        updateSelectionBounds()
    }

    fun addText(text: String, pageX: Float, pageY: Float, color: Int) {
        val p = page ?: return
        if (text.isBlank()) return
        val width = 260f
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 18f }
        val h = StaticLayout.Builder.obtain(text, 0, text.length, tp, width.toInt()).build().height.toFloat()
        editor?.execute(Commands.add(listOf(TextElement(p.allocateId(), text, 18f, color, PageRect(pageX, pageY, pageX + width, pageY + h)))))
    }

    // ------------------------------------------------------------------ lifecycle
    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        main.removeCallbacksAndMessages(null)
        cache?.recycle(); cache = null; cacheCanvas = null
    }

    companion object {
        const val MIN_SCALE = 0.25f
        const val MAX_SCALE = 8f
        private const val PALM_WINDOW_MS = 450L
        private const val HOLD_MS = 650L
        private const val TAP_SLOP_DP = 6f
        private const val HOLD_SLOP_DP = 4f
        /** MotionEvent.FLAG_CANCELED (API 33); the constant is inlined so minSdk 26 still compiles. */
        private const val FLAG_CANCELED = 0x20
    }
}

/** Wraps a raw builder buffer as a Stroke that only exposes its first [n] samples. */
private object LiveStroke {
    fun of(s: Stroke, n: Int): Stroke =
        Stroke(s.id, s.brush, s.color, s.width, s.opacity, s.pressureSensitivity, s.tiltSensitivity, s.points.copyOf(n * Stroke.STRIDE))
}
