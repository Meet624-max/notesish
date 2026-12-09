package dev.notes.ai

/** How much of the user's material may be sent to the provider for one request. */
enum class ContextLevel(val label: String) {
    SELECTION("Selected content"),
    PAGE("Current page"),
    NOTEBOOK("Current notebook"),
    LIBRARY("Selected library"),
}

enum class Origin(val label: String) {
    NOTES("Typed or handwritten note"),
    PDF("Imported PDF"),
    OCR("Recognised text"),
    TRANSCRIPT("Audio transcript"),
}

/** A piece of the user's own material. Text only ever leaves the device inside a request the user triggered. */
data class SourceChunk(
    val notebookId: String,
    val notebookTitle: String,
    /** 1-based page number, or 0 if not page-specific. */
    val page: Int,
    val origin: Origin,
    val text: String,
)

/** One-tap contextual actions from the selection menu. The instruction text is sent to the model. */
enum class AiAction(val label: String, val instruction: String) {
    EXPLAIN("Explain", "Explain the selected material clearly for a student."),
    SIMPLIFY("Simplify", "Rewrite the selected material in simpler words without losing meaning."),
    SUMMARISE("Summarise", "Summarise the selected material in a few short points."),
    SOLVE("Solve", "Solve the problem in the selected material. Show each step."),
    TRANSLATE("Translate", "Translate the selected material. If it is English translate to Hindi, otherwise to English."),
    CORRECT("Correct", "Correct spelling, grammar and factual slips in the selected material. List each change."),
    IMPROVE("Improve", "Improve clarity and structure of the selected material while keeping its meaning."),
    EXPAND("Expand", "Expand the selected material with more detail and one worked example."),
    EXAMPLES("Create examples", "Create three practical examples for the selected material."),
    QUESTIONS("Generate questions", "Write five practice questions with answers about the selected material."),
    KEY_POINTS("Extract key points", "Extract the key points of the selected material as a short list."),
    FLASHCARDS("Flashcards", "Create flashcards (front / back) covering the selected material."),
    MCQ("MCQs", "Write five multiple-choice questions with four options each and mark the correct one."),
}

class AiRequest(
    /** What the user wants done or asked. */
    val instruction: String,
    val sources: List<SourceChunk>,
    val level: ContextLevel,
    /** When false the model is told to answer only from the sources. */
    val allowGeneralKnowledge: Boolean = true,
    val maxOutputTokens: Int = 1024,
)

/** Prompt ready to send, with the table that maps source ids ("S1") back to real chunks. */
class BuiltPrompt(
    val system: String,
    val user: String,
    val sources: Map<String, SourceChunk>,
)

sealed interface ProviderResult {
    data class Success(val text: String, val inputTokens: Int?, val outputTokens: Int?) : ProviderResult
    data class Failure(val kind: FailureKind, val message: String, val retryAfterSeconds: Int? = null) : ProviderResult
}

enum class FailureKind { NO_KEY, AUTH, RATE_LIMIT, OVERLOADED, BAD_REQUEST, SERVER, NETWORK, INSECURE_ENDPOINT, BAD_RESPONSE }

/** Implement this to add another provider (OpenAI-compatible, self-hosted, on-device model). */
interface AiProvider {
    val id: String
    val displayName: String
    /** Blocking. Call from a background dispatcher. */
    fun complete(prompt: BuiltPrompt, maxOutputTokens: Int): ProviderResult
}

/** Secret storage supplied by the host app (Android Keystore-backed). Keys never live in source or the APK. */
interface ApiKeyStore {
    fun get(providerId: String): String?
    fun set(providerId: String, key: String?)
}

class ProviderRegistry {
    private val map = LinkedHashMap<String, AiProvider>()
    fun register(p: AiProvider) { map[p.id] = p }
    fun get(id: String): AiProvider? = map[id]
    fun all(): List<AiProvider> = map.values.toList()
}
