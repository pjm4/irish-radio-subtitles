package eu.cloisfeicgaeilge

import eu.cloisfeicgaeilge.ui.shouldAutoDismissLandscapeHint
import eu.cloisfeicgaeilge.ui.shouldShowLandscapeRotateHint
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LandscapeRotateHintTest {

    @Test
    fun showsOnlyInPortraitWhenLiveSubtitlesAreDisplayingAndHintsEnabled() {
        assertTrue(
            shouldShowLandscapeRotateHint(
                isLandscape = false,
                isIdleEmpty = false,
                hasDisplayedSubtitles = true,
                isReady = true,
                gestureHintsEnabled = true,
                landscapeHintDismissed = false,
                hasError = false,
                isWakingServer = false,
                isQuotaExhausted = false,
            ),
        )
    }

    @Test
    fun staysHiddenBeforeSubtitlesStartOrOnIdleOrLandscape() {
        assertFalse(
            shouldShowLandscapeRotateHint(
                isLandscape = false,
                isIdleEmpty = true,
                hasDisplayedSubtitles = false,
                isReady = true,
                gestureHintsEnabled = true,
                landscapeHintDismissed = false,
                hasError = false,
                isWakingServer = false,
                isQuotaExhausted = false,
            ),
        )
        assertFalse(
            shouldShowLandscapeRotateHint(
                isLandscape = false,
                isIdleEmpty = false,
                hasDisplayedSubtitles = false,
                isReady = true,
                gestureHintsEnabled = true,
                landscapeHintDismissed = false,
                hasError = false,
                isWakingServer = false,
                isQuotaExhausted = false,
            ),
        )
        assertFalse(
            shouldShowLandscapeRotateHint(
                isLandscape = true,
                isIdleEmpty = false,
                hasDisplayedSubtitles = true,
                isReady = true,
                gestureHintsEnabled = true,
                landscapeHintDismissed = false,
                hasError = false,
                isWakingServer = false,
                isQuotaExhausted = false,
            ),
        )
        assertFalse(
            shouldShowLandscapeRotateHint(
                isLandscape = false,
                isIdleEmpty = false,
                hasDisplayedSubtitles = true,
                isReady = false,
                gestureHintsEnabled = true,
                landscapeHintDismissed = false,
                hasError = false,
                isWakingServer = false,
                isQuotaExhausted = false,
            ),
        )
    }

    @Test
    fun staysHiddenWhenDismissedOrDisabledOrStatusBannerActive() {
        assertFalse(
            shouldShowLandscapeRotateHint(
                isLandscape = false,
                isIdleEmpty = false,
                hasDisplayedSubtitles = true,
                isReady = true,
                gestureHintsEnabled = false,
                landscapeHintDismissed = false,
                hasError = false,
                isWakingServer = false,
                isQuotaExhausted = false,
            ),
        )
        assertFalse(
            shouldShowLandscapeRotateHint(
                isLandscape = false,
                isIdleEmpty = false,
                hasDisplayedSubtitles = true,
                isReady = true,
                gestureHintsEnabled = true,
                landscapeHintDismissed = true,
                hasError = false,
                isWakingServer = false,
                isQuotaExhausted = false,
            ),
        )
        assertFalse(
            shouldShowLandscapeRotateHint(
                isLandscape = false,
                isIdleEmpty = false,
                hasDisplayedSubtitles = true,
                isReady = true,
                gestureHintsEnabled = true,
                landscapeHintDismissed = false,
                hasError = true,
                isWakingServer = false,
                isQuotaExhausted = false,
            ),
        )
        assertFalse(
            shouldShowLandscapeRotateHint(
                isLandscape = false,
                isIdleEmpty = false,
                hasDisplayedSubtitles = true,
                isReady = true,
                gestureHintsEnabled = true,
                landscapeHintDismissed = false,
                hasError = false,
                isWakingServer = true,
                isQuotaExhausted = false,
            ),
        )
        assertFalse(
            shouldShowLandscapeRotateHint(
                isLandscape = false,
                isIdleEmpty = false,
                hasDisplayedSubtitles = true,
                isReady = true,
                gestureHintsEnabled = true,
                landscapeHintDismissed = false,
                hasError = false,
                isWakingServer = false,
                isQuotaExhausted = true,
            ),
        )
    }

    @Test
    fun autoDismissesOnlyWhenUserReachesLandscapeWithSubtitlesDisplayed() {
        assertFalse(
            shouldAutoDismissLandscapeHint(
                isLandscapeSubtitleMode = false,
                hasDisplayedSubtitles = false,
                alreadyDismissed = false,
            ),
        )
        assertFalse(
            shouldAutoDismissLandscapeHint(
                isLandscapeSubtitleMode = true,
                hasDisplayedSubtitles = false,
                alreadyDismissed = false,
            ),
        )
        assertFalse(
            shouldAutoDismissLandscapeHint(
                isLandscapeSubtitleMode = true,
                hasDisplayedSubtitles = true,
                alreadyDismissed = true,
            ),
        )
        assertTrue(
            shouldAutoDismissLandscapeHint(
                isLandscapeSubtitleMode = true,
                hasDisplayedSubtitles = true,
                alreadyDismissed = false,
            ),
        )
    }
}
