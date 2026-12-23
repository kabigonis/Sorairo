package com.kabigonis.sorairo

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

// The logic behind full backups, kept free of Android classes so it can be unit-tested on the JVM.
//
// Restore pipeline: unpack to a staging folder inside filesDir -> validate and repair references ->
// write a journal -> swap folders and settings in -> mark the journal committed -> delete the old copies.
// If anything fails the old folders and settings are put back. If the process dies half way, the journal
// lets the next start finish the job or roll it back (recoverInterruptedRestore).

internal const val BACKUP_FORMAT = "sorairo-backup"

/**
 * Container version. Version 1 files are always readable. Fields added later (manifest "theme" and
 * "files") are optional, so a new backup still restores on a build that doesn't know them; raise this
 * number only when an old build would restore a new file wrongly.
 */
internal const val BACKUP_VERSION = 1
internal const val MAX_BACKUP_BYTES = 3L * 1024 * 1024 * 1024
internal const val MAX_BACKUP_ENTRIES = 20000

/** Folders under filesDir that belong to the backup. */
internal val BACKUP_DIRS = listOf("wallpapers", "community-themes", "generated-themes", "fetch-logo")

/** Never exported: the old content link (the logo is stored as a file) and a transient picker flag. */
internal val SKIP_PREFS = setOf("logo_uri", "pending_logo_return_style")

internal const val STAGING_DIR = "restore-staging"
internal const val JOURNAL_FILE = "restore-journal.json"

/** Float settings whose old untyped .json export wrote them as plain numbers. */
private val LEGACY_FLOAT_KEYS = setOf("ui_scale")

/** A failure with a message that is fine to show to the person. */
internal class BackupException(message: String) : Exception(message)

// ---------------------------------------------------------------- settings <-> typed JSON

internal class PrefItem(val key: String, val type: String, val value: Any)

internal class DecodedPrefs(val items: List<PrefItem>, val skipped: List<String>)

/** Where settings live. The app wraps SharedPreferences; tests use a map. */
internal interface PrefsStore {
    fun snapshot(): Map<String, *>

    /** Replaces every setting at once. Returns false if it couldn't be saved. */
    fun replaceAll(items: List<PrefItem>): Boolean
}

internal fun encodePrefs(all: Map<String, *>, skip: Set<String>): JSONObject {
    val out = JSONObject()
    for ((key, value) in all) {
        if (key in skip) continue
        val e = when (value) {
            is String -> JSONObject().put("t", "s").put("v", value)
            is Int -> JSONObject().put("t", "i").put("v", value)
            is Long -> JSONObject().put("t", "l").put("v", value)
            is Float -> if (value.isFinite()) JSONObject().put("t", "f").put("v", value.toDouble()) else null
            is Boolean -> JSONObject().put("t", "b").put("v", value)
            is Set<*> -> JSONObject().put("t", "ss").put("v", JSONArray(value.filterIsInstance<String>()))
            else -> null
        }
        if (e != null) out.put(key, e)
    }
    return out
}

/** Reads typed settings. A setting that can't be read (for example a type from a newer build) is skipped and listed. */
internal fun decodePrefs(json: JSONObject): DecodedPrefs {
    val items = ArrayList<PrefItem>()
    val skipped = ArrayList<String>()
    for (key in json.keys()) {
        val item = try {
            val e = json.getJSONObject(key)
            val t = e.getString("t")
            val v: Any? = when (t) {
                "s" -> e.getString("v")
                "i" -> e.getInt("v")
                "l" -> e.getLong("v")
                "f" -> e.getDouble("v").toFloat()
                "b" -> e.getBoolean("v")
                "ss" -> {
                    val a = e.getJSONArray("v")
                    LinkedHashSet<String>().also { set -> for (i in 0 until a.length()) set.add(a.getString(i)) }
                }
                else -> null
            }
            if (v == null) null else PrefItem(key, t, v)
        } catch (_: Exception) {
            null
        }
        if (item != null) items.add(item) else skipped.add(key)
    }
    return DecodedPrefs(items, skipped)
}

/**
 * Reads the old untyped settings-only file (format "sorairo-config", version 1). JSON doesn't say whether
 * a number was an Int, Long or Float, so the type comes from the setting's current type, then from a short
 * list of known floats, then from the number itself. Without this a float such as ui_scale = 1.0 came back
 * as an Int and crashed the first time it was read.
 */
internal fun decodeLegacyConfig(values: JSONObject, current: Map<String, *>): DecodedPrefs {
    val items = ArrayList<PrefItem>()
    val skipped = ArrayList<String>()
    for (key in values.keys()) {
        val v = values.opt(key)
        val item: PrefItem? = when {
            v is JSONArray -> {
                val set = LinkedHashSet<String>()
                for (i in 0 until v.length()) v.optString(i, "").takeIf { it.isNotEmpty() }?.let { set.add(it) }
                PrefItem(key, "ss", set)
            }
            v is String -> PrefItem(key, "s", v)
            v is Boolean -> PrefItem(key, "b", v)
            v is Number -> {
                val have = current[key]
                when {
                    have is Float || (have == null && key in LEGACY_FLOAT_KEYS) -> PrefItem(key, "f", v.toFloat())
                    have is Long -> PrefItem(key, "l", v.toLong())
                    have is Int -> PrefItem(key, "i", v.toInt())
                    v is Double || v is Float || v is java.math.BigDecimal -> PrefItem(key, "f", v.toFloat())
                    v is Long && (v > Int.MAX_VALUE || v < Int.MIN_VALUE) -> PrefItem(key, "l", v)
                    else -> PrefItem(key, "i", v.toInt())
                }
            }
            else -> null
        }
        if (item != null) items.add(item) else skipped.add(key)
    }
    return DecodedPrefs(items, skipped)
}

// ---------------------------------------------------------------- theme reference

/** The selected theme as the backup remembers it: its position in the theme list and its name. */
internal class ThemeRef(val index: Int, val name: String?)

internal class ThemeResolution(val index: Int, val note: String?)

/**
 * The theme setting is a position in a list whose tail (community themes) depends on what is installed and
 * in which order, so a position alone can point at a different theme after a restore. When the backup knows
 * the theme's name, find it by name; otherwise keep the position and say if it can't be trusted.
 */
internal fun resolveThemeIndex(
    names: List<String>,
    builtInCount: Int,
    wantedIndex: Int,
    wantedName: String?
): ThemeResolution {
    if (names.isEmpty()) return ThemeResolution(0, null)
    if (wantedName != null) {
        if (names.getOrNull(wantedIndex) == wantedName) return ThemeResolution(wantedIndex, null)
        val found = names.indexOfLast { it == wantedName }
        if (found >= 0) return ThemeResolution(found, null)
        return ThemeResolution(0, "theme \"$wantedName\" isn't installed, using the default theme")
    }
    if (wantedIndex !in names.indices) return ThemeResolution(0, "saved theme number doesn't exist, using the default theme")
    val communityCount = names.size - builtInCount
    if (wantedIndex >= builtInCount && communityCount >= 2) {
        return ThemeResolution(wantedIndex, "this backup is from an older version that can't confirm which marketplace theme was selected, check the theme")
    }
    return ThemeResolution(wantedIndex, null)
}

// ---------------------------------------------------------------- write a backup

/** The files of one backup folder, in the order they are written; also used to count them for the manifest. */
internal fun listTree(base: File): List<File> =
    if (!base.isDirectory) emptyList()
    else base.walkTopDown().filter { it.isFile && !it.name.endsWith(".tmp") }.sortedBy { it.path }.toList()

internal fun buildManifest(
    appId: String,
    appVersion: String,
    created: String,
    screen: String,
    wallpapers: Int,
    communityThemes: Int,
    fetchLogo: Boolean,
    files: Int,
    theme: ThemeRef?
): JSONObject {
    val m = JSONObject()
        .put("format", BACKUP_FORMAT)
        .put("version", BACKUP_VERSION)
        .put("appId", appId)
        .put("appVersion", appVersion)
        .put("created", created)
        .put("screen", screen)
        .put("wallpapers", wallpapers)
        .put("communityThemes", communityThemes)
        .put("fetchLogo", fetchLogo)
        .put("files", files)
    if (theme != null) {
        val t = JSONObject().put("index", theme.index)
        theme.name?.let { t.put("name", it) }
        m.put("theme", t)
    }
    return m
}

/**
 * Writes the zip. File times are kept: community themes are listed oldest first by the time of their
 * colors.toml, so losing the times on restore would reorder the themes.
 */
internal fun writeBackupZip(out: OutputStream, manifest: JSONObject, prefs: JSONObject, roots: List<Pair<String, File>>) {
    ZipOutputStream(BufferedOutputStream(out)).use { zip ->
        zip.setLevel(Deflater.BEST_SPEED)
        zip.putNextEntry(ZipEntry("manifest.json"))
        zip.write(manifest.toString(2).toByteArray())
        zip.closeEntry()
        zip.putNextEntry(ZipEntry("preferences.json"))
        zip.write(prefs.toString(2).toByteArray())
        zip.closeEntry()
        for ((prefix, base) in roots) {
            for (f in listTree(base)) {
                val entry = ZipEntry(prefix + "/" + f.relativeTo(base).invariantSeparatorsPath)
                entry.time = f.lastModified()
                zip.putNextEntry(entry)
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }
}

// ---------------------------------------------------------------- read a backup

/** The manifest of a backup, read from the start of the zip without unpacking it. Null if it can't be read. */
internal fun peekBackupManifest(input: InputStream): JSONObject? = try {
    ZipInputStream(input).use { zin ->
        var found: JSONObject? = null
        var looked = 0
        while (found == null && looked++ < 50) {
            val entry = zin.nextEntry ?: break
            if (entry.name == "manifest.json") {
                val buf = ByteArrayOutputStream()
                val chunk = ByteArray(8192)
                while (true) {
                    val n = zin.read(chunk)
                    if (n < 0) break
                    buf.write(chunk, 0, n)
                    if (buf.size() > 256 * 1024) break
                }
                found = JSONObject(buf.toString("UTF-8"))
            }
        }
        found?.takeIf { it.optString("format") == BACKUP_FORMAT }
    }
} catch (_: Exception) {
    null
}

/** Unpacks into [staging]. Rejects unsafe paths, duplicates, oversize archives and damaged zips. */
internal fun unpackBackup(input: InputStream, staging: File) {
    val stagingPath = staging.canonicalPath + File.separator
    val seen = HashSet<String>()
    var total = 0L
    var count = 0
    try {
        ZipInputStream(input).use { zin ->
            while (true) {
                val entry = zin.nextEntry ?: break
                if (entry.isDirectory) continue
                val name = entry.name.replace('\\', '/')
                if (++count > MAX_BACKUP_ENTRIES) throw BackupException("too many files in backup")
                val parts = name.split('/')
                if (name.startsWith("/") || parts.any { it == ".." || it.isEmpty() }) throw BackupException("unsafe path in backup")
                if (!seen.add(name)) throw BackupException("the backup lists $name twice")
                val allowed = name == "manifest.json" || name == "preferences.json" || (parts.size > 1 && parts[0] in BACKUP_DIRS)
                if (!allowed) continue
                val target = File(staging, name)
                if (!target.canonicalPath.startsWith(stagingPath)) throw BackupException("unsafe path in backup")
                target.parentFile?.mkdirs()
                target.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = zin.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_BACKUP_BYTES) throw BackupException("backup is too large")
                        out.write(buf, 0, n)
                    }
                }
                if (entry.time > 0) target.setLastModified(entry.time)
            }
        }
    } catch (e: ZipException) {
        throw BackupException("the backup file is damaged")
    } catch (e: EOFException) {
        throw BackupException("the backup file is damaged or incomplete")
    }
}

internal class RestorePlan(
    val manifest: JSONObject,
    val items: List<PrefItem>,
    val warnings: List<String>,
    val theme: ThemeRef?,
    val wallpapers: Int,
    val communityThemes: Int,
    val hasLogo: Boolean
)

private fun safeName(n: String) = n.isNotEmpty() && !n.contains('/') && !n.contains('\\') && !n.contains("..")

/**
 * Drops settings that point at things that don't exist (a wallpaper that isn't in the library, a logo or
 * live-wallpaper file that is missing) so the restored setup never refers to nothing. Returns what it dropped.
 */
internal fun dropDanglingReferences(
    items: MutableList<PrefItem>,
    validWallpaperIds: Set<String>,
    wallpaperFileExists: (String) -> Boolean,
    logoFileExists: (String) -> Boolean
): List<String> {
    val warnings = ArrayList<String>()
    val it = items.iterator()
    while (it.hasNext()) {
        val item = it.next()
        val v = item.value as? String
        val bad = when {
            item.key == "logo_file" -> v == null || !safeName(v) || !logoFileExists(v)
            item.key == "live_wallpaper_file" -> v == null || !safeName(v) || !wallpaperFileExists(v)
            item.key == "wall_current_id" || item.key == "wall_last_local_id" || item.key.startsWith("theme_wall_") ->
                v == null || v !in validWallpaperIds
            else -> false
        }
        if (bad) {
            it.remove()
            warnings.add("dropped ${item.key}: the file it points to isn't in the backup")
        }
    }
    return warnings
}

/** Checks the unpacked backup and prepares what will be restored. Nothing live is touched. */
internal fun validateStaging(staging: File): RestorePlan {
    val warnings = ArrayList<String>()
    val manifestFile = File(staging, "manifest.json")
    if (!manifestFile.isFile) throw BackupException("not a Sorairo backup")
    val manifest = try { JSONObject(manifestFile.readText()) } catch (_: Exception) { throw BackupException("the backup's manifest is damaged") }
    if (manifest.optString("format") != BACKUP_FORMAT) throw BackupException("not a Sorairo backup")
    val version = manifest.optInt("version", -1)
    if (version < 1) throw BackupException("unsupported backup version")
    if (version > BACKUP_VERSION) throw BackupException("made by a newer Sorairo, update the app first")

    val prefsFile = File(staging, "preferences.json")
    if (!prefsFile.isFile) throw BackupException("backup has no settings")
    val decoded = try { decodePrefs(JSONObject(prefsFile.readText())) } catch (_: Exception) { throw BackupException("the backup's settings are damaged") }
    val items = decoded.items.filter { it.key !in SKIP_PREFS }.toMutableList()
    if (decoded.skipped.isNotEmpty()) {
        warnings.add("${decoded.skipped.size} setting(s) couldn't be read and were skipped: ${decoded.skipped.take(3).joinToString()}")
    }

    // Completeness: a zip that was cut off cleanly still unpacks, so compare with what the manifest promised.
    val wallDir = File(staging, "wallpapers")
    val wallFiles = wallDir.listFiles()?.count { it.isFile && it.name != "index.json" && !it.name.endsWith(".tmp") } ?: 0
    val themeDirs = File(staging, "community-themes").listFiles()?.count { it.isDirectory } ?: 0
    val stagedFiles = BACKUP_DIRS.sumOf { listTree(File(staging, it)).size }
    val promisedFiles = manifest.optInt("files", -1)
    if (promisedFiles >= 0) {
        if (stagedFiles != promisedFiles) throw BackupException("the backup is incomplete (expected $promisedFiles files, found $stagedFiles)")
    } else {
        val w = manifest.optInt("wallpapers", -1)
        val t = manifest.optInt("communityThemes", -1)
        if (w >= 0 && w != wallFiles) throw BackupException("the backup is incomplete (expected $w wallpapers, found $wallFiles)")
        if (t >= 0 && t != themeDirs) throw BackupException("the backup is incomplete (expected $t themes, found $themeDirs)")
    }

    // Wallpaper library: keep each id once and only entries whose file is present.
    val validIds = LinkedHashSet<String>()
    val indexFile = File(wallDir, "index.json")
    if (indexFile.isFile) {
        val root = try { JSONObject(indexFile.readText()) } catch (_: Exception) { throw BackupException("the wallpaper library in this backup is damaged") }
        val arr = root.optJSONArray("wallpapers") ?: JSONArray()
        val kept = JSONArray()
        var dropped = 0
        for (i in 0 until arr.length()) {
            val entry = try { arr.getJSONObject(i) } catch (_: Exception) { dropped++; continue }
            val id = entry.optString("id")
            val file = entry.optString("file")
            if (id.isEmpty() || !safeName(file) || !File(wallDir, file).isFile || !validIds.add(id)) {
                dropped++
                continue
            }
            kept.put(entry)
        }
        if (dropped > 0) {
            warnings.add("$dropped wallpaper library entr${if (dropped == 1) "y was" else "ies were"} invalid or duplicated and left out")
            indexFile.writeText(JSONObject().put("wallpapers", kept).toString(2))
        }
    }
    warnings += dropDanglingReferences(
        items,
        validIds,
        wallpaperFileExists = { File(wallDir, it).isFile },
        logoFileExists = { File(staging, "fetch-logo/$it").isFile }
    )

    val themeJson = manifest.optJSONObject("theme")
    val savedIndex = (items.firstOrNull { it.key == "theme" }?.value as? Int) ?: 0
    val theme = if (themeJson != null) {
        ThemeRef(themeJson.optInt("index", savedIndex), themeJson.optString("name").takeIf { it.isNotBlank() })
    } else {
        ThemeRef(savedIndex, null)
    }
    return RestorePlan(manifest, items, warnings, theme, validIds.size, themeDirs, items.any { it.key == "logo_file" })
}

// ---------------------------------------------------------------- swap in, roll back, recover

/** Test hooks that run at the two risky moments. Production code leaves them empty. */
internal class RestoreHooks(val afterSwap: () -> Unit = {}, val afterCommit: () -> Unit = {})

private fun writeJournal(filesDir: File, stamp: Long, phase: String, dirs: List<Pair<String, Boolean>>, before: JSONObject) {
    val dirArray = JSONArray()
    dirs.forEach { (name, had) -> dirArray.put(JSONObject().put("name", name).put("had", had)) }
    val json = JSONObject().put("stamp", stamp).put("phase", phase).put("dirs", dirArray).put("before", before)
    val temp = File(filesDir, "$JOURNAL_FILE.tmp")
    temp.writeText(json.toString())
    if (!temp.renameTo(File(filesDir, JOURNAL_FILE))) throw BackupException("couldn't write the restore journal")
}

private fun undoSwap(filesDir: File, stamp: Long, dirs: List<Pair<String, Boolean>>) {
    for ((name, had) in dirs) {
        val live = File(filesDir, name)
        val old = File(filesDir, "$name.old-$stamp")
        if (old.exists()) {
            live.deleteRecursively()
            old.renameTo(live)
        } else if (!had) {
            live.deleteRecursively()
        }
    }
}

private fun swapIn(filesDir: File, staging: File, plan: RestorePlan, store: PrefsStore, stamp: Long, hooks: RestoreHooks) {
    val journal = File(filesDir, JOURNAL_FILE)
    val beforeJson = encodePrefs(store.snapshot(), emptySet())
    val before = decodePrefs(beforeJson).items
    val dirs = BACKUP_DIRS.map { it to File(filesDir, it).exists() }
    writeJournal(filesDir, stamp, "swapping", dirs, beforeJson)
    try {
        for ((name, had) in dirs) {
            val live = File(filesDir, name)
            val fresh = File(staging, name).also { it.mkdirs() }
            if (had && !live.renameTo(File(filesDir, "$name.old-$stamp"))) throw BackupException("couldn't move the current $name")
            if (!fresh.renameTo(live)) throw BackupException("couldn't put the restored $name in place")
        }
        hooks.afterSwap()
        if (!store.replaceAll(plan.items)) throw BackupException("couldn't save settings")
    } catch (e: Exception) {
        undoSwap(filesDir, stamp, dirs)
        try { store.replaceAll(before) } catch (_: Exception) {}
        journal.delete()
        throw e
    }
    writeJournal(filesDir, stamp, "committed", dirs, beforeJson)
    hooks.afterCommit()
    dirs.forEach { (name, _) -> File(filesDir, "$name.old-$stamp").deleteRecursively() }
    journal.delete()
}

/**
 * The whole restore: unpack, validate, swap. The live folders and settings stay as they were unless every
 * step works. Returns what was restored, with any warnings, for the caller to show and to finish applying.
 */
internal fun restoreBackup(
    input: InputStream,
    filesDir: File,
    store: PrefsStore,
    stamp: Long = System.currentTimeMillis(),
    hooks: RestoreHooks = RestoreHooks()
): RestorePlan {
    val staging = File(filesDir, STAGING_DIR)
    staging.deleteRecursively()
    if (!staging.mkdirs()) throw BackupException("can't create a temporary folder")
    try {
        unpackBackup(input, staging)
        val plan = validateStaging(staging)
        swapIn(filesDir, staging, plan, store, stamp, hooks)
        return plan
    } finally {
        staging.deleteRecursively()
    }
}

/**
 * Run once at start. If a restore was cut off (the app was killed, the battery died), put things back the
 * way they were, or, if the settings had already been saved, finish cleaning up. Returns a note or null.
 */
internal fun recoverInterruptedRestore(filesDir: File, store: PrefsStore): String? {
    File(filesDir, STAGING_DIR).deleteRecursively()
    val journal = File(filesDir, JOURNAL_FILE)
    if (!journal.isFile) return null
    val parsed = try { JSONObject(journal.readText()) } catch (_: Exception) { null }
    if (parsed == null) {
        journal.delete()
        return null
    }
    val stamp = parsed.optLong("stamp", 0L)
    val dirArray = parsed.optJSONArray("dirs") ?: JSONArray()
    val dirs = (0 until dirArray.length()).map { i ->
        val d = dirArray.getJSONObject(i)
        d.getString("name") to d.optBoolean("had", false)
    }.filter { (name, _) -> name in BACKUP_DIRS }
    val note: String
    if (parsed.optString("phase") == "committed") {
        dirs.forEach { (name, _) -> File(filesDir, "$name.old-$stamp").deleteRecursively() }
        note = "an interrupted restore was finished"
    } else {
        undoSwap(filesDir, stamp, dirs)
        parsed.optJSONObject("before")?.let { store.replaceAll(decodePrefs(it).items) }
        note = "an interrupted restore was rolled back"
    }
    journal.delete()
    return note
}
