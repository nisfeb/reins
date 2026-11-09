package io.nisfeb.reins

import io.nisfeb.reins.ui.DialogTool
import io.nisfeb.reins.ui.dialogTool
import io.nisfeb.reins.ui.openCommand
import io.nisfeb.reins.ui.pickedPaths
import io.nisfeb.reins.ui.saveCommand
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NativeDialogsTest {
    @Test
    fun picksTheDesktopsOwnToolThenWhateverIsInstalled() {
        val both = { _: String -> true }
        assertEquals(DialogTool.KDIALOG, dialogTool("Linux", "KDE", both))
        assertEquals(DialogTool.ZENITY, dialogTool("Linux", "ubuntu:GNOME", both))
        assertEquals(DialogTool.ZENITY, dialogTool("Linux", "KDE") { it == "zenity" })
        assertEquals(DialogTool.KDIALOG, dialogTool("Linux", "GNOME") { it == "kdialog" })
        assertNull(dialogTool("Linux", "KDE") { false })
        // elsewhere AWT's dialog is the native one
        assertNull(dialogTool("Mac OS X", "", both))
        assertNull(dialogTool("Windows 11", "", both))
    }

    @Test
    fun buildsTheOpenAndSaveCommands() {
        val k = openCommand(DialogTool.KDIALOG, "Attach images", listOf("png", "jpg"), "/home/x")
        assertEquals(listOf("kdialog", "--title", "Attach images", "--multiple", "--separate-output",
            "--getopenfilename", "/home/x", "Images (*.png *.PNG *.jpg *.JPG)"), k)
        val z = openCommand(DialogTool.ZENITY, "Attach images", listOf("png"), "/home/x")
        assertTrue("--multiple" in z && "--filename=/home/x/" in z && "--file-filter=Images | *.png *.PNG" in z)
        assertEquals(listOf("kdialog", "--title", "Save session", "--getsavefilename", "/home/x/a b.md"),
            saveCommand(DialogTool.KDIALOG, "Save session", "/home/x/a b.md"))
        assertTrue("--confirm-overwrite" in saveCommand(DialogTool.ZENITY, "Save session", "/home/x/a.md"))
    }

    @Test
    fun readsWhatWasPickedAndTreatsACancelAsNothing() {
        assertEquals(listOf("/a/one.png", "/a/two with space.jpg"), pickedPaths(0, "/a/one.png\n/a/two with space.jpg\n"))
        assertEquals(emptyList(), pickedPaths(1, ""))
        assertEquals(emptyList(), pickedPaths(1, "/a/ignored.png\n"))
        assertEquals(emptyList(), pickedPaths(0, "\n"))
    }
}
