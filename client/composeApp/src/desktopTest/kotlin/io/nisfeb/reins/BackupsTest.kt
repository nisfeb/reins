package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.ui.BackupEntry
import io.nisfeb.reins.ui.BackupsScreen
import io.nisfeb.reins.ui.backupsView
import io.nisfeb.reins.ui.prunePlan
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class BackupsTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private fun raw(s: String) = SessionEvent.Output(OutputContent.Raw(s))
    private val seven = (1..7).map { BackupEntry("reins-bak-2026010$it-1200-t$it", "2026-01-0$it 12:00", 10L * it) }.reversed()

    @Test
    fun theSessionsOutputIsTheList() {
        assertTrue(backupsView(SessionUiState()).loading)
        val st = SessionUiState(status = "done", log = listOf(0L to raw(
            """{"backups":[{"name":"reins-bak-20261013-1402-pre-r2","date":"2026-10-13 14:02","sizeMb":799}]}""")))
        val v = backupsView(st)
        assertEquals(false, v.loading)
        assertEquals(listOf(BackupEntry("reins-bak-20261013-1402-pre-r2", "2026-10-13 14:02", 799)), v.backups)
        assertNull(v.error)
        val pruned = backupsView(SessionUiState(status = "done", log = listOf(0L to raw(
            """{"pruned":["reins-bak-20260101-1200-a"],"backups":[]}"""))))
        assertEquals(listOf("reins-bak-20260101-1200-a"), pruned.pruned)
        val failed = backupsView(SessionUiState(status = "failed", log = listOf(0L to SessionEvent.Status("failed", "backups list failed: Permission denied"))))
        assertEquals("backups list failed: Permission denied", failed.error)
    }

    @Test
    fun pruningKeepsTheNewestFive() {
        assertEquals(listOf("reins-bak-20260102-1200-t2", "reins-bak-20260101-1200-t1"), prunePlan(seven, 5))
        assertEquals(emptyList(), prunePlan(seven.take(4), 5))
    }

    @Test
    fun theScreenListsAndConfirmsWhatGoes() = runComposeUiTest {
        var pruned = 0
        setContent {
            BackupsScreen(backupsView(SessionUiState(status = "done", log = listOf(0L to raw(
                """{"backups":[""" + seven.joinToString(",") { """{"name":"${it.name}","date":"${it.date}","sizeMb":${it.sizeMb}}""" } + "]}")))),
                onRefresh = {}, onPrune = { pruned++ }, onBack = {})
        }
        onNodeWithText("2026-01-07 12:00", substring = true).assertExists()
        onNodeWithText("70 MB", substring = true).assertExists()
        onNodeWithText("Prune to newest 5").performClick()
        onNodeWithText("reins-bak-20260102-1200-t2\nreins-bak-20260101-1200-t1").assertExists()
        onNodeWithText("Delete 2").performClick()
        assertEquals(1, pruned)
    }
}
