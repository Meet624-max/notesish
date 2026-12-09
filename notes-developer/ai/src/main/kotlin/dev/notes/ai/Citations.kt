package dev.notes.ai

enum class ParagraphKind {
    /** Carries at least one valid citation. */
    FROM_NOTES,
    /** Starts with "General knowledge:". */
    GENERAL,
    /** No citation and not labelled; shown as unverified. */
    UNVERIFIED,
    /** Claims to come from the notes but cites nothing valid. */
    UNSUPPORTED_NOTES_CLAIM,
}

data class VerifiedParagraph(val text: String, val kind: ParagraphKind, val citedIds: List<String>)

class VerifiedAnswer(
    val paragraphs: List<VerifiedParagraph>,
    /** Citations the model made that match a supplied source, in order of first use. */
    val citations: List<Pair<String, SourceChunk>>,
    /** Ids the model cited that were never supplied. They are removed from the text. */
    val invalidIds: List<String>,
) {
    val hasProblems: Boolean
        get() = invalidIds.isNotEmpty() || paragraphs.any { it.kind == ParagraphKind.UNSUPPORTED_NOTES_CLAIM }
    val text: String get() = paragraphs.joinToString("\n\n") { it.text }
}

/**
 * Checks a model answer against the sources it was actually given. It cannot prove a claim is true;
 * it guarantees that every citation shown points at real material, and it marks paragraphs that
 * claim to come from the notes without a valid citation.
 */
object CitationValidator {
    private val CITE = Regex("\\[S(\\d{1,4})]")
    private val NOTES_CLAIM = Regex(
        "\\b(your notes|in your notebook|your handwriting|your pdf|you wrote|your transcript|according to your|as noted in)\\b",
        RegexOption.IGNORE_CASE,
    )

    fun validate(answer: String, sources: Map<String, SourceChunk>): VerifiedAnswer {
        val invalid = LinkedHashSet<String>()
        val used = LinkedHashMap<String, SourceChunk>()
        val paragraphs = ArrayList<VerifiedParagraph>()

        for (raw in answer.trim().split(Regex("\\n\\s*\\n"))) {
            if (raw.isBlank()) continue
            val ids = ArrayList<String>()
            val cleaned = CITE.replace(raw.trim()) { m ->
                val id = "S" + m.groupValues[1]
                val chunk = sources[id]
                if (chunk == null) {
                    invalid.add(id)
                    ""
                } else {
                    ids.add(id)
                    used.putIfAbsent(id, chunk)
                    m.value
                }
            }.replace(Regex("[ \\t]{2,}"), " ").replace(" .", ".").replace(" ,", ",")

            val kind = when {
                ids.isNotEmpty() -> ParagraphKind.FROM_NOTES
                cleaned.startsWith("General knowledge:", ignoreCase = true) -> ParagraphKind.GENERAL
                NOTES_CLAIM.containsMatchIn(cleaned) -> ParagraphKind.UNSUPPORTED_NOTES_CLAIM
                else -> ParagraphKind.UNVERIFIED
            }
            paragraphs.add(VerifiedParagraph(cleaned, kind, ids))
        }
        return VerifiedAnswer(paragraphs, used.map { it.key to it.value }, invalid.toList())
    }
}
