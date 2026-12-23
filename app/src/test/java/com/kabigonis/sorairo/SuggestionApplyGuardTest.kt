package com.kabigonis.sorairo

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Guards a product decision that no unit test can reach at runtime: applying a suggested theme must never swap the
 * wallpaper (the suggestion was made from the wallpaper the person picked). It reads the source of the suggestions UI
 * and fails if it ever calls onThemeApplied or applyThemeWallpaper, or stops downloading with firstImmediately = false.
 * A crude check, but it fails loudly if someone "simplifies" the apply path back to onThemeApplied.
 */
class SuggestionApplyGuardTest {

    private fun codeOf(name: String): String? {
        val file = listOf("src/main/java/com/kabigonis/sorairo/$name", "app/src/main/java/com/kabigonis/sorairo/$name")
            .map { File(it) }.firstOrNull { it.isFile } ?: return null
        // Comments may explain the rule by naming the functions; only code counts.
        return file.readLines()
            .filterNot { val t = it.trim(); t.startsWith("*") || t.startsWith("//") || t.startsWith("/*") }
            .joinToString("\n")
    }

    @Test
    fun suggestionsNeverApplyAWallpaper() {
        val code = codeOf("ThemeSuggestionsUi.kt")
        assumeTrue("source not found from the test's working directory", code != null)
        assertFalse("must not call onThemeApplied", code!!.contains("onThemeApplied("))
        assertFalse("must not apply a wallpaper", code.contains("applyThemeWallpaper("))
        assertTrue("must keep the download, without applying", code.contains("beginThemeWallpaperDownloads(source, firstImmediately = false)"))
        assertTrue("both apply paths go through afterSuggestionApplied", Regex("afterSuggestionApplied\\(index\\)").findAll(code).count() >= 2)
    }
}
