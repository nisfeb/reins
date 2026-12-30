package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import io.nisfeb.reins.reins.AccountRank
import io.nisfeb.reins.reins.Cadence
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.MachineRank
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.ProjectChoice
import io.nisfeb.reins.reins.RunOutcome
import io.nisfeb.reins.reins.ScheduleDraft
import io.nisfeb.reins.reins.ScheduleLast
import io.nisfeb.reins.reins.ScheduleRun
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.StartInfo
import io.nisfeb.reins.reins.cadenceJson
import io.nisfeb.reins.reins.cadenceLabel
import io.nisfeb.reins.reins.cadenceOk
import io.nisfeb.reins.reins.draftOf
import io.nisfeb.reins.reins.localOffsetMinutes
import io.nisfeb.reins.reins.offsetLabel
import io.nisfeb.reins.reins.parseSchedules
import io.nisfeb.reins.reins.scheduleQuiet
import io.nisfeb.reins.reins.scheduleToggle
import io.nisfeb.reins.ui.SchedulesScreen
import io.nisfeb.reins.ui.dayTime
import io.nisfeb.reins.ui.dayWord
import io.nisfeb.reins.ui.lastWords
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

/** Scheduled runs on the client: the wire, the labels, the form's state, and the screen. */
@OptIn(ExperimentalTestApi::class)
class SchedulesTest {
    private val wire = """
        [{"id":"0v7","name":"feeds","enabled":true,
          "target":{"host":"~nec","agent":"claude-code","cwd":"/w/p","opts":"{\"project\":\"p\",\"account\":\"claude2\",\"model\":\"opus\",\"permissionMode\":\"plan\"}","prompt":"check the feeds"},
          "cadence":{"kind":"weekly","day":1,"hour":9,"minute":30},"tz":{"offset":-240},
          "next":1792500000,"last":{"at":1792000000,"sid":{"controller":"~zod","key":"0v1"},"result":"started"}},
         {"id":"0v8","name":"bad","enabled":true,"target":{"host":"~nec"},"cadence":{"kind":"cron"},"tz":{"offset":0},"next":1}]
    """

    @Test
    fun theListParsesAndDropsAMalformedRow() {
        val s = parseSchedules(Json.parseToJsonElement(wire))
        assertEquals(1, s.size)
        val f = s.single()
        assertEquals(Cadence.Weekly(1, 9, 30), f.cadence)
        assertEquals(-240, f.offsetMinutes)
        assertEquals(ScheduleLast(1792000000, Sid("~zod", "0v1"), "started"), f.last)
        assertEquals("check the feeds", f.target.prompt)
    }

    @Test
    fun aWeeklyRowWithADayOffTheWeekIsDropped() {
        val bad = wire.replace("\"day\":1", "\"day\":9")
        assertEquals(0, parseSchedules(Json.parseToJsonElement(bad)).size)
        assertEquals("Every day 9 at 09:30", cadenceLabel(Cadence.Weekly(9, 9, 30)))
    }

    @Test
    fun labels() {
        assertEquals("Every day at 09:05", cadenceLabel(Cadence.Daily(9, 5)))
        assertEquals("Every hour at :30", cadenceLabel(Cadence.Hourly(30)))
        assertEquals("Every 6 hours", cadenceLabel(Cadence.Every(6)))
        assertEquals("Every hour", cadenceLabel(Cadence.Every(1)))
        assertEquals("Every Monday at 09:30", cadenceLabel(Cadence.Weekly(1, 9, 30)))
        assertEquals("UTC-4", offsetLabel(-240))
        assertEquals("UTC+5:30", offsetLabel(330))
        assertEquals("UTC", offsetLabel(0))
    }

    @Test
    fun rangesMatchTheDesk() {
        assertTrue(cadenceOk(Cadence.Daily(23, 59)))
        assertEquals(false, cadenceOk(Cadence.Daily(24, 0)))
        assertEquals(false, cadenceOk(Cadence.Hourly(60)))
        assertEquals(false, cadenceOk(Cadence.Every(0)))
        assertEquals(false, cadenceOk(Cadence.Every(169)))
        assertEquals(false, cadenceOk(Cadence.Weekly(7, 0, 0)))
        assertEquals(setOf("kind", "day", "hour", "minute"), cadenceJson(Cadence.Weekly(1, 9, 30)).keys)
    }

    @Test
    fun aDraftSaysWhatItLacksAndSavesTheDesksShape() {
        assertEquals("Pick a project and a machine", ScheduleDraft().problem)
        val d = ScheduleDraft(project = "p", host = "~nec", cwd = "/w/p", account = "claude1", model = "opus",
            mode = "plan", cadence = Cadence.Daily(9, 0), offsetMinutes = -240)
        assertEquals("Write the prompt it sends", d.problem)
        val ok = d.copy(prompt = "go")
        assertNull(ok.problem)
        val j = ok.toSave()
        assertEquals("add", j["action"]!!.jsonPrimitive.content)
        assertEquals("p", j["name"]!!.jsonPrimitive.content)          // a blank name takes the project's
        val tg = j["target"] as JsonObject
        assertEquals("claude-code", tg["agent"]!!.jsonPrimitive.content)
        val opts = Json.parseToJsonElement(tg["opts"]!!.jsonPrimitive.content) as JsonObject
        assertEquals(setOf("account", "project", "model", "permissionMode"), opts.keys)   // never a resume
        assertEquals("-240", ((j["tz"] as JsonObject)["offset"]!!.jsonPrimitive.content))
        // default model sends none, and an edit carries its id
        val edit = ok.copy(id = "0v7", model = "default").toSave()
        assertEquals("edit", edit["action"]!!.jsonPrimitive.content)
        assertEquals("0v7", edit["id"]!!.jsonPrimitive.content)
        assertEquals(false, "model" in (Json.parseToJsonElement((edit["target"] as JsonObject)["opts"]!!.jsonPrimitive.content) as JsonObject))
        assertEquals("toggle", scheduleToggle("0v7", false)["action"]!!.jsonPrimitive.content)
    }

    @Test
    fun aScheduleGoesBackIntoTheFormWhole() {
        val d = draftOf(parseSchedules(Json.parseToJsonElement(wire)).single())
        assertEquals(ScheduleDraft("0v7", "feeds", "p", "~nec", "/w/p", "claude2", "opus", "plan",
            Cadence.Weekly(1, 9, 30), "check the feeds", -240), d)
    }

    @Test
    fun theOtherAccountsGoWithTheRunInOrderAndComeBack() {
        val d = ScheduleDraft(project = "p", host = "~nec", cwd = "/w/p", account = "claude1", prompt = "go", fallbacks = listOf("claude3", "claude2"))
        assertEquals("""["claude3","claude2"]""", (Json.parseToJsonElement(d.opts()) as JsonObject)["fallbackAccounts"].toString())
        val s = parseSchedules(Json.parseToJsonElement(wire)).single()
        assertEquals(d.fallbacks, draftOf(s.copy(target = s.target.copy(opts = d.opts()))).fallbacks)
    }

    @Test
    fun aSessionFillsInTheForm() {
        val info = StartInfo("~nec", "/w/p", "claude1", "p", mode = "plan", model = "opus")
        fun user(t: String) = SessionEvent.Output(OutputContent.User(t))
        val log = listOf(0L to SessionEvent.Status("running", ""), 1L to user("check the feeds"), 2L to user("and more"))
        val d = draftOf(info, "Feeds", null, "auto", log)
        assertEquals(ScheduleDraft(name = "Feeds", project = "p", host = "~nec", cwd = "/w/p", account = "claude1",
            model = "opus", mode = "auto", prompt = "check the feeds", offsetMinutes = d.offsetMinutes), d)
        assertNull(d.problem)
        // a trimmed log starts later, or has a hole after what was kept: its first turn is not the session's
        assertEquals("", draftOf(info, "Feeds", null, null, log.drop(1)).prompt)
        assertEquals("", draftOf(info, "Feeds", null, null, listOf(log[0], 900L to user("later"))).prompt)
    }

    @Test
    fun theFormOpensFilledInAndPicksOtherAccounts() = runDesktopComposeUiTest(width = 900, height = 1400) {
        val saved = mutableListOf<ScheduleDraft>()
        val three = dispatch.copy(accounts = listOf("claude1", "claude2", "claude3").map { AccountRank(it, 0, false, emptyList()) })
        val start = ScheduleDraft(name = "Feeds", project = "personal/feeds", host = "~nec", cwd = "/n/feeds", account = "claude1", prompt = "go")
        setContent { SchedulesScreen(emptyList(), three, { saved += it }, { _, _ -> }, {}, {}, {}, now = 0, initial = start) }
        onNodeWithText("claude3").performClick()
        onNodeWithText("claude2").performClick()
        onNodeWithText("2. claude2").assertExists()
        onNodeWithText("Save").performClick()
        assertEquals(listOf(start.copy(fallbacks = listOf("claude3", "claude2"))), saved.toList())
        onNodeWithText("Save").assertDoesNotExist()
    }

    private val dispatch = Dispatch(
        projects = listOf(ProjectChoice("personal/feeds", listOf(MachineRank("~nec", "/n/feeds", "main", false, 0, 0, emptyList())))),
        accounts = listOf(AccountRank("claude1", 0, false, emptyList())), hermes = emptyList(),
    )

    @Test
    fun aDeskWithoutSchedulesSaysToUpdate() = runDesktopComposeUiTest(width = 900, height = 700) {
        setContent { SchedulesScreen(null, dispatch, {}, { _, _ -> }, {}, {}, {}, now = 0) }
        onNodeWithText("Update it", substring = true).assertIsDisplayed()
    }

    @Test
    fun theListShowsEachAndTheirControlsWork() = runDesktopComposeUiTest(width = 900, height = 700) {
        val s = parseSchedules(Json.parseToJsonElement(wire)).single()
        val toggled = mutableListOf<Boolean>(); var ran = 0
        setContent { SchedulesScreen(listOf(s), dispatch, {}, { _, on -> toggled += on }, { ran++ }, {}, {}, now = s.next - 7200) }
        val zone = if (localOffsetMinutes() == -240) "" else " (UTC-4)"
        onNodeWithText("Every Monday at 09:30$zone on ~nec").assertIsDisplayed()
        onNodeWithText("Next: ${dayTime(s.next - 7200, s.next)}. ${lastWords(s, s.next - 7200).first}").assertIsDisplayed()
        onNodeWithContentDescription("Turn off feeds").performClick()
        onNodeWithContentDescription("Options for feeds").performClick()
        onNodeWithText("Run now").performClick()
        assertEquals(listOf(false), toggled)
        assertEquals(1, ran)
    }

    @Test
    fun addingOneThroughTheForm() = runDesktopComposeUiTest(width = 900, height = 900) {
        var saved: ScheduleDraft? = null
        setContent { SchedulesScreen(emptyList(), dispatch, { saved = it }, { _, _ -> }, {}, {}, {}, now = 0) }
        onNodeWithText("No schedules yet.").assertIsDisplayed()
        onNodeWithText("New schedule").performClick()
        onNodeWithText("Save").assertIsNotEnabled()
        onNodeWithContentDescription("Project").performClick()
        onNodeWithText("personal/feeds").performClick()
        onNodeWithText("Prompt").performTextInput("check the feeds")
        onNodeWithText("Save").performClick()
        val d = assertNotNull(saved)
        assertEquals("~nec", d.host)              // the project's machine, picked for it
        assertEquals("/n/feeds", d.cwd)
        assertEquals(Cadence.Daily(9, 0), d.cadence)
        assertNull(d.problem)
    }

    @Test
    fun aClearedNumberHoldsSaveUntilRefilled() = runDesktopComposeUiTest(width = 900, height = 1100) {
        var saved: ScheduleDraft? = null
        setContent { SchedulesScreen(emptyList(), dispatch, { saved = it }, { _, _ -> }, {}, {}, {}, now = 0) }
        onNodeWithText("New schedule").performClick()
        onNodeWithContentDescription("Project").performClick()
        onNodeWithText("personal/feeds").performClick()
        onNodeWithText("Prompt").performTextInput("check the feeds")
        // cleared, the hour shows blank: Save must not quietly use the old 9
        onNodeWithText("Hour").performTextClearance()
        onNodeWithText("Hour needs a number").assertIsDisplayed()
        onNodeWithText("Save").assertIsNotEnabled()
        onNodeWithText("Hour").performTextInput("7")
        onNodeWithText("Save").performClick()
        assertEquals(Cadence.Daily(7, 0), assertNotNull(saved).cadence)
    }

    @Test
    fun theSameCadenceAgainKeepsABlankNumberHoldingSave() = runDesktopComposeUiTest(width = 900, height = 1100) {
        var saved: ScheduleDraft? = null
        setContent { SchedulesScreen(emptyList(), dispatch, { saved = it }, { _, _ -> }, {}, {}, {}, now = 0) }
        onNodeWithText("New schedule").performClick()
        onNodeWithContentDescription("Project").performClick()
        onNodeWithText("personal/feeds").performClick()
        onNodeWithText("Prompt").performTextInput("check the feeds")
        onNodeWithText("Hour").performTextClearance()
        onNodeWithText("Daily").performClick()
        onNodeWithText("Hour needs a number").assertIsDisplayed()
        onNodeWithText("Save").assertIsNotEnabled()
        assertNull(saved)
    }

    @Test
    fun anUnnamedScheduleIsCalledByItsProject() = runDesktopComposeUiTest(width = 900, height = 700) {
        val s = parseSchedules(Json.parseToJsonElement(wire)).single().copy(name = "")
        val project = draftOf(s).project
        setContent { SchedulesScreen(listOf(s), dispatch, {}, { _, _ -> }, {}, {}, {}, now = s.next - 7200) }
        onNodeWithContentDescription("Options for $project").performClick()
        onNodeWithText("Delete…").performClick()
        onNodeWithText("Delete \"$project\"?").assertIsDisplayed()
    }

    private val withRuns = """
        [{"id":"0v7","name":"feeds","enabled":true,
          "target":{"host":"~nec","agent":"claude-code","cwd":"/w/p","opts":"{}","prompt":"check the feeds"},
          "cadence":{"kind":"daily","hour":9,"minute":0},"tz":{"offset":0},"next":1792500000,
          "last":{"at":1792000000,"sid":{"controller":"~zod","key":"0v2"},"result":"reported"},
          "quiet":true,"streak":3,"running":false,
          "runs":[{"at":1792000000,"sid":{"controller":"~zod","key":"0v2"},"outcome":"reported","text":"Three new posts."},
                  {"at":1791900000,"sid":{"controller":"~zod","key":"0v1"},"outcome":"quiet","text":"[SILENT]"},
                  {"at":1791800000,"sid":{"controller":"~zod","key":"0v0"},"outcome":"exploded","text":""}]}]
    """

    @Test
    fun runsQuietAndStreakParseAndAnOddRunIsDropped() {
        val f = parseSchedules(Json.parseToJsonElement(withRuns)).single()
        assertTrue(f.quiet)
        assertEquals(3, f.streak)
        assertEquals(false, f.running)
        assertEquals(
            listOf(
                ScheduleRun(1792000000, Sid("~zod", "0v2"), RunOutcome.Reported, "Three new posts."),
                ScheduleRun(1791900000, Sid("~zod", "0v1"), RunOutcome.Quiet, "[SILENT]"),
            ),
            f.runs,
        )
    }

    @Test
    fun anOlderDeskSendsNoRunsAndReadsAsBefore() {
        val f = parseSchedules(Json.parseToJsonElement(wire)).single()
        assertEquals(false, f.quiet)
        assertEquals(emptyList(), f.runs)
        assertEquals(0, f.streak)
    }

    @Test
    fun theQuietPokeSaysWhich() {
        val j = scheduleQuiet("0v7", true)
        assertEquals("quiet", j["action"]!!.jsonPrimitive.content)
        assertEquals("0v7", j["id"]!!.jsonPrimitive.content)
        assertEquals("true", j["quiet"]!!.jsonPrimitive.content)
    }

    @Test
    fun aRowOpensToItsPromptAndRunsAndItsMenuAsksForQuiet() = runDesktopComposeUiTest(width = 900, height = 900) {
        val s = parseSchedules(Json.parseToJsonElement(withRuns)).single()
        val quiet = mutableListOf<Boolean>(); val opened = mutableListOf<Sid>()
        setContent {
            SchedulesScreen(listOf(s), dispatch, {}, { _, _ -> }, {}, {}, {}, now = s.next - 7200,
                onQuiet = { _, on -> quiet += on }, onOpenRun = { _, r -> opened += r.sid })
        }
        onNodeWithText("check the feeds").assertDoesNotExist()
        onNodeWithText("feeds").performClick()
        onNodeWithText("check the feeds").assertIsDisplayed()
        onNodeWithText("Three new posts.").assertIsDisplayed()
        onNodeWithText("Nothing to report").assertIsDisplayed()
        onNodeWithText("[SILENT]", substring = true).assertDoesNotExist()
        onNodeWithContentDescription("Options for feeds").performClick()
        onNodeWithText("Tell me only if there is news").performClick()
        assertEquals(listOf(false), quiet)
        onAllNodesWithText("Open session")[1].performClick()
        assertEquals(listOf(Sid("~zod", "0v1")), opened)
    }

    @Test
    fun aFailedRunSaysSoAndSoDoesARunOfThem() {
        val s = parseSchedules(Json.parseToJsonElement(withRuns)).single()
        val now = 1792000000L
        val bad = s.copy(streak = 1, runs = listOf(ScheduleRun(now, Sid("~zod", "0v2"), RunOutcome.Failed, "no network\nstack")))
        assertEquals("Failed today: no network" to true, lastWords(bad, now))
        assertEquals("Failed 3 times in a row: no network" to true, lastWords(bad.copy(streak = 3), now))
        assertEquals("Running now" to false, lastWords(bad.copy(running = true), now))
        assertEquals("Ran today, nothing to report" to false, lastWords(s.copy(runs = listOf(ScheduleRun(now, Sid("~zod", "0v2"), RunOutcome.Quiet, "[SILENT]"))), now))
        assertEquals("Has not run yet" to false, lastWords(s.copy(runs = emptyList(), last = null), now))
    }

    @Test
    fun daysAreSaidAsPeopleSayThem() {
        val utc = java.time.ZoneOffset.UTC
        val now = java.time.Instant.parse("2026-10-14T12:00:00Z").epochSecond // a Wednesday
        fun at(days: Int) = now + days * 86_400L
        assertEquals(listOf("today", "tomorrow", "yesterday", "Monday", "last week", "3 weeks ago", "14 Nov"),
            listOf(0, 1, -1, -2, -7, -21, 31).map { dayWord(now, at(it), utc) })
        assertEquals("Tomorrow, 12:00", dayTime(now, at(1), utc))
        assertEquals("23 Sep, 12:00", dayTime(now, at(-21), utc))
    }
}
