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
