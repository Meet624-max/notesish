package dev.notes.app.ui.canvas

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import dev.notes.app.ui.Chip
import dev.notes.app.ui.ColorDot
import dev.notes.app.ui.Glyph
import dev.notes.app.ui.GlyphIcon
import dev.notes.app.ui.Hairline
import dev.notes.app.ui.IconBtn
import dev.notes.app.ui.LabeledSlider
import dev.notes.app.ui.PressableBox
import dev.notes.app.ui.PrimaryButton
import dev.notes.app.ui.QuietButton
import dev.notes.app.ui.SectionLabel
import dev.notes.app.ui.theme.Notes
import dev.notes.core.ink.BrushCatalog
import dev.notes.core.ink.BrushKind
import dev.notes.core.ink.EraserMode
import dev.notes.core.ink.ShapeKind
import dev.notes.core.ink.Stroke
import dev.notes.core.ink.StrokeGeometry
import dev.notes.core.model.PageTemplate
import kotlin.math.exp
import kotlin.math.sin

private val Palette = listOf(
    0xFF1B1F24, 0xFF5B6470, 0xFF2F6FDE, 0xFF5AA9E6, 0xFF1F9D8F, 0xFF3A9D5D,
    0xFFF2C230, 0xFFEF8A33, 0xFFD8453A, 0xFFE070A8, 0xFF7B5CD6, 0xFFFFFFFF,
).map { it.toInt() }

@Composable
private fun Sheet(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(18.dp), color = Notes.colors.elevated, shadowElevation = 12.dp) {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp).heightIn(max = 640.dp).verticalScroll(rememberScrollState())) { content() }
        }
    }
}

// ---------------------------------------------------------------------- pen

@Composable
fun PenOptionsDialog(ctl: CanvasController, onDismiss: () -> Unit) {
    val c = Notes.colors
    val spec = ctl.brush
    val prof = BrushCatalog.profile(spec.kind)
    val tiltUsable = ctl.stylus.tiltSeen
    var editingColor by remember { mutableStateOf(false) }

    Sheet(onDismiss) {
        Text("Pen", style = MaterialTheme.typography.titleLarge, color = c.text)
        BrushPreview(ctl)

        SectionLabel("Brush")
        LazyVerticalGrid(GridCells.Adaptive(104.dp), Modifier.heightIn(max = 176.dp), verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(BrushKind.entries) { k -> Chip(k.label, k == spec.kind, { ctl.selectBrush(k) }, Modifier.fillMaxWidth()) }
        }

        SectionLabel("Colour")
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 4.dp)) {
            items(Palette) { col -> ColorDot(Color(col), spec.color == col, { ctl.setColor(col) }) }
        }
        if (ctl.customColors.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 4.dp)) {
                items(ctl.customColors.reversed()) { col -> ColorDot(Color(col), spec.color == col, { ctl.setColor(col) }) }
            }
        }
        QuietButton(if (editingColor) "Hide colour picker" else "Custom colour…", { editingColor = !editingColor })
        if (editingColor) ColorPicker(spec.color) { ctl.setColor(it); ctl.addCustomColor(it) }

        SectionLabel("Settings for ${spec.kind.label}")
        LabeledSlider("Thickness", spec.width, 0.5f..(if (prof.defaultWidth > 12f) 60f else 24f), { ctl.updateBrush(spec.copy(width = it)) }, "%.1f pt".format(spec.width))
        LabeledSlider("Opacity", spec.opacity, 0.1f..1f, { ctl.updateBrush(spec.copy(opacity = it)) }, "${(spec.opacity * 100).toInt()}%")
        LabeledSlider(
            "Pressure sensitivity", spec.pressureSensitivity, 0f..1f, { ctl.updateBrush(spec.copy(pressureSensitivity = it)) },
            "${(spec.pressureSensitivity * 100).toInt()}%",
            note = if (!ctl.stylus.stylusSeen) "Applies to active styluses. No stylus seen yet; fingers and basic styluses write at constant pressure."
            else if (!ctl.stylus.pressureVaries) "Your stylus has not reported varying pressure yet." else null,
        )
        LabeledSlider(
            "Tilt sensitivity", spec.tiltSensitivity, 0f..1f, { ctl.updateBrush(spec.copy(tiltSensitivity = it)) },
            "${(spec.tiltSensitivity * 100).toInt()}%", enabled = tiltUsable || spec.tiltSensitivity > 0f,
            note = if (!tiltUsable) "Tilt has not been detected on this device. It is only used when the hardware reports it." else null,
        )
        LabeledSlider("Stabilisation", spec.stabilisation, 0f..1f, { ctl.updateBrush(spec.copy(stabilisation = it)) }, "${(spec.stabilisation * 100).toInt()}%")
        LabeledSlider("Stroke smoothing", spec.smoothing, 0f..1f, { ctl.updateBrush(spec.copy(smoothing = it)) }, "${(spec.smoothing * 100).toInt()}%")
        if (prof.textured) Text("Texture is built in for this brush.", style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
        QuietButton("Reset ${spec.kind.label} to defaults", { ctl.updateBrush(dev.notes.core.ink.BrushSpec.default(spec.kind, spec.color)) })

        SectionLabel("Favourite pens")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            for (i in ctl.presets.indices) {
                val p = ctl.presets[i]
                PressableBox(
                    Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).border(1.dp, c.border, RoundedCornerShape(12.dp)),
                    onClick = { if (p != null) ctl.applyPreset(i) else ctl.savePreset(i) },
                    onLongClick = { ctl.savePreset(i) },
                ) {
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        if (p == null) GlyphIcon(Glyph.PLUS, c.textSecondary)
                        else Box(Modifier.size(24.dp).clip(CircleShape).background(Color(p.color)))
                    }
                }
            }
        }
        Text("Tap to use · hold to save the current pen here", style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp))

        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { PrimaryButton("Done", onDismiss) }
    }
}

@Composable
private fun BrushPreview(ctl: CanvasController) {
    val c = Notes.colors
    val spec = ctl.brush
    val density = LocalDensity.current.density
    val paper = if (ctl.settings.paper == dev.notes.app.ink.PaperTheme.DARK) Color(0xFF1A1F26) else Color(0xFFFBFAF7)
    Canvas(Modifier.fillMaxWidth().height(64.dp).clip(RoundedCornerShape(12.dp)).background(paper).border(1.dp, c.border, RoundedCornerShape(12.dp))) {
        val n = 48
        val w = size.width / density
        val h = size.height / density
        val pts = FloatArray(n * Stroke.STRIDE)
        for (i in 0 until n) {
            val t = i / (n - 1f)
            pts[i * Stroke.STRIDE] = 16f + t * (w - 32f)
            pts[i * Stroke.STRIDE + 1] = h / 2f + 12f * sin(t * 6.28f)
            // Bell-shaped pressure so pressure-sensitive brushes visibly swell and taper.
            pts[i * Stroke.STRIDE + 2] = (0.15f + 0.85f * exp(-((t - 0.5f) * (t - 0.5f)) / 0.08f))
            pts[i * Stroke.STRIDE + 3] = 0.6f
            pts[i * Stroke.STRIDE + 4] = i * 8f
        }
        val ps = if (ctl.stylus.pressureVaries || !ctl.stylus.stylusSeen) spec.pressureSensitivity else spec.pressureSensitivity
        val o = StrokeGeometry.outline(spec.kind, spec.width, ps, spec.tiltSensitivity, pts, n)
        val path = Path()
        if (o.size >= 4) {
            path.moveTo(o[0], o[1])
            var i = 2
            while (i + 1 < o.size) { path.lineTo(o[i], o[i + 1]); i += 2 }
            path.close()
        }
        scale(density, density, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            drawPath(path, Color(spec.color).copy(alpha = spec.opacity))
        }
    }
}

@Composable
private fun ColorPicker(initial: Int, onPick: (Int) -> Unit) {
    val hsv = remember(initial) { FloatArray(3).also { android.graphics.Color.colorToHSV(initial, it) } }
    var h by remember(initial) { mutableStateOf(hsv[0]) }
    var s by remember(initial) { mutableStateOf(hsv[1]) }
    var v by remember(initial) { mutableStateOf(hsv[2]) }
    val current = android.graphics.Color.HSVToColor(floatArrayOf(h, s, v))
    Column {
        Box(Modifier.fillMaxWidth().height(28.dp).clip(RoundedCornerShape(10.dp)).background(Color(current)).border(1.dp, Notes.colors.border, RoundedCornerShape(10.dp)))
        LabeledSlider("Hue", h, 0f..360f, { h = it }, "${h.toInt()}°")
        LabeledSlider("Saturation", s, 0f..1f, { s = it }, "${(s * 100).toInt()}%")
        LabeledSlider("Brightness", v, 0f..1f, { v = it }, "${(v * 100).toInt()}%")
        QuietButton("Use this colour", { onPick(current) })
    }
}

// ---------------------------------------------------------------------- eraser & shapes

@Composable
fun EraserOptionsDialog(ctl: CanvasController, onDismiss: () -> Unit) {
    val c = Notes.colors
    Sheet(onDismiss) {
        Text("Eraser", style = MaterialTheme.typography.titleLarge, color = c.text)
        SectionLabel("Mode")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("Stroke", ctl.eraserMode == EraserMode.STROKE, { ctl.setEraser(EraserMode.STROKE) })
            Chip("Precision", ctl.eraserMode == EraserMode.PRECISION, { ctl.setEraser(EraserMode.PRECISION) })
            Chip("Object", ctl.eraserMode == EraserMode.OBJECT, { ctl.setEraser(EraserMode.OBJECT) })
        }
        Text(
            when (ctl.eraserMode) {
                EraserMode.STROKE -> "Removes whole strokes and shapes you touch."
                EraserMode.PRECISION -> "Erases only the part of a stroke under the eraser."
                EraserMode.OBJECT -> "Removes any object you touch, including text and images."
            },
            style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = 6.dp),
        )
        SectionLabel("Size")
        LabeledSlider("Eraser size", ctl.eraserSizeDp, 6f..48f, { ctl.setEraserSize(it) }, "${ctl.eraserSizeDp.toInt()} dp")
        Text("Locked objects are never erased. Every erase can be undone.", style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.End) { PrimaryButton("Done", onDismiss) }
    }
}

@Composable
fun ShapeOptionsDialog(ctl: CanvasController, onDismiss: () -> Unit) {
    val c = Notes.colors
    val kinds = listOf(ShapeKind.LINE to "Line", ShapeKind.ARROW to "Arrow", ShapeKind.RECT to "Rectangle", ShapeKind.ELLIPSE to "Ellipse", ShapeKind.TRIANGLE to "Triangle")
    Sheet(onDismiss) {
        Text("Shapes", style = MaterialTheme.typography.titleLarge, color = c.text)
        SectionLabel("Drag on the page to draw")
        LazyVerticalGrid(GridCells.Adaptive(104.dp), Modifier.heightIn(max = 140.dp), verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(kinds) { (k, name) -> Chip(name, ctl.shapeKind == k, { ctl.setShape(k) }, Modifier.fillMaxWidth()) }
        }
        Text(
            "Shapes use the pen's colour, thickness and opacity. Tip: with the pen, draw a shape and hold still to snap it to a clean line, circle, triangle or rectangle.",
            style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = 10.dp),
        )
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.End) { PrimaryButton("Done", onDismiss) }
    }
}

// ---------------------------------------------------------------------- text

@Composable
fun TextEntryDialog(onSubmit: (String) -> Unit, onCancel: () -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = Notes.colors.elevated,
        title = { Text("Add text") },
        text = { OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), minLines = 2, maxLines = 6) },
        confirmButton = { QuietButton("Add", { onSubmit(text) }, enabled = text.isNotBlank()) },
        dismissButton = { QuietButton("Cancel", onCancel) },
    )
}

// ---------------------------------------------------------------------- pages

@Composable
fun PagesDialog(ctl: CanvasController, onDismiss: () -> Unit) {
    val c = Notes.colors
    var confirmApplyAll by remember { mutableStateOf(false) }
    Sheet(onDismiss) {
        Text(if (ctl.infinite) "Canvas" else "Pages", style = MaterialTheme.typography.titleLarge, color = c.text)

        SectionLabel("Paper")
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(PageTemplate.entries.toList()) { t -> Chip(t.label, ctl.currentTemplate == t, { ctl.setTemplate(t) }) }
        }
        if (!ctl.infinite && ctl.pageCount > 1) {
            QuietButton("Apply ${ctl.currentTemplate.label} to all ${ctl.pageCount} pages", { confirmApplyAll = true })
        }

        if (!ctl.infinite) {
            SectionLabel("This notebook")
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconBtn(Glyph.PLUS, "Add page after this one", { ctl.addPage() })
                IconBtn(Glyph.COPY, "Duplicate this page", { ctl.duplicatePage() })
                IconBtn(Glyph.TRASH, "Delete this page", { ctl.deletePage() }, enabled = ctl.pageCount > 1, tint = if (ctl.pageCount > 1) c.destructive else null)
                IconBtn(Glyph.STAR, if (ctl.isBookmarked) "Remove bookmark" else "Bookmark this page", { ctl.toggleBookmark() }, selected = ctl.isBookmarked, filled = ctl.isBookmarked)
                IconBtn(Glyph.BACK, "Move page earlier", { ctl.movePage(-1) }, enabled = ctl.pageIndex > 0)
                IconBtn(Glyph.NEXT, "Move page later", { ctl.movePage(1) }, enabled = ctl.pageIndex < ctl.pageCount - 1)
            }
            Hairline(Modifier.padding(vertical = 8.dp))
            LazyColumn(Modifier.heightIn(max = 260.dp)) {
                itemsIndexed(ctl.manifest.pageIds) { i, pid ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .background(if (i == ctl.pageIndex) c.accent.copy(alpha = 0.16f) else Color.Transparent)
                            .clickable { ctl.goTo(i); onDismiss() }.padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Page ${i + 1}", Modifier.weight(1f), color = if (i == ctl.pageIndex) c.accent else c.text, style = MaterialTheme.typography.bodyLarge)
                        if (pid in ctl.manifest.bookmarks) GlyphIcon(Glyph.STAR, c.accent2, size = 18.dp, filled = true)
                    }
                }
            }
        } else {
            Text("Infinite canvas: pan and zoom to keep writing in any direction.", style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, modifier = Modifier.padding(top = 8.dp))
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) { PrimaryButton("Done", onDismiss) }
    }
    if (confirmApplyAll) {
        AlertDialog(
            onDismissRequest = { confirmApplyAll = false },
            containerColor = c.elevated,
            title = { Text("Change paper on every page?") },
            text = { Text("Handwriting is not affected. Only the paper style changes.") },
            confirmButton = { QuietButton("Apply to all", { ctl.applyTemplateToAll(ctl.currentTemplate); confirmApplyAll = false }) },
            dismissButton = { QuietButton("Cancel", { confirmApplyAll = false }) },
        )
    }
}

// ---------------------------------------------------------------------- selection actions

@Composable
fun SelectionBar(ctl: CanvasController, modifier: Modifier = Modifier) {
    val c = Notes.colors
    var colourOpen by remember { mutableStateOf(false) }
    Surface(modifier, shape = RoundedCornerShape(16.dp), color = c.toolbar.copy(alpha = 0.96f), shadowElevation = 8.dp, border = androidx.compose.foundation.BorderStroke(1.dp, c.border)) {
        Row(Modifier.padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${ctl.selectionCount} selected", Modifier.padding(horizontal = 10.dp), style = MaterialTheme.typography.labelMedium, color = c.textSecondary)
            IconBtn(Glyph.COPY, "Duplicate", { ctl.duplicateSelection() }, enabled = !ctl.selectionLocked)
            IconBtn(Glyph.PASTE, "Copy", { ctl.copySelection() })
            if (ctl.canPaste) IconBtn(Glyph.PLUS, "Paste", { ctl.paste() })
            IconBtn(if (ctl.selectionLocked) Glyph.UNLOCK else Glyph.LOCK, if (ctl.selectionLocked) "Unlock" else "Lock", { ctl.lockSelection(!ctl.selectionLocked) })
            IconBtn(Glyph.PALETTE, "Change colour", { colourOpen = true }, enabled = !ctl.selectionLocked)
            IconBtn(Glyph.TRASH, "Delete", { ctl.deleteSelection() }, enabled = !ctl.selectionLocked, tint = if (!ctl.selectionLocked) c.destructive else null)
            IconBtn(Glyph.CLOSE, "Clear selection", { ctl.clearSelection() })
        }
    }
    if (colourOpen) {
        Sheet({ colourOpen = false }) {
            Text("Colour", style = MaterialTheme.typography.titleLarge, color = c.text)
            Spacer(Modifier.height(8.dp))
            LazyVerticalGrid(GridCells.Adaptive(44.dp), Modifier.heightIn(max = 160.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(Palette) { col -> ColorDot(Color(col), false, { ctl.recolorSelection(col); colourOpen = false }) }
            }
            Text("Applies to the selected strokes, shapes and text. Undo restores the old colours.", style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = 8.dp))
        }
    }
}
