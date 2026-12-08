package io.nisfeb.reins.ui

import io.nisfeb.reins.reins.Sid
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The desktop workspace: a tmux-style arrangement of open sessions. A row of
 * [tabs]; the active one owns a tree of panes that tile and resize. This is
 * the pure model with its operations and JSON form; the composables in
 * DesktopWorkspace render it. Desktop-only, but kept in commonMain so the
 * tests (desktopTest) can reach it without a display.
 */

/** How a [Split] divides its two children. */
@Serializable
enum class SplitDir { Vertical, Horizontal }

/** A node in a tab's layout: a single session, or a split of two subtrees. */
@Serializable
sealed interface PaneNode

/** One open session, filling its pane. */
@Serializable
data class Leaf(val sid: Sid) : PaneNode

/**
 * Two subtrees side by side ([Vertical]) or stacked ([Horizontal]), [first]
 * taking [ratio] of the space and [second] the rest. [ratio] is clamped to
 * [MIN_RATIO]..1-[MIN_RATIO] so neither child can vanish.
 */
@Serializable
data class Split(val dir: SplitDir, val ratio: Float, val first: PaneNode, val second: PaneNode) : PaneNode

/**
 * One tab: a layout [root] and which of its leaves has [focus]. An optional
 * user-given [name] overrides the generated label; null (the default, and the
 * shape of pre-rename saved JSON) means fall back to the generated one. A tab
 * made empty (Ctrl+T) has neither [root] nor [focus] until a session opens in it.
 */
@Serializable
data class Tab(val root: PaneNode? = null, val focus: Sid? = null, val name: String? = null) {
    val isEmpty: Boolean get() = root == null
}

/** The whole workspace: [tabs] and the index of the active one. */
@Serializable
data class WorkspaceState(val tabs: List<Tab> = emptyList(), val activeTab: Int = 0) {

    /** The active tab, or null when the workspace is empty. */
    val active: Tab? get() = tabs.getOrNull(activeTab)

    /** The sid focused in the active tab, or null when empty. */
    val focused: Sid? get() = active?.focus

    /** Every sid open in any tab. */
    fun openSids(): Set<Sid> = tabs.flatMap { it.root?.sids().orEmpty() }.toSet()

    /**
     * True if any tab's tree holds two leaves whose [Sid.key] collide (the string
     * a pane's SaveableStateProvider is keyed by). The model dedupes on the whole
     * [Sid] (controller + key), so two sessions on different controllers sharing a
     * key are a valid state yet would crash the render; [fromJson] repairs this on
     * load so the invariant holds for anything rendered.
     */
    fun hasDuplicateLeafKeys(): Boolean =
        tabs.any { t -> t.root?.sids().orEmpty().let { it.map(Sid::key).toSet().size != it.size } }

    /** The active tab's leaf sids, left-to-right / top-to-bottom, for keyboard focus by index. */
    fun activeSids(): List<Sid> = active?.root?.sids() ?: emptyList()

    /** Every open sid, in tab then in-tab order: the cycle order for jump-to-waiting. */
    fun allSidsOrdered(): List<Sid> = tabs.flatMap { it.root?.sids().orEmpty() }

    /**
     * Show [sid]: if it is already open, make its tab active and focus it;
     * otherwise tile it beside the active tab's focused pane, splitting in
     * [dir], with the new pane focused. An empty active tab takes it whole;
     * an empty workspace gets a first tab.
     */
    fun open(sid: Sid, dir: SplitDir = SplitDir.Vertical): WorkspaceState {
        locate(sid)?.let { return focusAt(it, sid) }
        val a = active ?: return copy(tabs = tabs + Tab(Leaf(sid), sid), activeTab = tabs.size)
        val root = a.root ?: return copy(tabs = tabs.replaceAt(activeTab, a.copy(root = Leaf(sid), focus = sid)))
        val grown = root.splitLeaf(a.focus ?: root.firstLeaf(), dir, Leaf(sid))
        return copy(tabs = tabs.replaceAt(activeTab, a.copy(root = grown, focus = sid)))
    }

    /** Open [sid] in a fresh tab (or focus it if already open). */
    fun openInNewTab(sid: Sid): WorkspaceState {
        locate(sid)?.let { return focusAt(it, sid) }
        return copy(tabs = tabs + Tab(Leaf(sid), sid), activeTab = tabs.size)
    }

    /** Add an empty tab after the others and make it active; the next [open] fills it. */
    fun newTab(): WorkspaceState = copy(tabs = tabs + Tab(), activeTab = tabs.size)

    /** Make the tab holding [sid] active and focus it; no-op if not open. */
    fun focus(sid: Sid): WorkspaceState = locate(sid)?.let { focusAt(it, sid) } ?: this

    /** Make tab [index] active, leaving its own focus. */
    fun focusTab(index: Int): WorkspaceState =
        if (index in tabs.indices) copy(activeTab = index) else this

    /**
     * Give tab [index] a [name]; a blank (or null) name reverts it to the
     * generated label. Out-of-range indices are ignored.
     */
    fun renameTab(index: Int, name: String?): WorkspaceState {
        if (index !in tabs.indices) return this
        return copy(tabs = tabs.replaceAt(index, tabs[index].copy(name = name?.trim()?.ifBlank { null })))
    }

    /**
     * Swap the sessions in two panes (dragging one pane onto another). Works
     * across tabs: a pane dropped on another tab's pane trades places with it.
     * Each tab's focus follows its session.
     */
    fun swap(a: Sid, b: Sid): WorkspaceState {
        if (a == b || a !in openSids() || b !in openSids()) return this
        fun PaneNode.swapped(): PaneNode = when (this) {
            is Leaf -> Leaf(if (sid == a) b else if (sid == b) a else sid)
            is Split -> copy(first = first.swapped(), second = second.swapped())
        }
        return copy(tabs = tabs.map { t ->
            t.copy(root = t.root?.swapped(), focus = when (t.focus) { a -> b; b -> a; else -> t.focus })
        })
    }

    /**
     * Move [sid]'s pane into tab [index] (dragging a pane onto a tab): it
     * tiles beside that tab's focused pane, split in [dir], or fills the tab
     * when it is empty. Its old tab loses it and goes if left empty. The
     * target tab becomes active, focused on it. Unchanged when [sid] is not
     * open, already in that tab, or the tab holds a session with the same
     * key (two panes with one key in a tab cannot render).
     */
    fun moveToTab(sid: Sid, index: Int, dir: SplitDir = SplitDir.Vertical): WorkspaceState {
        val from = locate(sid) ?: return this
        if (index !in tabs.indices || index == from) return this
        if (tabs[index].root?.sids().orEmpty().any { it.key == sid.key }) return this
        val left = close(sid)
        // the old tab went: the tabs after it moved down one
        val to = if (left.tabs.size < tabs.size && from < index) index - 1 else index
        val t = left.tabs[to]
        val root = t.root?.splitLeaf(t.focus ?: t.root.firstLeaf(), dir, Leaf(sid)) ?: Leaf(sid)
        return left.copy(tabs = left.tabs.replaceAt(to, t.copy(root = root, focus = sid)), activeTab = to)
    }

    /**
     * Move [sid]'s pane into a new tab after the others, made active.
     * Unchanged when [sid] is not open or is already alone in its tab.
     */
    fun moveToNewTab(sid: Sid): WorkspaceState {
        val from = locate(sid) ?: return this
        if (tabs[from].root is Leaf) return this
        val left = close(sid)
        return left.copy(tabs = left.tabs + Tab(Leaf(sid), sid), activeTab = left.tabs.size)
    }

    /** Close tab [index] whole, keeping the active tab valid. */
    fun closeTab(index: Int): WorkspaceState {
        if (index !in tabs.indices) return this
        val newTabs = tabs.filterIndexed { i, _ -> i != index }
        val newActive = (if (activeTab >= index) activeTab - 1 else activeTab).coerceIn(0, maxOf(0, newTabs.size - 1))
        return copy(tabs = newTabs, activeTab = newActive)
    }

    /**
     * Close [sid]'s pane: drop its leaf and collapse the parent split into
     * the sibling. A tab emptied this way is removed. The active tab and the
     * surviving focus are kept valid.
     */
    fun close(sid: Sid): WorkspaceState {
        val tabIndex = locate(sid) ?: return this
        val tab = tabs[tabIndex]
        val remaining = tab.root?.removeLeaf(sid)
        val newTabs: List<Tab>
        val newActive: Int
        if (remaining == null) {
            newTabs = tabs.filterIndexed { i, _ -> i != tabIndex }
            newActive = (if (activeTab > tabIndex) activeTab - 1 else activeTab).coerceIn(0, maxOf(0, newTabs.size - 1))
        } else {
            val focus = if (tab.focus == sid || tab.focus == null) remaining.firstLeaf() else tab.focus
            newTabs = tabs.replaceAt(tabIndex, tab.copy(root = remaining, focus = focus))
            newActive = activeTab
        }
        return copy(tabs = newTabs, activeTab = newActive)
    }

    /** Close every pane showing a sid in [sids] (e.g. a forgotten session). */
    fun closeAll(sids: Set<Sid>): WorkspaceState =
        sids.filter { it in openSids() }.fold(this) { ws, s -> ws.close(s) }

    /**
     * Set the [ratio] of the split at [path] in tab [tabIndex]. [path] is the
     * sequence of child indices (0 = first, 1 = second) from the root to the
     * split. A path that does not land on a split is ignored.
     */
    fun resize(tabIndex: Int, path: List<Int>, ratio: Float): WorkspaceState {
        val tab = tabs.getOrNull(tabIndex) ?: return this
        return copy(tabs = tabs.replaceAt(tabIndex, tab.copy(root = tab.root?.setRatio(path, ratio))))
    }

    private fun locate(sid: Sid): Int? = tabs.indexOfFirst { sid in it.root?.sids().orEmpty() }.takeIf { it >= 0 }

    private fun focusAt(tabIndex: Int, sid: Sid): WorkspaceState =
        copy(tabs = tabs.replaceAt(tabIndex, tabs[tabIndex].copy(focus = sid)), activeTab = tabIndex)

    fun toJson(): String = Json.encodeToString(serializer(), this)

    companion object {
        /** Parse a stored workspace; anything malformed falls back to empty. */
        fun fromJson(s: String?): WorkspaceState =
            if (s.isNullOrBlank()) WorkspaceState()
            else runCatching { Json.decodeFromString(serializer(), s) }.getOrDefault(WorkspaceState())
                .repaired()
                .let { it.copy(activeTab = it.activeTab.coerceIn(0, maxOf(0, it.tabs.size - 1))) }

        /**
         * Make a loaded workspace safe to render: within each tab, drop any leaf
         * whose [Sid.key] already appeared (keeping the first), collapsing the
         * freed splits, and drop tabs left empty. A pane's render identity is its
         * key alone, so a persisted workspace with two colliding keys in one tab
         * would crash; this guarantees the rendered tree can never hold a dup.
         */
        private fun WorkspaceState.repaired(): WorkspaceState {
            if (!hasDuplicateLeafKeys()) return this
            val fixed = tabs.mapNotNull { t ->
                val seen = HashSet<String>()
                if (t.root == null) return@mapNotNull t   // an empty tab holds no keys
                val root = t.root.dropDuplicateKeys(seen) ?: return@mapNotNull null
                val focus = if (root.sids().contains(t.focus)) t.focus else root.firstLeaf()
                t.copy(root = root, focus = focus)
            }
            return copy(tabs = fixed)
        }
    }
}

/** No pane may shrink below this fraction of its split. */
const val MIN_RATIO = 0.1f

internal fun PaneNode.sids(): List<Sid> = when (this) {
    is Leaf -> listOf(sid)
    is Split -> first.sids() + second.sids()
}

private fun PaneNode.firstLeaf(): Sid = when (this) {
    is Leaf -> sid
    is Split -> first.firstLeaf()
}

/** Replace the leaf for [target] with a split of it and [added] in [dir]. */
private fun PaneNode.splitLeaf(target: Sid, dir: SplitDir, added: PaneNode): PaneNode = when (this) {
    is Leaf -> if (sid == target) Split(dir, 0.5f, this, added) else this
    is Split -> copy(first = first.splitLeaf(target, dir, added), second = second.splitLeaf(target, dir, added))
}

/**
 * Drop any leaf whose [Sid.key] is already in [seen] (adding each kept key),
 * collapsing a split whose child is dropped into its sibling. Null if the whole
 * subtree is dropped. Used by [WorkspaceState.fromJson] to repair a persisted
 * workspace whose rendered keys would collide.
 */
private fun PaneNode.dropDuplicateKeys(seen: MutableSet<String>): PaneNode? = when (this) {
    is Leaf -> if (seen.add(sid.key)) this else null
    is Split -> {
        val f = first.dropDuplicateKeys(seen)
        val s = second.dropDuplicateKeys(seen)
        when {
            f == null -> s
            s == null -> f
            else -> copy(first = f, second = s)
        }
    }
}

/** Drop [target]'s leaf, collapsing its parent split into the sibling. Null if nothing is left. */
private fun PaneNode.removeLeaf(target: Sid): PaneNode? = when (this) {
    is Leaf -> if (sid == target) null else this
    is Split -> {
        val f = first.removeLeaf(target)
        val s = second.removeLeaf(target)
        when {
            f == null -> s
            s == null -> f
            else -> copy(first = f, second = s)
        }
    }
}

private fun PaneNode.setRatio(path: List<Int>, ratio: Float): PaneNode = when {
    this !is Split -> this
    path.isEmpty() -> copy(ratio = ratio.coerceIn(MIN_RATIO, 1f - MIN_RATIO))
    path.first() == 0 -> copy(first = first.setRatio(path.drop(1), ratio))
    path.first() == 1 -> copy(second = second.setRatio(path.drop(1), ratio))
    else -> this
}

private fun <T> List<T>.replaceAt(index: Int, value: T): List<T> =
    mapIndexed { i, old -> if (i == index) value else old }
