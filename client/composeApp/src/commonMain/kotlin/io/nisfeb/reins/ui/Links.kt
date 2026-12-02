package io.nisfeb.reins.ui

import androidx.compose.ui.platform.UriHandler
import java.net.URLEncoder

// Clickable references in a session's text, beyond markdown's [label](url):
// a bare web address (a tailnet one like http://beast.tail1234.ts.net:8899
// included), an urb:// link, and a lattice wiki page named in the text
// (`reports/...`, `specs/...` or [[name]]). The renderer turns each into a
// LinkAnnotation.Url; a page carries LATTICE_PAGE as its scheme, and
// [ReinsUriHandler] decides where each one opens.

/** The scheme a lattice page reference is carried under until it is opened. */
const val LATTICE_PAGE = "lattice-page:"

/** Link schemes that become clickable. Anything else stays plain text. */
internal val SAFE_LINK = Regex("""^(https?:|mailto:|urb://~|$LATTICE_PAGE)""", RegexOption.IGNORE_CASE)

// a web or urb address, up to whitespace or a character that cannot be in one
private val BARE_URL = Regex("""(?:https?://|urb://~)[^\s<>()\[\]{}`"']+""", RegexOption.IGNORE_CASE)

// the wiki's top folders that page references live under. A file path with
// an extension (`specs/api.md`) is a file in some repo, not a page.
private val PAGE_REF = Regex("""(?:reports|specs|notes|plans)/[A-Za-z0-9][A-Za-z0-9_./-]*""")
private val FILE_EXT = Regex("""\.[A-Za-z0-9]{1,5}$""")

// a wiki page name inside [[...]]: no brackets, no newline
private val WIKI_NAME = Regex("""^[A-Za-z0-9][A-Za-z0-9 _./-]*$""")

/** A sentence's closing punctuation after an address belongs to the sentence. */
private fun trimTail(s: String): String = s.trimEnd('.', ',', ';', ':', '!', '?')

/**
 * The link a reference starting at [at] in [text] opens, and its length, or
 * null. Only at a word's start: a URL inside a word, or a page name inside a
 * longer path (`/srv/reports/x`), is left alone.
 */
internal fun bareLinkAt(text: String, at: Int): Pair<String, Int>? {
    if (at > 0) {
        val prev = text[at - 1]
        if (!prev.isWhitespace() && prev !in "(\"'") return null
    }
    BARE_URL.matchAt(text, at)?.let { m ->
        val url = trimTail(m.value)
        return if (url.contains("://") && url.length > url.indexOf("://") + 3) url to url.length else null
    }
    return pageRefAt(text, at)
}

private fun pageRefAt(text: String, at: Int): Pair<String, Int>? {
    val m = PAGE_REF.matchAt(text, at) ?: return null
    val name = trimTail(m.value).trimEnd('/')
    if (FILE_EXT.containsMatchIn(name) || '/' !in name || name.endsWith("/")) return null
    // the folder alone (`reports/`) or a name ending mid-word is not a page
    if (name.substringAfter('/').isEmpty()) return null
    return LATTICE_PAGE + name to name.length
}

/** The link a whole code span is, when its text is exactly one reference. */
internal fun codeSpanLink(code: String): String? {
    val t = code.trim()
    if (t.isEmpty()) return null
    val hit = bareLinkAt(t, 0) ?: return null
    return hit.first.takeIf { hit.second == t.length }
}

/** The link `[[name]]` or `[[name|label]]` makes, with the text it shows. */
internal fun wikiLink(inner: String): Pair<String, String>? {
    val name = inner.substringBefore('|').trim()
    val label = inner.substringAfter('|', "").trim().ifEmpty { name }
    if (!WIKI_NAME.matches(name)) return null
    return LATTICE_PAGE + name to label
}

private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

/**
 * Where [uri] opens, or null if it cannot. Web links open as they are. A
 * lattice link opens in lattice's desktop app, as urb://, when that app is
 * the system's urb:// handler ([latticeApp]). Otherwise it opens the
 * lattice web app on [base], the ship this client is signed in to: a page
 * of [ourShip]'s own in its editor, anything else in its reader.
 */
fun resolveLink(uri: String, ourShip: String?, base: String?, latticeApp: Boolean): String? {
    val web = base?.trimEnd('/')
    return when {
        uri.startsWith(LATTICE_PAGE) -> {
            val name = uri.removePrefix(LATTICE_PAGE)
            when {
                latticeApp && ourShip != null -> "urb://$ourShip/$name"
                web != null -> "$web/apps/lattice/app?name=${enc(name)}"
                else -> null
            }
        }
        uri.startsWith("urb://", ignoreCase = true) -> when {
            latticeApp -> uri
            web == null -> null
            // our own page: its editor, which the reader would only show
            ourShip != null && uri.startsWith("urb://$ourShip/") ->
                "$web/apps/lattice/app?name=${enc(uri.removePrefix("urb://$ourShip/"))}"
            else -> "$web/apps/lattice?url=${enc(uri)}"
        }
        SAFE_LINK.containsMatchIn(uri) -> uri
        else -> null
    }
}

/**
 * The app's link opener: every clicked link goes through [resolveLink], then
 * out through [open] (the platform's opener). A link that cannot open does
 * nothing, never a crash.
 */
class ReinsUriHandler(
    private val ourShip: () -> String?,
    private val base: () -> String?,
    private val latticeApp: () -> Boolean,
    private val open: (String) -> Unit,
) : UriHandler {
    override fun openUri(uri: String) {
        val target = resolveLink(uri, ourShip(), base(), latticeApp()) ?: return
        runCatching { open(target) }
    }
}

/** Opens [uri] outside the app: the system browser, or lattice's desktop app for urb://. */
expect fun openOutside(uri: String, fallback: UriHandler)

/** Whether lattice's desktop app is this system's urb:// handler. */
expect fun latticeAppHandlesUrb(): Boolean
