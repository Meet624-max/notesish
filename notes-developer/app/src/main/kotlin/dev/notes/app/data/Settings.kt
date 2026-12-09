package dev.notes.app.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.notes.app.ink.CanvasSettings
import dev.notes.app.ink.CanvasTool
import dev.notes.app.ink.FingerMode
import dev.notes.app.ink.PaperTheme
import dev.notes.core.ink.BrushKind
import dev.notes.core.ink.BrushSpec
import dev.notes.core.ink.BrushSpecCodec
import dev.notes.core.library.SortKey
import dev.notes.core.library.SortSpec

enum class Appearance { SYSTEM, LIGHT, DARK }
enum class ToolbarDock { FLOAT, TOP, BOTTOM, LEFT, RIGHT }

private inline fun <reified E : Enum<E>> enumOf(name: String?, default: E): E =
    enumValues<E>().firstOrNull { it.name == name } ?: default

/** User preferences. Every property is Compose state and is written through to SharedPreferences. */
class Settings(context: Context) {
    private val sp = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private fun putS(k: String, v: String) = sp.edit().putString(k, v).apply()
    private fun putB(k: String, v: Boolean) = sp.edit().putBoolean(k, v).apply()
    private fun putF(k: String, v: Float) = sp.edit().putFloat(k, v).apply()

    private val _appearance = mutableStateOf(enumOf(sp.getString("appearance", null), Appearance.SYSTEM))
    var appearance: Appearance get() = _appearance.value
        set(v) { _appearance.value = v; putS("appearance", v.name) }

    private val _paper = mutableStateOf(enumOf(sp.getString("paper", null), PaperTheme.LIGHT))
    var paper: PaperTheme get() = _paper.value
        set(v) { _paper.value = v; putS("paper", v.name) }

    private val _finger = mutableStateOf(enumOf(sp.getString("finger", null), FingerMode.SCROLL))
    var fingerMode: FingerMode get() = _finger.value
        set(v) { _finger.value = v; putS("finger", v.name) }

    private val _hold = mutableStateOf(sp.getBoolean("holdShape", true))
    var holdToShape: Boolean get() = _hold.value
        set(v) { _hold.value = v; putB("holdShape", v) }

    private val _scribble = mutableStateOf(sp.getBoolean("scribble", false))
    var scribbleToErase: Boolean get() = _scribble.value
        set(v) { _scribble.value = v; putB("scribble", v) }

    private val _edge = mutableStateOf(sp.getFloat("edgeGuard", 20f))
    var edgeGuardDp: Float get() = _edge.value
        set(v) { _edge.value = v; putF("edgeGuard", v) }

    private val _button = mutableStateOf(enumOf(sp.getString("stylusButton", null), CanvasTool.ERASER))
    var stylusButtonTool: CanvasTool get() = _button.value
        set(v) { _button.value = v; putS("stylusButton", v.name) }

    private val _left = mutableStateOf(sp.getBoolean("leftHanded", false))
    var leftHanded: Boolean get() = _left.value
        set(v) { _left.value = v; putB("leftHanded", v) }

    private val _dock = mutableStateOf(enumOf(sp.getString("dock", null), ToolbarDock.BOTTOM))
    var toolbarDock: ToolbarDock get() = _dock.value
        set(v) { _dock.value = v; putS("dock", v.name) }

    private val _tbx = mutableStateOf(sp.getFloat("tbX", 0.5f))
    private val _tby = mutableStateOf(sp.getFloat("tbY", 0.5f))
    /** Floating position as fractions of the canvas area, so it survives rotation and different screens. */
    var toolbarFracX: Float get() = _tbx.value
        set(v) { _tbx.value = v; putF("tbX", v) }
    var toolbarFracY: Float get() = _tby.value
        set(v) { _tby.value = v; putF("tbY", v) }

    private val _collapsed = mutableStateOf(sp.getBoolean("tbCollapsed", false))
    var toolbarCollapsed: Boolean get() = _collapsed.value
        set(v) { _collapsed.value = v; putB("tbCollapsed", v) }

    private val _toolOrder = mutableStateOf(sp.getString("toolOrder", null) ?: "PEN,ERASER,LASSO,SHAPE,TEXT,HAND")
    /** User-customised order of tools in the toolbar (comma separated CanvasTool names). */
    var toolOrder: List<CanvasTool> get() = _toolOrder.value.split(',').mapNotNull { n -> CanvasTool.entries.firstOrNull { it.name == n } }
            .let { l -> l + CanvasTool.entries.filter { it !in l } }
        set(v) { _toolOrder.value = v.joinToString(",") { it.name }; putS("toolOrder", _toolOrder.value) }

    private val _grid = mutableStateOf(sp.getBoolean("gridView", true))
    var gridView: Boolean get() = _grid.value
        set(v) { _grid.value = v; putB("gridView", v) }

    private val _sortKey = mutableStateOf(enumOf(sp.getString("sortKey", null), SortKey.MODIFIED))
    private val _sortAsc = mutableStateOf(sp.getBoolean("sortAsc", false))
    var sort: SortSpec get() = SortSpec(_sortKey.value, _sortAsc.value)
        set(v) { _sortKey.value = v.key; _sortAsc.value = v.ascending; putS("sortKey", v.key.name); putB("sortAsc", v.ascending) }

    private val _perf = mutableStateOf(sp.getBoolean("perfMode", false))
    var performanceMode: Boolean get() = _perf.value
        set(v) { _perf.value = v; putB("perfMode", v) }

    private val _metrics = mutableStateOf(sp.getBoolean("showMetrics", false))
    var showMetrics: Boolean get() = _metrics.value
        set(v) { _metrics.value = v; putB("showMetrics", v) }

    // ---- AI (the key itself lives in SecureKeyStore, never here)
    private val _model = mutableStateOf(sp.getString("aiModel", null) ?: "claude-sonnet-5-5")
    var aiModel: String get() = _model.value
        set(v) { _model.value = v.trim(); putS("aiModel", v.trim()) }

    private val _baseUrl = mutableStateOf(sp.getString("aiBaseUrl", null) ?: "https://api.anthropic.com")
    var aiBaseUrl: String get() = _baseUrl.value
        set(v) { _baseUrl.value = v.trim(); putS("aiBaseUrl", v.trim()) }

    private val _priceIn = mutableStateOf(sp.getString("priceIn", "") ?: "")
    private val _priceOut = mutableStateOf(sp.getString("priceOut", "") ?: "")
    /** USD per million tokens, entered by the user from their provider's price list. Empty = unknown. */
    var priceInput: String get() = _priceIn.value
        set(v) { _priceIn.value = v; putS("priceIn", v) }
    var priceOutput: String get() = _priceOut.value
        set(v) { _priceOut.value = v; putS("priceOut", v) }

    // ---- brushes
    fun loadBrush(kind: BrushKind): BrushSpec =
        sp.getString("brush.${kind.id}", null)?.let { BrushSpecCodec.decode(it) } ?: BrushSpec.default(kind)

    fun saveBrush(spec: BrushSpec) = putS("brush.${spec.kind.id}", BrushSpecCodec.encode(spec))

    var lastBrushKind: BrushKind get() = BrushKind.fromId(sp.getInt("lastBrush", BrushKind.FOUNTAIN.id))
        set(v) { sp.edit().putInt("lastBrush", v.id).apply() }

    fun loadPresets(): List<BrushSpec?> = List(PRESET_SLOTS) { i -> sp.getString("preset.$i", null)?.let { BrushSpecCodec.decode(it) } }

    fun savePreset(slot: Int, spec: BrushSpec?) {
        if (slot !in 0 until PRESET_SLOTS) return
        if (spec == null) sp.edit().remove("preset.$slot").apply() else putS("preset.$slot", BrushSpecCodec.encode(spec))
    }

    fun loadCustomColors(): List<Int> =
        (sp.getString("customColors", "") ?: "").split(',').mapNotNull { it.toLongOrNull()?.toInt() }

    fun saveCustomColors(colors: List<Int>) = putS("customColors", colors.takeLast(24).joinToString(",") { (it.toLong() and 0xFFFFFFFFL).toString() })

    fun canvasSettings() = CanvasSettings(
        fingerMode = fingerMode, holdToShape = holdToShape, scribbleToErase = scribbleToErase,
        edgeGuardDp = edgeGuardDp, stylusButtonTool = stylusButtonTool, paper = paper,
    )

    companion object { const val PRESET_SLOTS = 5 }
}
