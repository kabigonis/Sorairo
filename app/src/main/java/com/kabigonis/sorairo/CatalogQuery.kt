package com.kabigonis.sorairo

import org.json.JSONObject

// Filtering, sorting and collections, translated to Kotlin and simplified from ThemeCatalog.js in
// Omarchy Theme Marketplace by tahayvr, Apache License 2.0. See THIRD_PARTY.md.

private const val NEW_WINDOW_DAYS = 7L

enum class CatalogSort(val label: String) { STARS("Most starred"), NEWEST("Newest"), NAME("Name") }

data class CatalogFilter(
    val query: String = "",
    val mode: String = "",
    val collection: String = "",
    val featured: Boolean = false,
    val onlyNew: Boolean = false,
    val installed: Boolean = false,
    val video: Boolean = false,
    val sort: CatalogSort = CatalogSort.STARS
)

class ThemeCollection(val slug: String, val title: String, val themes: Set<String>)

internal fun isNewTheme(t: CatalogTheme, today: String): Boolean =
    t.addedAt.isNotEmpty() &&
        t.addedAt >= java.time.LocalDate.parse(today).minusDays(NEW_WINDOW_DAYS).toString()

internal fun queryCatalog(
    themes: List<CatalogTheme>,
    f: CatalogFilter,
    installedIds: Set<String>,
    collections: List<ThemeCollection>,
    today: String
): List<CatalogTheme> {
    val words = f.query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val members = collections.firstOrNull { it.slug == f.collection }?.themes
    val matches = themes.filter { t ->
        (f.mode.isEmpty() || t.mode == f.mode) &&
            (!f.featured || t.featured) &&
            (!f.onlyNew || isNewTheme(t, today)) &&
            (!f.installed || t.id in installedIds) &&
            (!f.video || t.hasVideo) &&
            (members == null || t.slug in members) &&
            (words.isEmpty() || (listOf(t.title, t.label, t.author, t.description, t.hue) + t.tags + t.palette)
                .joinToString(" ").lowercase().let { text -> words.all { it in text } })
    }
    val byName = compareBy<CatalogTheme> { it.title.lowercase() }
    return matches.sortedWith(
        when (f.sort) {
            CatalogSort.STARS -> compareByDescending<CatalogTheme> { it.stars }.then(byName)
            CatalogSort.NEWEST -> compareByDescending<CatalogTheme> { it.addedAt }.then(byName)
            CatalogSort.NAME -> byName
        }
    )
}

/** Collections in season on [today] (yyyy-MM-dd). "featured" already has its own filter. */
internal fun parseCollections(json: String, today: String): List<ThemeCollection> {
    val list = runCatching { JSONObject(json).getJSONArray("collections") }.getOrNull() ?: return emptyList()
    val day = Regex("\\d\\d-\\d\\d")
    val now = today.substring(5)
    return (0 until list.length()).mapNotNull { i ->
        val c = list.optJSONObject(i) ?: return@mapNotNull null
        val slug = c.optString("slug")
        val names = c.optJSONArray("themes") ?: return@mapNotNull null
        if (slug.isEmpty() || slug == "featured" || names.length() == 0) return@mapNotNull null
        val from = c.optString("from")
        val until = c.optString("until")
        if (day.matches(from) && day.matches(until)) {
            val inSeason = if (from <= until) now in from..until else now >= from || now <= until
            if (!inSeason) return@mapNotNull null
        }
        ThemeCollection(slug, c.optString("title").ifEmpty { slug }, (0 until names.length()).map { names.optString(it) }.toSet())
    }
}
