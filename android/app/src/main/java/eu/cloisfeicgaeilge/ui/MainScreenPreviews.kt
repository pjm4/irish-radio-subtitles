package eu.cloisfeicgaeilge.ui

import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import eu.cloisfeicgaeilge.data.AbairQuota
import eu.cloisfeicgaeilge.data.InspectedWord
import eu.cloisfeicgaeilge.data.SubtitleSegment
import eu.cloisfeicgaeilge.player.CalibrationStatus
import eu.cloisfeicgaeilge.player.PlayerSnapshot
import eu.cloisfeicgaeilge.ui.theme.AppThemeMode
import eu.cloisfeicgaeilge.ui.theme.CloisFeicGaeilgeTheme
import eu.cloisfeicgaeilge.ui.theme.CloisTheme

private const val SAMPLE_BASE_UTC = 1765656000000L

private fun sampleLiveState(
    withInspector: Boolean = true,
    behindLive: Boolean = false,
    feedError: String? = null,
    musicBreak: Boolean = false,
): RadioUiState {
    val prevSeg = SubtitleSegment(
        id = 8,
        seq = 100,
        startUtcMs = SAMPLE_BASE_UTC - 14_000L,
        endUtcMs = SAMPLE_BASE_UTC - 4_000L,
        isMusic = false,
        ga = "Tá sibh ag éisteacht le scoth na hAoine don chraoladh ar RTÉ Raidió na Gaeltachta.",
        en = "You are listening to the best of Friday's broadcasts on RTÉ Raidió na Gaeltachta.",
    )
    val activeSeg = SubtitleSegment(
        id = 9,
        seq = 101,
        startUtcMs = SAMPLE_BASE_UTC - 4_000L,
        endUtcMs = SAMPLE_BASE_UTC + 6_000L,
        isMusic = false,
        ga = "Bhain sé amach thall sa bPolúin agus buíochas ar leith le Patrick as an mbia blasta a chuir sé ar fáil.",
        en = "He achieved it over in Poland, and a special thanks to Patrick for the delicious food he provided.",
        notes = listOf(
            "bhain sé amach = he achieved it",
            "buíochas ar leith = special thanks",
        ),
    )
    val musicSeg = SubtitleSegment(
        id = 10,
        seq = 102,
        startUtcMs = SAMPLE_BASE_UTC + 6_000L,
        endUtcMs = SAMPLE_BASE_UTC + 28_000L,
        isMusic = true,
        ga = "Ceol / Music",
        en = "",
    )

    val cards = if (musicBreak) {
        listOf(
            DisplayCard(
                key = "seg:${prevSeg.startUtcMs}",
                isMusicGroup = false,
                startUtcMs = prevSeg.startUtcMs,
                endUtcMs = prevSeg.endUtcMs,
                firstId = 8,
                lastId = 8,
                primarySegment = prevSeg,
            ),
            DisplayCard(
                key = "music:${musicSeg.startUtcMs}",
                isMusicGroup = true,
                startUtcMs = musicSeg.startUtcMs,
                endUtcMs = musicSeg.endUtcMs,
                firstId = 10,
                lastId = 10,
                primarySegment = musicSeg,
            ),
        )
    } else {
        listOf(
            DisplayCard(
                key = "seg:${prevSeg.startUtcMs}",
                isMusicGroup = false,
                startUtcMs = prevSeg.startUtcMs,
                endUtcMs = prevSeg.endUtcMs,
                firstId = 8,
                lastId = 8,
                primarySegment = prevSeg,
            ),
            DisplayCard(
                key = "seg:${activeSeg.startUtcMs}",
                isMusicGroup = false,
                startUtcMs = activeSeg.startUtcMs,
                endUtcMs = activeSeg.endUtcMs,
                firstId = 9,
                lastId = 9,
                primarySegment = activeSeg,
            ),
        )
    }

    val activeKey = if (musicBreak) cards.last().key else cards[1].key
    val syncedUtc = if (musicBreak) SAMPLE_BASE_UTC + 16_000L else SAMPLE_BASE_UTC + 2_500L

    return RadioUiState(
        isSessionActive = true,
        hasEnteredBroadcast = true,
        feedStatus = "Live",
        feedError = feedError,
        cards = cards,
        activeCardKey = activeKey,
        syncedUtcMs = syncedUtc,
        inspectedWord = if (withInspector && !musicBreak) {
            InspectedWord(
                surface = "chuir",
                lookupRoot = "cuir",
                mutationNote = "Séimhiú (lenition) -> root \"cuir\"",
                contextSentence = activeSeg.ga,
                translation = "put / provided (past tense)",
                lemma = "cuir",
                partOfSpeech = "verb",
            )
        } else {
            null
        },
        inspectedCardKey = if (withInspector && !musicBreak) cards[1].key else null,
        abairQuota = AbairQuota(
            tier = "BASIC",
            status = "active",
            spent = 12_920L,
            cap = 100_000L,
            left = 87_080L,
            leftMinutesEst = 22,
        ),
        player = PlayerSnapshot(
            isPlaying = true,
            playWhenReady = true,
            isLiveStreamActive = true,
            hasBufferedAudio = true,
            hasProgramDateTime = true,
            isBehindLive = behindLive,
            liveOffsetMs = if (behindLive) 74_000L else 32_000L,
            playbackUtcMs = syncedUtc,
            bufferStartUtcMs = SAMPLE_BASE_UTC - 120_000L,
            bufferEndUtcMs = SAMPLE_BASE_UTC + 38_000L,
            liveFrontierUtcMs = SAMPLE_BASE_UTC,
            bufferedDurationMs = 158_000L,
            calibration = CalibrationStatus(offsetMs = -18L, hits = 6, isLocked = true),
            playbackSpeed = 1.0f,
        ),
    )
}

@Composable
private fun PreviewHost(
    themeMode: AppThemeMode,
    state: RadioUiState,
    initialLandscapeTranslationOpen: Boolean? = null,
) {
    CloisFeicGaeilgeTheme(themeMode = themeMode) {
        ProvideAppLanguage(language = state.appLanguage) {
            MainScreenContent(
                state = state,
                showSettings = false,
                onOpenSettings = {},
                onDismissSettings = {},
                onTogglePlay = {},
                onStop = {},
                onBack10 = {},
                onScrubBehindSec = {},
                onJumpLive = {},
                onCycleSpeed = {},
                onSelectEnglishMode = {},
                onSelectAppLanguage = {},
                onSelectThemeMode = {},
                onCardTap = {},
                onCardDoubleTap = {},
                onWordClick = { _, _ -> },
                onPhraseNoteClick = { _, _ -> },
                onDismissInspector = {},
                onRetryFeed = {},
                onToggleWordHighlighting = {},
                onToggleAnimateWaveforms = {},
                onToggleCoachHints = {},
                onDismissLandscapeHint = {},
                onRefreshQuota = {},
                initialLandscapeTranslationOpen = initialLandscapeTranslationOpen,
            )
        }
    }
}

@Preview(name = "Idle — Aran Linen", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun PreviewIdleLight() {
    PreviewHost(themeMode = AppThemeMode.LIGHT, state = RadioUiState())
}

@Preview(name = "Idle — Gaeltacht Night", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun PreviewIdleDark() {
    PreviewHost(themeMode = AppThemeMode.DARK, state = RadioUiState())
}

@Preview(name = "Live Player — Aran Linen", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun PreviewLiveLight() {
    PreviewHost(themeMode = AppThemeMode.LIGHT, state = sampleLiveState(withInspector = false))
}

@Preview(name = "Live Player — Gaeltacht Night", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun PreviewLiveDark() {
    PreviewHost(themeMode = AppThemeMode.DARK, state = sampleLiveState(withInspector = false))
}

@Preview(name = "Landscape Live (EN Open) — Aran Linen", widthDp = 844, heightDp = 390, showBackground = true)
@Composable
fun PreviewLandscapeLiveOpenLight() {
    PreviewHost(
        themeMode = AppThemeMode.LIGHT,
        state = sampleLiveState(withInspector = false),
        initialLandscapeTranslationOpen = true,
    )
}

@Preview(name = "Landscape Live (EN Open) — Gaeltacht Night", widthDp = 844, heightDp = 390, showBackground = true)
@Composable
fun PreviewLandscapeLiveOpenDark() {
    PreviewHost(
        themeMode = AppThemeMode.DARK,
        state = sampleLiveState(withInspector = false),
        initialLandscapeTranslationOpen = true,
    )
}

@Preview(name = "Landscape Live (EN Closed) — Aran Linen", widthDp = 844, heightDp = 390, showBackground = true)
@Composable
fun PreviewLandscapeLiveClosedLight() {
    PreviewHost(
        themeMode = AppThemeMode.LIGHT,
        state = sampleLiveState(withInspector = false),
        initialLandscapeTranslationOpen = false,
    )
}

@Preview(name = "Landscape Music Break — Aran Linen", widthDp = 844, heightDp = 390, showBackground = true)
@Composable
fun PreviewLandscapeMusicBreakLight() {
    PreviewHost(
        themeMode = AppThemeMode.LIGHT,
        state = sampleLiveState(musicBreak = true),
        initialLandscapeTranslationOpen = true,
    )
}

@Preview(name = "Landscape Idle — Aran Linen", widthDp = 844, heightDp = 390, showBackground = true)
@Composable
fun PreviewLandscapeIdleLight() {
    PreviewHost(themeMode = AppThemeMode.LIGHT, state = RadioUiState())
}

@Preview(name = "Word Inspector Sheet — Aran Linen", widthDp = 390, heightDp = 300, showBackground = true)
@Composable
fun PreviewWordInspectorLight() {
    CloisFeicGaeilgeTheme(themeMode = AppThemeMode.LIGHT) {
        Surface(color = CloisTheme.colors.elevatedCard) {
            WordInspectorSheetContent(
                word = InspectedWord(
                    surface = "chuir",
                    lookupRoot = "cuir",
                    mutationNote = "Séimhiú (lenition) -> root \"cuir\"",
                    contextSentence = "Bhain sé amach thall sa bPolúin as an mbia blasta a chuir sé ar fáil.",
                    translation = "put / provided (past tense)",
                    lemma = "cuir",
                    partOfSpeech = "verb",
                ),
                onDismiss = {},
            )
        }
    }
}

@Preview(name = "Music Break — Aran Linen", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun PreviewMusicBreakLight() {
    PreviewHost(themeMode = AppThemeMode.LIGHT, state = sampleLiveState(musicBreak = true))
}

@Preview(name = "Music Break — Gaeltacht Night", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun PreviewMusicBreakDark() {
    PreviewHost(themeMode = AppThemeMode.DARK, state = sampleLiveState(musicBreak = true))
}

@Preview(name = "Behind Live & Feed Error", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun PreviewBehindLiveErrorLight() {
    PreviewHost(
        themeMode = AppThemeMode.LIGHT,
        state = sampleLiveState(
            withInspector = false,
            behindLive = true,
            feedError = "Subtitle feed HTTP 502",
        ),
    )
}

@Preview(name = "Resuming After Foreground — Aran Linen", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
fun PreviewResumingAfterForegroundLight() {
    PreviewHost(
        themeMode = AppThemeMode.LIGHT,
        state = sampleLiveState(withInspector = false).copy(
            activeCardKey = null,
            isWakingServer = false,
            didWakeColdServer = true,
            isAwaitingLiveSubtitles = true,
            feedStatus = "Listening for live Irish...",
        ),
    )
}

@Preview(name = "Landscape Resuming — Gaeltacht Night", widthDp = 844, heightDp = 390, showBackground = true)
@Composable
fun PreviewLandscapeResumingDark() {
    PreviewHost(
        themeMode = AppThemeMode.DARK,
        state = sampleLiveState(withInspector = false).copy(
            activeCardKey = null,
            isWakingServer = true,
            didWakeColdServer = true,
            isAwaitingLiveSubtitles = true,
            feedStatus = "Waking subtitle server...",
        ),
        initialLandscapeTranslationOpen = true,
    )
}

@Preview(name = "Settings Sheet — Aran Linen", widthDp = 390, heightDp = 880, showBackground = true)
@Composable
fun PreviewSettingsLight() {
    CloisFeicGaeilgeTheme(themeMode = AppThemeMode.LIGHT) {
        ProvideAppLanguage(language = AppLanguage.ENGLISH) {
            Surface(color = CloisTheme.colors.elevatedCard) {
                SettingsSheetContent(
                    abairQuota = AbairQuota(spent = 12_920L, cap = 100_000L, left = 87_080L, leftMinutesEst = 22),
                    abairQuotaLoading = false,
                    abairQuotaError = null,
                    englishMode = EnglishDisplayMode.SHOW,
                    onSelectEnglishMode = {},
                    appLanguage = AppLanguage.ENGLISH,
                    onSelectAppLanguage = {},
                    themeMode = AppThemeMode.SYSTEM,
                    onSelectThemeMode = {},
                    appBuild = "20261213.2245Z-dev",
                    serverBuild = "20261211.2356Z-c29a2b3",
                    publisherBuild = null,
                    hasContactedServer = true,
                    wordHighlightingEnabled = true,
                    onToggleWordHighlighting = {},
                    animateWaveforms = true,
                    onToggleAnimateWaveforms = {},
                    coachHintsEnabled = true,
                    onToggleCoachHints = {},
                    onRefreshQuota = {},
                    onDismiss = {},
                )
            }
        }
    }
}

@Preview(name = "Settings Sheet (Gaeilge) — Aran Linen", widthDp = 390, heightDp = 880, showBackground = true, locale = "ga")
@Composable
fun PreviewSettingsIrishLight() {
    CloisFeicGaeilgeTheme(themeMode = AppThemeMode.LIGHT) {
        ProvideAppLanguage(language = AppLanguage.IRISH) {
            Surface(color = CloisTheme.colors.elevatedCard) {
                SettingsSheetContent(
                    abairQuota = AbairQuota(spent = 12_920L, cap = 100_000L, left = 87_080L, leftMinutesEst = 22),
                    abairQuotaLoading = false,
                    abairQuotaError = null,
                    englishMode = EnglishDisplayMode.SHOW,
                    onSelectEnglishMode = {},
                    appLanguage = AppLanguage.IRISH,
                    onSelectAppLanguage = {},
                    themeMode = AppThemeMode.SYSTEM,
                    onSelectThemeMode = {},
                    appBuild = "20261213.2245Z-dev",
                    serverBuild = "20261211.2356Z-c29a2b3",
                    publisherBuild = null,
                    hasContactedServer = true,
                    wordHighlightingEnabled = true,
                    onToggleWordHighlighting = {},
                    animateWaveforms = true,
                    onToggleAnimateWaveforms = {},
                    coachHintsEnabled = true,
                    onToggleCoachHints = {},
                    onRefreshQuota = {},
                    onDismiss = {},
                )
            }
        }
    }
}
