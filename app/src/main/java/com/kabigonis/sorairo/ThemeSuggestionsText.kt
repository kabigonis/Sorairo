package com.kabigonis.sorairo

import com.kabigonis.sorairo.palette.PaletteMode
import java.util.Locale

// The words and small decisions of the "suggested themes" section, kept free of Android so they are unit-tested.
// Part 2 of Phase 2c.

internal object SuggestionsText {
    const val TITLE = "suggested themes"

    /** Shown under the mode picker. */
    const val HINT = "normal stays within the wallpaper's colors; other modes may add colors it doesn't have."

    /** What the number on a card is, in one line. It is a distance, never a percentage (see ThemeRanking.distance). */
    const val EXPLAIN = "average color difference (CIELAB \u0394E) from this wallpaper's normal colors: " +
        "0 = identical, smaller = closer. not a percentage."

    /** One line about the scan, or "" when there is nothing to say. [catalogFailed]: the marketplace theme list couldn't be loaded at all. */
    fun status(progress: ScanProgress?, catalogFailed: Boolean): String {
        if (catalogFailed) return "couldn't load the marketplace theme list (offline?). showing built-in and installed themes only."
        val p = progress ?: return ""
        val missing = p.total - p.done
        return when (p.state) {
            ScanState.RUNNING -> "scanning themes ${p.done}/${p.total}"
            ScanState.DONE ->
                if (missing <= 0) "checked all ${p.total} marketplace themes."
                else "checked ${p.done}/${p.total} marketplace themes; $missing couldn't be reached."
            ScanState.OFFLINE -> "offline. using ${p.usable} saved marketplace themes; $missing of ${p.total} not checked yet."
            ScanState.RATE_LIMITED ->
                "paused: GitHub asked us to slow down. using ${p.usable} saved marketplace themes; $missing of ${p.total} not checked yet."
            ScanState.IDLE, ScanState.CANCELLED -> ""
        }
    }

    /** Offer "scan again" when a scan ended without finishing the job. */
    fun canRetry(progress: ScanProgress?): Boolean {
        val p = progress ?: return false
        return p.state == ScanState.OFFLINE || p.state == ScanState.RATE_LIMITED ||
            (p.state == ScanState.DONE && p.done < p.total)
    }

    /**
     * Whether opening the tab should start a scan by itself. Not after a scan that ended offline, rate-limited or
     * incomplete (that would loop); those wait for the person to tap "scan again". A scan cut short by leaving the
     * tab resumes, from what is already cached.
     */
    fun shouldStartScan(progress: ScanProgress?): Boolean =
        progress == null || progress.state == ScanState.IDLE || progress.state == ScanState.CANCELLED

    /** The one button on a card, or null when the theme is already the active one (nothing to do). */
    fun buttonLabel(candidate: SuggestionCandidate, active: Boolean): String? = when {
        active -> null
        candidate.source == SuggestionSource.COMMUNITY -> "install & apply"
        else -> "apply"
    }

    fun sourceLabel(candidate: SuggestionCandidate, active: Boolean): String = when {
        active -> "active now"
        candidate.source == SuggestionSource.BUILT_IN -> "built-in"
        candidate.source == SuggestionSource.INSTALLED -> "installed"
        else -> "community" // not installed: the button says "install & apply"
    }

    fun distance(value: Double): String = "distance " + String.format(Locale.US, "%.1f", value)

    /** The confirm dialog's text, the same as the community page's. */
    fun installConfirm(title: String): String = "Install and apply $title? This also downloads its wallpapers on Wi-Fi."
}

/**
 * What every theme is compared with. Always the wallpaper's NORMAL-mode palette, never the mode picked in the tab, so
 * the cards change with the wallpaper and with light/dark but not when another mode is chosen. (There is no mode
 * parameter on purpose.) Same engine run and same parsing as the theme the tab would save in normal mode, so it is
 * the colors that theme would really have. Throws PaletteException for a wallpaper that can't give a palette.
 */
internal object SuggestionTarget {
    fun fromPixels(pixels: IntArray, light: Boolean): List<Int> {
        val toml = MatchGenerator.generate(pixels, PaletteMode.NORMAL, light).toml
        val palette = OmarchyThemes.fromColorsToml("suggestion-target", toml)
            ?: throw IllegalStateException("the normal-mode theme didn't parse")
        return palette.ansiColors.map { Contrast.parse(it) }
    }
}

/** How the three cards are arranged, decided from the width the section really has (not the screen's). */
internal object SuggestionsLayout {
    /** At least this wide (dp): the three cards sit side by side, each about a third. Narrower: they stack. */
    const val WIDE_DP = 780f

    /** Once side by side, they only stack again below this, so a width hovering at the limit can't make the layout flip back and forth. */
    const val STACK_BELOW_DP = 740f

    /** [current] is the arrangement now (1 or 3). */
    fun columns(widthDp: Float, current: Int = 1): Int = when {
        widthDp >= WIDE_DP -> 3
        current >= 3 && widthDp >= STACK_BELOW_DP -> 3
        else -> 1
    }
}
