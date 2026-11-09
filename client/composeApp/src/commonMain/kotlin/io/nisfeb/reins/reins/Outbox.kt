package io.nisfeb.reins.reins

import io.nisfeb.reins.ui.PendingImage
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** A send waiting for a connection is kept across restarts this long; older, it is dropped when read back. */
const val OUTBOX_MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000

/**
 * The most image bytes one waiting send may carry and still be kept
 * across a restart. One over it waits in memory alone (and says so, see
 * [persists]): the whole file is rewritten at every change.
 */
const val OUTBOX_IMAGE_MAX_BYTES = 4 * 1024 * 1024

/** Whether [this] is kept across a restart while it waits for a connection: its images are small enough. */
fun TurnSend.persists(): Boolean = images.sumOf { it.bytes.size.toLong() } <= OUTBOX_IMAGE_MAX_BYTES

/** An image of a [SavedSend]; [data] is its bytes in base64. */
@Serializable
data class SavedImage(val mime: String, val data: String)

/**
 * A send waiting for a connection, as the outbox's file keeps it: its
 * session ([controller] and [key]) and host, its [cid] (the same after a
 * restart, so the ship's queue still knows one that landed), and what
 * [TurnSend] carries of it.
 */
@Serializable
data class SavedSend(
    val controller: String,
    val key: String,
    val host: String,
    val text: String,
    val typed: String = text,
    val cid: String,
    val createdAt: Long,
    val startedAt: Long = createdAt,
    val tried: Boolean = false,
    val from: Long = 0,
    val images: List<SavedImage> = emptyList(),
)

/** One ship's outbox file; [ship] is whose, checked when read. */
@Serializable
data class SavedOutbox(val v: Int = 1, val ship: String, val sends: List<SavedSend> = emptyList())

/** What [OutboxFile.load] found: the sends to restore, how many were too old, and whether the file could not be read. */
data class OutboxLoad(val sends: List<SavedSend> = emptyList(), val expired: Int = 0, val corrupt: Boolean = false)

/**
 * What of [sends] the outbox's file holds, oldest first: each send
 * waiting for a connection, and each on its way from the outbox (still
 * kept until its send settles, as one a poke went for). Not one whose
 * images are too large (see [persists]).
 */
fun outboxToSave(sends: Map<Sid, List<TurnSend>>): List<Pair<Sid, TurnSend>> =
    sends.flatMap { (s, l) -> l.map { s to it } }
        .filter { (_, t) -> (t.state == SendState.Offline || (t.state == SendState.Pending && t.waited)) && t.persists() }
        .sortedBy { it.second.id }
        .map { (s, t) -> s to if (t.state == SendState.Pending) t.copy(state = SendState.Offline, tried = true) else t }

@OptIn(ExperimentalEncodingApi::class)
fun savedSend(sid: Sid, t: TurnSend) = SavedSend(
    sid.controller, sid.key, t.host, t.text, t.typed, t.cid, t.createdAt, t.startedAt, t.tried, t.from,
    t.images.map { SavedImage(it.mime, Base64.encode(it.bytes)) },
)

/** [s] back as a send waiting for a connection, with [id] (ids are the store's own, new at each start). */
@OptIn(ExperimentalEncodingApi::class)
fun restoredSend(s: SavedSend, id: Long) = TurnSend(
    id, s.text, s.images.map { PendingImage(it.mime, Base64.decode(it.data)) }, s.startedAt, SendState.Offline,
    cid = s.cid, host = s.host, tried = s.tried, from = s.from, typed = s.typed, createdAt = s.createdAt, waited = true,
)

/**
 * The outbox on disk: one JSON file per logged-in ship under [dir]
 * (`<patp>.json`), so one ship's waiting sends are never another's.
 * Written whole to a temp file and renamed over, owner only. Nothing
 * here throws: a file that cannot be read is moved aside (`.bad`) and
 * the outbox starts empty; a write that fails leaves the last one.
 */
class OutboxFile(private val dir: File) {
    private val lock = Any()

    private fun file(ship: String) = File(dir, ship.filter { it.isLetterOrDigit() || it == '~' || it == '-' }.ifEmpty { "ship" } + ".json")

    /** [ship]'s waiting sends, oldest first, without those made over [maxAgeMs] before [now]. */
    fun load(ship: String, now: Long, maxAgeMs: Long = OUTBOX_MAX_AGE_MS): OutboxLoad = synchronized(lock) {
        val f = file(ship)
        if (!f.exists()) return OutboxLoad()
        val read = runCatching {
            JSON.decodeFromString(SavedOutbox.serializer(), f.readText()).also {
                require(it.ship == ship) { "another ship's outbox" }
                it.sends.forEach { s -> s.images.forEach { i -> decodable(i) } }
            }
        }.getOrElse {
            // kept aside to look at, out of the way of the next write
            runCatching {
                Files.move(f.toPath(), File(dir, "${f.name}.bad").toPath(), StandardCopyOption.REPLACE_EXISTING)
            }.onFailure { runCatching { f.delete() } }
            return OutboxLoad(corrupt = true)
        }
        val (kept, old) = read.sends.partition { now - it.createdAt <= maxAgeMs }
        OutboxLoad(kept, old.size)
    }

    /** Keep [sends] as [ship]'s outbox; none, and the file goes. */
    fun save(ship: String, sends: List<SavedSend>) = synchronized(lock) {
        runCatching {
            val f = file(ship)
            if (sends.isEmpty()) { Files.deleteIfExists(f.toPath()); return@runCatching }
            dir.mkdirs()
            ownerOnly(dir, dir = true)
            // write a temp file and rename it over, so a crash mid-write
            // never leaves half an outbox
            val tmp = File(dir, "${f.name}.tmp")
            tmp.writeText(JSON.encodeToString(SavedOutbox.serializer(), SavedOutbox(ship = ship, sends = sends)))
            ownerOnly(tmp, dir = false)
            Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }
        Unit
    }

    @OptIn(ExperimentalEncodingApi::class)
    private fun decodable(i: SavedImage) { Base64.decode(i.data) }

    /** Mode 0600 for a file, 0700 for a directory; best effort (a non-POSIX filesystem keeps its own). */
    private fun ownerOnly(f: File, dir: Boolean) {
        runCatching {
            val perms = mutableSetOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)
            if (dir) perms += PosixFilePermission.OWNER_EXECUTE
            Files.setPosixFilePermissions(f.toPath(), perms)
        }
    }

    private companion object {
        val JSON = Json { ignoreUnknownKeys = true }
    }
}
