package dev.notes.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** One consistent family of 24-unit line icons, drawn directly so no icon library is needed. */
enum class Glyph {
    PEN, ERASER, LASSO, SHAPE, TEXT, HAND, UNDO, REDO, PLUS, SEARCH, GRID, LIST, FOLDER, NOTE, STAR, PIN,
    TRASH, SLIDERS, BACK, NEXT, MORE, CHECK, CLOSE, PAGES, LOCK, UNLOCK, COPY, PASTE, PALETTE, CHEVRON_DOWN, SORT, INFINITE, EXPORT, IMPORT,
}

@Composable
fun GlyphIcon(glyph: Glyph, tint: Color, modifier: Modifier = Modifier, size: Dp = 22.dp, filled: Boolean = false) {
    Canvas(modifier.size(size)) {
        val u = this.size.minDimension / 24f
        val st = Stroke(width = 1.7f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        draw(glyph, u, tint, st, filled)
    }
}

private fun DrawScope.line(u: Float, c: Color, st: Stroke, x1: Float, y1: Float, x2: Float, y2: Float) =
    drawLine(c, Offset(x1 * u, y1 * u), Offset(x2 * u, y2 * u), st.width, StrokeCap.Round)

private fun path(u: Float, build: Path.(Float) -> Unit) = Path().apply { build(u) }

private fun DrawScope.draw(g: Glyph, u: Float, c: Color, st: Stroke, filled: Boolean) {
    fun p(b: Path.(Float) -> Unit, fill: Boolean = false) =
        drawPath(path(u, b), c, style = if (fill) androidx.compose.ui.graphics.drawscope.Fill else st)
    when (g) {
        Glyph.PEN -> {
            p({ k -> moveTo(5 * k, 19 * k); lineTo(6 * k, 14.5f * k); lineTo(15.5f * k, 5 * k); lineTo(19 * k, 8.5f * k); lineTo(9.5f * k, 18 * k); close() })
            line(u, c, st, 13.5f, 7f, 17f, 10.5f)
            line(u, c, st, 4f, 21f, 12f, 21f)
        }
        Glyph.ERASER -> {
            p({ k -> moveTo(4 * k, 15 * k); lineTo(13 * k, 6 * k); lineTo(19 * k, 12 * k); lineTo(11 * k, 20 * k); lineTo(7.5f * k, 20 * k); close() })
            line(u, c, st, 9f, 10f, 15f, 16f)
            line(u, c, st, 11f, 20f, 20f, 20f)
        }
        Glyph.LASSO -> {
            drawOval(c, Offset(4 * u, 4 * u), Size(16 * u, 11 * u), style = Stroke(1.7f * u, cap = StrokeCap.Round, pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(3.2f * u, 2.6f * u))))
            p({ k -> moveTo(9 * k, 15 * k); quadraticTo(8 * k, 19 * k, 12 * k, 20 * k) })
        }
        Glyph.SHAPE -> {
            drawRoundRect(c, Offset(3.5f * u, 11 * u), Size(9 * u, 9 * u), androidx.compose.ui.geometry.CornerRadius(1.5f * u), style = st)
            drawCircle(c, 5 * u, Offset(15.5f * u, 8.5f * u), style = st)
        }
        Glyph.TEXT -> {
            line(u, c, st, 6f, 6f, 18f, 6f); line(u, c, st, 12f, 6f, 12f, 19f); line(u, c, st, 9f, 19f, 15f, 19f)
        }
        Glyph.HAND -> {
            p({ k ->
                moveTo(8 * k, 13 * k); lineTo(8 * k, 6.5f * k); moveTo(11 * k, 12 * k); lineTo(11 * k, 4.5f * k)
                moveTo(14 * k, 12 * k); lineTo(14 * k, 5.5f * k); moveTo(17 * k, 13 * k); lineTo(17 * k, 8 * k)
                moveTo(8 * k, 13 * k); lineTo(6 * k, 11 * k)
                moveTo(8 * k, 13 * k); quadraticTo(8 * k, 20 * k, 12.5f * k, 20 * k); quadraticTo(17 * k, 20 * k, 17 * k, 14 * k)
            })
        }
        Glyph.UNDO -> {
            p({ k -> moveTo(9 * k, 6 * k); lineTo(4.5f * k, 10.5f * k); lineTo(9 * k, 15 * k) })
            p({ k -> moveTo(5 * k, 10.5f * k); lineTo(14 * k, 10.5f * k); quadraticTo(20 * k, 10.5f * k, 20 * k, 16 * k); quadraticTo(20 * k, 19 * k, 17 * k, 19 * k) })
        }
        Glyph.REDO -> {
            p({ k -> moveTo(15 * k, 6 * k); lineTo(19.5f * k, 10.5f * k); lineTo(15 * k, 15 * k) })
            p({ k -> moveTo(19 * k, 10.5f * k); lineTo(10 * k, 10.5f * k); quadraticTo(4 * k, 10.5f * k, 4 * k, 16 * k); quadraticTo(4 * k, 19 * k, 7 * k, 19 * k) })
        }
        Glyph.PLUS -> { line(u, c, st, 12f, 5f, 12f, 19f); line(u, c, st, 5f, 12f, 19f, 12f) }
        Glyph.SEARCH -> { drawCircle(c, 6 * u, Offset(10.5f * u, 10.5f * u), style = st); line(u, c, st, 15f, 15f, 20f, 20f) }
        Glyph.GRID -> {
            for (x in listOf(4f, 13.5f)) for (y in listOf(4f, 13.5f))
                drawRoundRect(c, Offset(x * u, y * u), Size(6.5f * u, 6.5f * u), androidx.compose.ui.geometry.CornerRadius(1.5f * u), style = st)
        }
        Glyph.LIST -> { for (y in listOf(7f, 12f, 17f)) { line(u, c, st, 8f, y, 20f, y); drawCircle(c, 1f * u, Offset(4.5f * u, y * u)) } }
        Glyph.FOLDER -> p({ k -> moveTo(3.5f * k, 8 * k); lineTo(3.5f * k, 18 * k); lineTo(20.5f * k, 18 * k); lineTo(20.5f * k, 8.5f * k); lineTo(11 * k, 8.5f * k); lineTo(9.5f * k, 6 * k); lineTo(3.5f * k, 6 * k); close() })
        Glyph.NOTE -> { p({ k -> moveTo(6 * k, 3.5f * k); lineTo(16 * k, 3.5f * k); lineTo(19 * k, 6.5f * k); lineTo(19 * k, 20.5f * k); lineTo(6 * k, 20.5f * k); close() }); line(u, c, st, 9f, 11f, 16f, 11f); line(u, c, st, 9f, 15f, 14f, 15f) }
        Glyph.STAR -> p({ k ->
            moveTo(12 * k, 3.8f * k); lineTo(14.5f * k, 9.3f * k); lineTo(20.5f * k, 10 * k); lineTo(16 * k, 14 * k)
            lineTo(17.3f * k, 20 * k); lineTo(12 * k, 17 * k); lineTo(6.7f * k, 20 * k); lineTo(8 * k, 14 * k); lineTo(3.5f * k, 10 * k); lineTo(9.5f * k, 9.3f * k); close()
        }, fill = filled)
        Glyph.PIN -> { p({ k -> moveTo(9 * k, 4 * k); lineTo(15 * k, 4 * k); lineTo(14 * k, 10 * k); lineTo(17 * k, 13 * k); lineTo(7 * k, 13 * k); lineTo(10 * k, 10 * k); close() }, fill = filled); line(u, c, st, 12f, 13f, 12f, 20f) }
        Glyph.TRASH -> { line(u, c, st, 4.5f, 7f, 19.5f, 7f); p({ k -> moveTo(6.5f * k, 7 * k); lineTo(7.5f * k, 20 * k); lineTo(16.5f * k, 20 * k); lineTo(17.5f * k, 7 * k) }); p({ k -> moveTo(9.5f * k, 7 * k); lineTo(9.5f * k, 4.5f * k); lineTo(14.5f * k, 4.5f * k); lineTo(14.5f * k, 7 * k) }) }
        Glyph.SLIDERS -> {
            line(u, c, st, 4f, 8f, 20f, 8f); line(u, c, st, 4f, 16f, 20f, 16f)
            drawCircle(c, 2.4f * u, Offset(9 * u, 8 * u), style = st); drawCircle(c, 2.4f * u, Offset(15 * u, 16 * u), style = st)
        }
        Glyph.BACK -> p({ k -> moveTo(14.5f * k, 5 * k); lineTo(7.5f * k, 12 * k); lineTo(14.5f * k, 19 * k) })
        Glyph.NEXT -> p({ k -> moveTo(9.5f * k, 5 * k); lineTo(16.5f * k, 12 * k); lineTo(9.5f * k, 19 * k) })
        Glyph.MORE -> for (y in listOf(6f, 12f, 18f)) drawCircle(c, 1.5f * u, Offset(12 * u, y * u))
        Glyph.CHECK -> p({ k -> moveTo(5 * k, 12.5f * k); lineTo(10 * k, 17.5f * k); lineTo(19 * k, 7 * k) })
        Glyph.CLOSE -> { line(u, c, st, 6f, 6f, 18f, 18f); line(u, c, st, 18f, 6f, 6f, 18f) }
        Glyph.PAGES -> {
            drawRoundRect(c, Offset(7 * u, 3.5f * u), Size(12 * u, 14 * u), androidx.compose.ui.geometry.CornerRadius(2 * u), style = st)
            p({ k -> moveTo(4.5f * k, 7.5f * k); lineTo(4.5f * k, 20.5f * k); lineTo(15 * k, 20.5f * k) })
        }
        Glyph.LOCK -> { drawRoundRect(c, Offset(5.5f * u, 10.5f * u), Size(13 * u, 9.5f * u), androidx.compose.ui.geometry.CornerRadius(2 * u), style = st); p({ k -> moveTo(8.5f * k, 10.5f * k); lineTo(8.5f * k, 8 * k); quadraticTo(8.5f * k, 4.5f * k, 12 * k, 4.5f * k); quadraticTo(15.5f * k, 4.5f * k, 15.5f * k, 8 * k); lineTo(15.5f * k, 10.5f * k) }) }
        Glyph.UNLOCK -> { drawRoundRect(c, Offset(5.5f * u, 10.5f * u), Size(13 * u, 9.5f * u), androidx.compose.ui.geometry.CornerRadius(2 * u), style = st); p({ k -> moveTo(8.5f * k, 10.5f * k); lineTo(8.5f * k, 8 * k); quadraticTo(8.5f * k, 4.5f * k, 12 * k, 4.5f * k); quadraticTo(15.5f * k, 4.5f * k, 15.5f * k, 6.5f * k) }) }
        Glyph.COPY -> { drawRoundRect(c, Offset(8.5f * u, 8.5f * u), Size(11 * u, 11 * u), androidx.compose.ui.geometry.CornerRadius(2 * u), style = st); p({ k -> moveTo(15.5f * k, 8.5f * k); lineTo(15.5f * k, 5.5f * k); lineTo(5.5f * k, 5.5f * k); lineTo(5.5f * k, 15.5f * k); lineTo(8.5f * k, 15.5f * k) }) }
        Glyph.PASTE -> { drawRoundRect(c, Offset(5.5f * u, 5.5f * u), Size(13 * u, 15 * u), androidx.compose.ui.geometry.CornerRadius(2 * u), style = st); drawRoundRect(c, Offset(9 * u, 3.5f * u), Size(6 * u, 4 * u), androidx.compose.ui.geometry.CornerRadius(1.5f * u), style = st) }
        Glyph.PALETTE -> { drawCircle(c, 8.5f * u, Offset(12 * u, 12 * u), style = st); for ((x, y) in listOf(8.5f to 10f, 12f to 7.5f, 15.5f to 10f)) drawCircle(c, 1.1f * u, Offset(x * u, y * u)) }
        Glyph.CHEVRON_DOWN -> p({ k -> moveTo(6 * k, 9.5f * k); lineTo(12 * k, 15.5f * k); lineTo(18 * k, 9.5f * k) })
        Glyph.SORT -> { line(u, c, st, 6f, 5f, 6f, 19f); p({ k -> moveTo(3.5f * k, 16.5f * k); lineTo(6 * k, 19 * k); lineTo(8.5f * k, 16.5f * k) }); line(u, c, st, 13f, 7f, 20f, 7f); line(u, c, st, 13f, 12f, 18f, 12f); line(u, c, st, 13f, 17f, 16f, 17f) }
        Glyph.INFINITE -> p({ k ->
            moveTo(12 * k, 12 * k); cubicTo(10 * k, 8 * k, 4 * k, 8 * k, 4 * k, 12 * k); cubicTo(4 * k, 16 * k, 10 * k, 16 * k, 12 * k, 12 * k)
            cubicTo(14 * k, 8 * k, 20 * k, 8 * k, 20 * k, 12 * k); cubicTo(20 * k, 16 * k, 14 * k, 16 * k, 12 * k, 12 * k)
        })
        Glyph.EXPORT -> { line(u, c, st, 12f, 15f, 12f, 4f); p({ k -> moveTo(8 * k, 8 * k); lineTo(12 * k, 4 * k); lineTo(16 * k, 8 * k) }); p({ k -> moveTo(5 * k, 12 * k); lineTo(5 * k, 20 * k); lineTo(19 * k, 20 * k); lineTo(19 * k, 12 * k) }) }
        Glyph.IMPORT -> { line(u, c, st, 12f, 4f, 12f, 15f); p({ k -> moveTo(8 * k, 11 * k); lineTo(12 * k, 15 * k); lineTo(16 * k, 11 * k) }); p({ k -> moveTo(5 * k, 12 * k); lineTo(5 * k, 20 * k); lineTo(19 * k, 20 * k); lineTo(19 * k, 12 * k) }) }
    }
}
