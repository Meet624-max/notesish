package dev.notes.app.ui.canvas

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.notes.app.data.ToolbarDock
import dev.notes.app.ink.CanvasTool
import dev.notes.app.ui.Glyph
import dev.notes.app.ui.GlyphIcon
import dev.notes.app.ui.IconBtn
import dev.notes.app.ui.UI_ANIM_MS
import dev.notes.app.ui.theme.Notes
import kotlin.math.min
import kotlin.math.roundToInt

private fun CanvasTool.glyph() = when (this) {
    CanvasTool.PEN -> Glyph.PEN
    CanvasTool.ERASER -> Glyph.ERASER
    CanvasTool.LASSO -> Glyph.LASSO
    CanvasTool.SHAPE -> Glyph.SHAPE
    CanvasTool.TEXT -> Glyph.TEXT
    CanvasTool.HAND -> Glyph.HAND
}

fun CanvasTool.label() = when (this) {
    CanvasTool.PEN -> "Pen"
    CanvasTool.ERASER -> "Eraser"
    CanvasTool.LASSO -> "Select"
    CanvasTool.SHAPE -> "Shapes"
    CanvasTool.TEXT -> "Text"
    CanvasTool.HAND -> "Move canvas"
}

/**
 * Compact, draggable, dockable, collapsible tool strip. Position is stored as a dock edge or as
 * fractions of the canvas, so it survives rotation and different screen sizes. It never auto-expands
 * over the writing area.
 */
@Composable
fun BoxScope.FloatingToolbar(
    ctl: CanvasController,
    container: IntSize,
    insets: PaddingValues,
    onOptions: (CanvasTool) -> Unit,
) {
    val settings = ctl.settings
    val density = LocalDensity.current
    val c = Notes.colors
    val wide = LocalConfiguration.current.screenWidthDp >= 600

    var tbSize by remember { mutableStateOf(IntSize.Zero) }
    var tbPos by remember { mutableStateOf(Offset.Zero) }
    var dragPos by remember { mutableStateOf<Offset?>(null) }
    var menuOpen by remember { mutableStateOf(false) }

    val dock = settings.toolbarDock
    val collapsed = settings.toolbarCollapsed
    val vertical = dock == ToolbarDock.LEFT || dock == ToolbarDock.RIGHT
    val dragging = dragPos != null

    val margin = 10.dp
    val placement: Modifier = when {
        dragPos != null -> Modifier.offset { IntOffset(dragPos!!.x.roundToInt(), dragPos!!.y.roundToInt()) }
        dock == ToolbarDock.FLOAT -> Modifier.offset {
            IntOffset(
                (settings.toolbarFracX * (container.width - tbSize.width).coerceAtLeast(0)).roundToInt(),
                (settings.toolbarFracY * (container.height - tbSize.height).coerceAtLeast(0)).roundToInt(),
            )
        }
        dock == ToolbarDock.TOP -> Modifier.align(Alignment.TopCenter).padding(top = insets.calculateTopPadding() + 52.dp)
        dock == ToolbarDock.LEFT -> Modifier.align(Alignment.CenterStart).padding(start = insets.calculateLeftPadding(androidx.compose.ui.unit.LayoutDirection.Ltr) + margin)
        dock == ToolbarDock.RIGHT -> Modifier.align(Alignment.CenterEnd).padding(end = insets.calculateRightPadding(androidx.compose.ui.unit.LayoutDirection.Ltr) + margin)
        else -> Modifier.align(Alignment.BottomCenter).padding(bottom = insets.calculateBottomPadding() + margin)
    }

    val currentDock by rememberUpdatedState(dock)
    val dragModifier = Modifier.pointerInput(container, tbSize) {
        detectDragGestures(
            onDragStart = { dragPos = tbPos },
            onDrag = { change, amount ->
                change.consume()
                val p = (dragPos ?: tbPos) + amount
                dragPos = Offset(
                    p.x.coerceIn(0f, (container.width - tbSize.width).coerceAtLeast(0).toFloat()),
                    p.y.coerceIn(0f, (container.height - tbSize.height).coerceAtLeast(0).toFloat()),
                )
            },
            onDragEnd = {
                val p = dragPos
                dragPos = null
                if (p != null) {
                    val snap = 72.dp.toPx()
                    val dl = p.x
                    val dr = container.width - (p.x + tbSize.width)
                    val dt = p.y
                    val db = container.height - (p.y + tbSize.height)
                    val nearest = min(min(dl, dr), min(dt, db))
                    when {
                        nearest <= snap && nearest == db -> settings.toolbarDock = ToolbarDock.BOTTOM
                        nearest <= snap && nearest == dt -> settings.toolbarDock = ToolbarDock.TOP
                        nearest <= snap && nearest == dl -> settings.toolbarDock = ToolbarDock.LEFT
                        nearest <= snap && nearest == dr -> settings.toolbarDock = ToolbarDock.RIGHT
                        else -> {
                            settings.toolbarFracX = (p.x / (container.width - tbSize.width).coerceAtLeast(1)).coerceIn(0f, 1f)
                            settings.toolbarFracY = (p.y / (container.height - tbSize.height).coerceAtLeast(1)).coerceIn(0f, 1f)
                            settings.toolbarDock = ToolbarDock.FLOAT
                        }
                    }
                }
            },
            onDragCancel = { dragPos = null },
        )
    }

    Surface(
        modifier = placement
            .onSizeChanged { tbSize = it }
            .onGloballyPositioned { tbPos = it.positionInParent() },
        shape = RoundedCornerShape(18.dp),
        color = c.toolbar.copy(alpha = 0.94f),
        shadowElevation = if (dragging) 14.dp else 8.dp,
        border = androidx.compose.foundation.BorderStroke(1.dp, c.border),
    ) {
        if (collapsed) {
            Box(
                Modifier.size(52.dp).then(dragModifier)
                    .semantics { contentDescription = "Expand toolbar" },
                contentAlignment = Alignment.Center,
            ) {
                IconBtn(ctl.tool.glyph(), "Expand toolbar", onClick = { settings.toolbarCollapsed = false }, selected = true)
            }
        } else {
            val maxVisible = if (wide) 6 else 4
            val ordered = settings.toolOrder
            val visibleTools = ordered.take(maxVisible)
            val overflowTools = ordered.drop(maxVisible)

            val body: @Composable () -> Unit = {
                // Grip: the only drag handle, so strokes near the toolbar never move it by accident.
                Box(
                    Modifier.size(width = if (vertical) 44.dp else 22.dp, height = if (vertical) 22.dp else 44.dp)
                        .then(dragModifier).semantics { contentDescription = "Move toolbar" },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.size(width = if (vertical) 22.dp else 4.dp, height = if (vertical) 4.dp else 22.dp)
                            .clip(CircleShape).background(c.border),
                    )
                }
                for (t in visibleTools) ToolButton(ctl, t, onOptions)
                // Current colour: opens the pen sheet.
                Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier.size(26.dp).clip(CircleShape).background(Color(ctl.brush.color))
                            .border(2.dp, c.border, CircleShape)
                            .semantics { contentDescription = "Pen colour and settings" }
                            .then(Modifier.pointerInput(Unit) { androidx.compose.foundation.gestures.detectTapGestures { onOptions(CanvasTool.PEN) } }),
                    )
                }
                Box {
                    IconBtn(Glyph.MORE, "More tools and toolbar options", onClick = { menuOpen = true })
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        for (t in overflowTools) {
                            DropdownMenuItem(
                                text = { Text(t.label()) },
                                leadingIcon = { GlyphIcon(t.glyph(), c.text) },
                                onClick = { ctl.selectTool(t); menuOpen = false },
                            )
                        }
                        DropdownMenuItem(text = { Text("Fit page to screen") }, onClick = { ctl.fitPage(); menuOpen = false })
                        for (d in ToolbarDock.entries) {
                            DropdownMenuItem(
                                text = { Text((if (d == currentDock) "• " else "") + "Dock: " + d.name.lowercase().replaceFirstChar { it.uppercase() }) },
                                onClick = {
                                    settings.toolbarDock = d
                                    menuOpen = false
                                },
                            )
                        }
                        DropdownMenuItem(text = { Text("Collapse toolbar") }, onClick = { settings.toolbarCollapsed = true; menuOpen = false })
                    }
                }
            }
            if (vertical) {
                Column(Modifier.padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) { body() }
            } else {
                Row(Modifier.padding(6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) { body() }
            }
        }
    }
}

@Composable
private fun ToolButton(ctl: CanvasController, tool: CanvasTool, onOptions: (CanvasTool) -> Unit) {
    val selected = ctl.tool == tool
    IconBtn(
        glyph = tool.glyph(),
        description = tool.label() + if (selected) " (selected)" else "",
        selected = selected,
        onClick = {
            // Tapping the active tool again opens its settings; otherwise it just selects it.
            if (selected && (tool == CanvasTool.PEN || tool == CanvasTool.ERASER || tool == CanvasTool.SHAPE)) onOptions(tool)
            else ctl.selectTool(tool)
        },
    )
}
