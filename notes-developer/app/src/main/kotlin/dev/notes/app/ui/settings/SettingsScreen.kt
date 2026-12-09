package dev.notes.app.ui.settings

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.notes.ai.ClaudeProvider
import dev.notes.app.NotesApp
import dev.notes.app.data.Appearance
import dev.notes.app.data.LibraryViewModel
import dev.notes.app.ink.CanvasTool
import dev.notes.app.ink.FingerMode
import dev.notes.app.ink.PaperTheme
import dev.notes.app.ui.Chip
import dev.notes.app.ui.Glyph
import dev.notes.app.ui.Hairline
import dev.notes.app.ui.IconBtn
import dev.notes.app.ui.LabeledSlider
import dev.notes.app.ui.PrimaryButton
import dev.notes.app.ui.QuietButton
import dev.notes.app.ui.SectionLabel
import dev.notes.app.ui.SwitchRow
import dev.notes.app.ui.canvas.label
import dev.notes.app.ui.formatBytes
import dev.notes.app.ui.theme.Notes

@Composable
fun SettingsScreen(vm: LibraryViewModel, onBack: () -> Unit) {
    val c = Notes.colors
    val app = LocalContext.current.applicationContext as NotesApp
    val s = app.settings
    BackHandler(onBack = onBack)

    val backupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri -> if (uri != null) vm.backupAll(uri) }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.restoreFrom(uri) }

    Column(Modifier.fillMaxSize().background(c.background).safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Glyph.BACK, "Back", onBack)
            Text("Settings", style = MaterialTheme.typography.titleLarge, color = c.text, modifier = Modifier.padding(start = 6.dp))
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 40.dp)) {

            // ------------------------------------------------------------ appearance
            SectionLabel("Appearance")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (a in Appearance.entries) Chip(a.name.lowercase().replaceFirstChar { it.uppercase() }, s.appearance == a, { s.appearance = a })
            }
            SectionLabel("Page paper")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("Light paper", s.paper == PaperTheme.LIGHT, { s.paper = PaperTheme.LIGHT })
                Chip("Dark paper", s.paper == PaperTheme.DARK, { s.paper = PaperTheme.DARK })
            }
            Note("Dark paper is a different page colour, not a filter: ink colours are stored as chosen and are not inverted.")

            // ------------------------------------------------------------ writing
            SectionLabel("Writing and input")
            Text("Finger on the canvas", style = MaterialTheme.typography.bodyLarge, color = c.text, modifier = Modifier.padding(top = 4.dp))
            Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("Scroll / zoom", s.fingerMode == FingerMode.SCROLL, { s.fingerMode = FingerMode.SCROLL })
                Chip("Draw", s.fingerMode == FingerMode.DRAW, { s.fingerMode = FingerMode.DRAW })
                Chip("Ignore", s.fingerMode == FingerMode.IGNORE, { s.fingerMode = FingerMode.IGNORE })
            }
            Note("While a stylus is active (and for a short moment after), touches are treated as a resting palm and ignored.")
            SwitchRow("Hold to straighten shape", "Pause at the end of a line, circle or box to snap it to a clean shape. Not applied to the highlighter.", s.holdToShape) { s.holdToShape = it }
            SwitchRow("Scribble to erase", "Experimental. Scribbling over ink removes it. Off by default because dense handwriting can trigger it.", s.scribbleToErase) { s.scribbleToErase = it }
            SwitchRow("Left-handed layout", "Mirrors where the toolbar docks by default.", s.leftHanded) { s.leftHanded = it }
            LabeledSlider("Palm guard at screen edges", s.edgeGuardDp, 0f..48f, { s.edgeGuardDp = it }, "${s.edgeGuardDp.toInt()} dp")

            Text("Stylus side button", style = MaterialTheme.typography.bodyLarge, color = c.text, modifier = Modifier.padding(top = 12.dp))
            Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (t in listOf(CanvasTool.ERASER, CanvasTool.LASSO, CanvasTool.HAND)) Chip(t.label(), s.stylusButtonTool == t, { s.stylusButtonTool = t })
            }
            val obs = app.stylusObs
            Spacer(Modifier.height(10.dp))
            Card {
                Text("Observed on this device", style = MaterialTheme.typography.titleMedium, color = c.text)
                Text(
                    "Nothing is assumed. These update only when your stylus actually reports the signal while you write.",
                    style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
                )
                ObsRow("Stylus detected", obs.stylusSeen)
                ObsRow("Pressure varies", obs.pressureVaries)
                ObsRow("Tilt reported", obs.tiltSeen)
                ObsRow("Side button reported", obs.buttonSeen)
                if (!obs.stylusSeen) Text("Write with your stylus on a notebook page to populate this.", style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = 6.dp))
            }

            // ------------------------------------------------------------ toolbar
            SectionLabel("Toolbar order")
            Note("The first tools stay visible; the rest sit under the ⋯ menu.")
            val order = s.toolOrder
            for ((i, t) in order.withIndex()) {
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${i + 1}", color = c.textSecondary, modifier = Modifier.padding(end = 12.dp))
                    Text(t.label(), color = c.text, modifier = Modifier.weight(1f))
                    IconBtn(Glyph.CHEVRON_DOWN, "Move ${t.label()} down", { s.toolOrder = swap(order, i, i + 1) }, enabled = i < order.size - 1)
                    IconBtn(Glyph.BACK, "Move ${t.label()} earlier", { s.toolOrder = swap(order, i, i - 1) }, enabled = i > 0)
                }
            }

            // ------------------------------------------------------------ performance
            SectionLabel("Performance")
            SwitchRow("Performance mode", "Skips decorative effects (glow, grain) while writing to save battery and keep a heavy page responsive.", s.performanceMode) { s.performanceMode = it }
            SwitchRow("Show input timing overlay", "Shows how long it takes from a pen event to our drawing finishing. It excludes display scan-out, so true pen-to-pixel latency is higher.", s.showMetrics) { s.showMetrics = it }

            // ------------------------------------------------------------ AI
            SectionLabel("AI assistant (Claude)")
            AiSection(app)

            // ------------------------------------------------------------ data
            SectionLabel("Backup and storage")
            Card {
                Text("${formatBytes(vm.totalBytes)} used by notebooks", color = c.text, style = MaterialTheme.typography.bodyLarge)
                Text("${formatBytes(vm.freeBytes)} free on this device", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                Text(
                    "Notebooks are stored only on this device. Saving happens continuously; a backup is the only protection against losing the device or clearing app data.",
                    color = c.textSecondary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp),
                )
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton("Back up all", { backupLauncher.launch("notes-developer-backup.ndnb.zip") })
                    QuietButton("Restore…", { restoreLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) })
                }
                Text("Restoring never overwrites: restored notebooks are added as new copies.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
            }

            SectionLabel("About")
            Text("Notes Developer — local-first handwriting notes. Free, no ads, no account, no analytics.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun swap(l: List<CanvasTool>, a: Int, b: Int): List<CanvasTool> =
    if (b !in l.indices || a !in l.indices) l else l.toMutableList().also { val t = it[a]; it[a] = it[b]; it[b] = t }

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = Notes.colors.textSecondary, modifier = Modifier.padding(top = 6.dp, bottom = 4.dp))
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    val c = Notes.colors
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.elevated).border(1.dp, c.border, RoundedCornerShape(16.dp)).padding(16.dp)) { content() }
}

@Composable
private fun ObsRow(label: String, seen: Boolean) {
    val c = Notes.colors
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, Modifier.weight(1f), color = c.text, style = MaterialTheme.typography.bodyMedium)
        Text(if (seen) "Yes" else "Not seen yet", color = if (seen) c.accent2 else c.textSecondary, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun AiSection(app: NotesApp) {
    val c = Notes.colors
    val s = app.settings
    var hasKey by remember { mutableStateOf(app.keys.hasKey(ClaudeProvider.ID)) }
    var keyText by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf(false) }

    Card {
        Text(
            "Bring your own Anthropic API key. It is encrypted with a key held in the Android Keystore, stays on this device, and is sent only to the endpoint below. " +
                "AI is off until you add a key; nothing is sent without you starting a request.",
            style = MaterialTheme.typography.bodySmall, color = c.textSecondary,
        )
        Spacer(Modifier.height(10.dp))
        if (hasKey && !editing) {
            Text("API key saved", color = c.accent2, style = MaterialTheme.typography.bodyLarge)
            Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuietButton("Replace", { editing = true })
                QuietButton("Remove", { app.keys.set(ClaudeProvider.ID, null); hasKey = false }, destructive = true)
            }
        } else {
            OutlinedTextField(
                keyText, { keyText = it.trim() }, Modifier.fillMaxWidth(), label = { Text("Anthropic API key") },
                singleLine = true, visualTransformation = PasswordVisualTransformation(),
            )
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Save key", { app.keys.set(ClaudeProvider.ID, keyText); keyText = ""; hasKey = true; editing = false }, enabled = keyText.length >= 20)
                if (editing) QuietButton("Cancel", { editing = false; keyText = "" })
            }
        }
        Hairline(Modifier.padding(vertical = 14.dp))
        OutlinedTextField(s.aiModel, { s.aiModel = it.trim() }, Modifier.fillMaxWidth(), label = { Text("Model") }, singleLine = true)
        Text("Model names change over time. If requests fail with “model not found”, check the current name in Anthropic's documentation and paste it here.", style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp, bottom = 10.dp))
        OutlinedTextField(s.aiBaseUrl, { s.aiBaseUrl = it.trim() }, Modifier.fillMaxWidth(), label = { Text("API endpoint") }, singleLine = true)
        Text("Must be https (plain http is accepted only for localhost testing).", style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp, bottom = 10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(s.priceInput, { s.priceInput = it.filter { ch -> ch.isDigit() || ch == '.' } }, Modifier.weight(1f), label = { Text("USD / 1M input tokens") }, singleLine = true)
            OutlinedTextField(s.priceOutput, { s.priceOutput = it.filter { ch -> ch.isDigit() || ch == '.' } }, Modifier.weight(1f), label = { Text("USD / 1M output tokens") }, singleLine = true)
        }
        Text(
            "Prices are yours to enter; the app does not guess them. With prices set, an estimated maximum cost is shown before each request. Without them it shows only the size of what will be sent.",
            style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = 6.dp),
        )
        Text(
            "The AI panels (summaries, questions over your notes, study material) are not in this build yet; the secure provider layer and key storage are.",
            style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = 6.dp),
        )
    }
}
