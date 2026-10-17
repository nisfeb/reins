package io.nisfeb.reins

import io.nisfeb.reins.reins.ScheduleDraft
import io.nisfeb.reins.reins.requestTooLong
import io.nisfeb.reins.reins.utf8Bytes
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The form checks match the desk's byte limits, so it never sends what the desk refuses. */
class LengthLimitsTest {
    private val ok = ScheduleDraft(project = "p", host = "~nec", cwd = "/w/p", prompt = "go", offsetMinutes = 0)

    @Test
    fun lengthsAreUtf8Bytes() {
        assertEquals(3, utf8Bytes("abc"))
        assertEquals(3, utf8Bytes("€"))
    }

    @Test
    fun aSchedulePromptMayBeExactly32768Bytes() {
        assertNull(ok.copy(prompt = "a".repeat(32_768)).problem)
        assertEquals("The prompt is too long (32769 of 32768 bytes)", ok.copy(prompt = "a".repeat(32_769)).problem)
        // 10923 euro signs are 32769 bytes though only 10923 characters
        assertEquals("The prompt is too long (32769 of 32768 bytes)", ok.copy(prompt = "€".repeat(10_923)).problem)
    }

    @Test
    fun aScheduleNameMayBe200Bytes() {
        assertNull(ok.copy(name = "n".repeat(200)).problem)
        assertEquals("The name is too long (201 of 200 bytes)", ok.copy(name = "n".repeat(201)).problem)
        // a blank name saves as the project's, so the project is what counts
        assertEquals("The name is too long (300 of 200 bytes)", ok.copy(project = "p".repeat(300)).problem)
    }

    @Test
    fun scheduleOptsMayBe4096Bytes() {
        val long = ok.copy(name = "n", project = "p".repeat(4_200))
        assertEquals(true, long.problem?.startsWith("The session setup is too long ("), long.problem)
    }

    @Test
    fun aRequestFitsTheDesksLimits() {
        assertNull(requestTooLong("a".repeat(200), "t".repeat(32_768)))
        assertEquals("The app name is too long (201 of 200 bytes)", requestTooLong("a".repeat(201), "t"))
        assertEquals("The request is too long (32769 of 32768 bytes)", requestTooLong("app", "t".repeat(32_767) + "é"))
    }
}
