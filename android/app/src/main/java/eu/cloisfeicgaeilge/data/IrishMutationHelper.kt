package eu.cloisfeicgaeilge.data

import java.net.URLEncoder

enum class MutationKind {
    HYPHEN_PREFIX,
    D_APOSTROPHE,
    URU,
    SEIMHIU,
}

data class InspectedWord(
    val surface: String,
    val lookupRoot: String,
    val mutationNote: String?,
    val contextSentence: String,
    val contextEnglish: String = "",
    val translation: String? = null,
    val lemma: String? = null,
    val partOfSpeech: String? = null,
    val usageNote: String? = null,
    val isLoadingTranslation: Boolean = false,
    val translationError: String? = null,
    val mutationKind: MutationKind? = null,
    val mutationPrefix: String? = null,
) {
    val effectiveDictionaryForm: String
        get() = lemma?.takeIf { it.isNotBlank() } ?: lookupRoot

    private val encodedRoot: String
        get() = URLEncoder.encode(effectiveDictionaryForm, "UTF-8").replace("+", "%20")

    val teanglannUrl: String get() = teanglannUrl(isIrish = false)
    val grammarUrl: String get() = grammarUrl(isIrish = false)
    val focloirUrl: String get() = focloirUrl(isIrish = false)

    fun teanglannUrl(isIrish: Boolean): String {
        val lang = if (isIrish) "ga" else "en"
        return "https://www.teanglann.ie/$lang/fgb/$encodedRoot"
    }

    fun grammarUrl(isIrish: Boolean): String {
        val lang = if (isIrish) "ga" else "en"
        return "https://www.teanglann.ie/$lang/gram/$encodedRoot"
    }

    fun focloirUrl(isIrish: Boolean): String {
        val lang = if (isIrish) "ga" else "en"
        return "https://www.focloir.ie/$lang/dictionary/ei/$encodedRoot"
    }
}

object IrishMutationHelper {
    private val CLEAN_RE = Regex("^[^\\p{L}\\p{N}']+|[,\\.!?;:\"()\\[\\]«»]+$")
    private val HYPHEN_PREFIX_RE = Regex("^[tn]-[a-záéíóúAEIOUÁÉÍÓÚ]", RegexOption.IGNORE_CASE)
    private val D_APOSTROPHE_RE = Regex("^d'[a-záéíóúf]", RegexOption.IGNORE_CASE)
    private val LENITION_RE = Regex("^[bcdfgmpst]h[a-záéíóúlnr]", RegexOption.IGNORE_CASE)
    private val LENITION_EXCEPTIONS = setOf("bhí", "chun", "chomh", "thart", "sin", "seo", "sibh", "siad")

    private val URU_RULES = listOf(
        Regex("^mb", RegexOption.IGNORE_CASE) to "b",
        Regex("^gc", RegexOption.IGNORE_CASE) to "c",
        Regex("^nd", RegexOption.IGNORE_CASE) to "d",
        Regex("^bhf", RegexOption.IGNORE_CASE) to "f",
        Regex("^ng", RegexOption.IGNORE_CASE) to "g",
        Regex("^bp", RegexOption.IGNORE_CASE) to "p",
        Regex("^dt", RegexOption.IGNORE_CASE) to "t",
    )

    fun inspect(
        rawWord: String,
        contextSentence: String,
        contextEnglish: String = "",
    ): InspectedWord? {
        val cleaned = rawWord.replace(CLEAN_RE, "")
        if (cleaned.isBlank()) return null

        if (HYPHEN_PREFIX_RE.containsMatchIn(cleaned) && cleaned.length > 2) {
            val prefix = cleaned.substring(0, 2)
            val root = cleaned.substring(2)
            return InspectedWord(
                surface = cleaned,
                lookupRoot = root,
                mutationNote = "Prefix \"$prefix\" removed -> root \"$root\"",
                contextSentence = contextSentence,
                contextEnglish = contextEnglish,
                mutationKind = MutationKind.HYPHEN_PREFIX,
                mutationPrefix = prefix,
            )
        }

        if (D_APOSTROPHE_RE.containsMatchIn(cleaned) && cleaned.length > 2) {
            val root = cleaned.substring(2)
            return InspectedWord(
                surface = cleaned,
                lookupRoot = root,
                mutationNote = "Past/conditional \"d'\" removed -> root \"$root\"",
                contextSentence = contextSentence,
                contextEnglish = contextEnglish,
                mutationKind = MutationKind.D_APOSTROPHE,
            )
        }

        if (cleaned.length > 3) {
            for ((regex, replacement) in URU_RULES) {
                if (regex.containsMatchIn(cleaned)) {
                    val rest = cleaned.replaceFirst(regex, "")
                    val isUpper = rest.firstOrNull()?.isUpperCase() == true
                    val root = (if (isUpper) replacement.uppercase() else replacement) + rest
                    return InspectedWord(
                        surface = cleaned,
                        lookupRoot = root,
                        mutationNote = "Urú (eclipsis) -> root \"$root\"",
                        contextSentence = contextSentence,
                        contextEnglish = contextEnglish,
                        mutationKind = MutationKind.URU,
                    )
                }
            }
        }

        if (LENITION_RE.containsMatchIn(cleaned) && cleaned.lowercase() !in LENITION_EXCEPTIONS) {
            val root = cleaned[0] + cleaned.substring(2)
            return InspectedWord(
                surface = cleaned,
                lookupRoot = root,
                mutationNote = "Séimhiú (lenition) -> root \"$root\"",
                contextSentence = contextSentence,
                contextEnglish = contextEnglish,
                mutationKind = MutationKind.SEIMHIU,
            )
        }

        return InspectedWord(
            surface = cleaned,
            lookupRoot = cleaned,
            mutationNote = null,
            contextSentence = contextSentence,
            contextEnglish = contextEnglish,
        )
    }
}
