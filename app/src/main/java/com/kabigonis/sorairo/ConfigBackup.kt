package com.kabigonis.sorairo

import android.content.SharedPreferences
import android.net.Uri
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

// Full backup: one .zip with settings, wallpaper library, community themes and the fetch logo/GIF.
// Restore unpacks to a staging folder, validates, then swaps everything in at once. Any failure rolls back.

private const val BACKUP_FORMAT = "sorairo-backup"
private const val BACKUP_VERSION = 1
private const val MAX_BACKUP_BYTES = 3L * 1024 * 1024 * 1024
private const val MAX_BACKUP_ENTRIES = 20000
private const val MAX_LOGO_BYTES = 25L * 1024 * 1024

// Folders under filesDir that belong to the backup.
private val BACKUP_DIRS = listOf("wallpapers", "community-themes", "fetch-logo")

// Never exported: the old content link (the logo is stored as a file) and a transient picker flag.
private val SKIP_PREFS = setOf("logo_uri", "pending_logo_return_style")

// ---------------------------------------------------------------- fetch logo (copied into the app)

internal fun MainActivity.logoDir(): File = File(filesDir, "fetch-logo")

internal fun MainActivity.logoFile(): File? {
    val name = prefs.getString("logo_file", null) ?: return null
    if (name.contains('/') || name.contains("..")) return null
    return File(logoDir(), name).takeIf { it.isFile }
}

internal fun MainActivity.hasCustomLogo(): Boolean =
    logoFile() != null || prefs.getString("logo_uri", null) != null

/** Copies the picked image/GIF into filesDir/fetch-logo so backups can include it. Returns false if it couldn't. */
internal fun MainActivity.storeLogo(uri: Uri): Boolean {
    return try {
        val ext = when (contentResolver.getType(uri)?.substringAfter('/', "")) {
            "gif" -> "gif"
            "png" -> "png"
            "webp" -> "webp"
            else -> "jpg"
        }
        val dir = logoDir().apply { mkdirs() }
        val temp = File(dir, "logo.tmp")
        var total = 0L
        contentResolver.openInputStream(uri)?.use { input ->
            temp.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    check(total <= MAX_LOGO_BYTES) { "logo too big" }
                    out.write(buf, 0, n)
                }
            }
        } ?: error("can't open logo")
        check(total > 0) { "empty logo" }
        val name = "logo-${System.currentTimeMillis()}.$ext"
        check(temp.renameTo(File(dir, name))) { "can't save logo" }
        dir.listFiles()?.forEach { if (it.name != name) it.delete() }
        prefs.edit().putString("logo_file", name).remove("logo_uri").apply()
        true
    } catch (_: Exception) {
        File(logoDir(), "logo.tmp").delete()
        false
    }
}

/** Older installs only kept a link to the picked file. Copy it in once, if it's still readable. */
internal fun MainActivity.migrateLogoUri() {
    if (logoFile() != null) return
    val s = prefs.getString("logo_uri", null) ?: return
    storeLogo(Uri.parse(s))
}

// ---------------------------------------------------------------- preferences <-> typed JSON

private class PrefItem(val key: String, val type: String, val value: Any)

private fun encodePrefs(all: Map<String, *>, skip: Set<String>): JSONObject {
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

private fun decodePrefs(json: JSONObject): List<PrefItem> {
    val items = ArrayList<PrefItem>()
    for (key in json.keys()) {
        val e = json.getJSONObject(key)
        val t = e.getString("t")
        val v: Any = when (t) {
            "s" -> e.getString("v")
            "i" -> e.getInt("v")
            "l" -> e.getLong("v")
            "f" -> e.getDouble("v").toFloat()
            "b" -> e.getBoolean("v")
            "ss" -> {
                val a = e.getJSONArray("v")
                LinkedHashSet<String>().also { set -> for (i in 0 until a.length()) set.add(a.getString(i)) }
            }
            else -> throw IllegalArgumentException("unknown setting type '$t'")
        }
        items.add(PrefItem(key, t, v))
    }
    return items
}

@Suppress("UNCHECKED_CAST")
private fun applyPrefItems(ed: SharedPreferences.Editor, items: List<PrefItem>) {
    for (it in items) when (it.type) {
        "s" -> ed.putString(it.key, it.value as String)
        "i" -> ed.putInt(it.key, it.value as Int)
        "l" -> ed.putLong(it.key, it.value as Long)
        "f" -> ed.putFloat(it.key, it.value as Float)
        "b" -> ed.putBoolean(it.key, it.value as Boolean)
        "ss" -> ed.putStringSet(it.key, it.value as Set<String>)
    }
}

// ---------------------------------------------------------------- export

internal fun backupFileName(): String =
    "sorairo-backup-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) + ".zip"

private fun addTree(zip: ZipOutputStream, base: File, prefix: String) {
    if (!base.isDirectory) return
    base.walkTopDown().filter { it.isFile && !it.name.endsWith(".tmp") }.forEach { f ->
        zip.putNextEntry(ZipEntry(prefix + "/" + f.relativeTo(base).invariantSeparatorsPath))
        f.inputStream().use { it.copyTo(zip) }
        zip.closeEntry()
    }
}

internal fun MainActivity.exportBackup(uri: Uri) {
    Toast.makeText(this, "backing up…", Toast.LENGTH_SHORT).show()
    wallpaperExecutor.execute {
        val message = try {
            migrateLogoUri()
            val prefsJson = encodePrefs(prefs.all, SKIP_PREFS)
            val wallDir = wallpaperDir()
            val themeDir = File(filesDir, "community-themes")
            val wallCount = wallDir.listFiles()?.count { it.isFile && it.name != "index.json" && !it.name.endsWith(".tmp") } ?: 0
            val themeCount = themeDir.listFiles()?.count { it.isDirectory } ?: 0
            val hasLogo = logoFile() != null
            val dm = resources.displayMetrics
            val version = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (_: Exception) { null }
            val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
            val manifest = JSONObject()
                .put("format", BACKUP_FORMAT)
                .put("version", BACKUP_VERSION)
                .put("appId", packageName)
                .put("appVersion", version ?: "")
                .put("created", iso)
                .put("screen", "${dm.widthPixels}x${dm.heightPixels}@${dm.densityDpi}dpi")
                .put("wallpapers", wallCount)
                .put("communityThemes", themeCount)
                .put("fetchLogo", hasLogo)
            val out = contentResolver.openOutputStream(uri, "wt") ?: error("can't open destination")
            ZipOutputStream(BufferedOutputStream(out)).use { zip ->
                zip.setLevel(Deflater.BEST_SPEED)
                zip.putNextEntry(ZipEntry("manifest.json"))
                zip.write(manifest.toString(2).toByteArray())
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("preferences.json"))
                zip.write(prefsJson.toString(2).toByteArray())
                zip.closeEntry()
                addTree(zip, wallDir, "wallpapers")
                addTree(zip, themeDir, "community-themes")
                addTree(zip, logoDir(), "fetch-logo")
            }
            "backup saved · $wallCount wallpapers, $themeCount themes" + if (hasLogo) ", fetch logo" else ""
        } catch (e: Exception) {
            "couldn't back up: ${e.message ?: "unknown error"}"
        }
        handler.post { Toast.makeText(this, message, Toast.LENGTH_LONG).show() }
    }
}

// ---------------------------------------------------------------- restore

internal fun MainActivity.isZipUri(uri: Uri): Boolean = try {
    contentResolver.openInputStream(uri)?.use {
        val h = ByteArray(2)
        it.read(h) == 2 && h[0] == 'P'.code.toByte() && h[1] == 'K'.code.toByte()
    } ?: false
} catch (_: Exception) { false }

/** Restores a full backup. [onDone] runs on the main thread after a successful restore so the UI can rebuild. */
internal fun MainActivity.restoreBackupZip(uri: Uri, onDone: () -> Unit) {
    Toast.makeText(this, "restoring backup…", Toast.LENGTH_SHORT).show()
    wallpaperExecutor.execute {
        val error = try { applyBackupZip(uri); null } catch (e: Exception) { e.message ?: "unknown error" }
        handler.post {
            if (error == null) {
                wallpaperThumbCache.evictAll()
                screenWallpaperCache.evictAll()
                onDone()
                Toast.makeText(this, "Sorairo backup restored", Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this, "restore failed, nothing was changed: $error", Toast.LENGTH_LONG).show()
            }
        }
    }
}

private fun MainActivity.applyBackupZip(uri: Uri) {
    val staging = File(cacheDir, "restore-staging")
    staging.deleteRecursively()
    check(staging.mkdirs()) { "can't create temp folder" }
    val stamp = System.currentTimeMillis()
    try {
        // 1. unpack to staging (zip-slip safe, size capped)
        val stagingPath = staging.canonicalPath + File.separator
        var total = 0L
        var count = 0
        val input = contentResolver.openInputStream(uri) ?: error("can't open file")
        ZipInputStream(BufferedInputStream(input)).use { zin ->
            while (true) {
                val entry = zin.nextEntry ?: break
                if (entry.isDirectory) continue
                val name = entry.name.replace('\\', '/')
                check(++count <= MAX_BACKUP_ENTRIES) { "too many files in backup" }
                val parts = name.split('/')
                check(!name.startsWith("/") && parts.none { it == ".." || it.isEmpty() }) { "unsafe path in backup" }
                val allowed = name == "manifest.json" || name == "preferences.json" || parts[0] in BACKUP_DIRS
                if (!allowed) continue
                val target = File(staging, name)
                check(target.canonicalPath.startsWith(stagingPath)) { "unsafe path in backup" }
                target.parentFile?.mkdirs()
                target.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = zin.read(buf)
                        if (n < 0) break
                        total += n
                        check(total <= MAX_BACKUP_BYTES) { "backup is too large" }
                        out.write(buf, 0, n)
                    }
                }
            }
        }

        // 2. validate everything before touching the live data
        val manifestFile = File(staging, "manifest.json")
        check(manifestFile.isFile) { "not a Sorairo backup" }
        val manifest = JSONObject(manifestFile.readText())
        check(manifest.optString("format") == BACKUP_FORMAT) { "not a Sorairo backup" }
        val version = manifest.optInt("version", -1)
        check(version in 1..BACKUP_VERSION) { "made by a newer Sorairo, update the app first" }
        val prefsFile = File(staging, "preferences.json")
        check(prefsFile.isFile) { "backup has no settings" }
        val items = decodePrefs(JSONObject(prefsFile.readText())).filter { it.key !in SKIP_PREFS }.toMutableList()
        val logoItem = items.firstOrNull { it.key == "logo_file" }
        if (logoItem != null) {
            val n = logoItem.value as? String
            if (n == null || n.contains('/') || n.contains("..") || !File(staging, "fetch-logo/$n").isFile) items.remove(logoItem)
        }
        val indexFile = File(staging, "wallpapers/index.json")
        if (indexFile.isFile) {
            val arr = JSONObject(indexFile.readText()).getJSONArray("wallpapers")
            for (i in 0 until arr.length()) {
                val item = arr.getJSONObject(i)
                item.getString("id")
                val f = item.getString("file")
                check(!f.contains('/') && !f.contains("..")) { "bad wallpaper entry" }
            }
        }
        val before = decodePrefs(encodePrefs(prefs.all, emptySet()))

        // 3. swap folders and settings in; undo everything if any step fails
        data class Moved(val live: File, val old: File, val had: Boolean)
        val moved = ArrayList<Moved>()
        try {
            for (dirName in BACKUP_DIRS) {
                val live = File(filesDir, dirName)
                val fresh = File(staging, dirName).also { it.mkdirs() }
                val old = File(filesDir, "$dirName.old-$stamp")
                val had = live.exists()
                if (had) check(live.renameTo(old)) { "couldn't move current $dirName" }
                moved.add(Moved(live, old, had))
                check(fresh.renameTo(live)) { "couldn't put restored $dirName in place" }
            }
            val ed = prefs.edit().clear()
            applyPrefItems(ed, items)
            check(ed.commit()) { "couldn't save settings" }
        } catch (e: Exception) {
            for (m in moved.reversed()) {
                m.live.deleteRecursively()
                if (m.had) m.old.renameTo(m.live)
            }
            try {
                val ed = prefs.edit().clear()
                applyPrefItems(ed, before)
                ed.commit()
            } catch (_: Exception) {}
            throw e
        }
        moved.forEach { it.old.deleteRecursively() }
    } finally {
        staging.deleteRecursively()
    }
}
