package dev.notes.app

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.notes.ai.AiService
import dev.notes.ai.ClaudeConfig
import dev.notes.ai.ClaudeProvider
import dev.notes.ai.ProviderRegistry
import dev.notes.app.data.SecureKeyStore
import dev.notes.app.data.Settings
import dev.notes.app.ink.StylusObservations
import dev.notes.core.store.NotebookStore
import java.io.File

class NotesApp : Application() {
    lateinit var store: NotebookStore
        private set
    lateinit var settings: Settings
        private set
    lateinit var keys: SecureKeyStore
        private set

    /** Last stylus capabilities actually observed on this device (shown in Settings). */
    var stylusObs by mutableStateOf(StylusObservations())

    override fun onCreate() {
        super.onCreate()
        store = NotebookStore(File(filesDir, "library"))
        settings = Settings(this)
        keys = SecureKeyStore(this)
    }

    /** Built on demand so Settings changes (model, endpoint) apply to the next request. */
    fun aiService(): AiService {
        val registry = ProviderRegistry()
        registry.register(ClaudeProvider(ClaudeConfig(baseUrl = settings.aiBaseUrl, model = settings.aiModel), keys))
        return AiService(registry)
    }
}
