package com.skypractice.overlay.player

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SongCatalogTest {
    @Test
    fun generatedCatalogContainsAllImportedSheets() {
        val catalog = File("src/main/assets/songs.json").readText()
        assertTrue(catalog.contains("StageGuard/SkyAutoPlayerScript"))
        assertTrue(Regex("\\\"id\\\":").findAll(catalog).count() == 178)
        assertTrue(Regex("\\\"events\\\":\\[\\[").containsMatchIn(catalog))
    }
}
