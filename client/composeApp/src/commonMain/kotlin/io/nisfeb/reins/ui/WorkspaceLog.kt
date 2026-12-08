package io.nisfeb.reins.ui

import io.nisfeb.reins.reins.Actions
import io.nisfeb.reins.reins.Sid

// Workspace changes as the action log records them, each with what made it
// ([by]: "close-button", "keyboard", "session-gone", ...). Each records only
// a change that happened, and returns the workspace after it.

/** [open], recorded as a pane opened (or focused, when it was open already). */
fun WorkspaceState.openBy(sid: Sid, by: String, dir: SplitDir = SplitDir.Vertical): WorkspaceState {
    val was = sid in openSids()
    return open(sid, dir).also { Actions.record(if (was) "pane.focus" else "pane.open", "sid" to sid, "by" to by, "tab" to it.activeTab + 1) }
}

/** [openInNewTab], recorded likewise. */
fun WorkspaceState.openInNewTabBy(sid: Sid, by: String): WorkspaceState {
    val was = sid in openSids()
    return openInNewTab(sid).also {
        Actions.record(if (was) "pane.focus" else "pane.open", "sid" to sid, "by" to by, "tab" to it.activeTab + 1, "newTab" to !was)
    }
}

/** [close], recorded when [sid] was open. */
fun WorkspaceState.closeBy(sid: Sid, by: String): WorkspaceState {
    if (sid !in openSids()) return this
    return close(sid).also { Actions.record("pane.close", "sid" to sid, "by" to by, "panes" to it.openSids().size) }
}

/** [newTab], recorded. */
fun WorkspaceState.newTabBy(by: String): WorkspaceState =
    newTab().also { Actions.record("tab.new", "by" to by, "tabs" to it.tabs.size) }

/** [closeTab], recorded with the panes it closed. */
fun WorkspaceState.closeTabBy(index: Int, by: String): WorkspaceState {
    val tab = tabs.getOrNull(index) ?: return this
    val panes = WorkspaceState(listOf(tab)).openSids()
    return closeTab(index).also {
        Actions.record("tab.close", "tab" to index + 1, "by" to by, "panes" to panes.size)
        panes.forEach { s -> Actions.record("pane.close", "sid" to s, "by" to "tab-close") }
    }
}

/** [renameTab], recorded as named or unnamed: never the name itself. */
fun WorkspaceState.renameTabBy(index: Int, name: String?): WorkspaceState {
    if (index !in tabs.indices) return this
    return renameTab(index, name).also { Actions.record("tab.rename", "tab" to index + 1, "named" to (it.tabs[index].name != null)) }
}

/** [swap] of two panes by a drag, recorded. */
fun WorkspaceState.swapBy(a: Sid, b: Sid): WorkspaceState =
    swap(a, b).also { if (it != this) Actions.record("pane.swap", "sid" to a, "with" to b) }

fun WorkspaceState.moveToTabBy(sid: Sid, index: Int, dir: SplitDir): WorkspaceState =
    moveToTab(sid, index, dir).also { if (it != this) Actions.record("pane.move-tab", "sid" to sid, "tab" to index) }

fun WorkspaceState.moveToNewTabBy(sid: Sid): WorkspaceState =
    moveToNewTab(sid).also { if (it != this) Actions.record("pane.move-new-tab", "sid" to sid) }

/**
 * This workspace with the panes of [forgotten] sessions closed (the ship
 * said they are gone, or the user cleared them), each recorded as closed
 * by "session-forgotten"; the same workspace when it shows none of them.
 *
 * Panes are never closed for a session merely missing from a list: a pane
 * in a tab not on screen is known only by the fetched session list, which
 * is empty at start and after a reconnect, and such panes were lost.
 */
fun WorkspaceState.closeForgotten(forgotten: Set<Sid>): WorkspaceState {
    val gone = openSids().intersect(forgotten)
    if (gone.isEmpty()) return this
    return closeAll(gone).also { after ->
        gone.forEach { Actions.record("pane.close", "sid" to it, "by" to "session-forgotten", "panes" to after.openSids().size) }
    }
}
