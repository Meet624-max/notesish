package dev.notes.app.ui.library

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.notes.app.data.LibraryViewModel
import dev.notes.app.data.Section
import dev.notes.app.ui.Chip
import dev.notes.app.ui.Glyph
import dev.notes.app.ui.GlyphIcon
import dev.notes.app.ui.Hairline
import dev.notes.app.ui.IconBtn
import dev.notes.app.ui.PrimaryButton
import dev.notes.app.ui.PressableBox
import dev.notes.app.ui.QuietButton
import dev.notes.app.ui.SectionLabel
import dev.notes.app.ui.formatBytes
import dev.notes.app.ui.theme.Notes
import dev.notes.core.library.EntryKind
import dev.notes.core.library.LibraryEntry
import dev.notes.core.library.SortKey
import dev.notes.core.library.SortSpec
import dev.notes.core.model.PageSize
import dev.notes.core.model.PageTemplate
import java.text.DateFormat
import java.util.Date

private enum class Dialogs { NONE, NEW, FOLDER, RENAME, BULK_RENAME, MOVE, TAGS, CONFIRM_DELETE, SORT }

@Composable
fun LibraryScreen(vm: LibraryViewModel, onOpen: (LibraryEntry, Int?) -> Unit, onSettings: () -> Unit) {
    val c = Notes.colors
    val settings = vm.settings
    var dialog by remember { mutableStateOf(Dialogs.NONE) }
    var target by remember { mutableStateOf<LibraryEntry?>(null) }
    var searching by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    val selecting = vm.selection.isNotEmpty()
    val exportTarget = remember { mutableStateOf<LibraryEntry?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val e = exportTarget.value
        if (uri != null && e != null) vm.exportNotebook(e, uri)
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.restoreFrom(uri)
    }

    BackHandler(enabled = selecting) { vm.selection = emptySet() }
    BackHandler(enabled = !selecting && (searching || vm.folderId != null || vm.section != Section.ALL || vm.tagFilter != null)) {
        when {
            searching -> { searching = false; vm.search("") }
            vm.tagFilter != null -> vm.tagFilter = null
            vm.section != Section.ALL -> vm.section = Section.ALL
            else -> vm.folderId = vm.entry(vm.folderId ?: "")?.parentId
        }
    }

    Column(Modifier.fillMaxSize().background(c.background).safeDrawingPadding()) {
        // ---------------------------------------------------------------- header
        if (selecting) {
            SelectionHeader(vm, onRename = { dialog = Dialogs.BULK_RENAME }, onMove = { dialog = Dialogs.MOVE }, onDelete = { dialog = Dialogs.CONFIRM_DELETE })
        } else {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Library", style = MaterialTheme.typography.headlineMedium, color = c.text, modifier = Modifier.weight(1f))
                IconBtn(if (settings.gridView) Glyph.LIST else Glyph.GRID, if (settings.gridView) "Switch to list view" else "Switch to grid view", { settings.gridView = !settings.gridView })
                IconBtn(Glyph.SORT, "Sort", { dialog = Dialogs.SORT })
                IconBtn(Glyph.IMPORT, "Import notebook or backup", { importLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) })
                IconBtn(Glyph.SLIDERS, "Settings", onSettings)
            }
            SearchField(vm.query, { searching = it.isNotEmpty() || searching; vm.search(it) }, onFocus = { searching = true })
        }

        // ---------------------------------------------------------------- sections
        if (!selecting && !searching) {
            LazyRow(Modifier.padding(top = 4.dp), contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(Section.entries.toList()) { s -> Chip(s.label, vm.section == s && vm.tagFilter == null, { vm.section = s; vm.tagFilter = null; vm.folderId = null }) }
                items(vm.tags) { t -> Chip("# $t", vm.tagFilter == t, { vm.section = Section.ALL; vm.tagFilter = if (vm.tagFilter == t) null else t }) }
            }
            if (vm.section == Section.ALL && vm.folderId != null) Breadcrumb(vm)
        }

        // ---------------------------------------------------------------- body
        Box(Modifier.weight(1f)) {
            when {
                searching && vm.query.isNotBlank() -> SearchResults(vm, onOpen)
                !vm.loaded -> Unit
                else -> {
                    val items = vm.visible
                    if (items.isEmpty()) EmptyState(vm)
                    else if (settings.gridView) {
                        LazyVerticalGrid(
                            GridCells.Adaptive(168.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 112.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            items(items, key = { it.id }) { e ->
                                EntryCard(vm, e, vm.selection, onClick = { clicked(vm, e, onOpen) }, onLong = { toggleSel(vm, e.id) }, menu = menuFor == e.id,
                                    onMenu = { menuFor = if (it) e.id else null },
                                    actions = { act -> handle(act, vm, e, { target = e }, { dialog = it }, exportTarget, exportLauncher::launch) })
                            }
                        }
                    } else {
                        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 112.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(items, key = { it.id }) { e ->
                                EntryRow(vm, e, vm.selection, onClick = { clicked(vm, e, onOpen) }, onLong = { toggleSel(vm, e.id) }, menu = menuFor == e.id,
                                    onMenu = { menuFor = if (it) e.id else null },
                                    actions = { act -> handle(act, vm, e, { target = e }, { dialog = it }, exportTarget, exportLauncher::launch) })
                            }
                        }
                    }
                }
            }

            if (!selecting && vm.section != Section.TRASH) {
                Row(Modifier.align(Alignment.BottomEnd).padding(20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.height(52.dp).clip(RoundedCornerShape(16.dp)).background(c.elevated).border(1.dp, c.border, RoundedCornerShape(16.dp))
                            .clickable { dialog = Dialogs.FOLDER }.padding(horizontal = 14.dp), contentAlignment = Alignment.Center,
                    ) { GlyphIcon(Glyph.FOLDER, c.text) }
                    Row(
                        Modifier.height(52.dp).clip(RoundedCornerShape(16.dp)).background(c.accent).clickable { dialog = Dialogs.NEW }.padding(horizontal = 18.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) { GlyphIcon(Glyph.PLUS, c.background); Text("New notebook", color = c.background, style = MaterialTheme.typography.labelLarge) }
                }
            }
        }

        StorageFooter(vm)
    }

    // -------------------------------------------------------------------- dialogs
    when (dialog) {
        Dialogs.NEW -> NewNotebookDialog(onDismiss = { dialog = Dialogs.NONE }) { prefix, infinite, tpl, paper, land ->
            dialog = Dialogs.NONE
            vm.createNotebook(prefix, infinite, tpl, paper, land) { e -> onOpen(e, null) }
        }
        Dialogs.FOLDER -> TextPrompt("New folder", "Folder name", "", "Create", { dialog = Dialogs.NONE }) { vm.createFolder(it); dialog = Dialogs.NONE }
        Dialogs.RENAME -> target?.let { t -> TextPrompt("Rename", "Name", t.title, "Rename", { dialog = Dialogs.NONE }) { vm.rename(t, it); dialog = Dialogs.NONE } }
        Dialogs.TAGS -> target?.let { t -> TextPrompt("Tags", "Comma-separated tags", t.tags.joinToString(", "), "Save", { dialog = Dialogs.NONE }) { vm.setTags(t, it.split(',')); dialog = Dialogs.NONE } }
        Dialogs.BULK_RENAME -> TextPrompt("Rename ${vm.selection.size} items", "Pattern, e.g. Physics {n}", "Notes {n}", "Rename", { dialog = Dialogs.NONE }) { vm.bulkRename(it, 1); vm.selection = emptySet(); dialog = Dialogs.NONE }
        Dialogs.MOVE -> {
            val ids = vm.selection.ifEmpty { setOfNotNull(target?.id) }
            MoveDialog(vm, ids, onDismiss = { dialog = Dialogs.NONE }) { dest -> vm.move(ids, dest); vm.selection = emptySet(); dialog = Dialogs.NONE }
        }
        Dialogs.SORT -> SortDialog(vm) { dialog = Dialogs.NONE }
        Dialogs.CONFIRM_DELETE -> {
            val permanent = vm.section == Section.TRASH
            val ids = vm.selection.ifEmpty { setOfNotNull(target?.id) }
            AlertDialog(
                onDismissRequest = { dialog = Dialogs.NONE }, containerColor = c.elevated,
                title = { Text(if (permanent) "Delete forever?" else "Move to Recently deleted?") },
                text = { Text(if (permanent) "${ids.size} item(s) will be permanently removed. This cannot be undone." else "You can restore ${ids.size} item(s) for 30 days.") },
                confirmButton = { QuietButton(if (permanent) "Delete forever" else "Move", { if (permanent) vm.deleteForever(ids) else vm.trash(ids); dialog = Dialogs.NONE }, destructive = true) },
                dismissButton = { QuietButton("Cancel", { dialog = Dialogs.NONE }) },
            )
        }
        else -> Unit
    }

    vm.message?.let { m ->
        LaunchedEffect(m) { kotlinx.coroutines.delay(5000); if (vm.message == m) vm.message = null }
        Box(Modifier.fillMaxSize().safeDrawingPadding().padding(bottom = 96.dp), contentAlignment = Alignment.BottomCenter) {
            Row(
                Modifier.padding(16.dp).clip(RoundedCornerShape(14.dp)).background(c.toolbar).border(1.dp, c.border, RoundedCornerShape(14.dp)).padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) { Text(m, color = c.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 12.dp)); QuietButton("OK", { vm.message = null }) }
        }
    }
}

// ============================================================================ helpers

private fun clicked(vm: LibraryViewModel, e: LibraryEntry, onOpen: (LibraryEntry, Int?) -> Unit) {
    when {
        vm.selection.isNotEmpty() -> toggleSel(vm, e.id)
        e.isDeleted -> toggleSel(vm, e.id)
        e.isFolder -> { vm.section = Section.ALL; vm.tagFilter = null; vm.folderId = e.id }
        else -> onOpen(e, null)
    }
}

private fun toggleSel(vm: LibraryViewModel, id: String) {
    vm.selection = if (id in vm.selection) vm.selection - id else vm.selection + id
}

private enum class Act { RENAME, PIN, FAV, TAGS, DUPLICATE, MOVE, EXPORT, DELETE, RESTORE, DELETE_FOREVER }

private fun handle(
    a: Act, vm: LibraryViewModel, e: LibraryEntry, setTarget: () -> Unit, open: (Dialogs) -> Unit,
    exportTarget: androidx.compose.runtime.MutableState<LibraryEntry?>, launchExport: (String) -> Unit,
) {
    setTarget()
    when (a) {
        Act.RENAME -> open(Dialogs.RENAME)
        Act.PIN -> vm.togglePin(e)
        Act.FAV -> vm.toggleFavourite(e)
        Act.TAGS -> open(Dialogs.TAGS)
        Act.DUPLICATE -> vm.duplicate(setOf(e.id))
        Act.MOVE -> { vm.selection = emptySet(); open(Dialogs.MOVE) }
        Act.EXPORT -> { exportTarget.value = e; launchExport(e.title.replace(Regex("[^A-Za-z0-9 _-]"), "_") + ".ndnb.zip") }
        Act.DELETE -> { vm.selection = setOf(e.id); open(Dialogs.CONFIRM_DELETE) }
        Act.RESTORE -> vm.restore(setOf(e.id))
        Act.DELETE_FOREVER -> { vm.selection = setOf(e.id); open(Dialogs.CONFIRM_DELETE) }
    }
}

private fun stamp(ms: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ms))

@Composable
private fun EntryMenu(e: LibraryEntry, open: Boolean, onMenu: (Boolean) -> Unit, actions: (Act) -> Unit) {
    @Composable fun Item(label: String, a: Act) = DropdownMenuItem(text = { Text(label) }, onClick = { onMenu(false); actions(a) })
    DropdownMenu(expanded = open, onDismissRequest = { onMenu(false) }) {
        if (e.isDeleted) {
            Item("Restore", Act.RESTORE); Item("Delete forever", Act.DELETE_FOREVER)
        } else {
            Item("Rename", Act.RENAME)
            Item(if (e.pinned) "Unpin" else "Pin", Act.PIN)
            Item(if (e.favorite) "Remove from favourites" else "Add to favourites", Act.FAV)
            if (!e.isFolder) { Item("Tags…", Act.TAGS); Item("Duplicate", Act.DUPLICATE) }
            Item("Move to…", Act.MOVE)
            if (!e.isFolder) Item("Export…", Act.EXPORT)
            Item("Delete", Act.DELETE)
        }
    }
}

private fun kindGlyph(e: LibraryEntry) = when (e.kind) {
    EntryKind.FOLDER -> Glyph.FOLDER
    EntryKind.NOTEBOOK_INFINITE -> Glyph.INFINITE
    else -> Glyph.NOTE
}

@Composable
private fun EntryCard(
    vm: LibraryViewModel, e: LibraryEntry, selection: Set<String>, onClick: () -> Unit, onLong: () -> Unit,
    menu: Boolean, onMenu: (Boolean) -> Unit, actions: (Act) -> Unit,
) {
    val c = Notes.colors
    val selected = e.id in selection
    Box {
        PressableBox(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.elevated)
                .border(if (selected) 2.dp else 1.dp, if (selected) c.accent else c.border, RoundedCornerShape(16.dp)),
            onClick = onClick, onLongClick = onLong,
        ) {
            Column {
                Box(Modifier.fillMaxWidth().aspectRatio(1.35f).background(c.surface), contentAlignment = Alignment.Center) {
                    GlyphIcon(kindGlyph(e), c.accent, size = 40.dp)
                    Row(Modifier.align(Alignment.TopEnd).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (e.pinned) GlyphIcon(Glyph.PIN, c.accent2, size = 16.dp, filled = true)
                        if (e.favorite) GlyphIcon(Glyph.STAR, c.accent2, size = 16.dp, filled = true)
                    }
                    if (selected) Box(Modifier.align(Alignment.TopStart).padding(8.dp).size(22.dp).clip(RoundedCornerShape(11.dp)).background(c.accent), contentAlignment = Alignment.Center) { GlyphIcon(Glyph.CHECK, c.background, size = 14.dp) }
                }
                Column(Modifier.padding(12.dp)) {
                    Text(e.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium, color = c.text)
                    Spacer(Modifier.height(4.dp))
                    Text(meta(vm, e), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, maxLines = 2)
                }
            }
        }
        Box(Modifier.align(Alignment.BottomEnd)) {
            if (selection.isEmpty()) IconBtn(Glyph.MORE, "Actions for ${e.title}", { onMenu(true) })
            EntryMenu(e, menu, onMenu, actions)
        }
    }
}

@Composable
private fun EntryRow(
    vm: LibraryViewModel, e: LibraryEntry, selection: Set<String>, onClick: () -> Unit, onLong: () -> Unit,
    menu: Boolean, onMenu: (Boolean) -> Unit, actions: (Act) -> Unit,
) {
    val c = Notes.colors
    val selected = e.id in selection
    PressableBox(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.elevated)
            .border(if (selected) 2.dp else 1.dp, if (selected) c.accent else c.border, RoundedCornerShape(14.dp)),
        onClick = onClick, onLongClick = onLong,
    ) {
        Row(Modifier.padding(start = 14.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            GlyphIcon(kindGlyph(e), c.accent, size = 28.dp)
            Column(Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 6.dp)) {
                Text(e.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium, color = c.text)
                Text(meta(vm, e), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, maxLines = 2)
            }
            if (e.pinned) GlyphIcon(Glyph.PIN, c.accent2, size = 16.dp, filled = true)
            if (e.favorite) GlyphIcon(Glyph.STAR, c.accent2, size = 16.dp, filled = true)
            Box {
                if (selection.isEmpty()) IconBtn(Glyph.MORE, "Actions for ${e.title}", { onMenu(true) })
                EntryMenu(e, menu, onMenu, actions)
            }
        }
    }
}

private fun meta(vm: LibraryViewModel, e: LibraryEntry): String =
    if (e.isFolder) "${vm.entries.count { it.parentId == e.id && !it.isDeleted }} items · modified ${stamp(e.modifiedAt)}"
    else "${e.pageCount} ${if (e.pageCount == 1) "page" else "pages"} · ${formatBytes(e.sizeBytes)}\nCreated ${stamp(e.createdAt)} · modified ${stamp(e.modifiedAt)}"

@Composable
private fun SearchField(value: String, onChange: (String) -> Unit, onFocus: () -> Unit) {
    val c = Notes.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).height(48.dp).clip(RoundedCornerShape(14.dp)).background(c.surface).border(1.dp, c.border, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphIcon(Glyph.SEARCH, c.textSecondary, size = 20.dp)
        Spacer(Modifier.width(10.dp))
        androidx.compose.foundation.text.BasicTextField(
            value = value, onValueChange = onChange, singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.text),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(c.accent),
            modifier = Modifier.weight(1f).onFocusChanged { if (it.isFocused) onFocus() },
            decorationBox = { inner -> Box { if (value.isEmpty()) Text("Search titles, notes, tags…", color = c.textSecondary, style = MaterialTheme.typography.bodyLarge); inner() } },
        )
        if (value.isNotEmpty()) IconBtn(Glyph.CLOSE, "Clear search", { onChange("") })
    }
}

@Composable
private fun SearchResults(vm: LibraryViewModel, onOpen: (LibraryEntry, Int?) -> Unit) {
    val c = Notes.colors
    if (vm.hits.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("No matches in titles, folders, tags or typed text.", color = c.textSecondary, modifier = Modifier.padding(32.dp)) }
        return
    }
    Column(Modifier.fillMaxSize()) {
        Text(
            "Handwriting, PDF and image text are not searchable yet; they need the recognition features planned for a later phase.",
            Modifier.padding(horizontal = 20.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall, color = c.textSecondary,
        )
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(vm.hits, key = { it.doc.key }) { h ->
                val e = vm.entry(h.doc.notebookId)
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.elevated).border(1.dp, c.border, RoundedCornerShape(14.dp))
                        .clickable {
                            if (e != null) {
                                if (e.isFolder) { vm.folderId = e.id; vm.section = Section.ALL; vm.search("") } else onOpen(e, if (h.doc.page > 0) h.doc.page - 1 else null)
                            }
                        }.padding(14.dp),
                ) {
                    Text(h.doc.notebookTitle, style = MaterialTheme.typography.titleMedium, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (h.doc.page > 0) "Page ${h.doc.page}" else h.doc.kind.name.lowercase().replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.labelMedium, color = c.accent)
                    if (h.doc.page > 0) Text(h.snippet, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
    }
}

@Composable
private fun Breadcrumb(vm: LibraryViewModel) {
    val c = Notes.colors
    Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        QuietButton("All", { vm.folderId = null })
        for (f in vm.breadcrumb) { Text("›", color = c.textSecondary); QuietButton(f.title, { vm.folderId = f.id }) }
    }
}

@Composable
private fun EmptyState(vm: LibraryViewModel) {
    val c = Notes.colors
    Column(Modifier.fillMaxSize().padding(40.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        GlyphIcon(Glyph.NOTE, c.border, size = 56.dp)
        Spacer(Modifier.height(12.dp))
        Text(
            when (vm.section) {
                Section.TRASH -> "Nothing deleted"
                Section.PINNED -> "Pin a notebook to keep it here"
                Section.FAVOURITES -> "Star a notebook to find it here"
                Section.RECENT -> "Notebooks you open appear here"
                else -> if (vm.tagFilter != null) "No notebooks with this tag" else "Start your first notebook"
            },
            style = MaterialTheme.typography.titleMedium, color = c.textSecondary,
        )
    }
}

@Composable
private fun StorageFooter(vm: LibraryViewModel) {
    val c = Notes.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)) {
        Text("${formatBytes(vm.totalBytes)} used by notebooks · ${formatBytes(vm.freeBytes)} free on device", style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
    }
}

@Composable
private fun SelectionHeader(vm: LibraryViewModel, onRename: () -> Unit, onMove: () -> Unit, onDelete: () -> Unit) {
    val c = Notes.colors
    val trash = vm.section == Section.TRASH
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(Glyph.CLOSE, "Cancel selection", { vm.selection = emptySet() })
        Text("${vm.selection.size} selected", Modifier.weight(1f).padding(horizontal = 8.dp), style = MaterialTheme.typography.titleMedium, color = c.text)
        if (trash) {
            QuietButton("Restore", { vm.restore(vm.selection) })
            QuietButton("Delete forever", onDelete, destructive = true)
        } else {
            IconBtn(Glyph.NOTE, "Rename selected", onRename)
            IconBtn(Glyph.COPY, "Duplicate selected", { vm.duplicate(vm.selection) })
            IconBtn(Glyph.FOLDER, "Move selected", onMove)
            IconBtn(Glyph.TRASH, "Delete selected", onDelete, tint = c.destructive)
        }
    }
}

// ============================================================================ dialogs

@Composable
private fun TextPrompt(title: String, label: String, initial: String, confirm: String, onDismiss: () -> Unit, onSubmit: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = Notes.colors.elevated,
        title = { Text(title) },
        text = { OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true) },
        confirmButton = { QuietButton(confirm, { onSubmit(text) }, enabled = text.isNotBlank() || title == "Tags") },
        dismissButton = { QuietButton("Cancel", onDismiss) },
    )
}

@Composable
private fun NewNotebookDialog(onDismiss: () -> Unit, onCreate: (String, Boolean, PageTemplate, PageSize, Boolean) -> Unit) {
    val c = Notes.colors
    var prefix by remember { mutableStateOf("Notes") }
    var infinite by remember { mutableStateOf(false) }
    var template by remember { mutableStateOf(PageTemplate.RULED) }
    var paper by remember { mutableStateOf(PageSize.A4) }
    var landscape by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = c.elevated,
        title = { Text("New notebook") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(prefix, { prefix = it }, Modifier.fillMaxWidth(), label = { Text("Name prefix") }, singleLine = true)
                Text("The title adds today's date and time, e.g. “$prefix — 25 Nov 2026, 2:35 PM”. You can rename it any time.", style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = 6.dp))
                SectionLabel("Canvas")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("Pages", !infinite, { infinite = false }); Chip("Infinite canvas", infinite, { infinite = true })
                }
                if (!infinite) {
                    SectionLabel("Page size")
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(PageSize.presets) { p -> Chip(p.label, paper == p, { paper = p }) } }
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chip("Portrait", !landscape, { landscape = false }); Chip("Landscape", landscape, { landscape = true })
                    }
                }
                SectionLabel("Paper")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(PageTemplate.entries.toList()) { t -> Chip(t.label, template == t, { template = t }) } }
            }
        },
        confirmButton = { PrimaryButton("Create", { onCreate(prefix, infinite, template, paper, landscape && !infinite) }) },
        dismissButton = { QuietButton("Cancel", onDismiss) },
    )
}

@Composable
private fun MoveDialog(vm: LibraryViewModel, moving: Set<String>, onDismiss: () -> Unit, onPick: (String?) -> Unit) {
    val c = Notes.colors
    val folders = vm.entries.filter { it.isFolder && !it.isDeleted && it.id !in moving }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = c.elevated,
        title = { Text("Move to") },
        text = {
            LazyColumn(Modifier.heightIn(max = 320.dp)) {
                item { Text("Top level", Modifier.fillMaxWidth().clickable { onPick(null) }.padding(vertical = 14.dp), color = c.text) ; Hairline() }
                items(folders, key = { it.id }) { f ->
                    Text(f.title, Modifier.fillMaxWidth().clickable { onPick(f.id) }.padding(vertical = 14.dp), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Hairline()
                }
            }
        },
        confirmButton = {}, dismissButton = { QuietButton("Cancel", onDismiss) },
    )
}

@Composable
private fun SortDialog(vm: LibraryViewModel, onDismiss: () -> Unit) {
    val c = Notes.colors
    val s = vm.settings.sort
    val options = listOf(
        SortKey.MODIFIED to "Last modified", SortKey.CREATED to "Creation date", SortKey.NAME to "Name",
        SortKey.SIZE to "File size", SortKey.OPENED to "Recently opened", SortKey.TYPE to "Note type", SortKey.CUSTOM to "Custom order",
    )
    fun dirLabel(k: SortKey, asc: Boolean) = when (k) {
        SortKey.NAME -> if (asc) "A–Z" else "Z–A"
        SortKey.SIZE -> if (asc) "Smallest first" else "Largest first"
        SortKey.CREATED, SortKey.MODIFIED, SortKey.OPENED -> if (asc) "Oldest first" else "Newest first"
        else -> if (asc) "Ascending" else "Descending"
    }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = c.elevated,
        title = { Text("Sort by") },
        text = {
            Column {
                LazyColumn(Modifier.heightIn(max = 280.dp)) {
                    items(options) { (k, name) ->
                        Row(Modifier.fillMaxWidth().clickable { vm.settings.sort = SortSpec(k, s.ascending) }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(name, Modifier.weight(1f), color = if (s.key == k) c.accent else c.text)
                            if (s.key == k) GlyphIcon(Glyph.CHECK, c.accent, size = 18.dp)
                        }
                    }
                }
                Hairline(Modifier.padding(vertical = 8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip(dirLabel(s.key, true), s.ascending, { vm.settings.sort = SortSpec(s.key, true) })
                    Chip(dirLabel(s.key, false), !s.ascending, { vm.settings.sort = SortSpec(s.key, false) })
                }
            }
        },
        confirmButton = { PrimaryButton("Done", onDismiss) },
    )
}
