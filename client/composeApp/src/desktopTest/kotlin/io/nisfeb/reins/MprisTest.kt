package io.nisfeb.reins

import io.nisfeb.reins.ui.DBusMessage
import io.nisfeb.reins.ui.DBusOut
import io.nisfeb.reins.ui.Earcon
import io.nisfeb.reins.ui.MPRIS_PATH
import io.nisfeb.reins.ui.MprisPlayer
import io.nisfeb.reins.ui.QuietCheck
import io.nisfeb.reins.ui.VoiceModels
import io.nisfeb.reins.ui.Cue
import io.nisfeb.reins.ui.dbusCall
import io.nisfeb.reins.ui.dbusRead
import io.nisfeb.reins.ui.mprisAnswer
import io.nisfeb.reins.ui.pcm16
import io.nisfeb.reins.ui.sessionBusPath
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MprisTest {
    private fun call(iface: String, member: String, vararg args: String): DBusMessage {
        val body = DBusOut().apply { args.forEach { str(it) } }.bytes()
        val bytes = dbusCall(7, "org.mpris.MediaPlayer2.reins", MPRIS_PATH, iface, member, "s".repeat(args.size), body)
        return dbusRead(bytes)!!.first
    }

    @Test fun aCallIsWrittenAndReadBack() {
        val body = DBusOut().apply { str("org.mpris.MediaPlayer2.Player"); str("PlaybackStatus") }.bytes()
        val bytes = dbusCall(3, "dest.name", "/a/b", "org.freedesktop.DBus.Properties", "Get", "ss", body)
        val (m, used) = dbusRead(bytes)!!
        assertEquals(bytes.size, used)
        assertEquals(DBusMessage.CALL, m.type)
        assertEquals(3, m.serial)
        assertEquals("/a/b", m.path)
        assertEquals("org.freedesktop.DBus.Properties", m.iface)
        assertEquals("Get", m.member)
        assertEquals("ss", m.signature)
        assertEquals(listOf("org.mpris.MediaPlayer2.Player", "PlaybackStatus"), m.args)
        assertNull(dbusRead(bytes.copyOf(bytes.size - 1), bytes.size - 1), "a message cut short waits for the rest")
    }

    @Test fun aVariantIsLaidOutAsTheBusExpects() {
        val v = DBusOut().apply { variant("Playing") }.bytes()
        assertContentEquals(byteArrayOf(1, 's'.code.toByte(), 0, 0, 7, 0, 0, 0) + "Playing".toByteArray() + byteArrayOf(0), v)
        val d = DBusOut().apply { variant(1.0) }.bytes()
        assertEquals(16, d.size, "a double is aligned to 8 after its signature")
    }

    @Test fun playPauseIsATapAndPropertiesAnswer() {
        assertTrue(mprisAnswer(call("org.mpris.MediaPlayer2.Player", "PlayPause")).tap)
        assertTrue(mprisAnswer(call("org.mpris.MediaPlayer2.Player", "Pause")).tap)
        val status = mprisAnswer(call("org.freedesktop.DBus.Properties", "Get", "org.mpris.MediaPlayer2.Player", "PlaybackStatus"))
        assertEquals("v", status.signature)
        assertContentEquals(DBusOut().apply { variant("Playing") }.bytes(), status.body)
        assertEquals("a{sv}", mprisAnswer(call("org.freedesktop.DBus.Properties", "GetAll", "org.mpris.MediaPlayer2")).signature)
        assertNotNull(mprisAnswer(call("org.mpris.MediaPlayer2.Player", "Seek")).error)
        assertNotNull(mprisAnswer(call("org.freedesktop.DBus.Properties", "Get", "org.mpris.MediaPlayer2.Player", "Nope")).error)
    }

    @Test fun theBusIsFoundFromItsAddress() {
        assertEquals("/run/user/5/bus", sessionBusPath("unix:path=/run/user/5/bus", null))
        assertEquals("/tmp/a b", sessionBusPath("tcp:host=x;unix:path=/tmp/a%20b,guid=1", null))
        assertNull(sessionBusPath("unix:abstract=/tmp/x", null))
    }

    // the real session bus, where there is one: a call from busctl reaches the player as a tap
    @Test fun aRealBusCallIsATap() {
        val bus = sessionBusPath(System.getenv("DBUS_SESSION_BUS_ADDRESS"), null)
        if (bus == null || !File(bus).exists() || !File("/usr/bin/busctl").exists()) return
        val tapped = CountDownLatch(1)
        val name = "org.mpris.MediaPlayer2.reinstest${ProcessHandle.current().pid()}"
        val p = MprisPlayer(name) { tapped.countDown() }
        assertTrue(p.start())
        try {
            Thread.sleep(300)
            val status = ProcessBuilder("busctl", "--user", "get-property", name, MPRIS_PATH, "org.mpris.MediaPlayer2.Player", "PlaybackStatus")
                .redirectErrorStream(true).start().let { it.waitFor(5, TimeUnit.SECONDS); it.inputStream.readAllBytes().decodeToString().trim() }
            assertEquals("s \"Playing\"", status)
            ProcessBuilder("busctl", "--user", "call", name, MPRIS_PATH, "org.mpris.MediaPlayer2.Player", "PlayPause").start().waitFor(5, TimeUnit.SECONDS)
            assertTrue(tapped.await(5, TimeUnit.SECONDS), "PlayPause over the bus is a tap")
        } finally {
            p.stop()
        }
    }

    @Test fun tonesAreShortAndSoft() {
        for (c in Cue.entries) {
            val s = Earcon.samples(c)
            assertTrue(s.size in 1..22050, "$c is under a second")
            assertTrue(s.all { it in -0.36f..0.36f }, "$c is soft")
        }
        assertContentEquals(byteArrayOf(0, 0, -1, 127, 1, -128), pcm16(floatArrayOf(0f, 1f, -1f)))
    }

    @Test fun modelsAreCachedPerSystem() {
        assertEquals(File("/x/reins/voice"), VoiceModels.cacheDir("Linux") { if (it == "XDG_CACHE_HOME") "/x" else null })
        assertTrue(VoiceModels.cacheDir("Windows 11") { if (it == "LOCALAPPDATA") "C:/L" else null }.path.contains("reins"))
    }

    @Test fun lockAndDoNotDisturbAreReadFromTheirCommands() {
        assertTrue(QuietCheck.lockedHint("yes\n"))
        assertTrue(!QuietCheck.lockedHint("no") && !QuietCheck.lockedHint(null))
        assertTrue(QuietCheck.inhibited("b true"))
        assertTrue(!QuietCheck.inhibited("b false") && !QuietCheck.inhibited(""))
    }
}
