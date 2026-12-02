package io.nisfeb.reins

import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.graphics.Color
import io.nisfeb.reins.ui.LATTICE_PAGE
import io.nisfeb.reins.ui.ReinsUriHandler
import io.nisfeb.reins.ui.inlineAnnotated
import io.nisfeb.reins.ui.resolveLink
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Clickable references in session text, and where each one opens. */
class LinksTest {
    private fun links(md: String): List<Pair<String, String>> {
        val a = inlineAnnotated(md, Color.Unspecified)
        return a.getLinkAnnotations(0, a.length).map {
            a.text.substring(it.start, it.end) to (it.item as LinkAnnotation.Url).url
        }
    }

    @Test
    fun bareWebAddressesAreLinksWithoutTheSentencesPunctuation() {
        assertEquals(
            listOf("http://beast.tail1234.ts.net:8899/reins.apk" to "http://beast.tail1234.ts.net:8899/reins.apk"),
            links("Get it at http://beast.tail1234.ts.net:8899/reins.apk."),
        )
        assertEquals(listOf("https://x.io/a?b=1" to "https://x.io/a?b=1"), links("(https://x.io/a?b=1)"))
        // inside a word, and a scheme with nothing after it, stay text
        assertEquals(emptyList(), links("seehttp://x.io and http:// alone"))
    }

    @Test
    fun aCodeSpanThatIsOneAddressOrPageIsALink() {
        assertEquals(listOf("http://100.64.0.3:8080" to "http://100.64.0.3:8080"), links("run `http://100.64.0.3:8080`"))
        assertEquals(
            listOf("specs/2026-12-02-reins-peer-review" to LATTICE_PAGE + "specs/2026-12-02-reins-peer-review"),
            links("the page **`specs/2026-12-02-reins-peer-review`** (rev 1)"),
        )
        // code that only contains an address is still code
        assertEquals(emptyList(), links("`curl http://x.io`"))
    }

    @Test
    fun pageNamesUrbLinksAndWikiLinksAreLatticeLinks() {
        assertEquals(listOf("reports/2026-11-11-review" to LATTICE_PAGE + "reports/2026-11-11-review"),
            links("see reports/2026-11-11-review, then"))
        assertEquals(listOf("urb://~zod/notes/a" to "urb://~zod/notes/a"), links("at urb://~zod/notes/a"))
        assertEquals(listOf("the plan" to LATTICE_PAGE + "notes/plan", "x/y" to LATTICE_PAGE + "x/y"),
            links("[[notes/plan|the plan]] and [[x/y]]"))
        assertEquals(listOf("review" to LATTICE_PAGE + "reports/r1"), links("[review](reports/r1)"))
    }

    @Test
    fun filesAndOtherPathsAreNotPages() {
        assertEquals(emptyList(), links("edit `specs/api.md` and docs/x and /srv/reports/x and reports/"))
    }

    @Test
    fun latticeLinksOpenInTheDesktopAppOrTheShipsWebApp() {
        val base = "https://ricsul.example/"
        val page = LATTICE_PAGE + "specs/a b"
        assertEquals("urb://~ricsul/specs/a b", resolveLink(page, "~ricsul", base, latticeApp = true))
        assertEquals("https://ricsul.example/apps/lattice/app?name=specs%2Fa%20b",
            resolveLink(page, "~ricsul", base, latticeApp = false))
        assertEquals("https://ricsul.example/apps/lattice?url=urb%3A%2F%2F%7Ezod%2Fn",
            resolveLink("urb://~zod/n", "~ricsul", base, latticeApp = false))
        assertEquals("https://ricsul.example/apps/lattice/app?name=specs%2Fx",
            resolveLink("urb://~ricsul/specs/x", "~ricsul", base, latticeApp = false))
        assertEquals("urb://~zod/n", resolveLink("urb://~zod/n", "~ricsul", base, latticeApp = true))
        assertEquals("http://h:1/", resolveLink("http://h:1/", null, null, latticeApp = false))
        assertNull(resolveLink(page, null, null, latticeApp = false))
        assertNull(resolveLink("javascript:alert(1)", "~r", base, latticeApp = false))
    }

    @Test
    fun theHandlerOpensWhatResolvesAndSwallowsFailures() {
        val opened = mutableListOf<String>()
        val h = ReinsUriHandler({ "~r" }, { "https://r" }, { false }, { opened += it; if (it.endsWith("boom")) error("no") })
        h.openUri(LATTICE_PAGE + "notes/a")
        h.openUri("ftp://nope")
        h.openUri("https://boom")
        assertEquals(listOf("https://r/apps/lattice/app?name=notes%2Fa", "https://boom"), opened)
    }
}

/** A click on a link in session text, inside the transcript's selection, reaches the app's handler. */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
class LinkClickTest {
    @Test
    fun clickingALinkInSelectableTextOpensIt() = androidx.compose.ui.test.runComposeUiTest {
        val opened = mutableListOf<String>()
        val h = ReinsUriHandler({ "~r" }, { "https://r" }, { false }, { opened += it })
        setContent {
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalUriHandler provides h) {
                androidx.compose.foundation.text.selection.SelectionContainer {
                    io.nisfeb.reins.ui.MarkdownText("specs/2026-12-02-reins-peer-review")
                }
            }
        }
        onNodeWithText("specs/2026-12-02-reins-peer-review").performClick()
        waitForIdle()
        assertEquals(listOf("https://r/apps/lattice/app?name=specs%2F2026-12-02-reins-peer-review"), opened)
    }
}
