package com.kabigonis.sorairo

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs

class BackupCoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** Stands in for SharedPreferences; keeps the exact type of every value. */
    private class MapStore(initial: Map<String, Any>) : PrefsStore {
        var map: Map<String, Any> = initial
        var failNext = false
        override fun snapshot(): Map<String, *> = map
        override fun replaceAll(items: List<PrefItem>): Boolean {
            if (failNext) {
                failNext = false
                return false
            }
            map = items.associate { it.key to it.value }
            return true
        }
    }

    /** Simulates the process dying: not an Exception, so the restore's own rollback doesn't run. */
    private class Kill : Error()

    private class Device(val filesDir: File, val store: MapStore)

    private fun file(dir: File, path: String, text: String, time: Long? = null): File =
        File(dir, path).also {
            it.parentFile?.mkdirs()
            it.writeText(text, Charsets.ISO_8859_1)
            if (time != null) it.setLastModified(time)
        }

    private fun indexJson(vararg entries: Pair<String, String>): String {
        val arr = JSONArray()
        entries.forEach { (id, f) -> arr.put(JSONObject().put("id", id).put("file", f).put("source", "local").put("mediaType", "image")) }
        return JSONObject().put("wallpapers", arr).toString(2)
    }

    private val sourcePrefs: Map<String, Any> = mapOf(
        "theme" to 7,
        "ui_scale" to 1.0f,
        "text_size" to 14,
        "ws_layout_0" to "terminal|player",
        "ws_layout_3" to "monitor",
        "bar_layout" to "workspaces,music,tray,clock",
        "bar_dock" to "left",
        "wall_current_id" to "w1",
        "theme_wall_alpha" to "w2",
        "logo_file" to "logo-1.png",
        "live_wallpaper_file" to "w1.jpg",
        "pinned_apps" to setOf("a", "b"),
        "sudo_enabled" to true,
        "last_run" to 5L,
        "logo_uri" to "content://not-exported"
    )
    private val expectedPrefs: Map<String, Any> = sourcePrefs - "logo_uri"

    private var counter = 0

    private val dayMs = 24L * 60 * 60 * 1000
    private val timeAlpha = 1_600_000_000_000L
    private val timeBeta = timeAlpha + 400 * dayMs

    private fun sourceDevice(): Device {
        val dir = tmp.newFolder("src")
        file(dir, "wallpapers/w1.jpg", "jpg-bytes-1")
        file(dir, "wallpapers/w2.png", "png-bytes-2")
        file(dir, "wallpapers/index.json", indexJson("w1" to "w1.jpg", "w2" to "w2.png"))
        file(dir, "community-themes/a_theme/colors.toml", "background = \"#111111\"", timeAlpha)
        file(dir, "community-themes/a_theme/title.txt", "Alpha", timeAlpha)
        file(dir, "community-themes/b_theme/colors.toml", "background = \"#222222\"", timeBeta)
        file(dir, "community-themes/b_theme/title.txt", "Beta", timeBeta)
        file(dir, "fetch-logo/logo-1.png", "logo-bytes")
        return Device(dir, MapStore(sourcePrefs))
    }

    private fun otherDevice(): Device {
        val dir = tmp.newFolder("dst" + (counter++))
        file(dir, "wallpapers/old.jpg", "old")
        file(dir, "wallpapers/index.json", indexJson("old" to "old.jpg"))
        file(dir, "community-themes/z_theme/colors.toml", "background = \"#000000\"")
        file(dir, "community-themes/z_theme/title.txt", "Zed")
        return Device(dir, MapStore(mapOf("theme" to 1, "ui_scale" to 2.0f, "only_here" to "x")))
    }

    private fun makeBackup(d: Device, theme: ThemeRef? = ThemeRef(7, "Beta"), edit: (JSONObject) -> Unit = {}): ByteArray {
        val roots = BACKUP_DIRS.map { it to File(d.filesDir, it) }
        val files = roots.sumOf { listTree(it.second).size }
        val manifest = buildManifest("com.kabigonis.sorairo", "1.0", "2026-12-05 10:00", "2000x1200", 2, 2, true, files, theme)
        edit(manifest)
        val out = ByteArrayOutputStream()
        writeBackupZip(out, manifest, encodePrefs(d.store.snapshot(), SKIP_PREFS), roots)
        return out.toByteArray()
    }

    private fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((name, bytes) in entries) {
                z.putNextEntry(ZipEntry(name))
                z.write(bytes)
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun snap(dir: File): Map<String, String> =
        BACKUP_DIRS.flatMap { name ->
            listTree(File(dir, name)).map { f -> f.relativeTo(dir).invariantSeparatorsPath to f.readText(Charsets.ISO_8859_1) }
        }.toMap()

    private fun restore(d: Device, bytes: ByteArray, hooks: RestoreHooks = RestoreHooks()): RestorePlan =
        restoreBackup(ByteArrayInputStream(bytes), d.filesDir, d.store, 1234L, hooks)

    /** Restores something that must fail; returns the message and checks the device was left exactly as it was. */
    private fun failure(d: Device, bytes: ByteArray): String {
        val beforeFiles = snap(d.filesDir)
        val beforePrefs = d.store.map
        val e = runCatching { restore(d, bytes) }.exceptionOrNull()
        assertTrue("expected a BackupException but got $e", e is BackupException)
        assertEquals("files changed by a failed restore", beforeFiles, snap(d.filesDir))
        assertEquals("settings changed by a failed restore", beforePrefs, d.store.map)
        assertNoLeftovers(d)
        return e!!.message ?: ""
    }

    private fun assertNoLeftovers(d: Device) {
        val names = d.filesDir.list()!!.toList()
        assertFalse("staging folder left behind: $names", STAGING_DIR in names)
        assertFalse("journal left behind: $names", JOURNAL_FILE in names)
        assertTrue("old copies left behind: $names", names.none { it.contains(".old-") })
    }

    private fun communityOrder(dir: File): List<String> =
        File(dir, "community-themes").listFiles()!!
            .filter { File(it, "colors.toml").isFile }
            .sortedBy { File(it, "colors.toml").lastModified() }
            .map { File(it, "title.txt").readText() }

    // ------------------------------------------------------------ round trip

    @Test
    fun fullRoundTripReproducesTheOriginal() {
        val src = sourceDevice()
        val dst = otherDevice()
        val plan = restore(dst, makeBackup(src))

        assertEquals(expectedPrefs, dst.store.map)
        assertEquals(snap(src.filesDir), snap(dst.filesDir))
        assertNoLeftovers(dst)
        assertTrue("no warnings expected: ${plan.warnings}", plan.warnings.isEmpty())
        assertEquals(2, plan.wallpapers)
        assertEquals(2, plan.communityThemes)
    }

    @Test
    fun communityThemeOrderSurvivesBecauseFileTimesAreKept() {
        val src = sourceDevice()
        val dst = otherDevice()
        restore(dst, makeBackup(src))

        assertEquals(listOf("Alpha", "Beta"), communityOrder(src.filesDir))
        assertEquals(listOf("Alpha", "Beta"), communityOrder(dst.filesDir))
        val a = File(dst.filesDir, "community-themes/a_theme/colors.toml").lastModified()
        val b = File(dst.filesDir, "community-themes/b_theme/colors.toml").lastModified()
        assertTrue("times were not kept", abs(a - timeAlpha) < 3000 && abs(b - timeBeta) < 3000)
    }

    @Test
    fun valuesKeepTheirExactTypes() {
        val src = sourceDevice()
        val dst = otherDevice()
        restore(dst, makeBackup(src))
        assertTrue(dst.store.map["ui_scale"] is Float)
        assertTrue(dst.store.map["last_run"] is Long)
        assertTrue(dst.store.map["text_size"] is Int)
        assertTrue(dst.store.map["sudo_enabled"] is Boolean)
        assertEquals(setOf("a", "b"), dst.store.map["pinned_apps"])
    }

    @Test
    fun wallpaperSelectionAndWorkspaceLayoutsComeBackExactly() {
        val src = sourceDevice()
        val dst = otherDevice()
        restore(dst, makeBackup(src))
        assertEquals("w1", dst.store.map["wall_current_id"])
        assertEquals("w2", dst.store.map["theme_wall_alpha"])
        assertEquals("w1.jpg", dst.store.map["live_wallpaper_file"])
        assertEquals("terminal|player", dst.store.map["ws_layout_0"])
        assertEquals("monitor", dst.store.map["ws_layout_3"])
        assertEquals("workspaces,music,tray,clock", dst.store.map["bar_layout"])
        assertEquals("left", dst.store.map["bar_dock"])
        assertFalse(dst.store.map.containsKey("only_here"))
    }

    // ------------------------------------------------------------ theme

    private val names = listOf("Tokyo Night", "Catppuccin", "Gruvbox", "Nord", "Dracula", "Alpha", "Beta")

    @Test
    fun themeIsFoundByNameWhenItsPositionHasShifted() {
        // The backup says "Beta" was number 6, but here the marketplace themes are in another order.
        val shifted = listOf("Tokyo Night", "Catppuccin", "Gruvbox", "Nord", "Dracula", "Beta", "Alpha")
        assertEquals(5, resolveThemeIndex(shifted, 5, 6, "Beta").index)
        assertNull(resolveThemeIndex(shifted, 5, 6, "Beta").note)
    }

    @Test
    fun themeKeepsItsPositionWhenTheNameMatches() {
        assertEquals(6, resolveThemeIndex(names, 5, 6, "Beta").index)
    }

    @Test
    fun missingThemeFallsBackToDefaultAndSaysSo() {
        val r = resolveThemeIndex(names, 5, 6, "Gone")
        assertEquals(0, r.index)
        assertNotNull(r.note)
    }

    @Test
    fun oldBackupWithoutNameKeepsPositionAndWarnsOnlyWhenItCantBeTrusted() {
        assertEquals(2, resolveThemeIndex(names, 5, 2, null).index)
        assertNull(resolveThemeIndex(names, 5, 2, null).note)
        assertNotNull(resolveThemeIndex(names, 5, 6, null).note)
        val oneCommunity = names.take(6)
        assertNull(resolveThemeIndex(oneCommunity, 5, 5, null).note)
        val outOfRange = resolveThemeIndex(names, 5, 40, null)
        assertEquals(0, outOfRange.index)
        assertNotNull(outOfRange.note)
    }

    @Test
    fun planCarriesTheSelectedThemeName() {
        val src = sourceDevice()
        val plan = restore(otherDevice(), makeBackup(src))
        assertEquals("Beta", plan.theme?.name)
        assertEquals(7, plan.theme?.index)
    }

    @Test
    fun backupWithoutThemeFieldUsesTheSavedPosition() {
        val src = sourceDevice()
        val plan = restore(otherDevice(), makeBackup(src, theme = null))
        assertNull(plan.theme?.name)
        assertEquals(7, plan.theme?.index)
    }

    // ------------------------------------------------------------ references and duplicates

    @Test
    fun danglingReferencesAreDroppedAndReported() {
        val src = sourceDevice()
        File(src.filesDir, "wallpapers/w2.png").delete()
        src.store.map = src.store.map + mapOf(
            "wall_last_local_id" to "ghost",
            "logo_file" to "missing.png"
        ) - "logo_uri"
        val dst = otherDevice()
        val plan = restore(dst, makeBackup(src))

        val m = dst.store.map
        assertFalse(m.containsKey("theme_wall_alpha"))
        assertFalse(m.containsKey("wall_last_local_id"))
        assertFalse(m.containsKey("logo_file"))
        assertEquals("w1", m["wall_current_id"])
        assertEquals("w1.jpg", m["live_wallpaper_file"])
        assertTrue(plan.warnings.size >= 4)
        val index = JSONObject(File(dst.filesDir, "wallpapers/index.json").readText()).getJSONArray("wallpapers")
        assertEquals(1, index.length())
        assertEquals("w1", index.getJSONObject(0).getString("id"))
    }

    @Test
    fun duplicateWallpaperIdsAreKeptOnce() {
        val src = sourceDevice()
        file(src.filesDir, "wallpapers/index.json", indexJson("w1" to "w1.jpg", "w1" to "w2.png", "w2" to "w2.png"))
        val dst = otherDevice()
        val plan = restore(dst, makeBackup(src))
        val index = JSONObject(File(dst.filesDir, "wallpapers/index.json").readText()).getJSONArray("wallpapers")
        assertEquals(listOf("w1", "w2"), (0 until index.length()).map { index.getJSONObject(it).getString("id") })
        assertTrue(plan.warnings.any { it.contains("invalid or duplicated") })
    }

    @Test
    fun unreadableSettingFromANewerVersionIsSkippedNotFatal() {
        val src = sourceDevice()
        val prefs = encodePrefs(src.store.snapshot(), SKIP_PREFS)
        prefs.put("from_the_future", JSONObject().put("t", "zz").put("v", 1))
        val manifest = buildManifest("x", "1", "d", "s", 2, 2, true, BACKUP_DIRS.sumOf { listTree(File(src.filesDir, it)).size }, ThemeRef(7, "Beta"))
        val out = ByteArrayOutputStream()
        val roots = BACKUP_DIRS.map { it to File(src.filesDir, it) }
        writeBackupZip(out, manifest, prefs, roots)
        val dst = otherDevice()
        val plan = restore(dst, out.toByteArray())
        assertEquals(expectedPrefs, dst.store.map)
        assertTrue(plan.warnings.any { it.contains("from_the_future") })
    }

    @Test
    fun duplicateEntriesAreRejected() {
        val src = sourceDevice()
        val good = makeBackup(src)
        val manifest = JSONObject(String(good.let { peekText(it, "manifest.json") }.toByteArray())).toString().toByteArray()
        val bytes = zipOf(
            "manifest.json" to manifest,
            "preferences.json" to "{}".toByteArray(),
            "wallpapers/x.jpg" to "one".toByteArray(),
            "wallpapers\\x.jpg" to "two".toByteArray()
        )
        assertTrue(failure(otherDevice(), bytes).contains("twice"))
    }

    @Test
    fun unsafePathsAreRejectedAndNothingIsWrittenOutside() {
        val dst = otherDevice()
        val bytes = zipOf(
            "manifest.json" to "{}".toByteArray(),
            "wallpapers/../../evil.txt" to "boom".toByteArray()
        )
        assertTrue(failure(dst, bytes).contains("unsafe"))
        assertFalse(File(dst.filesDir, "evil.txt").exists())
        assertFalse(File(dst.filesDir.parentFile, "evil.txt").exists())
    }

    private fun peekText(zip: ByteArray, name: String): String {
        java.util.zip.ZipInputStream(ByteArrayInputStream(zip)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (e.name == name) return String(z.readBytes())
            }
        }
        error("no $name")
    }

    // ------------------------------------------------------------ invalid and damaged backups

    @Test
    fun missingManifestOrWrongFormatIsRejected() {
        val onlyPrefs = zipOf("preferences.json" to "{}".toByteArray())
        assertTrue(failure(otherDevice(), onlyPrefs).contains("not a Sorairo backup"))
        val wrong = zipOf("manifest.json" to """{"format":"something-else","version":1}""".toByteArray(), "preferences.json" to "{}".toByteArray())
        assertTrue(failure(otherDevice(), wrong).contains("not a Sorairo backup"))
    }

    @Test
    fun settingsMissingOrDamagedAreRejected() {
        val m = """{"format":"$BACKUP_FORMAT","version":1}""".toByteArray()
        assertTrue(failure(otherDevice(), zipOf("manifest.json" to m)).contains("no settings"))
        assertTrue(failure(otherDevice(), zipOf("manifest.json" to m, "preferences.json" to "{not json".toByteArray())).contains("damaged"))
    }

    @Test
    fun corruptedArchivesAreRejectedAndNothingChanges() {
        val garbage = ByteArray(5000) { (it * 31 + 7).toByte() }
        assertTrue(failure(otherDevice(), garbage).isNotEmpty())
        val good = makeBackup(sourceDevice())
        val truncated = good.copyOf(good.size * 6 / 10)
        assertTrue(failure(otherDevice(), truncated).isNotEmpty())
        val flipped = good.copyOf().also { for (i in 40 until 400) it[i] = (it[i].toInt() xor 0x5A).toByte() }
        assertTrue(failure(otherDevice(), flipped).isNotEmpty())
    }

    @Test
    fun aZipCutOffCleanlyIsStillRecognisedAsIncomplete() {
        val src = sourceDevice()
        val full = makeBackup(src)
        val manifest = peekText(full, "manifest.json").toByteArray()
        val prefs = peekText(full, "preferences.json").toByteArray()
        val cut = zipOf(
            "manifest.json" to manifest,
            "preferences.json" to prefs,
            "wallpapers/w1.jpg" to "jpg-bytes-1".toByteArray()
        )
        assertTrue(failure(otherDevice(), cut).contains("incomplete"))
    }

    @Test
    fun olderManifestWithoutFileCountIsCheckedAgainstItsOwnCounts() {
        val src = sourceDevice()
        val ok = makeBackup(src) { it.remove("files") }
        restore(otherDevice(), ok)
        val bad = makeBackup(src) { it.remove("files"); it.put("wallpapers", 5) }
        assertTrue(failure(otherDevice(), bad).contains("incomplete"))
    }

    @Test
    fun unsupportedVersionsAreRejectedWithAClearMessage() {
        val src = sourceDevice()
        assertTrue(failure(otherDevice(), makeBackup(src) { it.put("version", 99) }).contains("newer"))
        assertTrue(failure(otherDevice(), makeBackup(src) { it.put("version", 0) }).contains("unsupported"))
        assertTrue(failure(otherDevice(), makeBackup(src) { it.remove("version") }).contains("unsupported"))
    }

    // ------------------------------------------------------------ interruption and restart

    @Test
    fun failureWhileSavingSettingsRollsEverythingBack() {
        val src = sourceDevice()
        val dst = otherDevice()
        dst.store.failNext = true
        assertTrue(failure(dst, makeBackup(src)).contains("couldn't save settings"))
    }

    @Test
    fun restoreCutOffAfterTheFoldersSwappedIsRolledBackOnNextStart() {
        val src = sourceDevice()
        val dst = otherDevice()
        val filesBefore = snap(dst.filesDir)
        val prefsBefore = dst.store.map

        val e = runCatching { restore(dst, makeBackup(src), RestoreHooks(afterSwap = { throw Kill() })) }.exceptionOrNull()
        assertTrue(e is Kill)
        assertTrue("journal should exist after a kill", File(dst.filesDir, JOURNAL_FILE).isFile)

        val note = recoverInterruptedRestore(dst.filesDir, dst.store)
        assertNotNull(note)
        assertTrue(note!!.contains("rolled back"))
        assertEquals(filesBefore, snap(dst.filesDir))
        assertEquals(prefsBefore, dst.store.map)
        assertNoLeftovers(dst)
    }

    @Test
    fun restoreCutOffAfterSettingsWereSavedIsFinishedOnNextStart() {
        val src = sourceDevice()
        val dst = otherDevice()
        val e = runCatching { restore(dst, makeBackup(src), RestoreHooks(afterCommit = { throw Kill() })) }.exceptionOrNull()
        assertTrue(e is Kill)
        assertTrue(dst.filesDir.list()!!.any { it.contains(".old-") })

        val note = recoverInterruptedRestore(dst.filesDir, dst.store)
        assertTrue(note!!.contains("finished"))
        assertEquals(expectedPrefs, dst.store.map)
        assertEquals(snap(src.filesDir), snap(dst.filesDir))
        assertNoLeftovers(dst)
    }

    @Test
    fun restoredStateIsStableAcrossARestart() {
        val src = sourceDevice()
        val dst = otherDevice()
        restore(dst, makeBackup(src))

        // "Restart": settings come back from their saved JSON, and startup recovery has nothing to do.
        val saved = encodePrefs(dst.store.snapshot(), emptySet()).toString()
        val reopened = MapStore(decodePrefs(JSONObject(saved)).items.associate { it.key to it.value })
        assertNull(recoverInterruptedRestore(dst.filesDir, reopened))
        assertEquals(expectedPrefs, reopened.map)
        assertEquals(snap(src.filesDir), snap(dst.filesDir))
        assertEquals(listOf("Alpha", "Beta"), communityOrder(dst.filesDir))
    }

    @Test
    fun leftoverStagingFromACrashedRestoreIsCleanedOnStart() {
        val dst = otherDevice()
        file(dst.filesDir, "$STAGING_DIR/wallpapers/partial.jpg", "x")
        assertNull(recoverInterruptedRestore(dst.filesDir, dst.store))
        assertFalse(File(dst.filesDir, STAGING_DIR).exists())
    }

    // ------------------------------------------------------------ settings-only files and preview

    @Test
    fun typedSettingsRoundTripExactly() {
        val json = encodePrefs(sourcePrefs, SKIP_PREFS)
        val decoded = decodePrefs(JSONObject(json.toString()))
        assertTrue(decoded.skipped.isEmpty())
        assertEquals(expectedPrefs, decoded.items.associate { it.key to it.value })
    }

    @Test
    fun oldUntypedSettingsFileIsCoercedToTheRightTypes() {
        val values = JSONObject(
            """{"ui_scale":1,"text_size":14,"last_run":5,"half":0.5,"flag":true,"list":["a","b"],"name":"n","nested":{"x":1}}"""
        )
        val textSize: Int = 13
        val current: Map<String, Any> = mapOf("text_size" to textSize, "last_run" to 3L)
        val d = decodeLegacyConfig(values, current)
        val m = d.items.associate { it.key to it.value }
        assertEquals(1.0f, m["ui_scale"])
        assertEquals(14, m["text_size"])
        assertEquals(5L, m["last_run"])
        assertEquals(0.5f, m["half"])
        assertEquals(true, m["flag"])
        assertEquals(setOf("a", "b"), m["list"])
        assertEquals("n", m["name"])
        assertEquals(listOf("nested"), d.skipped)
    }

    @Test
    fun previewReadsTheManifestAndIgnoresGarbage() {
        val m = peekBackupManifest(ByteArrayInputStream(makeBackup(sourceDevice())))
        assertNotNull(m)
        assertEquals("Beta", m!!.getJSONObject("theme").getString("name"))
        assertNull(peekBackupManifest(ByteArrayInputStream(ByteArray(300) { 9 })))
    }

    @Test
    fun referenceCheckWorksForAnExistingLibrary() {
        val items = mutableListOf(
            PrefItem("wall_current_id", "s", "keep"),
            PrefItem("theme_wall_nord", "s", "gone"),
            PrefItem("logo_file", "s", "../escape.png"),
            PrefItem("theme", "i", 3)
        )
        val warnings = dropDanglingReferences(items, setOf("keep"), { true }, { true })
        assertEquals(listOf("wall_current_id", "theme"), items.map { it.key })
        assertEquals(2, warnings.size)
    }
}
