package io.nisfeb.reins

import io.nisfeb.reins.reins.HarnessVersion
import io.nisfeb.reins.ui.aboutInfo
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AboutTest {
    private fun rowsOf(pairs: List<Pair<String, String>>) = pairs.toMap()

    @Test
    fun showsVersionProtocolPlatformShipAndHarness() {
        val rows = rowsOf(
            aboutInfo(
                version = "0.2.32", protocol = 11, platform = "desktop Linux",
                ourPatp = "~zod", shipProtocol = 9,
                selfHarness = HarnessVersion("0.2.0", "abc1234def", 11),
            ),
        )
        assertEquals("0.2.32", rows["Version"])
        assertEquals("11", rows["Protocol"])
        assertEquals("desktop Linux", rows["Platform"])
        assertEquals("~zod", rows["Ship"])
        assertEquals("9", rows["Ship protocol"])
        // harness: version plus a short (7-char) sha
        assertEquals("0.2.0 (abc1234)", rows["Harness"])
    }

    @Test
    fun omitsHarnessRowWhenNull() {
        val pairs = aboutInfo(
            version = "0.2.32", protocol = 11, platform = "desktop Linux",
            ourPatp = "~zod", shipProtocol = 9, selfHarness = null,
        )
        val rows = rowsOf(pairs)
        assertNull(rows["Harness"])
        assertTrue(pairs.none { it.first == "Harness" }, pairs.toString())
        // the other rows are still present
        assertEquals("0.2.32", rows["Version"])
        assertEquals("~zod", rows["Ship"])
    }

    @Test
    fun unknownShipProtocolAndBlankPlatform() {
        val pairs = aboutInfo(
            version = "0.2.32", protocol = 11, platform = "",
            ourPatp = "~zod", shipProtocol = null, selfHarness = null,
        )
        val rows = rowsOf(pairs)
        assertEquals("unknown", rows["Ship protocol"])
        // a blank platform contributes no row
        assertTrue(pairs.none { it.first == "Platform" }, pairs.toString())
    }
}
