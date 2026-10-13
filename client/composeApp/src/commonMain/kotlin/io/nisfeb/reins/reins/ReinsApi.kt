package io.nisfeb.reins.reins

import io.nisfeb.reins.urbit.SettingsLink
import io.nisfeb.reins.urbit.UrbitChannel
import io.nisfeb.reins.urbit.UrbitEvent
import io.nisfeb.reins.urbit.UrbitSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.shareIn
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import java.io.IOException

/**
 * HTTP + Eyre-channel client for the `reins` agent.
 *
 * Scries read state over the session's authenticated HTTP client. Pokes and
 * subscriptions ride a single long-lived [UrbitChannel] opened lazily on first
 * use — Eyre multiplexes every poke/subscribe for this client over that one
 * SSE connection, so a session-scoped channel matches the agent's lifetime.
 *
 * Fact routing: Urbit's SSE facts are NOT tagged with the originating
 * subscription id on the [UrbitChannel.events] flow (the channel exposes a
 * single shared event stream, mirroring talon's repo). We therefore correlate
 * `reins-update` facts to a session by parsing each event and keeping only
 * those whose `sid` matches the requested session. This is safe because
 * [parseUpdate] returns null for non-`reins-update` JSON and the sid match is
 * exact.
 *
 * Shared SSE (F1): all [openSession] flows fan out from ONE upstream
 * collection of [UrbitChannel.events]. That single collection acks each event
 * exactly once (in [sharedEvents]'s `onEach`), so N concurrent sessions do not
 * produce N firehoses or N-fold acks. The upstream is started lazily by the
 * first subscriber and (per [SharingStarted.WhileSubscribed]) torn down when
 * the last one leaves. [close] cancels the scope that owns the shared flow.
 */
class ReinsApi(private val session: UrbitSession) : SessionFeed, SettingsLink {

    // One channel for the life of this client; opened on first poke/subscribe.
    private val channel: UrbitChannel by lazy { session.openChannel() }

    // Owns the shared upstream SSE collection (F1). close() cancels it.
    private val apiScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * A multicast frame: a raw SSE body, or the death of the stream itself.
     *
     * A plain SharedFlow<UrbitEvent> SWALLOWS termination: when the SSE drops,
     * the upstream exception kills only the sharing coroutine (under the
     * apiScope SupervisorJob) and collectors just park forever — the store's
     * reconnect/error machinery never fires. Materializing death as a [Dead]
     * frame lets every derived flow see it and throw locally.
     */
    private sealed interface StreamEvent {
        data class Fact(val body: JsonElement) : StreamEvent
        data class Dead(val cause: Throwable?) : StreamEvent
    }

    /**
     * The single, shared event stream. Created once and multicast to every
     * [openSession]/[openTasks] collector via [shareIn]. The lone upstream
     * collector acks each event exactly once (in [onEach], before fan-out) —
     * acking must NOT happen per-session or each event would be acked once per
     * subscriber. SSE failure or a clean server close is emitted as [StreamEvent.Dead]
     * (never on cancellation — that's our own teardown).
     */
    private val sharedEvents: SharedFlow<StreamEvent> =
        channel.events()
            .onEach { event -> event.id?.let { channel.ack(it) } }
            .map<UrbitEvent, StreamEvent> { StreamEvent.Fact(it.body) }
            .onCompletion { cause -> if (cause == null) emit(StreamEvent.Dead(null)) }
            .catch { emit(StreamEvent.Dead(it)) }
            // replay > 0: a session's collector attaches to this shared stream
            // only when ReinsStore starts collecting openSession's flow, which
            // happens just after the start-session poke. A fast first fact (the
            // host's "running"/backlog) can land in the gap between the SSE GET
            // opening and that collector attaching; with replay=0 it would be
            // dropped and the store would wait forever. A small replay buffer
            // re-delivers those just-missed facts. The store's seq bookkeeping
            // dedups any fact a collector thus sees twice. replayExpiration=0
            // also clears a buffered Dead the instant sharing stops, so a
            // reconnecting collector restarts the upstream (fresh SSE GET; a
            // channel PUT recreates the channel server-side if the ship rebooted)
            // instead of replaying the stale corpse.
            .shareIn(apiScope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), replay = 64)

    /**
     * The shared stream as live fact bodies; throws when the stream dies so
     * downstream collectors (ReinsStore's reconnect loop / session error
     * markers) actually observe the breakage.
     */
    private fun liveFacts(): Flow<JsonElement> =
        sharedEvents.map { ev ->
            when (ev) {
                is StreamEvent.Dead -> throw IOException("event stream closed", ev.cause)
                is StreamEvent.Fact -> ev.body
            }
        }

    /**
     * Is [body] Eyre's `{"id":N,"response":"quit"}` frame for subscription
     * [subId]? A kick arrives as a quit, carries no `"json"` payload, and would
     * otherwise be silently dropped by the fact parsers — the exact silent-freeze
     * this layer exists to prevent.
     */
    private fun isQuit(body: JsonElement, subId: Long): Boolean {
        val o = body as? JsonObject ?: return false
        return (o["response"] as? JsonPrimitive)?.contentOrNull == "quit" &&
            (o["id"] as? JsonPrimitive)?.longOrNull == subId
    }

    /** The error of Eyre's subscribe nack for [subId], if [body] is one. */
    private fun nackOf(body: JsonElement, subId: Long): String? {
        val o = body as? JsonObject ?: return null
        if ((o["response"] as? JsonPrimitive)?.contentOrNull != "subscribe") return null
        if ((o["id"] as? JsonPrimitive)?.longOrNull != subId) return null
        val err = o["err"] ?: return null
        return (err as? JsonPrimitive)?.contentOrNull ?: err.toString()
    }

    // -- Scries -------------------------------------------------------------
    // session.openChannel().scry(app, path) builds /~/scry/<app><path>.json,
    // so paths here begin with "/" and omit the .json suffix.

    override suspend fun devices(): List<Device> = deviceInfo().devices

    override suspend fun deviceInfo(): DeviceInfo =
        parseDeviceInfo(channel.scry("reins", "/devices"))

    /** Harness status + its advertised agents. [ship] scopes to a remote harness. */
    override suspend fun inventory(ship: String?): Pair<String, List<AgentDesc>> {
        val path = if (ship != null) "/inventory/$ship" else "/inventory"
        val inv = parseInventory(channel.scry("reins", path))
            ?: error("inventory$path: malformed response")
        return inv.harness to inv.agents
    }

    override suspend fun sessions(): List<SessionSummary> =
        parseSessions(channel.scry("reins", "/sessions"))

    override suspend fun sessionLog(sid: Sid, from: Long): List<LogEntry> =
        parseLogEntries(
            channel.scry("reins", "/session/${sid.controller}/${sid.key}/log/$from"),
        )

    override suspend fun dispatch(): Dispatch = parseDispatch(channel.scry("reins", "/dispatch"))

    override suspend fun tasks(): List<Task> =
        parseTasks(channel.scry("reins", "/tasks"))

    override suspend fun taskHost(): TaskHost =
        parseTaskHost(channel.scry("reins", "/task-host"))

    // -- Pokes --------------------------------------------------------------

    /** Poke `reins-do`: wraps [command] for [host] in the reins-do envelope. */
    override suspend fun do_(host: String, command: JsonObject) {
        channel.poke("reins", "reins-do", reinsDo(host, command))
    }

    /** Poke `reins-admin`: `{action, ship}`. */
    override suspend fun admin(action: String, ship: String) {
        channel.poke("reins", "reins-admin", adminAction(action, ship))
    }

    override suspend fun forgetFinished(olderThanDays: Int?) {
        channel.poke("reins", "reins-admin", adminForgetFinished(olderThanDays))
    }

    override suspend fun openForgotten(): Flow<List<Sid>> = watch("reins", "/sessions").map { parseForgotten(it) }

    override suspend fun updateHarness(ship: String, key: String, force: Boolean) {
        channel.poke("reins", "reins-admin", adminUpdateHarness(ship, key, force))
    }

    /** Poke `reins-task-do`: add a new task. */
    override suspend fun addTask(project: String, item: String, assignee: Assignee, cwd: String) {
        channel.poke("reins", "reins-task-do", taskAdd(project, item, assignee, cwd))
    }

    /** Poke `reins-task-do`: set a task's status (`open`/`done`/`cancelled`). */
    override suspend fun setTaskStatus(id: String, status: String) {
        channel.poke("reins", "reins-task-do", taskSetStatus(id, status))
    }

    /** Poke `reins-task-do`: delete a task. */
    override suspend fun deleteTask(id: String) {
        channel.poke("reins", "reins-task-do", taskDelete(id))
    }

    /** Poke `reins-admin`: designate (or, with null, clear) the task host. */
    override suspend fun setTaskHost(host: String?) {
        channel.poke("reins", "reins-admin", adminSetTaskHost(host))
    }

    /** Poke `reins-admin`: set (or, with null, clear) the dispatch tick interval. */
    override suspend fun setTick(interval: String?) {
        channel.poke("reins", "reins-admin", adminSetTick(interval))
    }

    // -- Subscription -------------------------------------------------------

    /**
     * Subscribe to a session's update path, AWAIT the subscribe PUT, then
     * return a flow of its `reins-update` facts.
     *
     * Subscribe-before-poke (F2): this suspends until [UrbitChannel.subscribe]'s
     * PUT has completed on the wire, so a caller that pokes start-session only
     * after [openSession] returns is guaranteed the watch is registered first
     * (the controller's on-watch backlog replay depends on that ordering).
     *
     * The returned flow filters the SHARED event stream (F1) by [sid]; it never
     * opens its own SSE connection and never acks (the shared collector does).
     */
    override suspend fun openSession(sid: Sid): Flow<SessionUpdate> = openSessionFrom(sid, 0)

    /** [openSession], replaying only the log from seq [from] (a v0.1.8 ship's path). */
    override suspend fun openSessionFrom(sid: Sid, from: Long): Flow<SessionUpdate> {
        // A reopen after a drop: drop the old subscription first so retries do
        // not pile duplicate watches onto the ship (best-effort, like openTasks).
        sessionSubIds.remove(sid)?.let { runCatching { channel.unsubscribe(it) } }
        val path = "/session/${sid.controller}/${sid.key}" + if (from > 0) "/$from" else ""
        val subId = channel.subscribe("reins", path)
        sessionSubIds[sid] = subId
        return liveFacts()
            .mapNotNull { body ->
                // a kick of THIS subscription surfaces as a throw so the store's
                // session error marker fires instead of the view freezing.
                if (isQuit(body, subId)) throw IOException("session subscription kicked")
                nackOf(body, subId)?.let { throw SubscribeRefused(it) }
                parseUpdate(factPayload(body) ?: return@mapNotNull null)
            }
            .filter { it.sid == sid }
    }

    override suspend fun closeSession(sid: Sid) {
        sessionSubIds.remove(sid)?.let { runCatching { channel.unsubscribe(it) } }
    }

    // The live subscription id per session, so a reopen can drop the old one.
    private val sessionSubIds = java.util.concurrent.ConcurrentHashMap<Sid, Long>()

    // The live /tasks subscription id. Only touched from openTasks, whose sole
    // caller is ReinsStore's single-threaded reconnect loop.
    private var taskSubId: Long? = null

    /**
     * Subscribe to `/tasks`, AWAIT the subscribe PUT, then return a flow of its
     * decoded `reins-task-update` facts. Like [openSession] it filters the
     * SHARED event stream (F1) — `reins-task-update` facts decode via
     * [parseTaskUpdate]; non-task facts yield null and are dropped. A quit for
     * this subscription, or stream death, THROWS out of the returned flow so
     * the store's reconnect loop actually observes the drop.
     *
     * Called repeatedly by the reconnect loop, so the previous subscription is
     * dropped first — otherwise every retry piles one more live /tasks
     * subscription onto the ship. Best-effort: an unsubscribe of an id the ship
     * no longer knows (or a dead channel) is harmless.
     */
    override suspend fun openTasks(): Flow<TaskUpdate> {
        taskSubId?.let { runCatching { channel.unsubscribe(it) } }
        taskSubId = null
        val subId = channel.subscribe("reins", "/tasks")
        taskSubId = subId
        return liveFacts().mapNotNull { body ->
            if (isQuit(body, subId)) throw IOException("/tasks subscription kicked")
            parseTaskUpdate(factPayload(body) ?: return@mapNotNull null)
        }
    }

    // -- Other agents (talon's %settings, %contacts) ------------------------

    override suspend fun scry(app: String, path: String): JsonElement = channel.scry(app, path)

    override suspend fun poke(app: String, mark: String, json: JsonElement) {
        channel.poke(app, mark, json)
    }

    // The live subscription id per watched app+path, so a rewatch drops the old one.
    private val watchSubIds = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * Subscribe to [app] at [path], AWAIT the subscribe PUT, then return that
     * subscription's fact payloads off the SHARED event stream (F1), matched
     * by the subscription id Eyre puts on each diff. A kick, a nack or stream
     * death throws out of the flow.
     */
    override suspend fun watch(app: String, path: String): Flow<JsonElement> {
        val key = "$app$path"
        watchSubIds.remove(key)?.let { runCatching { channel.unsubscribe(it) } }
        val subId = channel.subscribe(app, path)
        watchSubIds[key] = subId
        return liveFacts().mapNotNull { body ->
            if (isQuit(body, subId)) throw IOException("$key subscription kicked")
            nackOf(body, subId)?.let { throw SubscribeRefused(it) }
            val o = body as? JsonObject ?: return@mapNotNull null
            if ((o["id"] as? JsonPrimitive)?.longOrNull != subId) return@mapNotNull null
            factPayload(body)
        }
    }

    /**
     * Extract the agent fact from an Eyre channel SSE event. A %fact arrives
     * as `{"id":N,"json":<fact>,"mark":"reins-update","response":"diff"}` — the
     * actual `reins-update` payload is nested under `"json"`. Poke/subscribe
     * ack frames (`{"ok":"ok",…}`) and non-diff responses have no `"json"`
     * object and yield null, so they are dropped before parsing.
     */
    private fun factPayload(body: JsonElement): JsonElement? =
        (body as? JsonObject)?.get("json")

    /** Cancel the scope owning the shared SSE collection. Call on client teardown. */
    fun close() {
        apiScope.cancel()
    }
}
