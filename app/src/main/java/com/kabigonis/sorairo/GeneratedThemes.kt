package com.kabigonis.sorairo

import android.content.Context
import com.kabigonis.sorairo.palette.PaletteMode
import java.io.File

/**
 * Themes made by Theme match, one folder each under filesDir/generated-themes:
 * colors.toml, title.txt, and wallpaper.txt (the library wallpaper it was made from).
 *
 * Deliberately not stored with the community themes: those are matched to the online catalog by
 * their position in the theme list, and a generated theme there would shift that. Generated themes
 * come after all community ones in the list.
 */
object GeneratedThemes {
    class Entry(val id: String, val palette: OmarchyThemes.Palette, val wallpaperId: String?)

    private val SAFE_ID = Regex("^[a-z0-9._-]{1,80}$")
    private val UNSAFE = Regex("[^a-z0-9._-]")

    private fun root(context: Context) = File(context.filesDir, "generated-themes")

    /**
     * The same wallpaper, mode and light/dark always give the same id, so applying again replaces rather than piles up.
     * The mode key is part of the id. The five old styles (pastel, muted, bright, colorful, material) have the same
     * keys as the engine modes of those names, so themes saved before the engine switch are replaced, not duplicated.
     */
    fun idFor(wallpaperId: String, modeKey: String, light: Boolean): String =
        ("match_" + wallpaperId.lowercase().replace(UNSAFE, "-").take(40) + "_" + modeKey +
            if (light) "_light" else "")

    fun idFor(wallpaperId: String, mode: PaletteMode, light: Boolean): String = idFor(wallpaperId, mode.key, light)

    /** The old generator's styles; kept while ThemeMatch.kt still exists. */
    fun idFor(wallpaperId: String, style: ThemeMatch.Style, light: Boolean): String = idFor(wallpaperId, style.key, light)

    /** Saves (or replaces) a theme. An existing theme keeps its place in the list. */
    fun save(context: Context, id: String, title: String, wallpaperId: String?, toml: String): Boolean {
        if (!SAFE_ID.matches(id)) return false
        return runCatching {
            val dir = File(root(context), id)
            dir.mkdirs()
            File(dir, "title.txt").writeText(title)
            val link = File(dir, "wallpaper.txt")
            if (wallpaperId.isNullOrBlank()) link.delete() else link.writeText(wallpaperId)
            val target = File(dir, "colors.toml")
            val keepTime = if (target.isFile) target.lastModified() else 0L
            val temp = File(dir, "colors.toml.tmp")
            temp.writeText(toml)
            if (target.exists()) target.delete()
            check(temp.renameTo(target)) { "can't save theme" }
            if (keepTime > 0L) target.setLastModified(keepTime)
            true
        }.getOrDefault(false)
    }

    /** Oldest first. A broken theme is skipped, never fatal. */
    fun loadAll(context: Context): List<Entry> =
        (root(context).listFiles() ?: emptyArray())
            .filter { File(it, "colors.toml").isFile }
            .sortedWith(compareBy<File>({ File(it, "colors.toml").lastModified() }, { it.name }))
            .mapNotNull { read(it) }

    fun count(context: Context): Int = loadAll(context).size

    fun remove(context: Context, id: String) {
        if (!SAFE_ID.matches(id)) return
        File(root(context), id).deleteRecursively()
    }

    private fun read(dir: File): Entry? = runCatching {
        val toml = File(dir, "colors.toml").readText()
        val title = File(dir, "title.txt").takeIf { it.isFile }?.readText()?.trim()
            ?.takeIf { it.isNotEmpty() } ?: OmarchyThemes.titleOf(dir.name)
        val p = OmarchyThemes.fromColorsToml(dir.name, toml) ?: return@runCatching null
        val wallpaperId = File(dir, "wallpaper.txt").takeIf { it.isFile }?.readText()?.trim()
            ?.takeIf { it.isNotEmpty() }
        Entry(
            dir.name,
            OmarchyThemes.Palette(p.id, title, p.bg, p.fg, p.dim, p.blue, p.green, p.accent, p.sel, p.isLight, p.ansiColors),
            wallpaperId
        )
    }.getOrNull()
}
