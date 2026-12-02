package io.nisfeb.reins.ui

import androidx.compose.ui.platform.UriHandler

// Android's own handler opens a web link in the browser.
actual fun openOutside(uri: String, fallback: UriHandler) = fallback.openUri(uri)

// On a phone a lattice link opens the lattice web app.
actual fun latticeAppHandlesUrb(): Boolean = false
