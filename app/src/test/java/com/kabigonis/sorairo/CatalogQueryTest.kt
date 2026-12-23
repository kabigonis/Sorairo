package com.kabigonis.sorairo

import org.junit.Assert.assertEquals
import org.junit.Test

class CatalogQueryTest {
    private val themes = listOf(
        CatalogTheme("Alpha", "o", "a", "", slug = "a", mode = "dark", stars = 1, addedAt = "2026-12-20"),
        CatalogTheme("Beta", "o", "b", "", slug = "b", mode = "light", stars = 9, addedAt = "2020-01-01")
    )

    private fun names(f: CatalogFilter) =
        queryCatalog(themes, f, emptySet(), emptyList(), "2026-12-23").map { it.title }

    @Test
    fun filtersAndSorts() {
        assertEquals(listOf("Beta", "Alpha"), names(CatalogFilter()))
        assertEquals(listOf("Alpha"), names(CatalogFilter(mode = "dark")))
        assertEquals(listOf("Alpha"), names(CatalogFilter(onlyNew = true)))
        assertEquals(listOf("Beta"), names(CatalogFilter(query = "bet")))
    }

    @Test
    fun collectionsFollowTheirSeason() {
        val json = """{"collections":[{"slug":"winter","themes":["a"],"from":"12-01","until":"01-05"}]}"""
        assertEquals(1, parseCollections(json, "2026-12-23").size)
        assertEquals(0, parseCollections(json, "2026-07-01").size)
    }
}
