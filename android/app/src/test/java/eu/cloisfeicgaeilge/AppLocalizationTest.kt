package eu.cloisfeicgaeilge

import eu.cloisfeicgaeilge.data.InspectedWord
import eu.cloisfeicgaeilge.data.IrishMutationHelper
import eu.cloisfeicgaeilge.data.MutationKind
import eu.cloisfeicgaeilge.ui.AppLanguage
import eu.cloisfeicgaeilge.ui.formatDurationSec
import eu.cloisfeicgaeilge.ui.formatTimeUntilUtcMidnight
import eu.cloisfeicgaeilge.ui.localizePartOfSpeech
import java.io.File
import java.time.Instant
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class AppLocalizationTest {

    private fun parseStringsXml(path: String): Map<String, String> {
        val candidates = listOf(
            File(path),
            File("app/$path"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("Could not find $path from working dir ${File(".").absolutePath}")
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("string")
        val map = LinkedHashMap<String, String>(nodes.length)
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as Element
            val name = el.getAttribute("name").trim()
            assertTrue("Empty string name in ${file.path}", name.isNotEmpty())
            assertTrue("Duplicate string key '$name' in ${file.path}", !map.containsKey(name))
            map[name] = el.textContent
        }
        return map
    }

    private fun extractFormatPlaceholders(value: String): List<String> {
        val regex = Regex("%(?:\\d+\\$)?[sdfoxegc]")
        return regex.findAll(value).map { it.value }.sorted().toList()
    }

    @Test
    fun englishAndIrishStringsHaveExactKeyAndPlaceholderParity() {
        val en = parseStringsXml("src/main/res/values/strings.xml")
        val ga = parseStringsXml("src/main/res/values-ga/strings.xml")

        val missingInGa = en.keys - ga.keys
        val extraInGa = ga.keys - en.keys
        assertEquals("Missing keys in values-ga/strings.xml", emptySet<String>(), missingInGa)
        assertEquals("Extra keys in values-ga/strings.xml", emptySet<String>(), extraInGa)

        for ((key, enVal) in en) {
            val gaVal = ga.getValue(key)
            assertTrue("Blank Irish translation for '$key'", gaVal.isNotBlank())
            assertEquals("Leading/trailing space stripped by AAPT2 in EN '$key'", enVal.trim(), enVal)
            assertEquals("Leading/trailing space stripped by AAPT2 in GA '$key'", gaVal.trim(), gaVal)
            assertEquals(
                "Format placeholder mismatch for key '$key'",
                extractFormatPlaceholders(enVal),
                extractFormatPlaceholders(gaVal),
            )
        }
    }

    @Test
    fun appLanguageParsesStoredNameAndBcp47Tag() {
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromStored(null))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromStored(""))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromStored("ENGLISH"))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromStored("en"))
        assertEquals(AppLanguage.IRISH, AppLanguage.fromStored("IRISH"))
        assertEquals(AppLanguage.IRISH, AppLanguage.fromStored("irish"))
        assertEquals(AppLanguage.IRISH, AppLanguage.fromStored("ga"))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromStored("unknown"))
        assertEquals("ga", AppLanguage.IRISH.locale.language)
        assertEquals("en", AppLanguage.ENGLISH.locale.language)
    }

    @Test
    fun localizePartOfSpeechMapsCommonTermsInIrish() {
        assertEquals("noun", localizePartOfSpeech("noun", AppLanguage.ENGLISH))
        assertEquals("ainmfhocal", localizePartOfSpeech("noun", AppLanguage.IRISH))
        assertEquals("briathar", localizePartOfSpeech("Verb", AppLanguage.IRISH))
        assertEquals("aidiacht bhriathartha", localizePartOfSpeech("verbal adjective", AppLanguage.IRISH))
        assertEquals("nath cainte", localizePartOfSpeech("idiom", AppLanguage.IRISH))
        assertEquals("custom-pos", localizePartOfSpeech("custom-pos", AppLanguage.IRISH))
    }

    @Test
    fun durationAndMidnightCountdownRespectLanguageUnits() {
        assertEquals("2m", formatDurationSec(120, AppLanguage.ENGLISH))
        assertEquals("1m 15s", formatDurationSec(75, AppLanguage.ENGLISH))
        assertEquals("2n", formatDurationSec(120, AppLanguage.IRISH))
        assertEquals("1n 15s", formatDurationSec(75, AppLanguage.IRISH))
        assertEquals("45s", formatDurationSec(45, AppLanguage.IRISH))

        val sampleNow = Instant.parse("2026-12-28T21:30:00Z")
        assertEquals("Resets in 2h 30m · 00:00 UTC", formatTimeUntilUtcMidnight(sampleNow, AppLanguage.ENGLISH))
        assertEquals("Athshocrú i gceann 2u 30n · 00:00 UTC", formatTimeUntilUtcMidnight(sampleNow, AppLanguage.IRISH))
    }

    @Test
    fun inspectedWordProvidesIrishDictionaryUrlsAndMutationKinds() {
        val word = IrishMutationHelper.inspect("chuir", "Chuir sé ar fáil é.")!!
        assertEquals(MutationKind.SEIMHIU, word.mutationKind)
        assertEquals("https://www.teanglann.ie/en/fgb/cuir", word.teanglannUrl(isIrish = false))
        assertEquals("https://www.teanglann.ie/ga/fgb/cuir", word.teanglannUrl(isIrish = true))
        assertEquals("https://www.teanglann.ie/ga/gram/cuir", word.grammarUrl(isIrish = true))
        assertEquals("https://www.focloir.ie/ga/dictionary/ei/cuir", word.focloirUrl(isIrish = true))

        val prefixWord = IrishMutationHelper.inspect("t-am", "an t-am seo")!!
        assertEquals(MutationKind.HYPHEN_PREFIX, prefixWord.mutationKind)
        assertEquals("t-", prefixWord.mutationPrefix)

        val uruWord = IrishMutationHelper.inspect("mbia", "as an mbia")!!
        assertEquals(MutationKind.URU, uruWord.mutationKind)

        val dAposWord = IrishMutationHelper.inspect("d'fhan", "d'fhan sé")!!
        assertEquals(MutationKind.D_APOSTROPHE, dAposWord.mutationKind)
    }
}
