package com.kabigonis.sorairo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeCatalogTest {
    @Test
    fun parsesGoodEntriesAndSkipsBadOnes() {
        val list = CommunityThemes.parseCatalog(
            """{"themes":[
              {"slug":"a","name":"A","repo":"https://github.com/o/a","commit":"abc"},
              {"slug":"bad","repo":"not a url"},
              7,
              {"slug":"b","repo":"https://github.com/o/b.git","thumb":"https://example.com/x.webp"}
            ]}"""
        )
        assertEquals(listOf("A", "b"), list.map { it.title })
        assertEquals("https://cdn.themes.omarchy.org/v1/previews/a/abc/480.webp", list[0].imageUrl)
        assertEquals("", list[1].imageUrl)
    }

    @Test
    fun junkGivesAnEmptyList() {
        assertTrue(CommunityThemes.parseCatalog("<html></html>").isEmpty())
    }
}
