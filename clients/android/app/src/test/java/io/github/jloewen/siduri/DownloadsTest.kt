package io.github.jloewen.siduri

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadsTest {
    @Test
    fun onlyTheApi() {
        assertTrue(Downloads.isAllowed("/api/recipes/1/export?format=beerxml"))
        for (path in listOf("https://example.com/api/x", "//example.com/api/x", "@example.com/api/", "/settings", "/api/../x", ".example.com/api/")) {
            assertFalse(path, Downloads.isAllowed(path))
        }
    }

    @Test
    fun namesOfFiles() {
        assertEquals("Pale Ale.xml", Downloads.fileName("""attachment; filename="Pale Ale.xml"""", "x"))
        assertEquals("Kölsch + Alt.xml", Downloads.fileName("""attachment; filename="K_lsch.xml"; filename*=UTF-8''K%C3%B6lsch%20+%20Alt.xml""", "x"))
        assertEquals("backup.json", Downloads.fileName(null, "backup.json"))
        assertEquals("_etc_passwd", Downloads.fileName("""attachment; filename="../etc/passwd"""", "x"))
    }
}
