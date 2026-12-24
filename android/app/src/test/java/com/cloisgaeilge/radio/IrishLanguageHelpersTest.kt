package com.cloisgaeilge.radio

import com.cloisgaeilge.radio.data.InspectedWord
import com.cloisgaeilge.radio.data.IrishIdiomMatcher
import com.cloisgaeilge.radio.data.IrishMutationHelper
import com.cloisgaeilge.radio.data.SubtitleSegment
import com.cloisgaeilge.radio.data.computeWordTimings
import com.cloisgaeilge.radio.data.estimateIrishWordWeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IrishLanguageHelpersTest {

    @Test
    fun inspectStripsSeimhiuUruAndPrefixes() {
        val seimhiu = IrishMutationHelper.inspect("chuir,", "Chuir sé ar fáil é.")
        assertNotNull(seimhiu)
        assertEquals("cuir", seimhiu!!.lookupRoot)

        val uru = IrishMutationHelper.inspect("mbia", "as an mbia blasta")
        assertNotNull(uru)
        assertEquals("bia", uru!!.lookupRoot)

        val bhf = IrishMutationHelper.inspect("bhfuil", "go bhfuil sibh go maith")
        assertNotNull(bhf)
        assertEquals("fuil", bhf!!.lookupRoot)

        val prefixT = IrishMutationHelper.inspect("t-am", "an t-am seo")
        assertNotNull(prefixT)
        assertEquals("am", prefixT!!.lookupRoot)

        val dApos = IrishMutationHelper.inspect("d'fhan", "d'fhan sé sa bhaile")
        assertNotNull(dApos)
        assertEquals("fhan", dApos!!.lookupRoot)

        val exception = IrishMutationHelper.inspect("bhí", "bhí sé ann")
        assertNotNull(exception)
        assertEquals("bhí", exception!!.lookupRoot)
        assertNull(exception.mutationNote)
    }

    @Test
    fun inspectedWordUrlsUsePercent20NotPlusForSpaces() {
        val word = InspectedWord(
            surface = "buíochas ar leith",
            lookupRoot = "buíochas ar leith",
            mutationNote = null,
            contextSentence = "buíochas ar leith le Patrick",
        )
        assertTrue(word.teanglannUrl.contains("%20"))
        assertTrue(!word.teanglannUrl.contains("+"))
        assertTrue(word.focloirUrl.contains("%20"))
        assertTrue(!word.focloirUrl.contains("+"))
    }

    @Test
    fun computeWordTimingsCoversSpeechSpanMonotonically() {
        val seg = SubtitleSegment(
            id = 1,
            seq = 1,
            startUtcMs = 1_000L,
            endUtcMs = 11_000L,
            speechStartUtcMs = 2_000L,
            speechEndUtcMs = 10_000L,
            isMusic = false,
            ga = "Tá sibh ag éisteacht le Raidió na Gaeltachta",
            en = "You are listening to Raidió na Gaeltachta",
        )
        val timings = computeWordTimings(seg)
        assertEquals(8, timings.size)
        assertEquals(2_000L, timings.first().startUtcMs)
        assertEquals(10_000L, timings.last().endUtcMs)
        for (i in 1 until timings.size) {
            assertTrue(timings[i].startUtcMs >= timings[i - 1].startUtcMs)
            assertTrue(timings[i].endUtcMs >= timings[i].startUtcMs)
        }
    }

    @Test
    fun computeWordTimingsPrefersValidPublisherWordTimingsAndFallsBackOnMismatch() {
        val seg = SubtitleSegment(
            id = 2,
            seq = 2,
            startUtcMs = 10_000L,
            endUtcMs = 20_000L,
            speechStartUtcMs = 10_050L,
            speechEndUtcMs = 19_500L,
            isMusic = false,
            ga = "Dia dhuit. Bhfuil tú réidh?",
            en = "Hello. Are you ready?",
            wordTimingsRelMs = listOf(50, 500, 520, 1200, 3500, 4100, 4120, 4700, 4750, 5600),
        )
        val timings = computeWordTimings(seg)
        assertEquals(5, timings.size)
        assertEquals(10_050L, timings[0].startUtcMs)
        assertEquals(11_200L, timings[1].endUtcMs)
        // Acoustic pause between "dhuit." (11_200) and "Bhfuil" (13_500) preserved verbatim
        assertEquals(13_500L, timings[2].startUtcMs)
        assertEquals(15_600L, timings[4].endUtcMs)

        // Mismatched or non-monotonic wt safely falls back to Irish syllable interpolation
        val badSeg = seg.copy(wordTimingsRelMs = listOf(50, 500, 400, 300))
        val fallback = computeWordTimings(badSeg)
        assertEquals(5, fallback.size)
        assertEquals(10_050L, fallback.first().startUtcMs)
        assertEquals(19_500L, fallback.last().endUtcMs)

        // Irish syllable weights penalize silent digraphs vs multi-syllable/currency words
        assertTrue(estimateIrishWordWeight("chomh") < estimateIrishWordWeight("Gaeltachta"))
        assertTrue(estimateIrishWordWeight("€8,000") >= 4.5)
    }

    @Test
    fun idiomMatcherExtractsLongerPhrasesWithoutSubPhraseDuplicates() {
        val notes = IrishIdiomMatcher.extract("Mar gheall ar an aimsir, tá súil againn go mbeidh sé go maith.")
        assertEquals(2, notes.size)
        assertTrue(notes[0].startsWith("mar gheall ar ="))
        assertTrue(notes[1].startsWith("tá súil againn ="))
    }
}
