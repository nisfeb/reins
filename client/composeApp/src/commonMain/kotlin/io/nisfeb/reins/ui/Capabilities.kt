package io.nisfeb.reins.ui

/**
 * Whether a plain left-tap on a transcript row opens its copy menu.
 * Android: true. There is no right mouse button, and long-press belongs
 * to text selection. Desktop: false. A left-press-drag belongs to the
 * SelectionContainer, and a row clickable would swallow it. Desktop opens
 * the menu by right-click or the hover "⋯" instead. Ported from talon's
 * ui/Capabilities.kt.
 */
expect val isTapToOpenMenuSupported: Boolean

/**
 * Whether Enter in the session composer sends. Desktop: true (Shift+Enter
 * breaks the line). Android: false, the soft keyboard's Enter inserts a
 * newline and the Send button sends.
 */
expect val isEnterToSendSupported: Boolean

/**
 * Whether Alt+A / Alt+D answer a permission prompt, so the buttons name
 * them. Desktop: true. Android: false, the buttons say plain allow/deny.
 */
expect val isAltKeyShortcutSupported: Boolean

/**
 * Whether the logged-in home is the desktop workspace (rail, toggleable
 * session pane, tiled session panes) instead of the phone's one-screen-at-a-
 * time navigation. Desktop: true. Android: false.
 */
expect val isDesktopWorkspace: Boolean

/**
 * Whether dictation runs a command the user sets (Settings shows its
 * field). Desktop: true, there is no system speech-to-text to call.
 * Android: false, the system recognizer does it.
 */
expect val isDictationByCommand: Boolean
