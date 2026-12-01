package io.nisfeb.reins.ui

import java.io.File
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Paths

/*
 * A headset's play/pause on Linux. A Bluetooth headset's buttons (a tap on
 * the glasses) reach the desktop as media keys, and the desktop hands
 * those to the media player in front: an MPRIS player on the session
 * D-Bus. So while hands-free is on, reins is one, named
 * org.mpris.MediaPlayer2.reins, and its Play, Pause and PlayPause are a
 * tap. D-Bus is spoken here directly over its Unix socket: only the little
 * the bus and an MPRIS player need.
 */

/** A D-Bus object path, a signature and an unsigned 32-bit value, told apart from plain strings and ints. */
internal data class DBusPath(val path: String)
internal data class DBusSig(val sig: String)
internal data class DBusU32(val v: Int)

/** D-Bus wire format, little-endian, written at [base] bytes into a message (alignment counts from its start). */
internal class DBusOut(private val base: Int = 0) {
    private var b = ByteArray(256)
    var size = 0
        private set

    fun bytes(): ByteArray = b.copyOf(size)

    fun put(x: Int) {
        if (size == b.size) b = b.copyOf(b.size * 2)
        b[size++] = x.toByte()
    }

    fun pad(a: Int) { while ((base + size) % a != 0) put(0) }
    fun u32(v: Int) { pad(4); for (i in 0 until 4) put(v shr (8 * i)) }
    fun i64(v: Long) { pad(8); for (i in 0 until 8) put((v shr (8 * i)).toInt()) }
    private fun raw(bytes: ByteArray) = bytes.forEach { put(it.toInt()) }
    fun str(s: String) { val u = s.toByteArray(); u32(u.size); raw(u); put(0) }
    fun sig(s: String) { val u = s.toByteArray(); put(u.size); raw(u); put(0) }

    private fun setU32(at: Int, v: Int) { for (i in 0 until 4) b[at + i] = (v shr (8 * i)).toByte() }

    /** An array of elements aligned to [align], written by [body]. */
    fun array(align: Int, body: () -> Unit) {
        u32(0)
        val at = size - 4
        pad(align)
        val start = size
        body()
        setU32(at, size - start)
    }

    fun value(v: Any) {
        when (v) {
            is String -> str(v)
            is DBusPath -> str(v.path)
            is DBusSig -> sig(v.sig)
            is DBusU32 -> u32(v.v)
            is Boolean -> u32(if (v) 1 else 0)
            is Int -> u32(v)
            is Long -> i64(v)
            is Double -> i64(java.lang.Double.doubleToRawLongBits(v))
            is List<*> -> array(4) { v.forEach { str(it as String) } }
            is Map<*, *> -> array(8) { v.forEach { (k, x) -> pad(8); str(k as String); variant(x!!) } }
            else -> error("no D-Bus type for ${v::class.simpleName}")
        }
    }

    fun variant(v: Any) { sig(signatureOf(v)); value(v) }

    companion object {
        fun signatureOf(v: Any): String = when (v) {
            is String -> "s"
            is DBusPath -> "o"
            is DBusSig -> "g"
            is DBusU32 -> "u"
            is Boolean -> "b"
            is Int -> "i"
            is Long -> "x"
            is Double -> "d"
            is List<*> -> "as"
            is Map<*, *> -> "a{sv}"
            else -> error("no D-Bus type for ${v::class.simpleName}")
        }
    }
}

/** A message read off the bus: its header fields, and the strings at the head of its body. */
internal data class DBusMessage(
    val type: Int,
    val flags: Int,
    val serial: Int,
    val path: String? = null,
    val iface: String? = null,
    val member: String? = null,
    val sender: String? = null,
    val signature: String = "",
    val replySerial: Int? = null,
    val args: List<String> = emptyList(),
) {
    companion object {
        const val CALL = 1
        const val RETURN = 2
        const val ERROR = 3
        const val SIGNAL = 4
        const val NO_REPLY = 0x1
    }
}

/** A whole message: [type], header [fields] (code to value), and a body already written. */
internal fun dbusMessage(type: Int, serial: Int, fields: List<Pair<Int, Any>>, signature: String = "", body: ByteArray = ByteArray(0)): ByteArray {
    val h = DBusOut()
    h.put('l'.code); h.put(type); h.put(0); h.put(1)
    h.u32(body.size); h.u32(serial)
    val all = if (signature.isEmpty()) fields else fields + (8 to DBusSig(signature))
    h.array(8) { for ((code, v) in all) { h.pad(8); h.put(code); h.sig(DBusOut.signatureOf(v)); h.value(v) } }
    h.pad(8)
    return h.bytes() + body
}

/** A message's parts, for [dbusMessage]: a call. */
internal fun dbusCall(serial: Int, dest: String, path: String, iface: String, member: String, signature: String = "", body: ByteArray = ByteArray(0)) =
    dbusMessage(DBusMessage.CALL, serial, listOf(1 to DBusPath(path), 2 to iface, 3 to member, 6 to dest), signature, body)

/** Reads D-Bus wire format from [b], either byte order, alignment counted from its start. */
private class DBusIn(val b: ByteArray, var pos: Int, val le: Boolean) {
    fun align(a: Int) { while (pos % a != 0) pos++ }
    fun u8() = b[pos++].toInt() and 0xff
    fun u32(): Int {
        align(4)
        val v = (0 until 4).fold(0) { acc, i -> acc or ((b[pos + i].toInt() and 0xff) shl (8 * (if (le) i else 3 - i))) }
        pos += 4
        return v
    }
    fun str(): String { val n = u32(); val s = String(b, pos, n); pos += n + 1; return s }
    fun sig(): String { val n = u8(); val s = String(b, pos, n); pos += n + 1; return s }
}

/** Splits one message off the front of [b] (which starts at a message): the message and its length, or null when incomplete. */
internal fun dbusRead(b: ByteArray, len: Int = b.size): Pair<DBusMessage, Int>? {
    if (len < 16) return null
    val le = b[0] == 'l'.code.toByte()
    val head = DBusIn(b, 4, le)
    val bodyLen = head.u32()
    val serial = head.u32()
    val fieldsLen = head.u32()
    val bodyAt = 16 + (fieldsLen + 7) / 8 * 8
    val total = bodyAt + bodyLen
    if (len < total) return null
    val f = DBusIn(b, 16, le)
    var path: String? = null; var iface: String? = null; var member: String? = null
    var sender: String? = null; var signature = ""; var reply: Int? = null
    while (f.pos < 16 + fieldsLen) {
        f.align(8)
        val code = f.u8()
        val sig = f.sig()
        val v: Any = when (sig) {
            "o", "s" -> f.str()
            "g" -> f.sig()
            "u" -> f.u32()
            else -> return null   // no other type is used in a header
        }
        when (code) {
            1 -> path = v as String
            2 -> iface = v as String
            3 -> member = v as String
            5 -> reply = v as Int
            7 -> sender = v as String
            8 -> signature = v as String
        }
    }
    // the body's leading strings: the arguments of the calls answered here
    val args = mutableListOf<String>()
    val body = DBusIn(b, bodyAt, le)
    for (c in signature) {
        if (c != 's' && c != 'o') break
        args += body.str()
    }
    return DBusMessage(b[1].toInt(), b[2].toInt(), serial, path, iface, member, sender, signature, reply, args) to total
}

/** What a call to the player gets back: a body (with its signature), or a D-Bus error name. */
internal data class MprisAnswer(val signature: String = "", val body: ByteArray = ByteArray(0), val error: String? = null, val tap: Boolean = false)

internal const val MPRIS_PATH = "/org/mpris/MediaPlayer2"
private const val ROOT = "org.mpris.MediaPlayer2"
private const val PLAYER = "org.mpris.MediaPlayer2.Player"
private const val PROPS = "org.freedesktop.DBus.Properties"

/** The player's properties, by interface: a player always "playing", so the desktop sends its keys here. */
internal val MPRIS_PROPERTIES: Map<String, Map<String, Any>> = mapOf(
    ROOT to mapOf(
        "CanQuit" to false, "CanRaise" to false, "HasTrackList" to false, "Identity" to "reins",
        "SupportedUriSchemes" to emptyList<String>(), "SupportedMimeTypes" to emptyList<String>(),
    ),
    PLAYER to mapOf(
        "PlaybackStatus" to "Playing", "LoopStatus" to "None", "Rate" to 1.0, "Shuffle" to false,
        "Metadata" to mapOf<String, Any>(
            "mpris:trackid" to DBusPath("/io/nisfeb/reins/HandsFree"), "xesam:title" to "Hands-free", "xesam:artist" to listOf("reins"),
        ),
        "Volume" to 1.0, "Position" to 0L, "MinimumRate" to 1.0, "MaximumRate" to 1.0,
        "CanGoNext" to false, "CanGoPrevious" to false, "CanPlay" to true, "CanPause" to true, "CanSeek" to false, "CanControl" to true,
    ),
)

private val INTROSPECTION = """
<!DOCTYPE node PUBLIC "-//freedesktop//DTD D-BUS Object Introspection 1.0//EN" "http://www.freedesktop.org/standards/dbus/1.0/introspect.dtd">
<node>
  <interface name="$ROOT"><method name="Raise"/><method name="Quit"/></interface>
  <interface name="$PLAYER"><method name="Play"/><method name="Pause"/><method name="PlayPause"/><method name="Stop"/><method name="Next"/><method name="Previous"/></interface>
  <interface name="$PROPS">
    <method name="Get"><arg type="s" direction="in"/><arg type="s" direction="in"/><arg type="v" direction="out"/></method>
    <method name="GetAll"><arg type="s" direction="in"/><arg type="a{sv}" direction="out"/></method>
    <method name="Set"><arg type="s" direction="in"/><arg type="s" direction="in"/><arg type="v" direction="in"/></method>
  </interface>
  <interface name="org.freedesktop.DBus.Introspectable"><method name="Introspect"><arg type="s" direction="out"/></method></interface>
</node>
""".trim()

/** The player's answer to [call]; [MprisAnswer.tap] when it was the headset's button. */
internal fun mprisAnswer(call: DBusMessage): MprisAnswer {
    if (call.path != MPRIS_PATH) return MprisAnswer(error = "org.freedesktop.DBus.Error.UnknownObject")
    fun body(signature: String, write: DBusOut.() -> Unit) = MprisAnswer(signature, DBusOut().apply(write).bytes())
    return when (call.iface to call.member) {
        PLAYER to "PlayPause", PLAYER to "Play", PLAYER to "Pause" -> MprisAnswer(tap = true)
        PLAYER to "Stop", PLAYER to "Next", PLAYER to "Previous", ROOT to "Raise", ROOT to "Quit",
        "org.freedesktop.DBus.Peer" to "Ping", PROPS to "Set" -> MprisAnswer()
        "org.freedesktop.DBus.Introspectable" to "Introspect" -> body("s") { str(INTROSPECTION) }
        PROPS to "Get" -> {
            val v = MPRIS_PROPERTIES[call.args.getOrNull(0)]?.get(call.args.getOrNull(1))
                ?: return MprisAnswer(error = "org.freedesktop.DBus.Error.InvalidArgs")
            body("v") { variant(v) }
        }
        PROPS to "GetAll" -> body("a{sv}") { value(MPRIS_PROPERTIES[call.args.getOrNull(0)].orEmpty()) }
        else -> MprisAnswer(error = "org.freedesktop.DBus.Error.UnknownMethod")
    }
}

/** The session bus's socket path, from [address] (DBUS_SESSION_BUS_ADDRESS), else the usual place for [uid]. */
internal fun sessionBusPath(address: String?, uid: Int?): String? {
    for (a in address.orEmpty().split(';')) {
        if (!a.startsWith("unix:")) continue
        val path = a.removePrefix("unix:").split(',').firstOrNull { it.startsWith("path=") }?.removePrefix("path=") ?: continue
        return java.net.URLDecoder.decode(path.replace("+", "%2B"), Charsets.UTF_8)
    }
    return uid?.let { "/run/user/$it/bus" }?.takeIf { File(it).exists() }
}

/**
 * The MPRIS player while hands-free is on. [onTap] is called, on its own
 * thread, for each Play, Pause or PlayPause.
 */
internal class MprisPlayer(private val name: String = "$ROOT.reins", private val onTap: () -> Unit) {
    @Volatile private var ch: SocketChannel? = null
    private var serial = 0

    private fun uid(): Int? = runCatching { Files.getAttribute(Paths.get("/proc/self"), "unix:uid") as Int }.getOrNull()

    /** Join the session bus as the player; false (and logged) when there is no bus. */
    fun start(): Boolean {
        val uid = uid()
        val path = sessionBusPath(System.getenv("DBUS_SESSION_BUS_ADDRESS"), uid)
            ?: run { HeadsetLog.problem("taps: no session bus"); return false }
        return runCatching {
            val c = SocketChannel.open(UnixDomainSocketAddress.of(path))
            ch = c
            val hexUid = (uid ?: 0).toString().toByteArray().joinToString("") { "%02x".format(it) }
            write(c, byteArrayOf(0) + "AUTH EXTERNAL $hexUid\r\n".toByteArray())
            val ok = line(c)
            check(ok.startsWith("OK")) { "the bus refused: $ok" }
            write(c, "BEGIN\r\n".toByteArray())
            write(c, dbusCall(++serial, "org.freedesktop.DBus", "/org/freedesktop/DBus", "org.freedesktop.DBus", "Hello"))
            val request = DBusOut().apply { str(name); u32(4) }   // 4: don't queue for the name
            write(c, dbusCall(++serial, "org.freedesktop.DBus", "/org/freedesktop/DBus", "org.freedesktop.DBus", "RequestName", "su", request.bytes()))
            Thread({ serve(c) }, "reins-mpris").apply { isDaemon = true; start() }
            HeadsetLog.add("taps: listening as an MPRIS player")
            true
        }.getOrElse { HeadsetLog.problem("taps: couldn't join the session bus: ${it.message ?: it}"); stop(); false }
    }

    fun stop() {
        val c = ch ?: return
        ch = null
        runCatching { c.close() }
    }

    private fun write(c: SocketChannel, bytes: ByteArray) {
        val buf = ByteBuffer.wrap(bytes)
        while (buf.hasRemaining()) c.write(buf)
    }

    private fun line(c: SocketChannel): String {
        val sb = StringBuilder()
        val one = ByteBuffer.allocate(1)
        while (true) {
            one.clear()
            if (c.read(one) <= 0) break
            val ch = one.get(0).toInt().toChar()
            if (ch == '\n') break
            if (ch != '\r') sb.append(ch)
        }
        return sb.toString()
    }

    private fun serve(c: SocketChannel) {
        var buf = ByteArray(1 shl 14)
        var have = 0
        try {
            while (ch === c) {
                if (have == buf.size) buf = buf.copyOf(buf.size * 2)
                val n = c.read(ByteBuffer.wrap(buf, have, buf.size - have))
                if (n < 0) break
                have += n
                while (true) {
                    val (msg, used) = dbusRead(buf, have) ?: break
                    System.arraycopy(buf, used, buf, 0, have - used)
                    have -= used
                    when {
                        msg.type == DBusMessage.RETURN && msg.replySerial == 2 -> HeadsetLog.add("taps: player name ${if (msg.signature == "u") "asked for" else "refused"}")
                        msg.type == DBusMessage.ERROR -> HeadsetLog.problem("taps: bus error for call ${msg.replySerial}")
                        msg.type == DBusMessage.CALL -> answer(c, msg)
                    }
                }
            }
        } catch (e: Exception) {
            if (ch === c) HeadsetLog.problem("taps: bus connection lost: ${e.message ?: e}")
        }
    }

    private fun answer(c: SocketChannel, call: DBusMessage) {
        val a = mprisAnswer(call)
        if (a.tap) { HeadsetLog.add("taps: ${call.member}"); runCatching { onTap() } }
        if (call.flags and DBusMessage.NO_REPLY != 0) return
        val to = call.sender ?: return
        val reply = if (a.error != null) {
            dbusMessage(DBusMessage.ERROR, ++serial, listOf(4 to a.error, 5 to DBusU32(call.serial), 6 to to))
        } else {
            dbusMessage(DBusMessage.RETURN, ++serial, listOf(5 to DBusU32(call.serial), 6 to to), a.signature, a.body)
        }
        write(c, reply)
    }
}
