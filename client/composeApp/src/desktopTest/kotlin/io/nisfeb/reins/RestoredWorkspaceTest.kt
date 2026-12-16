package io.nisfeb.reins

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.nisfeb.reins.net.FakeSessionStore
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.ui.App
import io.nisfeb.reins.ui.WorkspaceState
import io.nisfeb.reins.urbit.MemoryPrefs
import io.nisfeb.reins.urbit.SavedSession
import kotlinx.coroutines.asCoroutineDispatcher
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertTrue

/**
 * Restored desktop workspace panes load their historical transcript on UI
 * boot and on tab switch, without requiring the user to send a new message
 * or re-click the session in the sidebar, and without replaying the whole
 * log over the base SSE watch path.
 */
@OptIn(ExperimentalTestApi::class)
class RestoredWorkspaceTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(60)

    private lateinit var server: MockWebServer
    private val keyA = "0v3.aaaaa.bbbbb"
    private val keyB = "0v3.ccccc.ddddd"
    private val sidA = Sid("~zod", keyA)
    private val sidB = Sid("~zod", keyB)
    private val subscribes = CopyOnWriteArrayList<String>()
    private val heartbeats = ":\n".repeat(5000)

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                if (path.startsWith("/~/scry/")) {
                    return when {
                        path.endsWith("/sessions.json") -> MockResponse().setBody(
                            """[
                                {"sid":{"controller":"~zod","key":"$keyA"},"host":"~zod","agent":"claude-code","cwd":"/w","status":"running","events":1502,"title":"tab one"},
                                {"sid":{"controller":"~zod","key":"$keyB"},"host":"~zod","agent":"claude-code","cwd":"/w","status":"running","events":2500,"title":"tab two"}
                            ]"""
                        )
                        "/session/~zod/$keyA/log/" in path -> MockResponse().setBody(
                            """[
                                {"seq":1500,"event":{"type":"status","status":"running","detail":""}},
                                {"seq":1501,"event":{"type":"output","content":"{\"text\":\"earlier work on tab one\"}"}}
                            ]"""
                        )
                        "/session/~zod/$keyB/log/" in path -> MockResponse().setBody(
                            """[
                                {"seq":2498,"event":{"type":"status","status":"running","detail":""}},
                                {"seq":2499,"event":{"type":"output","content":"{\"text\":\"earlier work on tab two\"}"}}
                            ]"""
                        )
                        "/stamps/" in path -> MockResponse().setBody("[]")
                        path.endsWith("/devices.json") -> MockResponse().setBody("""{"devices":[],"protocol":24}""")
                        path.endsWith("/inventory.json") -> MockResponse().setBody("""{"harness":"up","agents":[]}""")
                        path.endsWith("/tasks.json") -> MockResponse().setBody("[]")
                        path.endsWith("/task-host.json") -> MockResponse().setBody("""{"host":null,"tick":null}""")
                        path.endsWith("/queue.json") -> MockResponse().setBody("[]")
                        else -> MockResponse().setBody("{}")
                    }
                }
                if (request.method == "PUT") {
                    val body = request.body.readUtf8()
                    Regex(""""path":"([^"]+)"""").findAll(body).forEach { subscribes.add(it.groupValues[1]) }
                    return MockResponse().setResponseCode(204)
                }
                val answers = subscribes.mapIndexed { i, _ ->
                    val id = i + 1
                    "id: $id\ndata: {\"id\":$id,\"response\":\"subscribe\",\"ok\":\"ok\"}\n\n"
                }.joinToString("")
                return MockResponse()
                    .setHeader("Content-Type", "text/event-stream")
                    .setBody(answers + heartbeats)
                    .throttleBody(64, 100, TimeUnit.MILLISECONDS)
            }
        }
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun restoredLongRunningTabsDisplayTheirHistoryOnBootAndTabSwitch() = runComposeUiTest {
        mainClock.autoAdvance = false
        val sessionStore = FakeSessionStore()
        val base = server.url("/").toString().trimEnd('/')
        sessionStore.save(SavedSession(base, "~zod", "urbauth-~zod", "abc123", server.hostName), makeActive = true)
        val prefs = MemoryPrefs().apply {
            val saved = WorkspaceState()
                .open(sidA)
                .openInNewTab(sidB)
                .renameTab(0, "Alpha")
                .renameTab(1, "Beta")
                .focusTab(0)
            put("desktopWorkspace", saved.toJson())
            put("desktopPaneOpen", "false")
        }
        val pool = Executors.newSingleThreadExecutor()
        val http = OkHttpClient()
        try {
            setContent {
                App(
                    sessionStore = sessionStore,
                    storeDispatcher = pool.asCoroutineDispatcher(),
                    httpClient = http,
                    prefs = prefs,
                )
            }
            // Active restored tab loads its transcript on boot without any user input
            waitUntil(timeoutMillis = 15_000) {
                mainClock.advanceTimeByFrame()
                onAllNodesWithText("earlier work on tab one")
                    .fetchSemanticsNodes().isNotEmpty()
            }
            onNodeWithText("earlier work on tab one").assertIsDisplayed()

            // Switching to the second restored tab loads its transcript too
            onNodeWithContentDescription("Tab 2: Beta").performClick()
            waitUntil(timeoutMillis = 15_000) {
                mainClock.advanceTimeByFrame()
                onAllNodesWithText("earlier work on tab two")
                    .fetchSemanticsNodes().isNotEmpty()
            }
            onNodeWithText("earlier work on tab two").assertIsDisplayed()

            // Neither long-running session subscribed to the base path (which would replay the whole log)
            assertTrue("/session/~zod/$keyA" !in subscribes, "unexpected base subscribe for A: $subscribes")
            assertTrue("/session/~zod/$keyB" !in subscribes, "unexpected base subscribe for B: $subscribes")
        } finally {
            pool.shutdownNow()
            http.dispatcher.executorService.shutdown()
            http.connectionPool.evictAll()
        }
    }
}
