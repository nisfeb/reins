package io.nisfeb.reins

import io.nisfeb.reins.urbit.FilePrefs
import org.junit.Test
import java.nio.file.Files
import kotlin.test.assertEquals

class PrefsTest {
    @Test
    fun filePrefsReplaceTheFileWhole() {
        val dir = Files.createTempDirectory("reins-prefs").toFile()
        val prefs = FilePrefs(dir)
        prefs.put("k", "one")
        // a rename replaces even a read-only file; an in-place write cannot
        java.io.File(dir, "prefs.properties").setWritable(false)
        prefs.put("k", "two")
        assertEquals("two", FilePrefs(dir).get("k"))
        assertEquals(listOf("prefs.properties"), dir.list()!!.toList())
    }
}
