package com.kabigonis.sorairo

import com.kabigonis.sorairo.palette.PaletteException
import com.kabigonis.sorairo.palette.SyntheticImages
import com.kabigonis.sorairo.palette.argb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Locale

class ThemeSuggestionsTextTest {

    private fun progress(state: ScanState, total: Int = 494, done: Int = 0, usable: Int = done, failed: Int = 0) =
        ScanProgress(state, total, done, usable, done - usable, failed)

    private fun candidate(source: SuggestionSource, catalog: CatalogTheme? = null) =
        SuggestionCandidate(source, "Theme", List(16) { 0xFF101010.toInt() }, if (source == SuggestionSource.COMMUNITY) null else 3, catalog)

    // ---------------------------------------------------------------- words

    @Test
    fun theHintIsExactlyTheRequestedSentence() {
        assertEquals(
            "normal stays within the wallpaper's colors; other modes may add colors it doesn't have.",
            SuggestionsText.HINT
        )
    }

    @Test
    fun theScoreIsADistanceAndNeverAPercentage() {
        assertEquals("distance 12.3", SuggestionsText.distance(12.34))
        assertEquals("distance 0.0", SuggestionsText.distance(0.04))
        assertEquals("distance 100.0", SuggestionsText.distance(99.96))
        assertFalse(SuggestionsText.distance(12.34).contains("%"))
        assertTrue(SuggestionsText.EXPLAIN.contains("0 = identical"))
        assertTrue(SuggestionsText.EXPLAIN.contains("smaller = closer"))
        assertTrue(SuggestionsText.EXPLAIN.contains("not a percentage"))
    }

    @Test
    fun theExplanationStaysShortEnoughForOneLineOnATablet() {
        assertTrue("explanation is ${SuggestionsText.EXPLAIN.length} chars", SuggestionsText.EXPLAIN.length <= 130)
    }

    @Test
    fun theDistanceTextIgnoresThePhonesLanguage() {
        val saved = Locale.getDefault()
        try {
            Locale.setDefault(Locale("ar"))
            assertEquals("distance 12.3", SuggestionsText.distance(12.34))
        } finally {
            Locale.setDefault(saved)
        }
    }

    @Test
    fun theConfirmTextMentionsTheWallpaperDownload() {
        val text = SuggestionsText.installConfirm("Tokyo Night")
        assertTrue(text.contains("Tokyo Night"))
        assertTrue(text.contains("downloads its wallpapers"))
    }

    // ---------------------------------------------------------------- scan status

    @Test
    fun whileScanningItSaysHowFarItIs() {
        assertEquals("scanning themes 123/494", SuggestionsText.status(progress(ScanState.RUNNING, done = 123), false))
    }

    @Test
    fun offlineSaysWhatIsUsedAndWhatIsMissing() {
        val text = SuggestionsText.status(progress(ScanState.OFFLINE, done = 87), false)
        assertTrue(text, text.startsWith("offline"))
        assertTrue(text, text.contains("87 saved marketplace themes"))
        assertTrue(text, text.contains("407 of 494 not checked yet"))
    }

    @Test
    fun rateLimitingIsExplainedAndSaysWhatIsMissing() {
        val text = SuggestionsText.status(progress(ScanState.RATE_LIMITED, done = 120), false)
        assertTrue(text, text.contains("slow down"))
        assertTrue(text, text.contains("374 of 494 not checked yet"))
    }

    @Test
    fun aFinishedScanAndAnIncompleteOneAreToldApart() {
        assertEquals("checked all 494 marketplace themes.", SuggestionsText.status(progress(ScanState.DONE, done = 494), false))
        val partial = SuggestionsText.status(progress(ScanState.DONE, done = 490), false)
        assertTrue(partial, partial.contains("490/494") && partial.contains("4 couldn't be reached"))
    }

    @Test
    fun aMissingCatalogIsSaidPlainlyAndOtherStatesAreQuiet() {
        val text = SuggestionsText.status(null, true)
        assertTrue(text, text.contains("couldn't load") && text.contains("built-in and installed"))
        assertEquals("", SuggestionsText.status(null, false))
        assertEquals("", SuggestionsText.status(progress(ScanState.IDLE), false))
        assertEquals("", SuggestionsText.status(progress(ScanState.CANCELLED, done = 10), false))
    }

    @Test
    fun retryIsOfferedOnlyWhenAScanEndedWithoutFinishing() {
        assertTrue(SuggestionsText.canRetry(progress(ScanState.OFFLINE, done = 5)))
        assertTrue(SuggestionsText.canRetry(progress(ScanState.RATE_LIMITED, done = 5)))
        assertTrue(SuggestionsText.canRetry(progress(ScanState.DONE, done = 490)))
        assertFalse(SuggestionsText.canRetry(progress(ScanState.DONE, done = 494)))
        assertFalse(SuggestionsText.canRetry(progress(ScanState.RUNNING, done = 5)))
        assertFalse(SuggestionsText.canRetry(null))
    }

    @Test
    fun openingTheTabStartsAScanOnlyWhenItIsNotRunningAndDidNotJustFail() {
        assertTrue(SuggestionsText.shouldStartScan(null))
        assertTrue(SuggestionsText.shouldStartScan(progress(ScanState.IDLE)))
        assertTrue("leaving the tab cancels; coming back resumes", SuggestionsText.shouldStartScan(progress(ScanState.CANCELLED, done = 50)))
        assertFalse(SuggestionsText.shouldStartScan(progress(ScanState.RUNNING, done = 50)))
        assertFalse("no automatic retry loop when offline", SuggestionsText.shouldStartScan(progress(ScanState.OFFLINE)))
        assertFalse(SuggestionsText.shouldStartScan(progress(ScanState.RATE_LIMITED)))
        assertFalse(SuggestionsText.shouldStartScan(progress(ScanState.DONE, done = 494)))
    }

    // ---------------------------------------------------------------- cards

    @Test
    fun builtInAndInstalledApplyAndAnUninstalledCommunityThemeInstallsAndApplies() {
        val catalog = CatalogTheme("Nord", "acme", "nord", "")
        assertEquals("apply", SuggestionsText.buttonLabel(candidate(SuggestionSource.BUILT_IN), false))
        assertEquals("apply", SuggestionsText.buttonLabel(candidate(SuggestionSource.INSTALLED, catalog), false))
        assertEquals("install & apply", SuggestionsText.buttonLabel(candidate(SuggestionSource.COMMUNITY, catalog), false))
    }

    @Test
    fun theActiveThemeHasNoButtonSoApplyingTwiceIsImpossible() {
        assertNull(SuggestionsText.buttonLabel(candidate(SuggestionSource.INSTALLED), true))
        assertNull(SuggestionsText.buttonLabel(candidate(SuggestionSource.BUILT_IN), true))
        assertEquals("active now", SuggestionsText.sourceLabel(candidate(SuggestionSource.BUILT_IN), true))
    }

    @Test
    fun eachCardSaysWhereTheThemeComesFrom() {
        assertEquals("built-in", SuggestionsText.sourceLabel(candidate(SuggestionSource.BUILT_IN), false))
        assertEquals("installed", SuggestionsText.sourceLabel(candidate(SuggestionSource.INSTALLED), false))
        assertEquals("community", SuggestionsText.sourceLabel(candidate(SuggestionSource.COMMUNITY), false))
    }

    // ---------------------------------------------------------------- layout

    @Test
    fun threeCardsSitSideBySideOnlyWhenTheSectionIsWideEnough() {
        assertEquals(1, SuggestionsLayout.columns(0f))
        assertEquals(1, SuggestionsLayout.columns(-5f))
        assertEquals(1, SuggestionsLayout.columns(360f))
        assertEquals(1, SuggestionsLayout.columns(779.9f))
        assertEquals(3, SuggestionsLayout.columns(780f))
        assertEquals(3, SuggestionsLayout.columns(1200f))
    }

    @Test
    fun aWidthHoveringAtTheLimitDoesNotFlipTheLayoutBackAndForth() {
        // Stacked now: needs the full 780 to go side by side.
        assertEquals(1, SuggestionsLayout.columns(760f, current = 1))
        assertEquals(3, SuggestionsLayout.columns(780f, current = 1))
        // Side by side now: stays that way down to 740, stacks below.
        assertEquals(3, SuggestionsLayout.columns(770f, current = 3))
        assertEquals(3, SuggestionsLayout.columns(740f, current = 3))
        assertEquals(1, SuggestionsLayout.columns(739.9f, current = 3))
        assertEquals(1, SuggestionsLayout.columns(300f, current = 3))
    }

    // ---------------------------------------------------------------- the target

    @Test
    fun theTargetFollowsTheWallpaperAndLightDarkButHasNoModeInput() {
        val dark = SuggestionTarget.fromPixels(SyntheticImages.redOrange(), false)
        val light = SuggestionTarget.fromPixels(SyntheticImages.redOrange(), true)
        val other = SuggestionTarget.fromPixels(SyntheticImages.multiHue(), false)
        assertEquals(16, dark.size)
        assertEquals("deterministic", dark, SuggestionTarget.fromPixels(SyntheticImages.redOrange(), false))
        assertNotEquals("light/dark changes the cards", dark, light)
        assertNotEquals("another wallpaper changes the cards", dark, other)
    }

    @Test
    fun aWarmThemeOutranksACoolOneForARedOrangeWallpaper() {
        fun theme(vararg hex: String) = hex.map { Contrast.parse(it) } + List(8) { Contrast.parse("#808080") }
        val warm = SuggestionCandidate(
            SuggestionSource.BUILT_IN, "Warm",
            theme("#1a0d08", "#e0603a", "#d0a040", "#e8b050", "#c05030", "#d06080", "#d09060", "#f0d8c0"), 0, null
        )
        val cool = SuggestionCandidate(
            SuggestionSource.BUILT_IN, "Cool",
            theme("#0a1020", "#e06070", "#50c090", "#d0c060", "#4080e0", "#a070e0", "#40c0d0", "#d0e0f0"), 1, null
        )
        for (light in listOf(false, true)) {
            val target = SuggestionTarget.fromPixels(SyntheticImages.redOrange(), light)
            val ranked = ThemeRanking.rank(target, listOf(cool, warm))
            assertEquals("light=$light", listOf("Warm", "Cool"), ranked.map { it.candidate.name })
        }
    }

    @Test
    fun aWallpaperThatCannotGiveAPaletteThrowsSoTheUiCanSayNoSuggestions() {
        try {
            SuggestionTarget.fromPixels(IntArray(1000) { argb(128, 128, 128) }, false)
            fail("a flat wallpaper has no palette")
        } catch (expected: PaletteException) {
        }
    }
}
