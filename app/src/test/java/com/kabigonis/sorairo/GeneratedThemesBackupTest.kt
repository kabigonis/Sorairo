package com.kabigonis.sorairo

import com.kabigonis.sorairo.palette.PaletteEngine
import com.kabigonis.sorairo.palette.PaletteMode
import com.kabigonis.sorairo.palette.PaletteTheme
import com.kabigonis.sorairo.palette.SyntheticImages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.abs

/** Backup then Restore must keep the matches saved by the Theme match tab (the generated-themes folder). */
class GeneratedThemesBackupTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private class MapStore(initial: Map<String, Any>) : PrefsStore {
        var map: Map<String, Any> = initial
        override fun snapshot(): Map<String, *> = map
        override fun replaceAll(items: List<PrefItem>): Boolean {
            map = items.associate { it.key to it.value }
            return true
        }
    }

    private val older = 1_700_000_000_000L
    private val newer = older + 100L * 24L * 60L * 60L * 1000L

    private fun write(dir: File, path: String, text: String, time: Long? = null) {
        File(dir, path).also {
            it.parentFile?.mkdirs()
            it.writeText(text)
            if (time != null) it.setLastModified(time)
        }
    }

    private fun addMatch(dir: File, id: String, title: String, toml: String, time: Long) {
        write(dir, "generated-themes/$id/title.txt", title, time)
        write(dir, "generated-themes/$id/wallpaper.txt", "w1", time)
        write(dir, "generated-themes/$id/colors.toml", toml, time)
    }

    private fun library(dir: File) {
        write(dir, "wallpapers/w1.jpg", "jpg-bytes")
        write(dir, "wallpapers/index.json", """{"wallpapers":[{"id":"w1","file":"w1.jpg","source":"device","mediaType":"image"}]}""")
    }

    private fun treeOf(dir: File): Map<String, String> =
        listTree(File(dir, "generated-themes")).associate { it.relativeTo(dir).invariantSeparatorsPath to it.readText() }

    private fun backupOf(dir: File): ByteArray {
        val roots = BACKUP_DIRS.map { it to File(dir, it) }
        val files = roots.sumOf { listTree(it.second).size }
        val manifest = buildManifest("com.kabigonis.sorairo", "1.0", "2026-12-10 10:00", "2000x1200", 1, 0, false, files, null)
        val out = ByteArrayOutputStream()
        writeBackupZip(out, manifest, encodePrefs(mapOf("theme" to 3), SKIP_PREFS), roots)
        return out.toByteArray()
    }

    @Test
    fun generatedThemesAreInTheBackupFolders() {
        assertTrue(BACKUP_DIRS.contains("generated-themes"))
    }

    @Test
    fun savedMatchesSurviveBackupAndRestore() {
        val colors = PaletteEngine.fromPixels(SyntheticImages.redOrange(), false, PaletteMode.NORMAL)
        val engineToml = PaletteTheme.toColorsToml(colors, false)
        val oldToml = "mode = \"dark\"\nbackground = \"#101413\"\nforeground = \"#d6dbda\"\nblue = \"#99bfeb\"\ngreen = \"#95deb9\"\n"

        val src = tmp.newFolder("src")
        library(src)
        addMatch(src, GeneratedThemes.idFor("w1", PaletteMode.PASTEL, false), "Match · w1 · pastel", oldToml, older)
        addMatch(src, GeneratedThemes.idFor("w1", PaletteMode.NORMAL, true), "Match · w1 · normal · light", engineToml, newer)

        // A device that already has a different saved match: it must be replaced, not merged.
        val dst = tmp.newFolder("dst")
        library(dst)
        addMatch(dst, "match_stale_neon", "Match · stale · neon", engineToml, older)

        val plan = restoreBackup(ByteArrayInputStream(backupOf(src)), dst, MapStore(mapOf("theme" to 1)), 1234L)

        assertEquals(treeOf(src), treeOf(dst))
        assertEquals(6, treeOf(dst).size)
        assertTrue("no warnings expected: ${plan.warnings}", plan.warnings.isEmpty())
        // File times are kept, so the saved matches keep their order in the theme list.
        val a = File(dst, "generated-themes/match_w1_pastel/colors.toml").lastModified()
        val b = File(dst, "generated-themes/match_w1_normal_light/colors.toml").lastModified()
        assertTrue("times were not kept: $a $b", abs(a - older) < 3000 && abs(b - newer) < 3000)
        // And the restored engine theme still reads as a theme.
        assertNotNull(OmarchyThemes.fromColorsToml("restored", File(dst, "generated-themes/match_w1_normal_light/colors.toml").readText()))
    }
}
