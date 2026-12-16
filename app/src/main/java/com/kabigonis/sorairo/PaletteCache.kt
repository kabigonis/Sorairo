package com.kabigonis.sorairo

import android.content.Context
import java.io.File

/** What the cache knows about a theme: its palette text, or that it has none. */
internal sealed class CacheEntry {
    class Palette(val toml: String) : CacheEntry()

    /** Looked at the repo and found nothing usable (no colors.toml / alacritty.toml, or unusable, or too big). */
    object Unusable : CacheEntry()
}

internal class CacheHit(val entry: CacheEntry, val fresh: Boolean)

/**
 * Palettes of community themes that are NOT installed, fetched only to rank suggestions. One small file per theme in
 * [dir]: `<id>.toml` (the same text install would store) or `<id>.none` (nothing usable there). The file's modified time
 * is the fetch time. Lives in cacheDir, so it is not part of backups and Android may clear it. It is never executed:
 * the text is only parsed as colors.
 *
 * An entry older than [maxAgeMs] is "stale": still readable (so offline use and ranking keep working) but due for a refetch.
 */
internal class PaletteCache(
    private val dir: File,
    private val maxAgeMs: Long = DEFAULT_MAX_AGE_MS,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    companion object {
        const val DEFAULT_MAX_AGE_MS = 7L * 24L * 60L * 60L * 1000L

        /** Real colors.toml files are about 1 KB; anything past this is stored as unusable instead of filling the disk. */
        const val MAX_TOML_CHARS = 16 * 1024

        fun forContext(context: Context): PaletteCache = PaletteCache(File(context.cacheDir, "theme-palettes"))
    }

    private fun paletteFile(theme: CatalogTheme) = File(dir, theme.id + ".toml")
    private fun noneFile(theme: CatalogTheme) = File(dir, theme.id + ".none")

    /** The cached entry, fresh or stale, or null when there is none (or it can't be read). */
    fun lookup(theme: CatalogTheme): CacheHit? {
        return try {
            val p = paletteFile(theme)
            val n = noneFile(theme)
            when {
                p.isFile -> CacheHit(CacheEntry.Palette(p.readText()), isFresh(p))
                n.isFile -> CacheHit(CacheEntry.Unusable, isFresh(n))
                else -> null
            }
        } catch (e: Exception) {
            null
        }
    }

    /** The cached palette as a parsed theme (fresh or stale), or null when none is cached or it doesn't parse. */
    fun palette(theme: CatalogTheme): OmarchyThemes.Palette? {
        val hit = lookup(theme) ?: return null
        val entry = hit.entry as? CacheEntry.Palette ?: return null
        return OmarchyThemes.fromColorsToml(theme.id, entry.toml)
    }

    /** Stores the palette text. Too-big text is stored as unusable instead. Returns true when a palette was stored. */
    fun put(theme: CatalogTheme, toml: String): Boolean {
        if (toml.length > MAX_TOML_CHARS) {
            putUnusable(theme)
            return false
        }
        return write(paletteFile(theme), toml, noneFile(theme))
    }

    fun putUnusable(theme: CatalogTheme) {
        write(noneFile(theme), "", paletteFile(theme))
    }

    /** Removes the cached files of every theme that is not in [keep] (themes that left the catalog), and leftover temp files. */
    fun prune(keep: Collection<CatalogTheme>) {
        val names = HashSet<String>()
        for (t in keep) {
            names.add(t.id + ".toml")
            names.add(t.id + ".none")
        }
        val files = dir.listFiles() ?: return
        for (f in files) {
            if (f.name !in names) f.delete()
        }
    }

    fun clear() {
        dir.listFiles()?.forEach { it.delete() }
    }

    fun count(): Int = dir.listFiles()?.count { it.name.endsWith(".toml") || it.name.endsWith(".none") } ?: 0

    private fun isFresh(file: File): Boolean = clock() - file.lastModified() <= maxAgeMs

    /** Writes through a temp file so a crash never leaves a half-written entry; removes the other kind of entry. */
    private fun write(target: File, text: String, other: File): Boolean {
        return try {
            dir.mkdirs()
            val temp = File(dir, target.name + ".tmp")
            temp.writeText(text)
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.delete()
                return false
            }
            target.setLastModified(clock())
            other.delete()
            true
        } catch (e: Exception) {
            false
        }
    }
}
