package eu.cloisfeicgaeilge

import eu.cloisfeicgaeilge.data.SpeakerTurnSlice
import eu.cloisfeicgaeilge.data.WordTiming
import eu.cloisfeicgaeilge.ui.computeCenteredScrollOffsetPx
import eu.cloisfeicgaeilge.ui.computeKeepInViewScrollDeltaPx
import eu.cloisfeicgaeilge.ui.computeStreamBottomPaddingPx
import eu.cloisfeicgaeilge.ui.findActiveWordIndex
import eu.cloisfeicgaeilge.ui.findSentenceWordRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ActiveSentenceScrollTest {

    private fun makeTimings(vararg words: String, startMs: Long = 10_000L, stepMs: Long = 500L): List<WordTiming> =
        words.mapIndexed { idx, w ->
            WordTiming(
                token = w,
                startUtcMs = startMs + idx * stepMs,
                endUtcMs = startMs + (idx + 1) * stepMs,
            )
        }

    @Test
    fun findsSentenceBoundariesWithinSingleAndMultiSpeakerTurns() {
        val timings = makeTimings(
            "Dia", "duit.", "Conas", "atá", "tú?",
            "Go", "maith,", "buíochas", "le", "Dia.",
            "Cén", "scéal", "inniu?",
        )
        val turns = listOf(
            SpeakerTurnSlice(speaker = 0, startWordIndex = 0, endWordIndexExclusive = 5),
            SpeakerTurnSlice(speaker = 1, startWordIndex = 5, endWordIndexExclusive = 10),
            SpeakerTurnSlice(speaker = 0, startWordIndex = 10, endWordIndexExclusive = 13),
        )

        assertEquals(0..1, findSentenceWordRange(timings, turns, 0))
        assertEquals(2..4, findSentenceWordRange(timings, turns, 3))
        assertEquals(5..9, findSentenceWordRange(timings, turns, 7))
        assertEquals(10..12, findSentenceWordRange(timings, turns, 11))
    }

    @Test
    fun respectsSpeakerTurnBoundaryEvenWithoutTrailingPunctuation() {
        val timings = makeTimings(
            "Bhuel", "tá", "an", "aimsir",
            "Cinnte", "tá", "sé", "fuar.",
        )
        val turns = listOf(
            SpeakerTurnSlice(speaker = 0, startWordIndex = 0, endWordIndexExclusive = 4),
            SpeakerTurnSlice(speaker = 1, startWordIndex = 4, endWordIndexExclusive = 8),
        )

        assertEquals(0..3, findSentenceWordRange(timings, turns, 2))
        assertEquals(4..7, findSentenceWordRange(timings, turns, 5))
    }

    @Test
    fun findsActiveWordIncludingLeadInAndLastWordInclusiveEnd() {
        val timings = makeTimings("Tá", "sé", "go", "breá.", startMs = 1_000L, stepMs = 400L)

        // Lead-in before word 0 starts
        assertEquals(0, findActiveWordIndex(timings, cardStartUtcMs = 1_000L, syncedUtcMs = 750L))
        // Mid-word
        assertEquals(2, findActiveWordIndex(timings, cardStartUtcMs = 1_000L, syncedUtcMs = 1_900L))
        // Inclusive end of last word
        assertEquals(3, findActiveWordIndex(timings, cardStartUtcMs = 1_000L, syncedUtcMs = 2_600L))
        // After card finishes
        assertEquals(-1, findActiveWordIndex(timings, cardStartUtcMs = 1_000L, syncedUtcMs = 2_601L))
    }

    @Test
    fun doesNotScrollWhenActiveSentenceIsAlreadyInView() {
        val delta = computeKeepInViewScrollDeltaPx(
            cardTopY = 20,
            cardBottomY = 480,
            sentenceTopY = 80,
            sentenceBottomY = 180,
            wordTopY = 110,
            wordBottomY = 140,
            viewportTopY = 20,
            viewportBottomY = 300,
            deadzonePx = 4,
        )
        assertEquals(0, delta)
    }

    @Test
    fun scrollsDownToRevealBottomSpeakerTurnAndCardBottomInLandscape() {
        // Landscape viewport [20, 300], tall 3-speaker card [12, 392], final speaker sentence [270, 355]
        val delta = computeKeepInViewScrollDeltaPx(
            cardTopY = 12,
            cardBottomY = 392,
            sentenceTopY = 270,
            sentenceBottomY = 355,
            wordTopY = 270,
            wordBottomY = 305,
            viewportTopY = 20,
            viewportBottomY = 300,
            deadzonePx = 4,
        )
        // Clamps cleanly at bringing card bottom (392) up to viewportBottomY (300) = +92px
        assertEquals(92, delta)
        assertTrue(270 - delta >= 20)
        assertTrue(355 - delta <= 300)
        assertEquals(300, 392 - delta)
    }

    @Test
    fun scrollsUpWhenRewindingToTopSpeakerOfTallCard() {
        // Tall card scrolled down so Speaker 1 sentence [-80, 10] is clipped above viewportTopY=20
        val delta = computeKeepInViewScrollDeltaPx(
            cardTopY = -120,
            cardBottomY = 260,
            sentenceTopY = -80,
            sentenceBottomY = 10,
            wordTopY = -75,
            wordBottomY = -45,
            viewportTopY = 20,
            viewportBottomY = 300,
            deadzonePx = 4,
        )
        // Clamps at bringing card top (-120) back to viewportTopY (20) = -140px
        assertEquals(-140, delta)
        assertTrue(-80 - delta >= 20)
        assertTrue(10 - delta <= 300)
    }

    @Test
    fun fallsBackToWordLineWhenSingleSentenceExceedsViewportHeight() {
        // Run-on sentence height 360 > viewport height 280; highlighted word near bottom [310, 345]
        val delta = computeKeepInViewScrollDeltaPx(
            cardTopY = 12,
            cardBottomY = 520,
            sentenceTopY = 40,
            sentenceBottomY = 400,
            wordTopY = 310,
            wordBottomY = 345,
            viewportTopY = 20,
            viewportBottomY = 300,
            deadzonePx = 4,
        )
        assertTrue("Expected positive downward scroll, got $delta", delta > 0)
        val newWordTop = 310 - delta
        val newWordBottom = 345 - delta
        assertTrue("Word top ($newWordTop) must stay inside viewport", newWordTop >= 20)
        assertTrue("Word bottom ($newWordBottom) must stay inside viewport", newWordBottom <= 300)
    }

    @Test
    fun centeredOffsetKeepsCardBottomAboveViewportBottomWhenCardFits() {
        val offset = computeCenteredScrollOffsetPx(
            itemHeightPx = 270,
            visibleStreamHeightPx = 320,
            topContentPaddingPx = 12,
            centerBias = 0.50f,
        )
        val cardTopY = 12 - offset
        val cardBottomY = cardTopY + 270
        assertTrue("Card top ($cardTopY) should stay at or below top padding", cardTopY >= 12)
        assertTrue("Card bottom ($cardBottomY) should stay above visible bottom", cardBottomY <= 312)
    }

    @Test
    fun streamBottomPaddingLocksLastCardTopAtTopPaddingShowingOnlyLastCard() {
        val containerHeight = 1800
        val topPadding = 30
        val minBottomPadding = 400
        val cardSpacing = 36

        // Music break card (~960px) stops cleanly at topPadding without scrolling past the pill
        val musicCardHeight = 960
        val musicBottomPadding = computeStreamBottomPaddingPx(
            streamContainerHeightPx = containerHeight,
            topContentPaddingPx = topPadding,
            minBottomPaddingPx = minBottomPadding,
            lastItemHeightPx = musicCardHeight,
        )
        val musicMaxScrollTopY = containerHeight - musicBottomPadding - musicCardHeight
        val prevCardBottomY = musicMaxScrollTopY - cardSpacing
        assertEquals(topPadding, musicMaxScrollTopY)
        assertTrue("Previous card ($prevCardBottomY) must be completely above viewport", prevCardBottomY < 0)

        // Short last card (~320px) still gets exact padding to show only that card
        val shortCardHeight = 320
        val shortBottomPadding = computeStreamBottomPaddingPx(
            streamContainerHeightPx = containerHeight,
            topContentPaddingPx = topPadding,
            minBottomPaddingPx = minBottomPadding,
            lastItemHeightPx = shortCardHeight,
        )
        assertEquals(topPadding, containerHeight - shortBottomPadding - shortCardHeight)
    }

    @Test
    fun streamBottomPaddingPreservesMinReserveForOversizedAndSingleMusicCards() {
        val containerHeight = 1200
        val topPadding = 30
        val minBottomPadding = 400

        // Card taller than visible viewport (1200 - 30 - 400 = 770) clamps to minBottomPadding
        // so its bottom remains scrollable above the transport dock
        assertEquals(
            minBottomPadding,
            computeStreamBottomPaddingPx(
                streamContainerHeightPx = containerHeight,
                topContentPaddingPx = topPadding,
                minBottomPaddingPx = minBottomPadding,
                lastItemHeightPx = 950,
            ),
        )

        // Single music card mode keeps minBottomPadding for vertical Arrangement.Center
        assertEquals(
            minBottomPadding,
            computeStreamBottomPaddingPx(
                streamContainerHeightPx = containerHeight,
                topContentPaddingPx = topPadding,
                minBottomPaddingPx = minBottomPadding,
                lastItemHeightPx = 500,
                centerSingleMusicCard = true,
            ),
        )

        // Unmeasured container or item falls back safely to minBottomPadding
        assertEquals(
            minBottomPadding,
            computeStreamBottomPaddingPx(
                streamContainerHeightPx = containerHeight,
                topContentPaddingPx = topPadding,
                minBottomPaddingPx = minBottomPadding,
                lastItemHeightPx = 0,
            ),
        )
    }
}
