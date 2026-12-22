package io.nisfeb.reins

import io.nisfeb.reins.reins.Assignee
import io.nisfeb.reins.reins.SheetCounts
import io.nisfeb.reins.reins.SheetDefaults
import io.nisfeb.reins.reins.SheetStatus
import io.nisfeb.reins.reins.TaskSource
import io.nisfeb.reins.reins.TaskUpdate
import io.nisfeb.reins.reins.idempotentPoke
import io.nisfeb.reins.reins.latticeSheetUrl
import io.nisfeb.reins.reins.parseSheetsResponse
import io.nisfeb.reins.reins.parseTask
import io.nisfeb.reins.reins.parseTaskMeta
import io.nisfeb.reins.reins.parseTaskUpdate
import io.nisfeb.reins.reins.sheetAckSpecEdit
import io.nisfeb.reins.reins.sheetArchive
import io.nisfeb.reins.reins.sheetCreate
import io.nisfeb.reins.reins.sheetPagePreview
import io.nisfeb.reins.reins.sheetSlug
import io.nisfeb.reins.reins.sheetSync
import io.nisfeb.reins.reins.sheetUpdate
import io.nisfeb.reins.reins.taskAddCard
import io.nisfeb.reins.reins.taskEdit
import io.nisfeb.reins.reins.taskSetPriority
import io.nisfeb.reins.reins.taskSetReady
import kotlinx.serialization.json.Json
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SheetsWireTest {

    @Test
    fun parseSheetsResponseDecodesFullPayload() {
        val raw = """
            {
              "latticeConnected": true,
              "sheets": [
                {
                  "id": "0v1.aaaaa",
                  "name": "Mobile Redesign",
                  "page": "boards/mobile-redesign",
                  "status": "active",
                  "concurrency": 2,
                  "defaults": {
                    "project": "personal/reins",
                    "host": "~zod",
                    "agent": "claude-code",
                    "model": "claude-opus-5-6",
                    "mode": "auto",
                    "account": "work"
                  },
                  "rev": 14,
                  "created": 1790000000,
                  "lastSync": 1790001200,
                  "lastError": "",
                  "archived": null,
                  "counts": {"active": 1, "queued": 3, "drafts": 2, "done": 5}
                },
                {
                  "id": "0v2.bbbbb",
                  "name": "Old Sprint",
                  "page": "boards/old-sprint",
                  "status": "archived",
                  "concurrency": 1,
                  "defaults": {
                    "project": null,
                    "host": null,
                    "agent": "claude-code",
                    "model": "",
                    "mode": "auto",
                    "account": null
                  },
                  "rev": 7,
                  "created": 1789000000,
                  "lastSync": 1789500000,
                  "lastError": "",
                  "archived": 1789600000,
                  "counts": {"active": 0, "queued": 0, "drafts": 0, "done": 4}
                }
              ]
            }
        """.trimIndent()
        val resp = parseSheetsResponse(Json.parseToJsonElement(raw))
        assertTrue(resp.latticeConnected)
        assertEquals(2, resp.sheets.size)

        val s1 = resp.sheets[0]
        assertEquals("0v1.aaaaa", s1.id)
        assertEquals("Mobile Redesign", s1.name)
        assertEquals("boards/mobile-redesign", s1.page)
        assertEquals(SheetStatus.Active, s1.status)
        assertEquals(2, s1.concurrency)
        assertEquals(
            SheetDefaults("personal/reins", "~zod", "claude-code", "claude-opus-5-6", "auto", "work"),
            s1.defaults,
        )
        assertEquals(14L, s1.rev)
        assertEquals(1790000000L, s1.created)
        assertEquals(1790001200L, s1.lastSync)
        assertNull(s1.archived)
        assertEquals(SheetCounts(1, 3, 2, 5), s1.counts)

        val s2 = resp.sheets[1]
        assertEquals(SheetStatus.Archived, s2.status)
        assertNull(s2.defaults.project)
        assertNull(s2.defaults.host)
        assertNull(s2.defaults.account)
        assertEquals(1789600000L, s2.archived)
    }

    @Test
    fun parseSheetsResponseDegradesGracefullyOnMalformed() {
        val resp = parseSheetsResponse(Json.parseToJsonElement("""[1, 2, 3]"""))
        assertFalse(resp.latticeConnected)
        assertEquals(emptyList(), resp.sheets)
    }

    @Test
    fun parseTaskWithAdditiveMetaAndMetaFact() {
        val metaJson = """
            {
              "source": "sheet",
              "sheetId": "0v1.aaaaa",
              "sheetName": "Mobile Redesign",
              "shortId": "K-4f9a",
              "title": "Fix dark header",
              "priority": 10,
              "rowOrder": 2,
              "draft": false,
              "ready": true,
              "started": true,
              "frozenSpec": "Original spec text",
              "sheetSpec": "Updated spec text",
              "specEdited": true,
              "specEditAcked": false,
              "removedFromSheet": true,
              "hidden": false,
              "idConfirmed": false,
              "ownerParked": true,
              "opts": "{\"worktree\":true}",
              "queuedAt": 1790000100,
              "note": "Spec edited in sheet after work started"
            }
        """.trimIndent()
        val taskJson = """
            {
              "id": "0v4.cr3v0",
              "project": "personal/reins",
              "item": "Original spec text",
              "assignee": {"device": "~tyr", "agent": "claude-code", "model": "opus"},
              "cwd": "/w/reins",
              "status": "open",
              "created": "~2026.6.29",
              "creator": "~zod",
              "lastPrompted": null,
              "session": null,
              "meta": $metaJson
            }
        """.trimIndent()

        val task = parseTask(Json.parseToJsonElement(taskJson))!!
        val meta = assertNotNull(task.meta)
        assertEquals(TaskSource.Sheet, meta.source)
        assertEquals("0v1.aaaaa", meta.sheetId)
        assertEquals("Mobile Redesign", meta.sheetName)
        assertEquals("K-4f9a", meta.shortId)
        assertEquals("Fix dark header", meta.title)
        assertEquals(10L, meta.priority)
        assertEquals(2L, meta.rowOrder)
        assertFalse(meta.draft)
        assertTrue(meta.ready)
        assertTrue(meta.started)
        assertEquals("Original spec text", meta.frozenSpec)
        assertEquals("Updated spec text", meta.sheetSpec)
        assertTrue(meta.specEdited)
        assertFalse(meta.specEditAcked)
        assertTrue(meta.removedFromSheet)
        assertFalse(meta.hidden)
        assertFalse(meta.idConfirmed)
        assertTrue(meta.ownerParked)
        assertEquals("""{"worktree":true}""", meta.opts)
        assertEquals(1790000100L, meta.queuedAt)
        assertEquals("Spec edited in sheet after work started", meta.note)

        // Omitted optional fields default to idConfirmed = true, ownerParked = false
        val minimalMeta = assertNotNull(parseTaskMeta(Json.parseToJsonElement("""{"source":"sheet"}""")))
        assertTrue(minimalMeta.idConfirmed)
        assertFalse(minimalMeta.ownerParked)

        val fact = parseTaskUpdate(Json.parseToJsonElement("""{"type":"meta","id":"0v4.cr3v0","meta":$metaJson}"""))
        assertTrue(fact is TaskUpdate.Meta)
        assertEquals("0v4.cr3v0", (fact as TaskUpdate.Meta).id)
        assertEquals(meta, fact.meta)

        assertNull(parseTaskMeta(null))
    }

    @Test
    fun sheetPokeBuildersMatchLockedWireContract() {
        val defs = SheetDefaults(
            project = "personal/reins",
            host = null,
            agent = "claude-code",
            model = "",
            mode = "auto",
            account = "work",
        )
        assertEquals(
            """{"action":"create","name":"Mobile Redesign","concurrency":2,"defaults":{"project":"personal/reins","host":null,"agent":"claude-code","model":"","mode":"auto","account":"work"}}""",
            sheetCreate("Mobile Redesign", 2, defs).toString(),
        )
        assertEquals(
            """{"action":"update","id":"0v1.aaaaa","name":"Mobile Redesign","concurrency":3,"defaults":{"project":"personal/reins","host":null,"agent":"claude-code","model":"","mode":"auto","account":"work"}}""",
            sheetUpdate("0v1.aaaaa", "Mobile Redesign", 3, defs).toString(),
        )
        assertEquals("""{"action":"sync","id":"0v1.aaaaa"}""", sheetSync("0v1.aaaaa").toString())
        assertEquals("""{"action":"archive","id":"0v1.aaaaa"}""", sheetArchive("0v1.aaaaa").toString())
        assertEquals(
            """{"action":"ack-spec-edit","task":"0v4.cr3v0","spawn":true}""",
            sheetAckSpecEdit("0v4.cr3v0", true).toString(),
        )
        assertEquals(
            """{"action":"ack-spec-edit","task":"0v4.cr3v0","spawn":false}""",
            sheetAckSpecEdit("0v4.cr3v0", false).toString(),
        )
    }

    @Test
    fun extendedTaskDoBuildersMatchLockedWireContract() {
        val assignee = Assignee("~tyr", "claude-code", "opus")
        assertEquals(
            """{"action":"add-card","project":"personal/reins","title":"Header tweak","item":"Adjust spacing","assignee":{"device":"~tyr","agent":"claude-code","model":"opus"},"cwd":"/w/reins","opts":"","ready":false}""",
            taskAddCard("personal/reins", "Header tweak", "Adjust spacing", assignee, "/w/reins", "", false).toString(),
        )
        assertEquals(
            """{"action":"edit","id":"0v4.cr3v0","project":"personal/reins","title":"Header tweak","item":"Updated","assignee":{"device":"~tyr","agent":"claude-code","model":"opus"},"cwd":"/w/reins","opts":"{}"}""",
            taskEdit("0v4.cr3v0", "personal/reins", "Header tweak", "Updated", assignee, "/w/reins", "{}").toString(),
        )
        assertEquals(
            """{"action":"set-ready","id":"0v4.cr3v0","ready":true}""",
            taskSetReady("0v4.cr3v0", true).toString(),
        )
        assertEquals(
            """{"action":"set-priority","id":"0v4.cr3v0","priority":10}""",
            taskSetPriority("0v4.cr3v0", 10).toString(),
        )
    }

    @Test
    fun slugPreviewAndLatticeUrls() {
        assertEquals("mobile-redesign", sheetSlug("  Mobile Redesign!! "))
        assertEquals("ab", sheetSlug("a!b"))
        assertEquals("a-b", sheetSlug("a ! b"))
        assertEquals("a-b-c-d-e-f", sheetSlug("a_b.c/d-e f"))
        assertEquals("a-b", sheetSlug("--a___b///--"))
        assertEquals("hello-world-2026", sheetSlug("Hello, World! (2026?)"))
        assertEquals("ab", sheetSlug("aé!@#b"))
        assertEquals("sheet", sheetSlug("!!! ---"))
        assertEquals("a".repeat(48), sheetSlug("a".repeat(60)))
        assertEquals("a".repeat(47), sheetSlug("a".repeat(47) + "-bbb"))
        assertEquals("a".repeat(48), sheetSlug("---" + "a".repeat(50)))
        assertEquals("boards/mobile-redesign", sheetPagePreview("Mobile Redesign"))
        assertEquals("boards/ab", sheetPagePreview("a!b"))
        assertEquals("boards/sheet", sheetPagePreview("   "))
        assertEquals(
            "https://ship.example.com/apps/lattice/app?name=boards%2Fmobile-redesign",
            latticeSheetUrl("https://ship.example.com/", "boards/mobile-redesign"),
        )
        assertNull(latticeSheetUrl(null, "boards/mobile-redesign"))
    }

    @Test
    fun idempotentPokeClassificationForSheetAndTaskActions() {
        val defs = SheetDefaults()
        assertFalse(idempotentPoke("reins", "reins-sheet", sheetCreate("A", 1, defs)))
        assertTrue(idempotentPoke("reins", "reins-sheet", sheetUpdate("0v1", "A", 2, defs)))
        assertTrue(idempotentPoke("reins", "reins-sheet", sheetSync("0v1")))
        assertTrue(idempotentPoke("reins", "reins-sheet", sheetArchive("0v1")))
        assertFalse(idempotentPoke("reins", "reins-sheet", sheetAckSpecEdit("0v1", true)))

        assertTrue(idempotentPoke("reins", "reins-task-do", taskSetReady("0v1", true)))
        assertTrue(idempotentPoke("reins", "reins-task-do", taskSetPriority("0v1", 20)))
        assertFalse(
            idempotentPoke(
                "reins",
                "reins-task-do",
                taskAddCard("p", "t", "i", Assignee("~zod", "echo", ""), "/tmp", "", true),
            ),
        )
    }
}
