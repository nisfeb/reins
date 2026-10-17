package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.LogEntry
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.ReinsStore
import io.nisfeb.reins.reins.SentTurn
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionFeed
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.SessionUpdate
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.parseEvent
import io.nisfeb.reins.reins.reinsDo
import io.nisfeb.reins.reins.sendTurn
import io.nisfeb.reins.ui.MAX_IMAGES
import io.nisfeb.reins.ui.MAX_RAW_IMAGE_BYTES
import io.nisfeb.reins.ui.OVERSIZED_IMAGE
import io.nisfeb.reins.ui.acceptsImageUri
import io.nisfeb.reins.ui.PendingImage
import io.nisfeb.reins.ui.SessionScreen
import io.nisfeb.reins.ui.addImages
import io.nisfeb.reins.ui.downscaleImage
import io.nisfeb.reins.ui.prepareImage
import io.nisfeb.reins.ui.thumbsForLog
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Turn images (2026-10-12 turn images spec), client side. */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class TurnImagesTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private val sid = Sid("~zod", "0v3.abcde.fghij")

    private fun png(w: Int, h: Int, noisy: Boolean): ByteArray {
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.color = Color(30, 120, 200); g.fillRect(0, 0, w, h); g.dispose()
        if (noisy) {
            val r = Random(7)
            for (y in 0 until h) for (x in 0 until w) img.setRGB(x, y, r.nextInt(0xFFFFFF))
        }
        return ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()
    }

    private fun dims(bytes: ByteArray): Pair<Int, Int> =
        ImageIO.read(bytes.inputStream()).let { it.width to it.height }

    @Test
    fun wireCarriesImagesOnlyWhenThereAreAny() {
        assertEquals(
            """{"host":"~tyr","command":{"action":"send-turn","sid":{"controller":"~zod","key":"0v3.abcde.fghij"},"text":"hi"}}""",
            reinsDo("~tyr", sendTurn(sid, "hi", emptyList())).toString(),
        )
        val img = PendingImage("image/png", byteArrayOf(1, 2, 3))
        assertEquals(
            """{"host":"~tyr","command":{"action":"send-turn","sid":{"controller":"~zod","key":"0v3.abcde.fghij"},"text":"hi","images":[{"mime":"image/png","data":"AQID"}]}}""",
            reinsDo("~tyr", sendTurn(sid, "hi", listOf(img))).toString(),
        )
    }

    @Test
    fun loggedUserTurnCarriesItsImageCount() {
        val ev = parseEvent(buildJsonObject { put("type", "output"); put("content", """{"user":"hi","images":2}""") })
        assertEquals(SessionEvent.Output(OutputContent.User("hi", 2)), ev)
        val old = parseEvent(buildJsonObject { put("type", "output"); put("content", """{"user":"hi"}""") })
        assertEquals(SessionEvent.Output(OutputContent.User("hi", 0)), old)
    }

    @Test
    fun downscaleCapsTheLongEdgeAndKeepsAspect() {
        val out = assertNotNull(downscaleImage(png(3136, 1000, noisy = true)))
        assertEquals("image/jpeg", out.mime)
        val (w, h) = dims(out.bytes)
        assertEquals(1568, w)
        assertEquals(500, h)
    }

    @Test
    fun aFlatPngStaysPngWhenThatIsSmaller() {
        val out = assertNotNull(downscaleImage(png(400, 300, noisy = false)))
        assertEquals("image/png", out.mime)
        assertEquals(400 to 300, dims(out.bytes))
    }

    @Test
    fun undecodableAndOversizedInputAreRefused() {
        assertNull(downscaleImage(byteArrayOf(1, 2, 3)))
        assertEquals("couldn't read that image", prepareImage(byteArrayOf(1, 2, 3)).exceptionOrNull()?.message)
        val big = ByteArray(MAX_RAW_IMAGE_BYTES + 1)
        assertTrue(prepareImage(big).exceptionOrNull()!!.message!!.contains("20 MB"))
    }

    @Test
    fun theOversizeMarkerIsSmallAndRefused() {
        assertTrue(OVERSIZED_IMAGE.size < 16)
        assertTrue(prepareImage(OVERSIZED_IMAGE).exceptionOrNull()!!.message!!.contains("20 MB"))
    }

    @Test
    fun onlyContentUrisAreRead() {
        assertTrue(acceptsImageUri("content"))
        for (s in listOf("file", "http", "https", null, "")) assertTrue(!acceptsImageUri(s), "$s")
    }

    @Test
    fun storeKeepsTheLast50ImageTurnsPerSession() = runTest {
        val feed = object : SessionFeed {
            override suspend fun openSession(sid: Sid): Flow<SessionUpdate> = emptyFlow()
            override suspend fun sessionLog(sid: Sid, from: Long): List<LogEntry> = emptyList()
            override suspend fun do_(host: String, command: JsonObject) {}
            override suspend fun admin(action: String, ship: String) {}
            override suspend fun devices(): List<Device> = emptyList()
        }
        val store = ReinsStore(feed, StandardTestDispatcher(testScheduler), "~zod")
        val img = PendingImage("image/jpeg", byteArrayOf(9))
        repeat(55) { store.sendTurn(sid, "~tyr", "t$it", listOf(img)) }
        advanceUntilIdle()
        val kept = store.sentTurns.value[sid]!!
        assertEquals(50, kept.size)
        assertEquals("t5", kept.first().text)
        assertEquals("t54", kept.last().text)
        store.dispose()
    }

    @Test
    fun theComposerHoldsAtMostFour() {
        val one = PendingImage("image/png", byteArrayOf(1))
        val (three, n0) = addImages(emptyList(), List(3) { one })
        assertEquals(3, three.size); assertNull(n0)
        val (four, n1) = addImages(three, List(2) { one })
        assertEquals(MAX_IMAGES, four.size)
        assertEquals("at most 4 images per turn", n1)
    }

    @Test
    fun loggedTurnsGetTheThumbnailsSentWithThem() {
        val a = PendingImage("image/png", byteArrayOf(1))
        val b = PendingImage("image/png", byteArrayOf(2))
        val log = listOf(
            0L to SessionEvent.Output(OutputContent.User("plain", 0)),
            1L to SessionEvent.Output(OutputContent.Text("reply")),
            2L to SessionEvent.Output(OutputContent.User("look", 1)),
            3L to SessionEvent.Output(OutputContent.User("look", 1)),
        )
        val sent = listOf(SentTurn("look", listOf(a)), SentTurn("look", listOf(b)))
        assertEquals(mapOf(2L to listOf(a), 3L to listOf(b)), thumbsForLog(log, sent))
    }

    @Test
    fun aTrimmedLogKeepsEachTurnsOwnThumbnails() {
        val a = PendingImage("image/png", byteArrayOf(1))
        val b = PendingImage("image/png", byteArrayOf(2))
        val c = PendingImage("image/png", byteArrayOf(3))
        val sent = listOf(SentTurn("look", listOf(a)), SentTurn("look", listOf(b)), SentTurn("look", listOf(c)))
        // the trim dropped the first "look" (sent with a)
        val log = listOf(
            7L to SessionEvent.Output(OutputContent.Text("reply")),
            8L to SessionEvent.Output(OutputContent.User("look", 1)),
            9L to SessionEvent.Output(OutputContent.User("look", 1)),
        )
        assertEquals(mapOf(8L to listOf(b), 9L to listOf(c)), thumbsForLog(log, sent))
    }

    @Test
    fun storeSendsImagesAndKeepsThemForTheLog() = runTest {
        val pokes = mutableListOf<JsonObject>()
        val feed = object : SessionFeed {
            override suspend fun openSession(sid: Sid): Flow<SessionUpdate> = emptyFlow()
            override suspend fun sessionLog(sid: Sid, from: Long): List<LogEntry> = emptyList()
            override suspend fun do_(host: String, command: JsonObject) { pokes.add(command) }
            override suspend fun admin(action: String, ship: String) {}
            override suspend fun devices(): List<Device> = emptyList()
        }
        val store = ReinsStore(feed, StandardTestDispatcher(testScheduler), "~zod")
        val img = PendingImage("image/jpeg", byteArrayOf(9))
        store.sendTurn(sid, "~tyr", "see", listOf(img))
        advanceUntilIdle()
        assertTrue(pokes.single().toString().contains(""""images":[{"mime":"image/jpeg","data":"CQ=="}]"""))
        assertEquals(listOf(SentTurn("see", listOf(img))), store.sentTurns.value[sid])
        store.dispose()
    }

    @Test
    fun attachThenRemoveAThumbnailThenSendWithImages() = runComposeUiTest {
        val img = PendingImage("image/png", png(40, 30, noisy = false))
        val sent = mutableListOf<Pair<String, Int>>()
        setContent {
            SessionScreen(
                "t", SessionUiState(), {}, { _, _ -> }, {}, {},
                onSendWithImages = { t, i -> sent.add(t to i.size) },
                incomingImages = listOf(img, img),
            )
        }
        waitForIdle()
        assertEquals(2, onAllNodesWithContentDescription("Remove image", substring = true).fetchSemanticsNodes().size)
        onNodeWithContentDescription("Remove image 2").performClick()
        waitForIdle()
        assertEquals(1, onAllNodesWithContentDescription("Remove image", substring = true).fetchSemanticsNodes().size)
        onNode(hasSetTextAction()).performTextInput("see")
        onNodeWithContentDescription("Send").performClick()
        waitForIdle()
        assertEquals(listOf("see" to 1), sent)
        onAllNodesWithContentDescription("Remove image", substring = true).fetchSemanticsNodes().let {
            assertEquals(0, it.size)
        }
        // the echo line shows the sent thumbnail
        onNodeWithContentDescription("Sent image 1").assertExists()
    }
}
