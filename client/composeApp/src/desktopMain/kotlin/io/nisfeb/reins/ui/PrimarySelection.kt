package io.nisfeb.reins.ui

import androidx.compose.foundation.ContextMenuState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.LocalTextContextMenu
import androidx.compose.foundation.text.TextContextMenu
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.NativeClipboard
import io.nisfeb.reins.isLinux
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection

/** Debounce after selection changes settle before publishing to Linux PRIMARY. */
internal const val PRIMARY_SELECTION_DEBOUNCE_MS = 100L

private val primaryWriteMutex = Mutex()

/**
 * Publish [text] to the X11/XWayland PRIMARY selection (`Toolkit.systemSelection`)
 * without touching the standard CLIPBOARD (`Toolkit.systemClipboard`).
 */
internal suspend fun writeSystemPrimarySelection(text: String) {
    if (text.isEmpty()) return
    primaryWriteMutex.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                Toolkit.getDefaultToolkit().systemSelection
                    ?.setContents(StringSelection(text), null)
            }
        }
    }
}

/**
 * Read plain text from the X11/XWayland PRIMARY selection (`Toolkit.systemSelection`)
 * without touching the standard CLIPBOARD.
 */
internal suspend fun readSystemPrimarySelection(): String? = withContext(Dispatchers.IO) {
    runCatching {
        val sel = Toolkit.getDefaultToolkit().systemSelection ?: return@runCatching null
        val contents = sel.getContents(null) ?: return@runCatching null
        if (!contents.isDataFlavorSupported(DataFlavor.stringFlavor)) return@runCatching null
        contents.getTransferData(DataFlavor.stringFlavor) as? String
    }.getOrNull()
}

/**
 * Wraps Compose's [Clipboard] so middle-click paste can supply text from Linux
 * PRIMARY to [TextContextMenu.TextManager.paste] without ever reading or writing
 * the system CLIPBOARD buffer.
 */
@OptIn(ExperimentalComposeUiApi::class)
internal class PrimaryPasteClipboard(
    private val delegate: Clipboard,
) : Clipboard {
    private var overrideEntry: ClipEntry? = null

    fun withPrimaryPaste(text: String, block: () -> Unit) {
        overrideEntry = ClipEntry(StringSelection(text))
        try {
            block()
        } finally {
            overrideEntry = null
        }
    }

    override suspend fun getClipEntry(): ClipEntry? {
        overrideEntry?.let { entry ->
            overrideEntry = null
            return entry
        }
        return delegate.getClipEntry()
    }

    override suspend fun setClipEntry(clipEntry: ClipEntry?) =
        delegate.setClipEntry(clipEntry)

    override val nativeClipboard: NativeClipboard
        get() = delegate.nativeClipboard
}

/**
 * Installs Linux PRIMARY selection publishing and middle-click paste for all
 * Compose [SelectionContainer], [BasicTextField], and [OutlinedTextField]
 * instances under [content].
 *
 * On Compose Desktop 1.11.x (`ComposeFoundationFlags.isNewContextMenuEnabled == false`),
 * every selectable text container and text field routes through [LocalTextContextMenu],
 * giving us a single window-wide hook without touching individual screens.
 *
 * Non-Linux platforms (macOS/Windows) bypass this wrapper completely.
 */
@OptIn(ExperimentalFoundationApi::class)
@Suppress("DEPRECATION")
@Composable
fun WithLinuxPrimarySelection(
    enabled: Boolean = isLinux,
    debounceMs: Long = PRIMARY_SELECTION_DEBOUNCE_MS,
    writePrimary: suspend (String) -> Unit = ::writeSystemPrimarySelection,
    readPrimary: suspend () -> String? = ::readSystemPrimarySelection,
    content: @Composable () -> Unit,
) {
    if (!enabled) {
        content()
        return
    }
    val baseClipboard = LocalClipboard.current
    val baseMenu = LocalTextContextMenu.current
    val primaryClipboard = remember(baseClipboard) { PrimaryPasteClipboard(baseClipboard) }
    val primaryMenu = remember(baseMenu, primaryClipboard, debounceMs, writePrimary, readPrimary) {
        PrimarySelectionTextContextMenu(
            delegate = baseMenu,
            clipboard = primaryClipboard,
            debounceMs = debounceMs,
            writePrimary = writePrimary,
            readPrimary = readPrimary,
        )
    }
    CompositionLocalProvider(
        LocalClipboard provides primaryClipboard,
        LocalTextContextMenu provides primaryMenu,
        content = content,
    )
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Suppress("DEPRECATION")
private class PrimarySelectionTextContextMenu(
    private val delegate: TextContextMenu,
    private val clipboard: PrimaryPasteClipboard,
    private val debounceMs: Long,
    private val writePrimary: suspend (String) -> Unit,
    private val readPrimary: suspend () -> String?,
) : TextContextMenu {

    @Composable
    override fun Area(
        textManager: TextContextMenu.TextManager,
        state: ContextMenuState,
        content: @Composable () -> Unit,
    ) {
        var pointerDown by remember(textManager) { mutableStateOf(false) }
        val windowFocused = LocalWindowInfo.current.isWindowFocused
        LaunchedEffect(windowFocused) {
            if (!windowFocused) pointerDown = false
        }

        // Observe selection changes once pointer drag ends (or after keyboard
        // selection settles). While pointerDown is true we skip reading
        // textManager.selectedText entirely so long drags do zero work per pixel.
        LaunchedEffect(textManager, debounceMs, writePrimary) {
            var pending: Job? = null
            snapshotFlow {
                if (pointerDown) null else readCopyableSelection(textManager)
            }
                .distinctUntilChanged()
                .drop(1) // never clobber PRIMARY from a dialog's initial pre-selection
                .collect { selected ->
                    pending?.cancel()
                    if (!selected.isNullOrEmpty()) {
                        pending = launch {
                            delay(debounceMs)
                            writePrimary(selected)
                        }
                    }
                }
        }

        val scope = rememberCoroutineScope()
        delegate.Area(textManager, state) {
            Box(
                modifier = Modifier
                    // Track primary-button / touch press state on Final pass so we
                    // never consume events and always see SelectionContainer /
                    // TextField updates after Main has processed them.
                    .pointerInput(textManager) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Final)
                                val down = event.buttons.isPrimaryPressed ||
                                    event.changes.any { it.pressed && it.type == PointerType.Touch }
                                if (pointerDown != down) pointerDown = down
                            }
                        }
                    }
                    // Middle-click paste from PRIMARY into editable text fields
                    // (SelectionContainer has textManager.paste == null).
                    .pointerInput(textManager, clipboard, readPrimary) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Main)
                                if (event.changes.any { it.isConsumed }) continue
                                if (event.type == PointerEventType.Press &&
                                    event.button == PointerButton.Tertiary &&
                                    textManager.paste != null
                                ) {
                                    event.changes.forEach { it.consume() }
                                    scope.launch {
                                        val text = readPrimary()
                                        if (!text.isNullOrEmpty()) {
                                            clipboard.withPrimaryPaste(text) {
                                                textManager.paste?.execute()
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    },
                propagateMinConstraints = true,
            ) {
                content()
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Suppress("DEPRECATION")
private fun readCopyableSelection(textManager: TextContextMenu.TextManager): String =
    runCatching {
        // copy.enabled is false for collapsed selections and password fields.
        if (textManager.copy?.enabled == true) textManager.selectedText.text else ""
    }.getOrDefault("")
