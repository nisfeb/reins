package io.nisfeb.reins

import io.nisfeb.reins.ui.DialogTool
import io.nisfeb.reins.ui.dialogTools
import io.nisfeb.reins.ui.openCommand
import io.nisfeb.reins.ui.pickWith
import io.nisfeb.reins.ui.pickedPaths
import io.nisfeb.reins.ui.saveCommand
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NativeDialogsTest {
    @Test
    fun triesThePortalThenTheDesktopsOwnToolThenTheOther() {
        val all = { _: String -> true }
        assertEquals(listOf(DialogTool.PORTAL, DialogTool.KDIALOG, DialogTool.ZENITY), dialogTools("Linux", "KDE", all))
        assertEquals(listOf(DialogTool.PORTAL, DialogTool.ZENITY, DialogTool.KDIALOG), dialogTools("Linux", "ubuntu:GNOME", all))
        assertEquals(listOf(DialogTool.ZENITY), dialogTools("Linux", "KDE") { it == "zenity" })
        assertEquals(emptyList(), dialogTools("Linux", "KDE") { false })
        // elsewhere AWT's dialog is the native one
        assertEquals(emptyList(), dialogTools("Mac OS X", "", all))
        assertEquals(emptyList(), dialogTools("Windows 11", "", all))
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
        // the portal goes through a script shipped with the app
        val p = openCommand(DialogTool.PORTAL, "Attach images", listOf("png", "jpg"), "/home/x")
        assertEquals(listOf("python3", "-c"), p.take(2))
        assertTrue(p[2].contains("org.freedesktop.portal.FileChooser"), "the script is on the classpath")
        assertEquals(listOf("open", "Attach images", "/home/x", "png", "jpg"), p.drop(3))
        assertEquals(listOf("save", "Save session", "/home/x/a.md"), saveCommand(DialogTool.PORTAL, "Save session", "/home/x/a.md").drop(3))
    }

    @Test
    fun readsAPickACancelAndAToolThatDidNotWork() {
        assertEquals(listOf("/a/one.png", "/a/two with space.jpg"), pickedPaths(0, "/a/one.png\n/a/two with space.jpg\n"))
        assertEquals(emptyList(), pickedPaths(1, ""))
        assertEquals(emptyList(), pickedPaths(0, "\n"))
        // no portal (3), a kdialog that cannot load its libraries (127): not a cancel
        assertNull(pickedPaths(3, ""))
        assertNull(pickedPaths(127, ""))
    }

    @Test
    fun aToolThatDoesNotWorkIsPassedOverAndACancelIsFinal() {
        val tried = mutableListOf<String>()
        val tools = listOf(DialogTool.PORTAL, DialogTool.KDIALOG, DialogTool.ZENITY)
        val cmd = { t: DialogTool -> listOf(t.name) }
        // the portal is not there, kdialog is broken, zenity answers
        assertEquals(listOf("/a.png"), pickWith(tools, cmd) { c -> tried += c[0]; if (c[0] == "ZENITY") listOf("/a.png") else null })
        assertEquals(listOf("PORTAL", "KDIALOG", "ZENITY"), tried)
        // a cancel in the first that works asks no other
        tried.clear()
        assertEquals(emptyList(), pickWith(tools, cmd) { c -> tried += c[0]; emptyList() })
        assertEquals(listOf("PORTAL"), tried)
        // none works: the caller falls back to AWT
        assertNull(pickWith(tools, cmd) { null })
        assertNull(pickWith(emptyList(), cmd) { emptyList() })
    }
}
