package com.cloisgaeilge.radio

import com.cloisgaeilge.radio.data.InspectedWord
import com.cloisgaeilge.radio.data.IrishIdiomMatcher
import com.cloisgaeilge.radio.data.IrishMutationHelper
import com.cloisgaeilge.radio.data.SubtitleSegment
import com.cloisgaeilge.radio.data.computeWordTimings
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
    fun idiomMatcherExtractsLongerPhrasesWithoutSubPhraseDuplicates() {
        val notes = IrishIdiomMatcher.extract("Mar gheall ar an aimsir, tá súil againn go mbeidh sé go maith.")
        assertEquals(2, notes.size)
        assertTrue(notes[0].startsWith("mar gheall ar ="))
        assertTrue(notes[1].startsWith("tá súil againn ="))
    }
}
