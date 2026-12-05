package com.kabigonis.sorairo

import android.content.SharedPreferences
import android.net.Uri
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicBoolean

// Full backup: one .zip with settings, wallpaper library, community themes and the fetch logo/GIF.
// The format, validation and the all-or-nothing restore live in BackupCore.kt (plain Kotlin, unit tested).
// This file is the Android side: settings storage, the confirm dialog, and refreshing the UI afterwards.

private const val MAX_LOGO_BYTES = 25L * 1024 * 1024

// Only one backup or restore at a time.
private val backupBusy = AtomicBoolean(false)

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

// ---------------------------------------------------------------- settings storage

/** SharedPreferences as a [PrefsStore]: replaceAll clears and writes in one commit, so it is all or nothing. */
internal class AndroidPrefsStore(private val prefs: SharedPreferences) : PrefsStore {
    override fun snapshot(): Map<String, *> = prefs.all

    @Suppress("UNCHECKED_CAST")
    override fun replaceAll(items: List<PrefItem>): Boolean {
        val ed = prefs.edit().clear()
        for (it in items) when (it.type) {
            "s" -> ed.putString(it.key, it.value as String)
            "i" -> ed.putInt(it.key, it.value as Int)
            "l" -> ed.putLong(it.key, it.value as Long)
            "f" -> ed.putFloat(it.key, it.value as Float)
            "b" -> ed.putBoolean(it.key, it.value as Boolean)
            "ss" -> ed.putStringSet(it.key, it.value as Set<String>)
        }
        return ed.commit()
    }
}

/** Run at startup: finish or undo a restore that was cut off (app killed, battery died). */
internal fun MainActivity.recoverBackupState() {
    try {
        val note = recoverInterruptedRestore(filesDir, AndroidPrefsStore(prefs))
        if (note != null) {
            resetPrefCaches()
            handler.post { Toast.makeText(this, note, Toast.LENGTH_LONG).show() }
        }
    } catch (_: Exception) {
    }
}

// ---------------------------------------------------------------- export

internal fun backupFileName(): String =
    "sorairo-backup-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) + ".zip"

internal fun MainActivity.exportBackup(uri: Uri) {
    if (!backupBusy.compareAndSet(false, true)) {
        Toast.makeText(this, "another backup or restore is still running", Toast.LENGTH_SHORT).show()
        return
    }
    Toast.makeText(this, "backing up…", Toast.LENGTH_SHORT).show()
    // The theme is saved by name as well as position: its position depends on which community themes are installed.
    val themeRef = ThemeRef(prefs.getInt("theme", 0), pal.name)
    wallpaperExecutor.execute {
        val message = try {
            migrateLogoUri()
            val prefsJson = encodePrefs(prefs.all, SKIP_PREFS)
            val roots = BACKUP_DIRS.map { it to File(filesDir, it) }
            val wallDir = wallpaperDir()
            val themeDir = File(filesDir, "community-themes")
            val wallCount = wallDir.listFiles()?.count { it.isFile && it.name != "index.json" && !it.name.endsWith(".tmp") } ?: 0
            val themeCount = themeDir.listFiles()?.count { it.isDirectory } ?: 0
            val hasLogo = logoFile() != null
            val fileCount = roots.sumOf { listTree(it.second).size }
            val dm = resources.displayMetrics
            val version = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (_: Exception) { null }
            val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
            val manifest = buildManifest(
                packageName, version ?: "", iso, "${dm.widthPixels}x${dm.heightPixels}@${dm.densityDpi}dpi",
                wallCount, themeCount, hasLogo, fileCount, themeRef
            )
            val out = contentResolver.openOutputStream(uri, "wt") ?: error("can't open destination")
            writeBackupZip(out, manifest, prefsJson, roots)
            "backup saved · $wallCount wallpapers, $themeCount themes" + if (hasLogo) ", fetch logo" else ""
        } catch (e: Exception) {
            "couldn't back up: ${e.message ?: "unknown error"}"
        } finally {
            backupBusy.set(false)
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

/**
 * Shows what is in the backup and asks before replacing the current setup. A zip that can't be read at all is
 * refused here, before anything is asked or touched.
 */
internal fun MainActivity.confirmAndRestore(uri: Uri, onDone: () -> Unit) {
    val manifest = try {
        contentResolver.openInputStream(uri)?.use { peekBackupManifest(it) }
    } catch (_: Exception) { null }
    if (manifest == null || manifest.optString("format") != BACKUP_FORMAT) {
        Toast.makeText(this, "restore failed, nothing was changed: not a Sorairo backup", Toast.LENGTH_LONG).show()
        return
    }
    val version = manifest.optInt("version", -1)
    if (version > BACKUP_VERSION) {
        Toast.makeText(this, "restore failed, nothing was changed: made by a newer Sorairo, update the app first", Toast.LENGTH_LONG).show()
        return
    }
    val p = pal
    var dialog: AlertDialog? = null
    val root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(16), dp(18), dp(12))
        background = box(p.cBg or (0xFF shl 24), p.cBlue)
    }
    root.addView(txt(15f, p.cBlue, "~/config/restore"))
    val details = buildString {
        append("created ").append(manifest.optString("created", "unknown date").replace('T', ' ').removeSuffix("Z")).append('\n')
        manifest.optJSONObject("theme")?.optString("name")?.takeIf { it.isNotEmpty() }?.let { append("theme ").append(it).append('\n') }
        append(manifest.optInt("wallpapers", 0)).append(" wallpapers · ")
        append(manifest.optInt("communityThemes", 0)).append(" community themes")
        if (manifest.optBoolean("fetchLogo", false)) append(" · fetch logo")
    }
    root.addView(txt(11f, p.cFg, details).apply { setPadding(0, dp(8), 0, dp(6)) })
    root.addView(txt(10f, p.cDim,
        "This replaces your current settings, wallpapers and community themes. If anything goes wrong, your current setup is put back."))
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END
        setPadding(0, dp(12), 0, 0)
    }
    row.addView(txt(13f, p.cDim, "cancel").apply {
        setPadding(dp(10), dp(6), dp(14), dp(6))
        setOnClickListener { dialog?.dismiss() }
    })
    row.addView(txt(13f, p.cAccent, "restore ›").apply {
        setPadding(dp(10), dp(6), dp(4), dp(6))
        setOnClickListener {
            dialog?.dismiss()
            restoreBackupZip(uri, onDone)
        }
    })
    root.addView(row, LinearLayout.LayoutParams(-1, -2))
    dialog = AlertDialog.Builder(this).create().apply {
        setView(root)
        show()
        window?.setBackgroundDrawableResource(android.R.color.transparent)
        window?.setLayout(minOf(resources.displayMetrics.widthPixels - dp(40), dp(420)), -2)
    }
}

/** Restores a full backup. [onDone] runs on the main thread after a successful restore so the UI can rebuild. */
internal fun MainActivity.restoreBackupZip(uri: Uri, onDone: () -> Unit) {
    if (!backupBusy.compareAndSet(false, true)) {
        Toast.makeText(this, "another backup or restore is still running", Toast.LENGTH_SHORT).show()
        return
    }
    Toast.makeText(this, "restoring backup…", Toast.LENGTH_SHORT).show()
    wallpaperExecutor.execute {
        var plan: RestorePlan? = null
        val error = try {
            val input = contentResolver.openInputStream(uri) ?: throw BackupException("can't open file")
            plan = input.use { restoreBackup(it, filesDir, AndroidPrefsStore(prefs)) }
            null
        } catch (e: BackupException) {
            e.message ?: "unknown error"
        } catch (e: Exception) {
            e.message ?: "unknown error"
        }
        handler.post {
            backupBusy.set(false)
            val done = plan
            if (error == null && done != null) {
                afterRestore(done)
                onDone()
                val extra = done.warnings
                val text = if (extra.isEmpty()) "Sorairo backup restored"
                else "Sorairo backup restored. " + extra.take(3).joinToString("; ") + if (extra.size > 3) "; +${extra.size - 3} more" else ""
                Toast.makeText(this, text, Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this, "restore failed, nothing was changed: $error", Toast.LENGTH_LONG).show()
            }
        }
    }
}

/**
 * Settings and files are already in place. Everything the app kept in memory about the old setup (theme list,
 * scale, text size, wallpaper bitmaps) must go, and the selected theme is looked up by name in the freshly
 * rebuilt theme list: the saved position alone can point at a different community theme.
 */
private fun MainActivity.afterRestore(plan: RestorePlan) {
    resetPrefCaches()
    wallpaperThumbCache.evictAll()
    screenWallpaperCache.evictAll()
    val wanted = plan.theme ?: return
    val res = resolveThemeIndex(pals.map { it.name }, builtInCount, wanted.index, wanted.name)
    if (prefs.getInt("theme", 0) != res.index) prefs.edit().putInt("theme", res.index).commit()
    res.note?.let { Toast.makeText(this, it, Toast.LENGTH_LONG).show() }
}

// ---------------------------------------------------------------- settings-only file

private const val CONFIG_FORMAT = "sorairo-config"
private const val CONFIG_VERSION = 2

internal fun MainActivity.exportSettingsJson(uri: Uri) {
    try {
        val backup = JSONObject()
            .put("format", CONFIG_FORMAT)
            .put("version", CONFIG_VERSION)
            .put("preferences", encodePrefs(prefs.all, SKIP_PREFS))
            .put("theme", JSONObject().put("index", prefs.getInt("theme", 0)).put("name", pal.name))
        contentResolver.openOutputStream(uri, "wt")?.bufferedWriter()?.use {
            it.write(backup.toString(2))
        } ?: throw IllegalStateException("Unable to open destination")
        Toast.makeText(this, "Sorairo config exported", Toast.LENGTH_SHORT).show()
    } catch (_: Exception) {
        Toast.makeText(this, "couldn't export config", Toast.LENGTH_SHORT).show()
    }
}

/**
 * Settings-only import. Version 1 files (untyped numbers) are converted using the types of the current settings,
 * version 2 files are typed. Settings that point at a wallpaper or logo this device doesn't have are dropped.
 */
internal fun MainActivity.importSettingsJson(uri: Uri, onDone: () -> Unit) {
    try {
        val backup = contentResolver.openInputStream(uri)?.bufferedReader()?.use { JSONObject(it.readText()) }
            ?: throw IllegalArgumentException("Empty file")
        require(backup.optString("format") == CONFIG_FORMAT) { "Not a Sorairo config" }
        val version = backup.optInt("version", -1)
        require(version in 1..CONFIG_VERSION) { "Unsupported config version" }
        val values = backup.getJSONObject("preferences")
        val decoded = if (version == 1) decodeLegacyConfig(values, prefs.all) else decodePrefs(values)
        val items = decoded.items.filter { it.key !in SKIP_PREFS }.toMutableList()

        val ids = HashSet<String>()
        try {
            val arr = JSONObject(File(wallpaperDir(), "index.json").readText()).getJSONArray("wallpapers")
            for (i in 0 until arr.length()) ids.add(arr.getJSONObject(i).optString("id"))
        } catch (_: Exception) {
        }
        val warnings = dropDanglingReferences(
            items, ids,
            { File(wallpaperDir(), it).isFile },
            { File(logoDir(), it).isFile }
        )

        val store = AndroidPrefsStore(prefs)
        val before = decodePrefs(encodePrefs(prefs.all, emptySet())).items
        if (!store.replaceAll(items)) {
            store.replaceAll(before)
            throw IllegalStateException("couldn't save settings")
        }
        resetPrefCaches()
        backup.optJSONObject("theme")?.let { t ->
            val res = resolveThemeIndex(pals.map { it.name }, builtInCount, t.optInt("index", 0), t.optString("name").ifEmpty { null })
            if (prefs.getInt("theme", 0) != res.index) prefs.edit().putInt("theme", res.index).commit()
        }
        onDone()
        val skipped = decoded.skipped.size + warnings.size
        Toast.makeText(this, "Sorairo config imported" + if (skipped > 0) " ($skipped settings skipped)" else "", Toast.LENGTH_SHORT).show()
    } catch (_: Exception) {
        Toast.makeText(this, "invalid or unsupported Sorairo config", Toast.LENGTH_LONG).show()
    }
}
