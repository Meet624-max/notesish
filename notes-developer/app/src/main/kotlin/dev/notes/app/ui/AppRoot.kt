package dev.notes.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.notes.app.NotesApp
import dev.notes.app.data.LibraryViewModel
import dev.notes.app.ui.canvas.CanvasScreen
import dev.notes.app.ui.library.LibraryScreen
import dev.notes.app.ui.settings.SettingsScreen
import dev.notes.app.ui.theme.Notes
import dev.notes.app.ui.theme.NotesTheme
import dev.notes.core.library.LibraryEntry

private sealed interface Screen {
    data object Library : Screen
    data object Settings : Screen
    data class Canvas(val entry: LibraryEntry, val page: Int?) : Screen
}

/**
 * Three destinations, held in plain state: library, canvas, settings. The open notebook is held as a
 * LibraryEntry (not saved across process death on purpose: after a kill the user lands in the library,
 * and the notebook's own autosave/recovery has already protected the content).
 */
@Composable
fun AppRoot() {
    val app = LocalContext.current.applicationContext as NotesApp
    val settings = app.settings
    val vm: LibraryViewModel = viewModel()
    var screen by remember { mutableStateOf<Screen>(Screen.Library) }

    NotesTheme(settings.appearance) {
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(Notes.colors.background)) {
            AnimatedContent(
                targetState = screen,
                transitionSpec = { fadeIn(tween(UI_ANIM_MS)) togetherWith fadeOut(tween(UI_ANIM_MS)) },
                contentKey = { s -> when (s) { is Screen.Canvas -> "canvas:${s.entry.id}"; Screen.Library -> "library"; Screen.Settings -> "settings" } },
                label = "screen",
            ) { target ->
                when (target) {
                    Screen.Library -> LibraryScreen(
                        vm = vm,
                        onOpen = { entry, page -> vm.opened(entry); screen = Screen.Canvas(entry, page) },
                        onSettings = { screen = Screen.Settings },
                    )
                    Screen.Settings -> SettingsScreen(vm) { screen = Screen.Library }
                    is Screen.Canvas -> CanvasScreen(
                        entry = target.entry,
                        initialPage = target.page,
                        onBack = { screen = Screen.Library },
                        // Runs when the canvas leaves composition, after the notebook has been flushed and closed.
                        onClosed = { vm.notebookClosed(target.entry.id) },
                    )
                }
            }
        }
    }
}
