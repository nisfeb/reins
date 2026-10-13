package io.nisfeb.reins

import kotlin.test.Test
import kotlin.test.assertEquals

class DesktopNotifyTest {
    @Test
    fun gvariantStringQuotesEscapes() {
        assertEquals("'plain'", gvariantString("plain"))
        assertEquals("'it\\'s'", gvariantString("it's"))
        assertEquals("'a\\\\b'", gvariantString("a\\b"))
        assertEquals("'one\\ntwo'", gvariantString("one\ntwo"))
    }

    @Test
    fun notifyCallNamesTheFreedesktopMethod() {
        val cmd = freedesktopNotifyCommand("t", "b")
        assertEquals("gdbus", cmd.first())
        assertEquals("org.freedesktop.Notifications.Notify", cmd[cmd.indexOf("--method") + 1])
        assertEquals(listOf("reins", "0", "''", "'t'", "'b'", "[]", "{}", "8000"), cmd.takeLast(8))
    }
}
