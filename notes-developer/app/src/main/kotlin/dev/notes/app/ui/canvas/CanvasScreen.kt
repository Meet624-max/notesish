package dev.notes.app.ui.canvas

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.layout.onSizeChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.material3.MaterialTheme
import dev.notes.app.NotesApp
import dev.notes.app.ink.CanvasTool
import dev.notes.app.ink.InkCanvasView
import dev.notes.app.ui.Glyph
import dev.notes.app.ui.IconBtn
import dev.notes.app.ui.QuietButton
import dev.notes.app.ui.theme.Notes
import dev.notes.core.library.LibraryEntry
import kotlinx.coroutines.delay

private enum class Sheet { NONE, PEN, ERASER, SHAPE, PAGES }

@Composable
fun CanvasScreen(entry: LibraryEntry, initialPage: Int?, onBack: () -> Unit, onClosed: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as NotesApp
    val c = Notes.colors
    val ctl = remember(entry.id) { CanvasController(app, entry, initialPage ?: 0) }
    var sheet by remember { mutableStateOf(Sheet.NONE) }
    var container by remember { mutableStateOf(IntSize.Zero) }

    // Persist when the app goes to the background; release everything when the screen leaves.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, ctl) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) ctl.flush() }
        lifecycle.addObserver(obs)
        onDispose {
            lifecycle.removeObserver(obs)
            ctl.close()
            onClosed()
        }
    }
    BackHandler(enabled = sheet != Sheet.NONE) { sheet = Sheet.NONE }
    BackHandler(enabled = sheet == Sheet.NONE) { onBack() }

    val bars = WindowInsets.systemBars.asPaddingValues()

    Box(Modifier.fillMaxSize().background(c.background).onSizeChanged { container = it }) {
        if (ctl.loadError != null) {
            Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Can't open this notebook", style = MaterialTheme.typography.titleLarge, color = c.text)
                Text(ctl.loadError ?: "", style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, modifier = Modifier.padding(vertical = 12.dp))
                QuietButton("Back to library", onBack)
            }
            return@Box
        }

        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { InkCanvasView(it).also { v -> v.contentDescription = "Handwriting canvas"; ctl.attach(v) } },
            update = { v ->
                v.settings = ctl.settings.canvasSettings()
                v.lowPower = ctl.settings.performanceMode
                v.deskColor = c.background.toArgb()
                v.accentColor = c.accent.toArgb()
            },
            onRelease = { v -> ctl.detach(v) },
        )

        TopBar(ctl, onBack, onPages = { sheet = Sheet.PAGES }, modifier = Modifier.align(Alignment.TopCenter))

        FloatingToolbar(ctl, container, bars) { tool ->
            sheet = when (tool) {
                CanvasTool.PEN -> Sheet.PEN
                CanvasTool.ERASER -> Sheet.ERASER
                CanvasTool.SHAPE -> Sheet.SHAPE
                else -> Sheet.NONE
            }
        }

        if (ctl.selectionCount > 0) {
            SelectionBar(ctl, Modifier.align(Alignment.TopCenter).padding(top = bars.calculateTopPadding() + 56.dp))
        }

        // Notices stack at the bottom, above the toolbar's default dock position.
        Column(
            Modifier.align(Alignment.BottomCenter).padding(bottom = bars.calculateBottomPadding() + 84.dp, start = 16.dp, end = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ctl.undoDelete?.let {
                Notice("Page deleted") { QuietButton("Undo", { ctl.undoPageDelete() }); QuietButton("Dismiss", { ctl.dismissUndoDelete() }) }
                LaunchedEffect(it) { delay(10_000); ctl.dismissUndoDelete() }
            }
            if (ctl.recoveredNotice) {
                Notice("Recovered your latest edits after an unexpected close.") { QuietButton("OK", { ctl.recoveredNotice = false }) }
            }
            ctl.saveWarning?.let { w -> Notice(w, warning = true) { QuietButton("Dismiss", { ctl.saveWarning = null }) } }
        }

        if (ctl.settings.showMetrics) {
            val m = ctl.inputMetrics()
            var tick by remember { mutableStateOf(0) }
            LaunchedEffect(Unit) { while (true) { delay(1000); tick++ } }
            Text(
                "tick $tick · event→draw p50 ${"%.1f".format(m?.percentile(0.5f) ?: 0f)} ms · p95 ${"%.1f".format(m?.percentile(0.95f) ?: 0f)} ms (excludes display scan-out)",
                Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = bars.calculateBottomPadding() + 4.dp),
                style = MaterialTheme.typography.bodySmall, color = c.textSecondary,
            )
        }
    }

    when (sheet) {
        Sheet.PEN -> PenOptionsDialog(ctl) { sheet = Sheet.NONE }
        Sheet.ERASER -> EraserOptionsDialog(ctl) { sheet = Sheet.NONE }
        Sheet.SHAPE -> ShapeOptionsDialog(ctl) { sheet = Sheet.NONE }
        Sheet.PAGES -> PagesDialog(ctl) { sheet = Sheet.NONE }
        Sheet.NONE -> Unit
    }
    ctl.pendingText?.let {
        TextEntryDialog(onSubmit = { t -> ctl.commitText(t) }, onCancel = { ctl.pendingText = null })
    }
}

@Composable
private fun TopBar(ctl: CanvasController, onBack: () -> Unit, onPages: () -> Unit, modifier: Modifier) {
    val c = Notes.colors
    Row(
        modifier.fillMaxWidth().statusBarsPadding().height(52.dp).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBtn(Glyph.BACK, "Back to library", onBack)
        Text(
            ctl.title, Modifier.weight(1f).padding(horizontal = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.titleMedium, color = c.text.copy(alpha = 0.85f),
        )
        if (!ctl.infinite) {
            IconBtn(Glyph.BACK, "Previous page", { ctl.goTo(ctl.pageIndex - 1) }, enabled = ctl.pageIndex > 0)
            Text("${ctl.pageIndex + 1} / ${ctl.pageCount}", style = MaterialTheme.typography.labelLarge, color = c.textSecondary)
            IconBtn(Glyph.NEXT, "Next page", { ctl.goTo(ctl.pageIndex + 1) }, enabled = ctl.pageIndex < ctl.pageCount - 1)
        }
        IconBtn(Glyph.PAGES, if (ctl.infinite) "Canvas and paper" else "Pages and paper", onPages)
        IconBtn(Glyph.UNDO, "Undo", { ctl.undo() }, enabled = ctl.canUndo)
        IconBtn(Glyph.REDO, "Redo", { ctl.redo() }, enabled = ctl.canRedo)
    }
}

@Composable
private fun Notice(text: String, warning: Boolean = false, actions: @Composable () -> Unit) {
    val c = Notes.colors
    Surface(shape = RoundedCornerShape(14.dp), color = c.elevated.copy(alpha = 0.97f), shadowElevation = 6.dp,
        border = androidx.compose.foundation.BorderStroke(1.dp, if (warning) c.destructive else c.border)) {
        Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.padding(vertical = 8.dp))
            actions()
        }
    }
}
