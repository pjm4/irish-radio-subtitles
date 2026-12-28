package eu.cloisfeicgaeilge.ui

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import eu.cloisfeicgaeilge.R
import eu.cloisfeicgaeilge.data.InspectedWord
import eu.cloisfeicgaeilge.data.MutationKind
import java.util.Locale

enum class AppLanguage(val tag: String) {
    ENGLISH("en"),
    IRISH("ga");

    val locale: Locale
        get() = Locale.forLanguageTag(tag)

    companion object {
        fun fromStored(raw: String?): AppLanguage {
            val clean = raw?.trim().orEmpty()
            if (clean.isEmpty()) return ENGLISH
            return entries.firstOrNull {
                it.name.equals(clean, ignoreCase = true) || it.tag.equals(clean, ignoreCase = true)
            } ?: ENGLISH
        }
    }
}

object AppLanguagePrefs {
    const val PREFS_NAME = "clois_feic_gaeilge_prefs"
    const val KEY_APP_LANGUAGE = "app_language"

    fun load(context: Context): AppLanguage {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return AppLanguage.fromStored(prefs.getString(KEY_APP_LANGUAGE, null))
    }

    fun save(context: Context, language: AppLanguage) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_APP_LANGUAGE, language.name).apply()
    }
}

fun Context.localizedResources(language: AppLanguage): Resources {
    return runCatching {
        val config = Configuration(resources.configuration)
        config.setLocale(language.locale)
        createConfigurationContext(config).resources
    }.getOrDefault(resources)
}

val LocalAppLanguage = staticCompositionLocalOf { AppLanguage.ENGLISH }
val LocalAppResources = staticCompositionLocalOf<Resources?> { null }

@Composable
fun ProvideAppLanguage(
    language: AppLanguage,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val localizedRes = remember(context, configuration, language) {
        context.localizedResources(language)
    }
    CompositionLocalProvider(
        LocalAppLanguage provides language,
        LocalAppResources provides localizedRes,
        content = content,
    )
}

@Composable
@ReadOnlyComposable
fun appResources(): Resources = LocalAppResources.current ?: LocalContext.current.resources

@Composable
@ReadOnlyComposable
fun appString(@StringRes id: Int): String = appResources().getString(id)

@Composable
@ReadOnlyComposable
fun appString(@StringRes id: Int, vararg formatArgs: Any): String =
    appResources().getString(id, *formatArgs)

private val HTTP_FEED_RE = Regex("^Subtitle feed HTTP (\\d+)$", RegexOption.IGNORE_CASE)
private val HTTP_WORD_RE = Regex("^Word lookup HTTP (\\d+)$", RegexOption.IGNORE_CASE)
private val HTTP_ABAIR_RE = Regex("^ABAIR status HTTP (\\d+)$", RegexOption.IGNORE_CASE)

fun localizeErrorMessage(raw: String, res: Resources): String {
    val clean = raw.trim()
    if (clean.isEmpty()) return clean
    return when {
        clean.equals("No internet connection", ignoreCase = true) ->
            res.getString(R.string.err_no_internet)
        clean.equals("No HTTPS subtitle server configured for this build", ignoreCase = true) ||
            clean.equals("No HTTPS subtitle server configured for this build.", ignoreCase = true) ->
            res.getString(R.string.err_no_https_server)
        clean.equals("Unauthorized (check App Secret)", ignoreCase = true) ||
            clean.equals("Unauthorized (check server App Secret)", ignoreCase = true) ->
            res.getString(R.string.err_unauthorized)
        clean.equals("Unable to fetch subtitles", ignoreCase = true) ->
            res.getString(R.string.err_unable_fetch_subtitles)
        clean.equals("Subtitle feed returned non-JSON response", ignoreCase = true) ->
            res.getString(R.string.err_subtitle_feed_non_json)
        clean.equals("Word lookup failed", ignoreCase = true) ->
            res.getString(R.string.err_word_lookup_failed)
        clean.equals("Quota check failed", ignoreCase = true) ->
            res.getString(R.string.err_quota_check_failed)
        clean.equals("Daily limit reached — server stays asleep until Midnight UTC", ignoreCase = true) ->
            res.getString(R.string.err_quota_limit_asleep)
        clean.equals("Quota updates once live subtitles start", ignoreCase = true) ->
            res.getString(R.string.err_quota_updates_on_start)
        clean.equals("Waking subtitle server...", ignoreCase = true) ->
            res.getString(R.string.status_waking_server)
        clean.equals("HLS playback error", ignoreCase = true) ->
            res.getString(R.string.err_hls_playback)
        clean.equals("Daily quota reached — tap Teanglann or Foclóir below", ignoreCase = true) ->
            res.getString(R.string.word_err_quota_reached)
        clean.equals("Translation unavailable — tap Teanglann or Foclóir below", ignoreCase = true) ->
            res.getString(R.string.word_err_unavailable)
        clean.contains("spend cap", ignoreCase = true) ->
            res.getString(R.string.err_spend_cap_delayed)
        clean.contains("rate limit", ignoreCase = true) ->
            res.getString(R.string.err_rate_limit_delayed)
        else -> {
            HTTP_FEED_RE.matchEntire(clean)?.let { m ->
                return res.getString(R.string.err_subtitle_feed_http, m.groupValues[1])
            }
            HTTP_WORD_RE.matchEntire(clean)?.let { m ->
                return res.getString(R.string.err_word_lookup_http, m.groupValues[1])
            }
            HTTP_ABAIR_RE.matchEntire(clean)?.let { m ->
                return res.getString(R.string.err_abair_status_http, m.groupValues[1])
            }
            clean
        }
    }
}

fun localizeQuotaStatus(status: String, res: Resources): String {
    return when (status.trim().lowercase(Locale.US)) {
        "active" -> res.getString(R.string.quota_status_active)
        "ok" -> res.getString(R.string.quota_status_ok)
        "exhausted" -> res.getString(R.string.quota_status_exhausted)
        else -> status
    }
}

private val IRISH_PART_OF_SPEECH = mapOf(
    "noun" to "ainmfhocal",
    "proper noun" to "ainm dílis",
    "verb" to "briathar",
    "verbal noun" to "ainm briathartha",
    "verbal adjective" to "aidiacht bhriathartha",
    "adjective" to "aidiacht",
    "adverb" to "dobhriathar",
    "preposition" to "réamhfhocal",
    "prepositional pronoun" to "forainm réamhfhoclach",
    "pronoun" to "forainm",
    "conjunction" to "cónasc",
    "interjection" to "intriacht",
    "exclamation" to "uaillbhreith",
    "article" to "alt",
    "definite article" to "alt cinnte",
    "particle" to "mír",
    "determiner" to "cinntitheoir",
    "numeral" to "uimhir",
    "number" to "uimhir",
    "phrase" to "frása",
    "idiom" to "nath cainte",
    "expression" to "nath cainte",
    "copula" to "copail",
    "prefix" to "réimír",
)

fun localizePartOfSpeech(pos: String, language: AppLanguage): String {
    val clean = pos.trim()
    if (clean.isEmpty() || language != AppLanguage.IRISH) return clean
    return IRISH_PART_OF_SPEECH[clean.lowercase(Locale.US)] ?: clean
}

fun formatMutationNote(word: InspectedWord, res: Resources): String? {
    return when (word.mutationKind) {
        MutationKind.HYPHEN_PREFIX -> res.getString(
            R.string.mutation_hyphen_prefix,
            word.mutationPrefix.orEmpty(),
            word.lookupRoot,
        )
        MutationKind.D_APOSTROPHE -> res.getString(
            R.string.mutation_d_apostrophe,
            word.lookupRoot,
        )
        MutationKind.URU -> res.getString(
            R.string.mutation_uru,
            word.lookupRoot,
        )
        MutationKind.SEIMHIU -> res.getString(
            R.string.mutation_seimhiu,
            word.lookupRoot,
        )
        null -> word.mutationNote
    }
}
