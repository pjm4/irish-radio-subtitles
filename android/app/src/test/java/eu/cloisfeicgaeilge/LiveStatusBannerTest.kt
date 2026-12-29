package eu.cloisfeicgaeilge

import eu.cloisfeicgaeilge.data.SubtitleSegment
import eu.cloisfeicgaeilge.ui.DisplayCard
import eu.cloisfeicgaeilge.ui.LiveStatusBannerKind
import eu.cloisfeicgaeilge.ui.hasReachedPostResumeCard
import eu.cloisfeicgaeilge.ui.resolveLiveStatusBannerKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveStatusBannerTest {

    private fun sampleCard(
        key: String,
        startUtcMs: Long,
        endUtcMs: Long,
        isMusicGroup: Boolean = false,
        isMissedGap: Boolean = false,
    ): DisplayCard = DisplayCard(
        key = key,
        isMusicGroup = isMusicGroup,
        isMissedGap = isMissedGap,
        startUtcMs = startUtcMs,
        endUtcMs = endUtcMs,
        firstId = 1,
        lastId = 1,
        primarySegment = SubtitleSegment(
            id = 1,
            seq = 1,
            startUtcMs = startUtcMs,
            endUtcMs = endUtcMs,
            isMusic = isMusicGroup,
            ga = if (isMusicGroup) "Ceol" else "Dia dhuit",
            en = if (isMusicGroup) "Music" else "Hello",
        ),
    )

    @Test
    fun progressesThroughColdWakeStagesUntilActiveSubtitleArrives() {
        // Stage 1: server waking from cold sleep
        assertEquals(
            LiveStatusBannerKind.WAKING_SERVER,
            resolveLiveStatusBannerKind(
                showEmptyCenter = false,
                hasError = false,
                isQuotaExhausted = false,
                isWakingServer = true,
                didWakeColdServer = true,
                isAwaitingLiveSubtitles = true,
                isLiveStreamActive = true,
                hasEnteredBroadcast = true,
                isAdPlaying = false,
                activeCardKey = null,
                feedStatus = "Waking subtitle server...",
            ),
        )

        // Stage 2: HTTP 200 returned, server awake while publisher connects/prepares
        assertEquals(
            LiveStatusBannerKind.SERVER_AWAKE_PREPARING,
            resolveLiveStatusBannerKind(
                showEmptyCenter = false,
                hasError = false,
                isQuotaExhausted = false,
                isWakingServer = false,
                didWakeColdServer = true,
                isAwaitingLiveSubtitles = true,
                isLiveStreamActive = true,
                hasEnteredBroadcast = true,
                isAdPlaying = false,
                activeCardKey = null,
                feedStatus = "Listening for live Irish...",
            ),
        )

        // Stage 3: publisher skipping RTÉ pre-roll ad after waking server
        assertEquals(
            LiveStatusBannerKind.SERVER_AWAKE_SKIPPING_AD,
            resolveLiveStatusBannerKind(
                showEmptyCenter = false,
                hasError = false,
                isQuotaExhausted = false,
                isWakingServer = false,
                didWakeColdServer = true,
                isAwaitingLiveSubtitles = true,
                isLiveStreamActive = true,
                hasEnteredBroadcast = true,
                isAdPlaying = false,
                activeCardKey = null,
                feedStatus = "Skipping RTÉ pre-roll ad...",
            ),
        )

        // Stage 4: first live subtitle or music card arrives and becomes active
        assertNull(
            resolveLiveStatusBannerKind(
                showEmptyCenter = false,
                hasError = false,
                isQuotaExhausted = false,
                isWakingServer = false,
                didWakeColdServer = false,
                isAwaitingLiveSubtitles = false,
                isLiveStreamActive = true,
                hasEnteredBroadcast = true,
                isAdPlaying = false,
                activeCardKey = "seg:200000",
                feedStatus = "Live (10:05:10)",
            ),
        )
    }

    @Test
    fun showsResumingAndSkippingAdWhenWarmServerPublisherCatchesUp() {
        assertEquals(
            LiveStatusBannerKind.RESUMING_SUBTITLES,
            resolveLiveStatusBannerKind(
                showEmptyCenter = false,
                hasError = false,
                isQuotaExhausted = false,
                isWakingServer = false,
                didWakeColdServer = false,
                isAwaitingLiveSubtitles = true,
                isLiveStreamActive = true,
                hasEnteredBroadcast = true,
                isAdPlaying = false,
                activeCardKey = null,
                feedStatus = "Resuming live subtitles...",
            ),
        )

        assertEquals(
            LiveStatusBannerKind.SKIPPING_AD,
            resolveLiveStatusBannerKind(
                showEmptyCenter = false,
                hasError = false,
                isQuotaExhausted = false,
                isWakingServer = false,
                didWakeColdServer = false,
                isAwaitingLiveSubtitles = true,
                isLiveStreamActive = true,
                hasEnteredBroadcast = true,
                isAdPlaying = false,
                activeCardKey = null,
                feedStatus = "Skipping RTÉ pre-roll ad...",
            ),
        )

        assertEquals(
            LiveStatusBannerKind.FEED_DELAYED,
            resolveLiveStatusBannerKind(
                showEmptyCenter = false,
                hasError = false,
                isQuotaExhausted = false,
                isWakingServer = false,
                didWakeColdServer = false,
                isAwaitingLiveSubtitles = true,
                isLiveStreamActive = true,
                hasEnteredBroadcast = true,
                isAdPlaying = false,
                activeCardKey = null,
                feedStatus = "Subtitles delayed (Gemini rate limit) — retrying...",
            ),
        )
    }

    @Test
    fun hidesWhenEmptyCenterErrorQuotaPausedOrReplayingCard() {
        assertNull(
            resolveLiveStatusBannerKind(
                showEmptyCenter = true,
                hasError = false,
                isQuotaExhausted = false,
                isWakingServer = true,
                didWakeColdServer = true,
                isAwaitingLiveSubtitles = true,
                isLiveStreamActive = true,
                hasEnteredBroadcast = true,
                isAdPlaying = false,
                activeCardKey = null,
                feedStatus = "Waking subtitle server...",
            ),
        )
        assertNull(
            resolveLiveStatusBannerKind(
                showEmptyCenter = false,
                hasError = true,
                isQuotaExhausted = false,
                isWakingServer = true,
                didWakeColdServer = true,
                isAwaitingLiveSubtitles = true,
                isLiveStreamActive = true,
                hasEnteredBroadcast = true,
                isAdPlaying = false,
                activeCardKey = null,
                feedStatus = "Waking subtitle server...",
            ),
        )
        assertNull(
            resolveLiveStatusBannerKind(
                showEmptyCenter = false,
                hasError = false,
                isQuotaExhausted = true,
                isWakingServer = true,
                didWakeColdServer = true,
                isAwaitingLiveSubtitles = true,
                isLiveStreamActive = true,
                hasEnteredBroadcast = true,
                isAdPlaying = false,
                activeCardKey = null,
                feedStatus = "Waking subtitle server...",
            ),
        )
        assertNull(
            resolveLiveStatusBannerKind(
                showEmptyCenter = false,
                hasError = false,
                isQuotaExhausted = false,
                isWakingServer = false,
                didWakeColdServer = true,
                isAwaitingLiveSubtitles = true,
                isLiveStreamActive = false,
                hasEnteredBroadcast = true,
                isAdPlaying = false,
                activeCardKey = null,
                feedStatus = "Paused",
            ),
        )
        // Replaying an older card while server is already awake hides the resuming strip
        assertNull(
            resolveLiveStatusBannerKind(
                showEmptyCenter = false,
                hasError = false,
                isQuotaExhausted = false,
                isWakingServer = false,
                didWakeColdServer = true,
                isAwaitingLiveSubtitles = true,
                isLiveStreamActive = true,
                hasEnteredBroadcast = true,
                isAdPlaying = false,
                activeCardKey = "seg:100000",
                feedStatus = "Listening for live Irish...",
            ),
        )
        // Cached pre-roll ad subtitles still show waking strip if server is cold-starting
        assertEquals(
            LiveStatusBannerKind.WAKING_SERVER,
            resolveLiveStatusBannerKind(
                showEmptyCenter = false,
                hasError = false,
                isQuotaExhausted = false,
                isWakingServer = true,
                didWakeColdServer = true,
                isAwaitingLiveSubtitles = true,
                isLiveStreamActive = true,
                hasEnteredBroadcast = false,
                isAdPlaying = true,
                activeCardKey = null,
                feedStatus = "Waking subtitle server...",
            ),
        )
    }

    @Test
    fun detectsPostResumeCardAcrossSpeechExtendedMusicAndEmptyScreen() {
        val prePauseSpeech = sampleCard("seg:100000", 100_000L, 110_000L)
        val postResumeSpeech = sampleCard("seg:160000", 160_000L, 170_000L)
        val extendedMusic = sampleCard("music:100000", 100_000L, 165_000L, isMusicGroup = true)
        val gapCard = sampleCard("gap:110000", 110_000L, 160_000L, isMissedGap = true)

        assertFalse(hasReachedPostResumeCard(activeCard = null, awaitingCardsBeforeEndUtcMs = 110_000L))
        assertFalse(hasReachedPostResumeCard(activeCard = gapCard, awaitingCardsBeforeEndUtcMs = 110_000L))
        assertFalse(hasReachedPostResumeCard(activeCard = prePauseSpeech, awaitingCardsBeforeEndUtcMs = 110_000L))

        assertTrue(hasReachedPostResumeCard(activeCard = postResumeSpeech, awaitingCardsBeforeEndUtcMs = 110_000L))
        assertTrue(hasReachedPostResumeCard(activeCard = extendedMusic, awaitingCardsBeforeEndUtcMs = 110_000L))
        assertTrue(hasReachedPostResumeCard(activeCard = prePauseSpeech, awaitingCardsBeforeEndUtcMs = 0L))
        assertTrue(hasReachedPostResumeCard(activeCard = prePauseSpeech, awaitingCardsBeforeEndUtcMs = Long.MIN_VALUE))
    }
}
