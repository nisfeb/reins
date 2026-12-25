package io.nisfeb.reins.ui

actual val isTapToOpenMenuSupported: Boolean = false

actual val isEnterToSendSupported: Boolean = true

actual val isAltKeyShortcutSupported: Boolean = true

// the property lets the headless tests draw the phone's layout
actual val isDesktopWorkspace: Boolean get() = System.getProperty("reins.layout") != "phone"

actual val isDictationByCommand: Boolean = true
