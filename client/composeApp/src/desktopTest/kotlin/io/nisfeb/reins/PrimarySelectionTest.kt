package io.nisfeb.reins

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.NativeClipboard
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.ui.WithLinuxPrimarySelection
import io.nisfeb.reins.ui.readSystemPrimarySelection
import io.nisfeb.reins.ui.writeSystemPrimarySelection
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
private class RecordingClipboard(initial: String? = "STANDARD_CLIPBOARD") : Clipboard {
    var current: String? = initial
    var reads = 0
    var writes = 0

    override suspend fun getClipEntry(): ClipEntry? {
        reads++
        return current?.let { ClipEntry(StringSelection(it)) }
    }

    override suspend fun setClipEntry(clipEntry: ClipEntry?) {
        writes++
        val t = clipEntry?.nativeClipEntry as? java.awt.datatransfer.Transferable
        current = t?.takeIf { it.isDataFlavorSupported(DataFlavor.stringFlavor) }
            ?.getTransferData(DataFlavor.stringFlavor) as? String
    }

    override val nativeClipboard: NativeClipboard
        get() = Any()
}

@OptIn(ExperimentalTestApi::class)
class PrimarySelectionTest {

    @Test
    fun dragSelectionInSelectionContainerPublishesOnlyAfterReleaseAndLeavesClipboardAlone() = runComposeUiTest {
        val clipboard = RecordingClipboard("KEEP_CLIPBOARD")
        val primaryWrites = mutableListOf<String>()

        setContent {
            CompositionLocalProvider(LocalClipboard provides clipboard) {
                WithLinuxPrimarySelection(
                    enabled = true,
                    debounceMs = 100L,
                    writePrimary = { primaryWrites += it },
                    readPrimary = { primaryWrites.lastOrNull() },
                ) {
                    SelectionContainer {
                        Text(
                            "hello world from reins",
                            modifier = Modifier.testTag("selectable").padding(8.dp),
                        )
                    }
                }
            }
        }

        // Start a mouse drag across the text and pause mid-drag without releasing.
        onNodeWithTag("selectable").performMouseInput {
            moveTo(Offset(10f, centerY))
            press(MouseButton.Primary)
            moveTo(Offset(centerX, centerY))
        }
        mainClock.advanceTimeBy(250)
        waitForIdle()
        assertEquals(emptyList(), primaryWrites, "dragging must not spam PRIMARY before release")

        // Finish the drag (release).
        onNodeWithTag("selectable").performMouseInput {
            moveTo(Offset(right - 10f, centerY))
            release(MouseButton.Primary)
        }
        // Still inside debounce window -> not written yet.
        mainClock.advanceTimeBy(50)
        waitForIdle()
        assertEquals(emptyList(), primaryWrites, "should respect debounce after release")

        // Past debounce -> published once.
        mainClock.advanceTimeBy(100)
        waitForIdle()
        assertEquals(1, primaryWrites.size, "expected exactly one PRIMARY write after drag release")
        assertTrue(primaryWrites.single().isNotEmpty(), "PRIMARY write should contain selected text")
        assertEquals("KEEP_CLIPBOARD", clipboard.current)
        assertEquals(0, clipboard.writes, "CLIPBOARD must never be modified")
    }

    @Test
    fun clearingSelectionDoesNotClearPrimaryAndReselectingRepublishes() = runComposeUiTest {
        val primaryWrites = mutableListOf<String>()

        setContent {
            WithLinuxPrimarySelection(
                enabled = true,
                debounceMs = 100L,
                writePrimary = { primaryWrites += it },
            ) {
                Column {
                    SelectionContainer {
                        Text("alpha beta gamma", modifier = Modifier.testTag("text").padding(8.dp))
                    }
                    Text("outside", modifier = Modifier.testTag("outside").padding(8.dp))
                }
            }
        }

        // Drag to select text.
        onNodeWithTag("text").performMouseInput {
            moveTo(Offset(10f, centerY))
            press(MouseButton.Primary)
            moveTo(Offset(right - 10f, centerY))
            release(MouseButton.Primary)
        }
        mainClock.advanceTimeBy(150)
        waitForIdle()
        assertEquals(1, primaryWrites.size)
        val firstSelected = primaryWrites.single()
        assertTrue(firstSelected.isNotEmpty())

        // Click elsewhere to clear selection: PRIMARY must NOT be cleared.
        onNodeWithTag("outside").performClick()
        mainClock.advanceTimeBy(200)
        waitForIdle()
        assertEquals(1, primaryWrites.size, "clearing selection must not overwrite PRIMARY")

        // Drag to select again: must republish to PRIMARY (even if text matches prior selection).
        onNodeWithTag("text").performMouseInput {
            moveTo(Offset(10f, centerY))
            press(MouseButton.Primary)
            moveTo(Offset(right - 10f, centerY))
            release(MouseButton.Primary)
        }
        mainClock.advanceTimeBy(150)
        waitForIdle()
        assertEquals(2, primaryWrites.size, "re-selecting after clearing should publish again")
        assertEquals(firstSelected, primaryWrites.last())
    }

    @Test
    fun keyboardSelectionInTextFieldDebouncesAndLeavesClipboardAlone() = runComposeUiTest {
        val clipboard = RecordingClipboard("KEEP_CLIPBOARD")
        val primaryWrites = mutableListOf<String>()

        setContent {
            CompositionLocalProvider(LocalClipboard provides clipboard) {
                WithLinuxPrimarySelection(
                    enabled = true,
                    debounceMs = 100L,
                    writePrimary = { primaryWrites += it },
                ) {
                    var value by remember { mutableStateOf(TextFieldValue("abcdef", TextRange(0))) }
                    BasicTextField(
                        value = value,
                        onValueChange = { value = it },
                        modifier = Modifier.testTag("field").fillMaxWidth(),
                    )
                }
            }
        }

        // Focus at start, then rapidly press Shift+Right 4 times (faster than 100 ms debounce).
        onNodeWithTag("field").performClick()
        waitForIdle()
        onNodeWithTag("field").performKeyInput {
            pressKey(Key.MoveHome)
        }
        waitForIdle()

        repeat(4) {
            onNodeWithTag("field").performKeyInput {
                withKeyDown(Key.ShiftLeft) {
                    pressKey(Key.DirectionRight)
                }
            }
            mainClock.advanceTimeBy(30)
            waitForIdle()
        }
        assertEquals(emptyList(), primaryWrites, "rapid Shift+Arrow steps should stay debounced")

        mainClock.advanceTimeBy(150)
        waitForIdle()
        assertEquals(listOf("abcd"), primaryWrites, "settled keyboard selection should publish once")
        assertEquals("KEEP_CLIPBOARD", clipboard.current)
        assertEquals(0, clipboard.writes)
    }

    @Test
    fun passwordFieldSelectionDoesNotLeakToPrimary() = runComposeUiTest {
        val primaryWrites = mutableListOf<String>()

        setContent {
            WithLinuxPrimarySelection(
                enabled = true,
                debounceMs = 50L,
                writePrimary = { primaryWrites += it },
            ) {
                var value by remember { mutableStateOf(TextFieldValue("super-secret", TextRange(0))) }
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.testTag("pw").fillMaxWidth(),
                )
            }
        }

        onNodeWithTag("pw").performClick()
        onNodeWithTag("pw").performKeyInput {
            withKeyDown(Key.CtrlLeft) { pressKey(Key.A) }
        }
        mainClock.advanceTimeBy(200)
        waitForIdle()
        assertEquals(emptyList(), primaryWrites, "password selection must never be published to PRIMARY")
    }

    @Test
    fun initialPreselectedFieldDoesNotClobberPrimaryOnMount() = runComposeUiTest {
        val primaryWrites = mutableListOf<String>()

        setContent {
            WithLinuxPrimarySelection(
                enabled = true,
                debounceMs = 50L,
                writePrimary = { primaryWrites += it },
            ) {
                var value by remember { mutableStateOf(TextFieldValue("preselected", TextRange(0, 11))) }
                BasicTextField(
                    value = value,
                    onValueChange = { value = it },
                    modifier = Modifier.testTag("pre").fillMaxWidth(),
                )
            }
        }

        mainClock.advanceTimeBy(200)
        waitForIdle()
        assertEquals(emptyList(), primaryWrites, "initial pre-selection on mount must not overwrite PRIMARY")
    }

    @Test
    fun disabledGateLeavesPrimaryAndMiddleClickUntouched() = runComposeUiTest {
        val primaryWrites = mutableListOf<String>()
        var text by mutableStateOf("abc")

        setContent {
            WithLinuxPrimarySelection(
                enabled = false,
                debounceMs = 50L,
                writePrimary = { primaryWrites += it },
                readPrimary = { "FROM_PRIMARY" },
            ) {
                Column {
                    SelectionContainer {
                        Text("selectable text", modifier = Modifier.testTag("sel").padding(8.dp))
                    }
                    BasicTextField(
                        value = text,
                        onValueChange = { text = it },
                        modifier = Modifier.testTag("edit").fillMaxWidth(),
                    )
                }
            }
        }

        onNodeWithTag("sel").performMouseInput {
            moveTo(Offset(10f, centerY))
            press(MouseButton.Primary)
            moveTo(Offset(right - 10f, centerY))
            release(MouseButton.Primary)
        }
        onNodeWithTag("edit").performMouseInput {
            moveTo(center)
            press(MouseButton.Tertiary)
            release(MouseButton.Tertiary)
        }
        mainClock.advanceTimeBy(200)
        waitForIdle()
        assertEquals(emptyList(), primaryWrites)
        assertEquals("abc", text)
    }

    @Test
    fun middleClickPastesPrimaryIntoEditableFieldWithoutTouchingClipboard() = runComposeUiTest {
        val clipboard = RecordingClipboard("CLIPBOARD_VALUE")
        var value by mutableStateOf(TextFieldValue("hello ", TextRange(6)))

        setContent {
            CompositionLocalProvider(LocalClipboard provides clipboard) {
                WithLinuxPrimarySelection(
                    enabled = true,
                    debounceMs = 50L,
                    readPrimary = { "linux-primary" },
                ) {
                    BasicTextField(
                        value = value,
                        onValueChange = { value = it },
                        modifier = Modifier.testTag("edit").fillMaxWidth(),
                    )
                }
            }
        }

        onNodeWithTag("edit").performMouseInput {
            moveTo(center)
            press(MouseButton.Tertiary)
            release(MouseButton.Tertiary)
        }
        waitUntil(timeoutMillis = 2_000) { value.text == "hello linux-primary" }
        assertEquals("hello linux-primary", value.text)
        assertEquals("CLIPBOARD_VALUE", clipboard.current)
        assertEquals(0, clipboard.reads, "middle-click paste must not read CLIPBOARD")
        assertEquals(0, clipboard.writes, "middle-click paste must not write CLIPBOARD")
    }

    @Test
    fun middleClickDoesNotModifyReadOnlyField() = runComposeUiTest {
        val clipboard = RecordingClipboard("CLIPBOARD_VALUE")
        var value by mutableStateOf(TextFieldValue("locked", TextRange(6)))

        setContent {
            CompositionLocalProvider(LocalClipboard provides clipboard) {
                WithLinuxPrimarySelection(
                    enabled = true,
                    debounceMs = 50L,
                    readPrimary = { "injected" },
                ) {
                    BasicTextField(
                        value = value,
                        onValueChange = { value = it },
                        readOnly = true,
                        modifier = Modifier.testTag("ro").fillMaxWidth(),
                    )
                }
            }
        }

        onNodeWithTag("ro").performMouseInput {
            moveTo(center)
            press(MouseButton.Tertiary)
            release(MouseButton.Tertiary)
        }
        mainClock.advanceTimeBy(150)
        waitForIdle()
        assertEquals("locked", value.text)
        assertEquals("CLIPBOARD_VALUE", clipboard.current)
        assertEquals(0, clipboard.writes)
    }

    @Test
    fun systemPrimarySelectionDoesNotTouchSystemClipboardOnLinux() = runBlocking {
        if (!isLinux) return@runBlocking
        val toolkit = Toolkit.getDefaultToolkit()
        if (toolkit.systemSelection == null) return@runBlocking

        val clipBefore = runCatching {
            val cb = toolkit.systemClipboard
            val contents = cb.getContents(null)
            if (contents != null && contents.isDataFlavorSupported(DataFlavor.stringFlavor)) {
                contents.getTransferData(DataFlavor.stringFlavor) as? String
            } else {
                null
            }
        }.getOrNull()

        val marker = "reins-primary-test — café 日本語"
        writeSystemPrimarySelection(marker)
        assertEquals(marker, readSystemPrimarySelection())

        val clipAfter = runCatching {
            val cb = toolkit.systemClipboard
            val contents = cb.getContents(null)
            if (contents != null && contents.isDataFlavorSupported(DataFlavor.stringFlavor)) {
                contents.getTransferData(DataFlavor.stringFlavor) as? String
            } else {
                null
            }
        }.getOrNull()
        assertEquals(clipBefore, clipAfter, "writing PRIMARY must never alter CLIPBOARD")
    }

    @Test
    fun longMultiStepDragOnlyPublishesOnceOnRelease() = runComposeUiTest {
        val primaryWrites = mutableListOf<String>()
        val longText = (1..40).joinToString("\n") { "line $it: the quick brown fox jumps over the lazy dog" }

        setContent {
            WithLinuxPrimarySelection(
                enabled = true,
                debounceMs = 100L,
                writePrimary = { primaryWrites += it },
            ) {
                SelectionContainer {
                    Text(longText, modifier = Modifier.padding(8.dp).testTag("long"))
                }
            }
        }

        onNodeWithTag("long").performMouseInput {
            moveTo(Offset(2f, 8f))
            press(MouseButton.Primary)
            val steps = 30
            for (i in 1..steps) {
                val y = 8f + (bottom - 16f) * i / steps
                moveTo(Offset(right - 8f, y))
            }
        }
        mainClock.advanceTimeBy(300)
        waitForIdle()
        assertEquals(emptyList(), primaryWrites, "long active drag must never emit intermediate PRIMARY writes")

        onNodeWithTag("long").performMouseInput {
            release(MouseButton.Primary)
        }
        mainClock.advanceTimeBy(150)
        waitForIdle()
        assertEquals(1, primaryWrites.size, "long drag should publish exactly once after release")
        assertTrue(primaryWrites.single().contains("line 2:"), "expected multi-line selection, got: ${primaryWrites.single().take(80)}")
        assertTrue(primaryWrites.single().length > 100, "expected long selection, got len=${primaryWrites.single().length}")
    }

    @Test
    fun mouseDragUpdatesRealX11PrimaryVisibleToExternalTools() = runComposeUiTest {
        if (!isLinux) return@runComposeUiTest
        val toolkit = Toolkit.getDefaultToolkit()
        if (toolkit.systemSelection == null) return@runComposeUiTest

        val clipBefore = runCatching {
            val contents = toolkit.systemClipboard.getContents(null)
            if (contents != null && contents.isDataFlavorSupported(DataFlavor.stringFlavor)) {
                contents.getTransferData(DataFlavor.stringFlavor) as? String
            } else null
        }.getOrNull()

        setContent {
            WithLinuxPrimarySelection(enabled = true, debounceMs = 50L) {
                SelectionContainer {
                    Text(
                        "highlight-to-speak phrase",
                        modifier = Modifier.testTag("real-primary").padding(8.dp),
                    )
                }
            }
        }

        onNodeWithTag("real-primary").performMouseInput {
            moveTo(Offset(8f, centerY))
            press(MouseButton.Primary)
            moveTo(Offset(right - 8f, centerY))
            release(MouseButton.Primary)
        }
        mainClock.advanceTimeBy(100)
        waitForIdle()

        // Allow Dispatchers.IO write to complete and verify via AWT + external xsel if available.
        var observed: String? = null
        waitUntil(timeoutMillis = 2_000) {
            observed = runBlocking { readSystemPrimarySelection() }
            observed?.contains("highlight-to-speak") == true
        }
        assertTrue(observed?.contains("highlight-to-speak") == true, "expected PRIMARY to contain selected phrase, got: $observed")

        val xsel = runCatching {
            val p = ProcessBuilder("xsel", "-op").start()
            val out = p.inputStream.bufferedReader().readText()
            if (p.waitFor() == 0) out else null
        }.getOrNull()
        if (xsel != null) {
            assertEquals(observed, xsel, "external xsel -op must observe the exact PRIMARY selection")
        }

        val clipAfter = runCatching {
            val contents = toolkit.systemClipboard.getContents(null)
            if (contents != null && contents.isDataFlavorSupported(DataFlavor.stringFlavor)) {
                contents.getTransferData(DataFlavor.stringFlavor) as? String
            } else null
        }.getOrNull()
        assertEquals(clipBefore, clipAfter, "CLIPBOARD must remain unchanged")
    }
}
