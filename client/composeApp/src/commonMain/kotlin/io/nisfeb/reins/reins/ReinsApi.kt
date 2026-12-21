package io.nisfeb.reins.reins

import io.nisfeb.reins.urbit.ChannelDeleted
import io.nisfeb.reins.urbit.SettingsLink
import io.nisfeb.reins.urbit.UrbitChannel
import io.nisfeb.reins.urbit.UrbitEvent
import io.nisfeb.reins.urbit.UrbitSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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
 * Fact routing: every flow reads the one shared event stream, and Eyre
 * tags each diff with the id of the subscription it answers. A flow keeps
 * only its own subscription's frames, by that id, before decoding anything,
 * so N followed sessions do not each fully parse every fact.
 *
 * Shared SSE (F1): all [openSession] flows fan out from ONE upstream
 * collection of [UrbitChannel.events], which acks what it reads (coalesced,
 * off the delivery path), so N concurrent sessions do not produce N
 * firehoses or N-fold acks. The upstream is started lazily by the
 * first subscriber and (per [SharingStarted.WhileSubscribed]) torn down when
 * the last one leaves. [close] cancels the scope that owns the shared flow.
 */
class ReinsApi(
    private val session: UrbitSession,
    /** How long a poke waits for Eyre's ack before the channel is presumed dead. */
    private val ackTimeoutMs: Long = POKE_ACK_TIMEOUT_MS,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : SessionFeed, SettingsLink {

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
     * One Eyre channel and its shared event stream. A channel that dies
     * (its stream ends or fails, every subscription on it is kicked, or a
     * poke goes unacked: Eyre clogs a channel whose stream is not read, as
     * on a backgrounded phone, and drops its subscriptions) is replaced by
     * a fresh one under a new id; see [replace].
     */
    private inner class Conn {
        val channel: UrbitChannel = session.openChannel()

        // Live subscription ids on this channel, and how many were kicked.
        val subs: MutableSet<Long> = java.util.concurrent.ConcurrentHashMap.newKeySet()
        val kicked = java.util.concurrent.atomic.AtomicInteger()

        // Sent to when this channel is replaced: its stream ends in a Dead.
        val kill = kotlinx.coroutines.channels.Channel<Unit>(1)

        /**
         * The single, shared event stream, multicast to every collector via
         * [shareIn]. Its lone upstream collection is the only one, so the
         * channel's own acks (see [UrbitChannel.events]) go once per event,
         * never once per subscriber; an ack that fails does not end it. SSE
         * failure, a clean server close, or this channel's replacement is
         * emitted as [StreamEvent.Dead], after which the stream stops.
         */
        val events: SharedFlow<StreamEvent> = merge(
            channel.events()
                .map<UrbitEvent, StreamEvent> { StreamEvent.Fact(it.body) }
                .onCompletion { cause -> if (cause == null) emit(StreamEvent.Dead(null)) }
                .catch { emit(StreamEvent.Dead(it)) },
            kill.receiveAsFlow().map { StreamEvent.Dead(IOException("channel replaced")) },
        )
            // decided before the frame goes out, so collectors see a kick
            // before the Dead its replacement brings
            .onEach { ev ->
                when (ev) {
                    is StreamEvent.Dead -> replace(this, "stream-ended")
                    is StreamEvent.Fact -> {
                        // a lone kicked subscription resubscribes by itself;
                        // every one of several kicked means the channel went
                        quitId(ev.body)?.let { id ->
                            if (subs.remove(id) && kicked.incrementAndGet() >= 2 && subs.isEmpty()) replace(this, "all-kicked")
                        }
                        nackedId(ev.body)?.let { subs.remove(it) }
                    }
                }
            }
            .transformWhile { emit(it); it !is StreamEvent.Dead }
            // replay > 0: a session's collector attaches to this shared stream
            // only when ReinsStore starts collecting openSession's flow, which
            // happens just after the start-session poke. A fast first fact (the
            // host's "running"/backlog) can land in the gap between the SSE GET
            // opening and that collector attaching; with replay=0 it would be
            // dropped and the store would wait forever. A small replay buffer
            // re-delivers those just-missed facts. The store's seq bookkeeping
            // dedups any fact a collector thus sees twice.
            .shareIn(apiScope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), replay = 64)

        suspend fun subscribe(app: String, path: String, onId: (Long) -> Unit = {}): Long =
            channel.subscribe(app, path) { subs.add(it); onId(it) }

        suspend fun unsubscribe(id: Long) {
            subs.remove(id)
            channel.unsubscribe(id)
        }
    }

    private val connLock = Any()
    @Volatile private var current: Conn? = null

    /** The live channel, opened on first use. */
    private val conn: Conn
        get() = current ?: synchronized(connLock) { current ?: Conn().also { current = it } }

    private val _reconnected = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Fires when a dead channel has been replaced: dropped feeds may retry at once. */
    val reconnected: SharedFlow<Unit> = _reconnected.asSharedFlow()

    // Replacement pacing: at most one per [gapMs], the gap doubling (to a
    // cap) while replacements keep coming; none in the background.
    @Volatile private var foreground = true
    private var pendingInBackground: Conn? = null
    private var lastReplaceAt = 0L
    private var gapMs = REPLACE_MIN_GAP_MS
    private var replaceScheduled = false

    /**
     * Replace [dead] with a fresh channel, if it is still the live one and
     * the pacing allows; otherwise once it does (or, in the background, once
     * the app is back). Its stream ends with a Dead, so every feed on it
     * resubscribes on the new one, and Eyre is asked to drop it.
     */
    private fun replace(dead: Conn, why: String) {
        synchronized(connLock) {
            if (current !== dead) return
            if (!foreground) {
                if (pendingInBackground !== dead) Actions.record("channel.replace-deferred", "why" to why, "until" to "foreground")
                pendingInBackground = dead
                return
            }
            val now = clock()
            val wait = lastReplaceAt + gapMs - now
            if (lastReplaceAt != 0L && wait > 0) {
                if (!replaceScheduled) {
                    replaceScheduled = true
                    Actions.record("channel.replace-deferred", "why" to why, "waitMs" to wait)
                    apiScope.launch {
                        kotlinx.coroutines.delay(wait)
                        synchronized(connLock) { replaceScheduled = false }
                        replace(dead, why)
                    }
                }
                return
            }
            gapMs = if (lastReplaceAt != 0L && now - lastReplaceAt < 2 * gapMs) {
                (gapMs * 2).coerceAtMost(REPLACE_MAX_GAP_MS)
            } else REPLACE_MIN_GAP_MS
            lastReplaceAt = now
            current = Conn()
            Actions.record("channel.replace", "why" to why, "nextGapMs" to gapMs)
        }
        dead.kill.trySend(Unit)
        apiScope.launch { runCatching { dead.channel.delete() } }
        _reconnected.tryEmit(Unit)
    }

    /**
     * Whether the app is in the foreground. In the background nothing is
     * replaced (the OS may have frozen us; the stream will look dead); on
     * return a replacement asked for meanwhile goes ahead, and so does one
     * for a stream gone quiet while away.
     */
    fun setForeground(on: Boolean) {
        val pending = synchronized(connLock) {
            foreground = on
            if (on) pendingInBackground.also { pendingInBackground = null } else null
        }
        Actions.record("app.foreground", "on" to on)
        if (!on) return
        pending?.let { replace(it, "deferred") }
        checkStale()
    }

    /**
     * Replace the channel if its stream went quiet (no byte, not even Eyre's
     * heartbeat) for too long, as after the app was away.
     */
    fun checkStale(now: Long = clock()) {
        val c = current ?: return
        if (resumeShouldReconnect(c.channel.streamOpen, c.channel.lastActivityAt, now)) replace(c, "stale")
    }

    /** The live channel's stream, as the connection pip reads it. */
    fun channelStatus(): ChannelStatus {
        val c = current?.channel
        val replacing = synchronized(connLock) { replaceScheduled || pendingInBackground != null }
        return ChannelStatus(c?.streamOpen == true, c?.lastActivityAt ?: 0L, c?.everOpened == true, replacing, c?.createdAt)
    }

    /** The subscription id of an Eyre subscribe nack, if [body] is one. */
    private fun nackedId(body: JsonElement): Long? {
        val o = body as? JsonObject ?: return null
        if ((o["response"] as? JsonPrimitive)?.contentOrNull != "subscribe" || o["err"] == null) return null
        return (o["id"] as? JsonPrimitive)?.longOrNull
    }

    /** The request id an Eyre frame answers (a diff's subscription), if any. */
    private fun frameId(body: JsonElement): Long? =
        ((body as? JsonObject)?.get("id") as? JsonPrimitive)?.longOrNull

    /** The subscription id of an Eyre quit frame, if [body] is one. */
    private fun quitId(body: JsonElement): Long? {
        val o = body as? JsonObject ?: return null
        if ((o["response"] as? JsonPrimitive)?.contentOrNull != "quit") return null
        return (o["id"] as? JsonPrimitive)?.longOrNull
    }

    /**
     * [c]'s stream as live fact bodies; throws when the stream dies so
     * downstream collectors (ReinsStore's reconnect loop / session error
     * markers) actually observe the breakage.
     */
    private fun liveFacts(c: Conn): Flow<JsonElement> =
        c.events.map { ev ->
            when (ev) {
                is StreamEvent.Dead -> throw IOException("event stream closed", ev.cause)
                is StreamEvent.Fact -> ev.body
            }
        }

    /**
     * Poke once on [c] and wait for Eyre's ack: [PokeOutcome.Acked], or
     * [PokeOutcome.NoAck] when none came within [ackTimeoutMs] of the PUT
     * finishing (or the stream died first), or [PokeOutcome.NotSent] when
     * the PUT itself failed (the ship could not be reached). A nack throws
     * [PokeRefused]: the ship got it and said no. A channel deleted before
     * the PUT went (replaced since [c] was picked) throws [ChannelDeleted]:
     * nothing was sent.
     */
    private suspend fun pokeOnce(c: Conn, app: String, mark: String, json: JsonElement): PokeOutcome =
        withContext(Dispatchers.IO) {
            coroutineScope {
                val acks = kotlinx.coroutines.channels.Channel<Pair<Long, String?>>(kotlinx.coroutines.channels.Channel.UNLIMITED)
                fun listen() = launch(start = CoroutineStart.UNDISPATCHED) {
                    c.events.collect { ev ->
                        when (ev) {
                            is StreamEvent.Fact -> pokeAckOf(ev.body)?.let { acks.trySend(it) }
                            is StreamEvent.Dead -> acks.close()
                        }
                    }
                }
                // On a channel the ship has, listen before the poke goes out so a
                // fast ack is not missed. A fresh one does not exist until this
                // PUT creates it (a GET first would 404), so the stream opens
                // after; Eyre holds the ack until it does.
                var listener = if (c.channel.created) listen() else null
                try {
                    val id = try {
                        c.channel.poke(app, mark, json)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: ChannelDeleted) {
                        throw e // nothing went: the caller may send it elsewhere
                    } catch (e: Exception) {
                        return@coroutineScope PokeOutcome.NotSent
                    }
                    if (listener == null) listener = listen()
                    // the clock starts once the PUT (an image turn's, too) is up
                    withTimeoutOrNull(ackTimeoutMs) {
                        for ((ackId, err) in acks) {
                            if (ackId != id) continue
                            if (err != null) throw PokeRefused(err)
                            return@withTimeoutOrNull PokeOutcome.Acked
                        }
                        PokeOutcome.NoAck
                    } ?: PokeOutcome.NoAck
                } finally {
                    listener?.cancel()
                }
            }
        }

    /**
     * Poke and await the ack. Unacked, the channel is presumed dead and is
     * replaced (paced; see [replace]). Eyre applies a PUT even on a clogged
     * channel and drops only the facts, so no ack mostly means it landed:
     * only an [idempotentPoke] is sent again, on the new channel. Anything
     * else throws [PokeUnconfirmed] for the caller to check or offer a retry,
     * or [PokeOffline] when its PUT failed (the ship could not be reached).
     * A poke that raced its channel's replacement and so never went is sent
     * once on the new channel, whatever it is.
     */
    private suspend fun pokeAcked(app: String, mark: String, json: JsonElement, raced: Boolean = false) {
        val first = conn
        beforePoke()
        val outcome = try {
            pokeOnce(first, app, mark, json)
        } catch (e: ChannelDeleted) {
            if (raced || conn === first) throw e // torn down, not replaced
            return pokeAcked(app, mark, json, raced = true)
        }
        if (outcome == PokeOutcome.Acked) return
        replace(first, if (outcome == PokeOutcome.NotSent) "poke-not-sent" else "poke-unacked")
        if (!idempotentPoke(app, mark, json)) {
            if (outcome == PokeOutcome.NotSent) throw PokeOffline("$mark: the ship could not be reached")
            throw PokeUnconfirmed("$mark: no ack")
        }
        val second = conn
        val again = if (second === first) outcome else try {
            pokeOnce(second, app, mark, json)
        } catch (_: ChannelDeleted) {
            PokeOutcome.NotSent
        }
        if (again == PokeOutcome.Acked) return
        if (outcome == PokeOutcome.NotSent && again == PokeOutcome.NotSent)
            throw PokeOffline("$mark: the ship could not be reached")
        throw PokeUnconfirmed("$mark: no ack after a reconnect")
    }

    /** Runs once a poke has picked its channel, before it goes; tests stage races here. */
    internal var beforePoke: suspend () -> Unit = {}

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
        parseDeviceInfo(conn.channel.scry("reins", "/devices"))

    override suspend fun watchdog(): Map<String, WatchdogHost> =
        runCatching { parseWatchdogAll(conn.channel.scry("reins", "/watchdog")) }.getOrDefault(emptyMap())

    override suspend fun watchdogDo(json: JsonObject) {
        pokeAcked("reins", "reins-watchdog", json)
    }

    /** Harness status + its advertised agents. [ship] scopes to a remote harness. */
    override suspend fun history(): Map<String, List<Sample>> =
        parseHistoryAll(conn.channel.scry("reins", "/history"))

    override suspend fun usage(): Map<String, DeviceUsage> =
        parseUsageAll(conn.channel.scry("reins", "/usage"))

    override suspend fun logins(): Map<String, List<LoginResult>> =
        runCatching { parseLoginsAll(conn.channel.scry("reins", "/logins")) }.getOrDefault(emptyMap())

    override suspend fun schedules(): List<Schedule>? =
        runCatching { parseSchedules(conn.channel.scry("reins", "/schedules")) }.getOrNull()

    override suspend fun scheduleDo(json: JsonObject) {
        pokeAcked("reins", "reins-schedule", json)
    }

    override suspend fun connections(): List<Connection>? =
        runCatching { parseConnections(conn.channel.scry("reins", "/connections")) }.getOrNull()

    override suspend fun connectionDo(json: JsonObject) {
        pokeAcked("reins", "reins-connection", json)
    }

    override suspend fun connectionLog(id: String): List<ConnEvent>? =
        runCatching { parseConnLog(conn.channel.scry("reins", "/connection-log/$id")) }.getOrNull()

    override suspend fun sheets(): SheetsResponse? =
        runCatching { parseSheetsResponse(conn.channel.scry("reins", "/sheets")) }.getOrNull()

    override suspend fun sheetDo(json: JsonObject) {
        pokeAcked("reins", "reins-sheet", json)
    }

    override suspend fun inventory(ship: String?): Pair<String, List<AgentDesc>> {
        val path = if (ship != null) "/inventory/$ship" else "/inventory"
        val inv = parseInventory(conn.channel.scry("reins", path))
            ?: error("inventory$path: malformed response")
        return inv.harness to inv.agents
    }

    override suspend fun sessions(): List<SessionSummary> =
        parseSessions(conn.channel.scry("reins", "/sessions"))

    override suspend fun sessionLog(sid: Sid, from: Long): List<LogEntry> =
        parseLogEntries(
            conn.channel.scry(
                "reins",
                "/session/${sid.controller}/${sid.key}/log/${udText(from)}",
                timeoutSecs = LOG_SCRY_TIMEOUT_SECS,
            ),
        )

    override suspend fun sessionStamps(sid: Sid, from: Long): Map<Long, Long> =
        parseStamps(
            conn.channel.scry("reins", "/session/${sid.controller}/${sid.key}/stamps/${udText(from)}"),
        )

    override suspend fun dispatch(): Dispatch = parseDispatch(conn.channel.scry("reins", "/dispatch"))

    override suspend fun tasks(): List<Task> =
        parseTasks(conn.channel.scry("reins", "/tasks"))

    override suspend fun taskHost(): TaskHost =
        parseTaskHost(conn.channel.scry("reins", "/task-host"))

    // -- Pokes --------------------------------------------------------------

    /** Poke `reins-do`: wraps [command] for [host] in the reins-do envelope. */
    override suspend fun do_(host: String, command: JsonObject) {
        pokeAcked("reins", "reins-do", reinsDo(host, command))
    }

    /** Poke `reins-admin`: `{action, ship}`. */
    override suspend fun admin(action: String, ship: String) {
        pokeAcked("reins", "reins-admin", adminAction(action, ship))
    }

    override suspend fun ownerAct(action: String, ship: String, host: String?) {
        pokeAcked("reins", "reins-admin", adminOwner(action, ship, host))
    }

    override suspend fun copyAct(action: String, ship: String) {
        pokeAcked("reins", "reins-admin", adminCopy(action, ship))
    }

    override suspend fun forgetFinished(olderThanDays: Int?) {
        pokeAcked("reins", "reins-admin", adminForgetFinished(olderThanDays))
    }

    override suspend fun setDeviceState(ship: String, state: MachineState) {
        pokeAcked("reins", "reins-admin", adminSetDeviceState(ship, state))
    }

    override suspend fun forgetDevice(ship: String, force: Boolean) {
        pokeAcked("reins", "reins-admin", adminForgetDevice(ship, force))
    }

    override suspend fun openForgotten(): Flow<List<Sid>> = watch("reins", "/sessions").map { parseForgotten(it) }

    override suspend fun openSessionFacts(): Flow<JsonElement> = watch("reins", "/sessions")

    override suspend fun queueDo(body: JsonObject) {
        pokeAcked("reins", "reins-queue", body)
    }

    override suspend fun openQueues(): Flow<JsonElement> = watch("reins", "/queue")

    // a read mark is a hint: sent once, and a lost one never replaces the channel
    override suspend fun seen(body: JsonObject) {
        val out = try {
            pokeOnce(conn, "reins", "reins-seen", body)
        } catch (e: ChannelDeleted) {
            PokeOutcome.NotSent
        }
        if (out != PokeOutcome.Acked) throw PokeUnconfirmed("reins-seen: no ack")
    }

    override suspend fun setStarred(sid: Sid, starred: Boolean) {
        pokeAcked("reins", "reins-admin", adminSetStarred(sid, starred))
    }

    override suspend fun queues(): Map<Sid, List<QueuedMsg>> =
        ((conn.channel.scry("reins", "/queue") as? kotlinx.serialization.json.JsonArray) ?: throw IOException("no queue here"))
            .mapNotNull { parseQueue(it) }.toMap()

    override suspend fun updateHarness(ship: String, key: String, force: Boolean) {
        pokeAcked("reins", "reins-admin", adminUpdateHarness(ship, key, force))
    }

    /** Poke `reins-task-do`: add a new task. */
    override suspend fun addTask(project: String, item: String, assignee: Assignee, cwd: String) {
        pokeAcked("reins", "reins-task-do", taskAdd(project, item, assignee, cwd))
    }

    /** Poke `reins-task-do`: add a unified board card with explicit ready gate (protocol 23). */
    override suspend fun addCard(
        project: String,
        title: String,
        item: String,
        assignee: Assignee,
        cwd: String,
        opts: String,
        ready: Boolean,
    ) {
        pokeAcked("reins", "reins-task-do", taskAddCard(project, title, item, assignee, cwd, opts, ready))
    }

    /** Poke `reins-task-do`: edit a board card (protocol 23). */
    override suspend fun editTask(
        id: String,
        project: String,
        title: String,
        item: String,
        assignee: Assignee,
        cwd: String,
        opts: String,
    ) {
        pokeAcked("reins", "reins-task-do", taskEdit(id, project, title, item, assignee, cwd, opts))
    }

    /** Poke `reins-task-do`: toggle explicit human readiness on a card (protocol 23). */
    override suspend fun setTaskReady(id: String, ready: Boolean) {
        pokeAcked("reins", "reins-task-do", taskSetReady(id, ready))
    }

    /** Poke `reins-task-do`: update a card's priority (protocol 23). */
    override suspend fun setTaskPriority(id: String, priority: Long) {
        pokeAcked("reins", "reins-task-do", taskSetPriority(id, priority))
    }

    /** Poke `reins-task-do`: set a task's status (`open`/`parked`/`done`/`cancelled`). */
    override suspend fun setTaskStatus(id: String, status: String) {
        pokeAcked("reins", "reins-task-do", taskSetStatus(id, status))
    }

    /** Poke `reins-task-do`: run an open task now. */
    override suspend fun promptNow(id: String) {
        pokeAcked("reins", "reins-task-do", taskPromptNow(id))
    }

    /** Poke `reins-task-do`: delete a task. */
    override suspend fun deleteTask(id: String) {
        pokeAcked("reins", "reins-task-do", taskDelete(id))
    }

    /** Poke `reins-admin`: designate (or, with null, clear) the task host. */
    override suspend fun setTaskHost(host: String?) {
        pokeAcked("reins", "reins-admin", adminSetTaskHost(host))
    }

    /** Poke `reins-admin`: set (or, with null, clear) the dispatch tick interval. */
    override suspend fun setTick(interval: String?) {
        pokeAcked("reins", "reins-admin", adminSetTick(interval))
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
     * opens its own SSE connection and never acks (the channel does).
     */
    override suspend fun openSession(sid: Sid): Flow<SessionUpdate> = openSessionFrom(sid, 0)

    /** [openSession], replaying only the log from seq [from] (a v0.1.8 ship's path). */
    override suspend fun openSessionFrom(sid: Sid, from: Long): Flow<SessionUpdate> {
        // A reopen after a drop: drop the old subscription first so retries do
        // not pile duplicate watches onto the ship (best-effort, like openTasks).
        sessionSubIds.remove(sid)?.let { dropSub(it) }
        val c = conn
        val path = "/session/${sid.controller}/${sid.key}" + if (from > 0) "/${udText(from)}" else ""
        // noted before the PUT goes: cancelled while it is in flight (it
        // may still land), the subscription is dropped, not leaked
        var sub: Pair<Conn, Long>? = null
        val subId = try {
            c.subscribe("reins", path) { id -> sub = (c to id).also { sessionSubIds[sid] = it } }
        } catch (e: CancellationException) {
            sub?.let { s -> withContext(NonCancellable) { if (sessionSubIds.remove(sid, s)) dropSub(s) } }
            throw e
        }
        return liveFacts(c)
            .mapNotNull { body ->
                // another subscription's frame: skipped before any decoding
                if (frameId(body) != subId) return@mapNotNull null
                // a kick of THIS subscription surfaces as a throw so the store's
                // session error marker fires instead of the view freezing.
                if (isQuit(body, subId)) throw IOException("session subscription kicked")
                nackOf(body, subId)?.let { throw SubscribeRefused(it) }
                parseUpdate(factPayload(body) ?: return@mapNotNull null)
            }
            .filter { it.sid == sid }
    }

    override suspend fun closeSession(sid: Sid) {
        sessionSubIds.remove(sid)?.let { dropSub(it) }
    }

    /**
     * Unsubscribe [sub], best-effort, if its channel is still the live one;
     * a replaced channel took its subscriptions with it (and its ids mean
     * nothing on the new one).
     */
    private suspend fun dropSub(sub: Pair<Conn, Long>) {
        val (c, id) = sub
        if (c === current) runCatching { c.unsubscribe(id) }
    }

    // The live subscription per session, so a reopen can drop the old one.
    private val sessionSubIds = java.util.concurrent.ConcurrentHashMap<Sid, Pair<Conn, Long>>()

    // The live /tasks subscription. Only touched from openTasks, whose sole
    // caller is ReinsStore's single-threaded reconnect loop.
    private var taskSubId: Pair<Conn, Long>? = null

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
        taskSubId?.let { dropSub(it) }
        taskSubId = null
        val c = conn
        val subId = c.subscribe("reins", "/tasks")
        taskSubId = c to subId
        return liveFacts(c).mapNotNull { body ->
            if (isQuit(body, subId)) throw IOException("/tasks subscription kicked")
            parseTaskUpdate(factPayload(body) ?: return@mapNotNull null)
        }
    }

    // -- Other agents (talon's %settings, %contacts) ------------------------

    override suspend fun scry(app: String, path: String): JsonElement = conn.channel.scry(app, path)

    override suspend fun poke(app: String, mark: String, json: JsonElement) {
        pokeAcked(app, mark, json)
    }

    // The live subscription per watched app+path, so a rewatch drops the old one.
    private val watchSubIds = java.util.concurrent.ConcurrentHashMap<String, Pair<Conn, Long>>()

    /**
     * Subscribe to [app] at [path], AWAIT the subscribe PUT, then return that
     * subscription's fact payloads off the SHARED event stream (F1), matched
     * by the subscription id Eyre puts on each diff. A kick, a nack or stream
     * death throws out of the flow.
     */
    override suspend fun watch(app: String, path: String): Flow<JsonElement> {
        val key = "$app$path"
        watchSubIds.remove(key)?.let { dropSub(it) }
        val c = conn
        val subId = c.subscribe(app, path)
        watchSubIds[key] = c to subId
        return liveFacts(c).mapNotNull { body ->
            if (frameId(body) != subId) return@mapNotNull null
            if (isQuit(body, subId)) throw IOException("$key subscription kicked")
            nackOf(body, subId)?.let { throw SubscribeRefused(it) }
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

    /** The (id, error or null) of an Eyre poke ack frame, if [body] is one. */
    private fun pokeAckOf(body: JsonElement): Pair<Long, String?>? {
        val o = body as? JsonObject ?: return null
        if ((o["response"] as? JsonPrimitive)?.contentOrNull != "poke") return null
        val id = (o["id"] as? JsonPrimitive)?.longOrNull ?: return null
        val err = o["err"]
        return id to err?.let { (it as? JsonPrimitive)?.contentOrNull ?: it.toString() }
    }

    /** Ask Eyre to drop the live channel, for at most [timeoutMs], then [close]. */
    suspend fun closeAndDelete(timeoutMs: Long) {
        current?.let { c -> withTimeoutOrNull(timeoutMs) { runCatching { c.channel.delete() } } }
        close()
    }

    /** Cancel the scope owning the shared SSE collection. Call on client teardown. */
    fun close() {
        apiScope.cancel()
    }

    /**
     * Teardown without waiting: [close] at once, then ask Eyre in the
     * background, for at most [timeoutMs], to drop the live channel and
     * every subscription on it, rather than leave them until it times the
     * channel out.
     */
    fun dispose(timeoutMs: Long = FRESH_DELETE_TIMEOUT_MS) {
        val c = current?.channel?.takeIf { it.created }
        close()
        if (c != null) CoroutineScope(Dispatchers.IO).launch { withTimeoutOrNull(timeoutMs) { runCatching { c.delete() } } }
    }
}

/** How long a poke waits for Eyre's ack before its channel is presumed dead. */
const val POKE_ACK_TIMEOUT_MS = 15_000L

/** Cap on a full session-log scry (a 5,000-entry session is the largest response). */
const val LOG_SCRY_TIMEOUT_SECS = 60L

/** A stream with no byte, not even Eyre's ~20 s heartbeat, for this long has gone stale. */
const val STREAM_STALE_MS = 45_000L

/**
 * On returning to the foreground: whether the channel needs replacing. Only
 * an open stream can have gone quiet; with none open, the next use opens one.
 */
fun resumeShouldReconnect(
    sseOpen: Boolean, lastActivityAt: Long, now: Long, staleAfterMs: Long = STREAM_STALE_MS,
): Boolean = sseOpen && now - lastActivityAt > staleAfterMs

/**
 * A poke went unacked, so whether the ship has it is unknown; most likely it
 * does (Eyre applies a PUT on a clogged channel) and only the ack was lost.
 */
class PokeUnconfirmed(message: String) : IOException(message)

/**
 * A poke's PUT failed: the ship could not be reached (offline, or the
 * ship down). Most likely it did not land, though a PUT that timed out
 * may have, so a resend checks first.
 */
class PokeOffline(message: String) : IOException(message)

/** How one poke went: acked, sent with no ack, or never got through. */
private enum class PokeOutcome { Acked, NoAck, NotSent }

/** Replacing channels: at least this long between two... */
const val REPLACE_MIN_GAP_MS = 5_000L
/** ...growing while they keep coming, to at most this. */
const val REPLACE_MAX_GAP_MS = 60_000L

/**
 * Whether sending this poke twice does no harm, so it may be resent after
 * a reconnect: setting a mode, a task's status, a device's standing or state, the
 * task host or tick, a %settings entry, or clearing finished sessions. Sending a turn or starting a
 * session twice does harm (a second start makes the ship reset the mirror,
 * the host nacks the duplicate, and the live session is reaped).
 */
fun idempotentPoke(app: String, mark: String, json: JsonElement): Boolean {
    val o = json as? JsonObject ?: return false
    fun action(x: JsonElement?) = ((x as? JsonObject)?.get("action") as? JsonPrimitive)?.contentOrNull
    return when (mark) {
        "reins-do" -> action(o["command"]) in setOf("set-mode", "set-model", "forget-session")
        "reins-task-do" -> action(o) in setOf("set-status", "set-ready", "set-priority", "edit")
        "reins-sheet" -> action(o) in setOf("update", "sync", "archive")
        "reins-admin" -> action(o) in setOf("allow", "disallow", "watch-device", "set-task-host", "set-tick", "forget-finished", "set-device-state", "own", "disown", "accept-copy", "set-starred")
        "settings-event" -> app == "settings" && "put-entry" in o
        else -> false
    }
}

/** The ship nacked a poke. */
class PokeRefused(message: String) : IOException(message)

/** A channel's stream for the pip: open now, its last byte, whether it ever opened, and a replacement coming. */
data class ChannelStatus(
    val open: Boolean, val lastActivityAt: Long, val everOpened: Boolean, val replacing: Boolean,
    /** When the live channel was made, ms; null before the first. */
    val createdAt: Long? = null,
)

/**
 * A permission answerer over a short-lived channel from the saved login of
 * [ship] (the ship the notification came from), for a notification action
 * when the app is not running; null when that ship's login is not saved.
 * Each answer opens its own channel, asks Eyre to drop it after (bounded),
 * and lets [http] go.
 */
fun freshAnswerer(store: io.nisfeb.reins.urbit.SessionStore, http: okhttp3.OkHttpClient, ship: String): io.nisfeb.reins.ui.PermissionAnswerer? {
    val session = UrbitSession(http, store)
    // the app's active ship stays as it was
    session.tryRestore(ship, activate = false) ?: return null
    return { sid, reqId, host, allow ->
        val api = ReinsApi(session, ackTimeoutMs = FRESH_ACK_TIMEOUT_MS)
        Actions.record("permission.answer", "sid" to sid, "verdict" to if (allow) "allow" else "deny", "from" to "notification-fresh-channel")
        try {
            api.do_(host, answerPermission(sid, reqId, allow))
        } finally {
            // even when an outer timeout cancels the answer, the channel and
            // the client still go
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                api.closeAndDelete(FRESH_DELETE_TIMEOUT_MS)
                session.http.dispatcher.executorService.shutdown()
                session.http.connectionPool.evictAll()
            }
        }
    }
}

/** A notification's answer waits this long for Eyre's ack... */
const val FRESH_ACK_TIMEOUT_MS = 8_000L
/** ...and this long for its channel to be dropped. */
const val FRESH_DELETE_TIMEOUT_MS = 3_000L
