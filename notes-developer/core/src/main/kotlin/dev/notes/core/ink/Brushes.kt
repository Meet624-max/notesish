package dev.notes.core.ink

import kotlin.math.pow

const val HALF_PI_F = 1.5707964f
const val PI_F = 3.1415927f

enum class BrushKind(val id: Int, val label: String) {
    BALLPOINT(0, "Ballpoint"),
    FOUNTAIN(1, "Fountain"),
    CALLIGRAPHY(2, "Calligraphy"),
    BRUSH_PEN(3, "Brush pen"),
    PENCIL(4, "Pencil"),
    MECHANICAL_PENCIL(5, "Mechanical pencil"),
    FINELINER(6, "Fineliner"),
    SOFT_PENCIL(7, "Soft pencil"),
    MARKER(8, "Marker"),
    HIGHLIGHTER(9, "Highlighter"),
    CHALK(10, "Chalk"),
    WATERCOLOUR(11, "Watercolour"),
    OIL(12, "Oil paint"),
    TEXTURE(13, "Texture brush"),
    NEON(14, "Neon");

    companion object {
        fun fromId(id: Int): BrushKind = entries.firstOrNull { it.id == id } ?: BALLPOINT
    }
}

/**
 * Static behaviour of a brush family. Widths are in page points (1/72 in).
 * Values are starting points to be tuned on real hardware, not measured results.
 */
data class BrushProfile(
    val kind: BrushKind,
    val defaultWidth: Float,
    /** Width fraction at zero pressure when pressure sensitivity is 1. */
    val minPressureRatio: Float,
    /** Extra width fraction at maximum tilt when tilt sensitivity is 1. */
    val tiltWidening: Float,
    /** 0..1 amount of start/end tapering. */
    val taper: Float,
    val defaultOpacity: Float,
    /** Calligraphy nib angle in radians, or null for round nibs. */
    val nibAngle: Float?,
    val multiplyBlend: Boolean,
    val textured: Boolean,
    val glow: Boolean,
    val defaultPressureSensitivity: Float,
    val defaultTiltSensitivity: Float,
    val defaultStabilisation: Float,
)

object BrushCatalog {
    private fun p(
        kind: BrushKind, width: Float, minP: Float, tilt: Float, taper: Float, opacity: Float,
        ps: Float, ts: Float, stab: Float,
        nib: Float? = null, multiply: Boolean = false, textured: Boolean = false, glow: Boolean = false,
    ) = BrushProfile(kind, width, minP, tilt, taper, opacity, nib, multiply, textured, glow, ps, ts, stab)

    val all: List<BrushProfile> = listOf(
        p(BrushKind.BALLPOINT, 2.0f, 0.75f, 0f, 0f, 1f, ps = 0.25f, ts = 0f, stab = 0.25f),
        p(BrushKind.FOUNTAIN, 3.0f, 0.25f, 0.2f, 0.5f, 1f, ps = 0.9f, ts = 0.2f, stab = 0.35f),
        p(BrushKind.CALLIGRAPHY, 6.0f, 0.6f, 0f, 0.1f, 1f, ps = 0.3f, ts = 0f, stab = 0.4f, nib = 0.7853982f),
        p(BrushKind.BRUSH_PEN, 5.0f, 0.1f, 0.3f, 0.8f, 1f, ps = 1f, ts = 0.4f, stab = 0.4f),
        p(BrushKind.PENCIL, 2.5f, 0.5f, 0.8f, 0.3f, 0.85f, ps = 0.6f, ts = 0.8f, stab = 0.1f, textured = true),
        p(BrushKind.MECHANICAL_PENCIL, 1.4f, 0.8f, 0f, 0f, 0.95f, ps = 0.15f, ts = 0f, stab = 0.2f),
        p(BrushKind.FINELINER, 1.2f, 0.85f, 0f, 0f, 1f, ps = 0.1f, ts = 0f, stab = 0.3f),
        p(BrushKind.SOFT_PENCIL, 5.0f, 0.35f, 1.0f, 0.4f, 0.6f, ps = 0.8f, ts = 1f, stab = 0.1f, textured = true),
        p(BrushKind.MARKER, 8.0f, 0.9f, 0f, 0f, 0.95f, ps = 0.1f, ts = 0f, stab = 0.3f),
        p(BrushKind.HIGHLIGHTER, 18.0f, 1f, 0f, 0f, 0.35f, ps = 0f, ts = 0f, stab = 0.6f, multiply = true),
        p(BrushKind.CHALK, 7.0f, 0.6f, 0.6f, 0.2f, 0.9f, ps = 0.5f, ts = 0.6f, stab = 0.1f, textured = true),
        p(BrushKind.WATERCOLOUR, 14.0f, 0.4f, 0.3f, 0.5f, 0.4f, ps = 0.7f, ts = 0.3f, stab = 0.3f, textured = true),
        p(BrushKind.OIL, 12.0f, 0.6f, 0.2f, 0.2f, 1f, ps = 0.6f, ts = 0.2f, stab = 0.3f, textured = true),
        p(BrushKind.TEXTURE, 10.0f, 0.6f, 0.3f, 0.1f, 0.9f, ps = 0.5f, ts = 0.3f, stab = 0.2f, textured = true),
        p(BrushKind.NEON, 4.0f, 0.8f, 0f, 0.1f, 1f, ps = 0.2f, ts = 0f, stab = 0.4f, glow = true),
    )

    private val byKind = all.associateBy { it.kind }
    fun profile(kind: BrushKind): BrushProfile = byKind.getValue(kind)
}

/** User-adjustable pen configuration (what a saved preset stores). */
data class BrushSpec(
    val kind: BrushKind,
    val color: Int,
    val width: Float,
    val opacity: Float,
    val pressureSensitivity: Float,
    val tiltSensitivity: Float,
    val stabilisation: Float,
    val smoothing: Float,
) {
    companion object {
        const val DEFAULT_INK: Int = 0xFF1B1F24.toInt()

        fun default(kind: BrushKind, color: Int = DEFAULT_INK): BrushSpec {
            val p = BrushCatalog.profile(kind)
            return BrushSpec(
                kind, color, p.defaultWidth, p.defaultOpacity,
                p.defaultPressureSensitivity, p.defaultTiltSensitivity, p.defaultStabilisation, 0.3f,
            )
        }
    }
}

fun BrushProfile.widthAt(base: Float, pressure: Float, tilt: Float, ps: Float, ts: Float): Float {
    val pr = pressure.coerceIn(0f, 1f)
    val curve = pr.toDouble().pow(0.8).toFloat()
    val pf = (1f - ps) + ps * (minPressureRatio + (1f - minPressureRatio) * curve)
    val tf = 1f + ts * tiltWidening * (tilt.coerceIn(0f, HALF_PI_F) / HALF_PI_F)
    return base * pf * tf
}

/** Stable text form of a [BrushSpec] for saved presets. Decoding never trusts its input. */
object BrushSpecCodec {
    fun encode(s: BrushSpec): String = listOf(
        s.kind.id, s.color, s.width, s.opacity, s.pressureSensitivity, s.tiltSensitivity, s.stabilisation, s.smoothing,
    ).joinToString("|")

    fun decode(text: String): BrushSpec? {
        val p = text.split('|')
        if (p.size != 8) return null
        return try {
            val width = p[2].toFloat()
            val unit = p.subList(3, 8).map { it.toFloat() }
            if (!width.isFinite() || width !in 0.1f..200f || unit.any { !it.isFinite() || it !in 0f..1f }) return null
            BrushSpec(BrushKind.fromId(p[0].toInt()), p[1].toInt(), width, unit[0], unit[1], unit[2], unit[3], unit[4])
        } catch (e: NumberFormatException) {
            null
        }
    }
}
