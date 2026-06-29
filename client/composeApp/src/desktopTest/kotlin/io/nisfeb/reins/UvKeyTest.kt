package io.nisfeb.reins

import io.nisfeb.reins.reins.UvKey
import org.junit.Test
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class UvKeyTest {

    // Canonical @uv under Hoon's `slaw %uv`: 0v + first group 1-5 base32 chars
    // (no leading zero unless the whole first group is "0") + zero-or-more 5-char groups.
    private val canonical = Regex("""0v(0|[1-9a-v][0-9a-v]{0,4})(\.[0-9a-v]{5})*""")

    @Test
    fun canonicalForm() {
        repeat(1000) {
            val k = UvKey.random()
            assertTrue(canonical.matches(k), "non-canonical uv key: $k")
        }
    }

    @Test
    fun distinct() {
        assertNotEquals(UvKey.random(), UvKey.random())
    }
}
