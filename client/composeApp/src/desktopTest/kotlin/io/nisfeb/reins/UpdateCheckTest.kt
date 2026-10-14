package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.AppRelease
import io.nisfeb.reins.reins.UpdateCheck
import io.nisfeb.reins.reins.parseRelease
import io.nisfeb.reins.reins.versionNewer
import io.nisfeb.reins.ui.DevicesScreen
import io.nisfeb.reins.urbit.MemoryPrefs
import io.nisfeb.reins.urbit.Prefs
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class UpdateCheckTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    @Test
    fun versionsCompareAsNumbers() {
        assertTrue(versionNewer("v0.2.10", "0.2.9"))
        assertTrue(versionNewer("v1.0.0", "0.9.99"))
        assertTrue(versionNewer("0.2.13.1", "0.2.13"))
        assertFalse(versionNewer("v0.2.13", "0.2.13"))
        assertFalse(versionNewer("v0.2.9", "0.2.10"))
        assertFalse(versionNewer("garbage", "0.2.13"))
        assertFalse(versionNewer("v0.3.0-rc1", "0.2.13"), "a pre-release is not offered")
    }

    @Test
    fun theReleaseJsonParses() {
        assertEquals(AppRelease("v0.2.14", "https://github.com/nisfeb/reins/releases/tag/v0.2.14"),
            parseRelease("""{"tag_name":"v0.2.14","html_url":"https://github.com/nisfeb/reins/releases/tag/v0.2.14","draft":false}"""))
        assertNull(parseRelease("""{"message":"Not Found"}"""))
        assertNull(parseRelease("not json"))
        // only a github.com link is ever opened
        assertNull(parseRelease("""{"tag_name":"v9.9.9","html_url":"https://evil.example/x"}"""))
    }

    @Test
    fun checkedAtMostOnceADayAndOnlyNewerIsOffered() = runTest {
        val prefs = MemoryPrefs()
        var now = 1_000_000_000_000L
        var fetches = 0
        var answer: AppRelease? = AppRelease("v0.2.14", "https://github.com/nisfeb/reins/releases/tag/v0.2.14")
        val check = UpdateCheck(prefs, current = "0.2.13", clock = { now }, fetch = { fetches++; answer })
        assertEquals("v0.2.14", check.newer()?.tag)
        assertEquals(1, fetches)
        // within the day: the remembered answer, no request
        now += 23 * 3_600_000L
        assertEquals("v0.2.14", check.newer()?.tag)
        assertEquals(1, fetches)
        // a day on: asked again; the same version is now what runs
        now += 2 * 3_600_000L
        answer = AppRelease("v0.2.13", "https://github.com/nisfeb/reins/releases/tag/v0.2.13")
        assertNull(check.newer())
        assertEquals(2, fetches)
        // a failed request (the repo is private) does nothing, quietly
        now += 25 * 3_600_000L
        answer = null
        assertNull(check.newer())
        // storage that throws is not the check's problem
        val broken = object : Prefs {
            override fun get(key: String): String? = error("disk")
            override fun put(key: String, value: String) = error("disk")
        }
        assertEquals("v0.2.14", UpdateCheck(broken, "0.2.13", { now }) {
            AppRelease("v0.2.14", "https://github.com/nisfeb/reins/releases/tag/v0.2.14")
        }.newer()?.tag)
    }

    @Test
    fun theSettingsMenuSaysSoQuietly() = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent {
            DevicesScreen(ourPatp = "~zod", devices = emptyList(), localAgents = null, onRefresh = {}, onBack = {}, onAddDevice = {},
                onSelectDevice = {}, onOpenTasks = {}, onNewSession = {}, onLogout = {},
                appUpdate = AppRelease("v0.2.14", "https://github.com/nisfeb/reins/releases/tag/v0.2.14"))
        }
        mainClock.advanceTimeByFrame()
        onNodeWithText("v0.2.14", substring = true).assertDoesNotExist() // nowhere but Settings
        onNodeWithContentDescription("Settings").performClick()
        repeat(30) { mainClock.advanceTimeByFrame() }
        onNodeWithText("Update available: v0.2.14").assertExists()
    }

    @Test
    fun aFailedRefetchKeepsWhatWasKnown() = runTest {
        val prefs = MemoryPrefs()
        var now = 1_000_000_000_000L
        var answer: AppRelease? = AppRelease("v0.2.14", "https://github.com/nisfeb/reins/releases/tag/v0.2.14")
        val check = UpdateCheck(prefs, current = "0.2.13", clock = { now }, fetch = { answer })
        assertEquals("v0.2.14", check.newer()?.tag)
        // a day on the request fails: the release known before still stands
        now += 25 * 3_600_000L
        answer = null
        assertEquals("v0.2.14", check.newer()?.tag)
        // and within the next day it is not asked again
        now += 3_600_000L
        answer = AppRelease("v0.2.15", "https://github.com/nisfeb/reins/releases/tag/v0.2.15")
        assertEquals("v0.2.14", check.newer()?.tag)
    }

    @Test
    fun cancellingTheCheckCancelsIt() = runTest {
        val check = UpdateCheck(MemoryPrefs(), "0.2.13", { 0L }) { throw kotlinx.coroutines.CancellationException("gone") }
        assertTrue(runCatching { check.newer() }.exceptionOrNull() is kotlinx.coroutines.CancellationException)
    }
}
