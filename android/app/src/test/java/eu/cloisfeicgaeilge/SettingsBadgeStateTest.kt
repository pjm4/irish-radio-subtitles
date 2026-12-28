package eu.cloisfeicgaeilge

import eu.cloisfeicgaeilge.data.AbairQuota
import eu.cloisfeicgaeilge.ui.SettingsBadgeState
import eu.cloisfeicgaeilge.ui.resolveSettingsBadgeState
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsBadgeStateTest {

    @Test
    fun hidesBadgeWhenQuotaMissingOrHealthy() {
        assertEquals(SettingsBadgeState.NONE, resolveSettingsBadgeState(null))
        assertEquals(
            SettingsBadgeState.NONE,
            resolveSettingsBadgeState(
                AbairQuota(status = "active", spent = 20_000L, cap = 100_000L, left = 80_000L),
            ),
        )
        assertEquals(
            SettingsBadgeState.NONE,
            resolveSettingsBadgeState(
                AbairQuota(status = "active", spent = 85_000L, cap = 100_000L, left = 15_000L),
            ),
        )
    }

    @Test
    fun showsLowQuotaBadgeBelowFifteenPercentWhenNotExhausted() {
        assertEquals(
            SettingsBadgeState.LOW_QUOTA,
            resolveSettingsBadgeState(
                AbairQuota(status = "active", spent = 85_001L, cap = 100_000L, left = 14_999L),
            ),
        )
        assertEquals(
            SettingsBadgeState.LOW_QUOTA,
            resolveSettingsBadgeState(
                AbairQuota(
                    status = "active",
                    spent = 99_620L,
                    cap = 100_000L,
                    left = AbairQuota.MIN_USABLE_TOKENS,
                ),
            ),
        )
    }

    @Test
    fun showsExhaustedBadgeOnlyWhenTokenCapIsBreached() {
        assertEquals(
            SettingsBadgeState.QUOTA_EXHAUSTED,
            resolveSettingsBadgeState(
                AbairQuota(
                    status = "active",
                    spent = 99_621L,
                    cap = 100_000L,
                    left = AbairQuota.MIN_USABLE_TOKENS - 1L,
                ),
            ),
        )
        assertEquals(
            SettingsBadgeState.QUOTA_EXHAUSTED,
            resolveSettingsBadgeState(
                AbairQuota(status = "exhausted", spent = 100_000L, cap = 100_000L, left = 0L),
            ),
        )
    }
}
