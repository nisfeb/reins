package io.nisfeb.reins.reins

import io.nisfeb.reins.ui.PendingImage
import io.nisfeb.reins.urbit.asBool
import io.nisfeb.reins.urbit.asStr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The slice of [ReinsApi] that [ReinsStore] depends on. Defining it as an
 * interface keeps the store unit-testable without a live Eyre channel: tests
 * supply a fake whose [openSession] returns a flow they drive by hand.
 */
interface SessionFeed {
    /**
     * Subscribe to [sid] and return its update flow. Suspends until the
     * subscribe is registered on the wire (F2): callers MUST await this before
     * poking start-session so the watch precedes the first fact.
     */
    suspend fun openSession(sid: Sid): Flow<SessionUpdate>
    suspend fun sessionLog(sid: Sid, from: Long): List<LogEntry>

    /**
     * When the ship logged each of [sid]'s entries from seq [from] on, as
     * seq to unix ms. Throws when the ship has no such scry (an older desk).
     */
    suspend fun sessionStamps(sid: Sid, from: Long): Map<Long, Long> = throw UnsupportedOperationException("no stamps")
    /**
     * Poke `reins-do`. Throws [PokeRefused] when the ship nacks it and
     * [PokeUnconfirmed] when no ack came, so whether it landed is unknown.
     */
    suspend fun do_(host: String, command: JsonObject)
    suspend fun admin(action: String, ship: String)

    /** Make [ship] an owner of [host] (our own machine when null), or stop it (`own`, `disown`; protocol 21). */
    suspend fun ownerAct(action: String, ship: String, host: String?) {}

    /** Arm a copy from [ship] here (`accept-copy`), or send ours to [ship] (`copy-to`); protocol 21. */
    suspend fun copyAct(action: String, ship: String) {}
    suspend fun devices(): List<Device>

    /** Ask our ship to update [ship]'s harness as session `[us key]`. */
    suspend fun updateHarness(ship: String, key: String, force: Boolean) {}

    /** `/x/devices` whole, with this ship's own health; defaulted for fakes. */
    suspend fun deviceInfo(): DeviceInfo = DeviceInfo(devices())
    /** Fleet watchdog status (`/x/watchdog`, protocol 22); empty from an older desk. */
    suspend fun watchdog(): Map<String, WatchdogHost> = emptyMap()
    /** Poke `reins-watchdog` (mute, unmute, configure; protocol 22). */
    suspend fun watchdogDo(json: JsonObject) {}
    /** Each machine's health history (`/x/history`); none from an older desk. */
    suspend fun history(): Map<String, List<Sample>> = emptyMap()

    /** Per-machine Claude usage windows + spend (`/x/usage`); none from an older desk. */
    suspend fun usage(): Map<String, DeviceUsage> = emptyMap()

    /** Per-machine login-verification results (`/x/logins`, v0.2.34); none from an older desk. */
    suspend fun logins(): Map<String, List<LoginResult>> = emptyMap()

    /** Our scheduled runs (`/x/schedules`, protocol 13); null from a desk that has none. */
    suspend fun schedules(): List<Schedule>? = null
    /** Poke `reins-schedule` (add, edit, remove, toggle, run-now). */
    suspend fun scheduleDo(json: JsonObject) {}

    /** Our service connections (`/x/connections`, protocol 20); null from a desk that has none. */
    suspend fun connections(): List<Connection>? = null
    /** Poke `reins-connection` (put, grant, confirm, allow, rename, check, remove). */
    suspend fun connectionDo(json: JsonObject) {}
    /** A connection's activity (`/x/connection-log/<id>`), newest first; null from a desk that keeps none. */
    suspend fun connectionLog(id: String): List<ConnEvent>? = null

    /** Collaborative Lattice workstream sheets (`/x/sheets`, protocol 23); null from an older desk. */
    suspend fun sheets(): SheetsResponse? = null
    /** Poke `reins-sheet` (create, update, sync, archive, ack-spec-edit; protocol 23). */
    suspend fun sheetDo(json: JsonObject) {}

    /**
     * Harness status + advertised agents. [ship] scopes to a remote harness;
     * null reads our own local inventory. Used by the UI to populate the agent
     * list for a selected device. Defaulted so unit-test fakes that only drive
     * the session/seq logic needn't implement it.
     */
    suspend fun inventory(ship: String? = null): Pair<String, List<AgentDesc>> =
        "unknown" to emptyList()

    // -- tasks (Task 4) -----------------------------------------------------
    // Defaulted so session-only fakes needn't implement them; ReinsApi and the
    // task-store fakes override.

    /** Subscribe to `/tasks` and return its update flow; suspends until subscribed. */
    suspend fun openTasks(): Flow<TaskUpdate> = emptyFlow()
    suspend fun tasks(): List<Task> = emptyList()
    suspend fun taskHost(): TaskHost = TaskHost(null, null)
    suspend fun addTask(project: String, item: String, assignee: Assignee, cwd: String) {}
    suspend fun addCard(
        project: String,
        title: String,
        item: String,
        assignee: Assignee,
        cwd: String,
        opts: String = "",
        ready: Boolean = true,
    ) {
        addTask(project, item, assignee, cwd)
    }
    suspend fun editTask(
        id: String,
        project: String,
        title: String,
        item: String,
        assignee: Assignee,
        cwd: String,
        opts: String = "",
    ) {}
    suspend fun setTaskReady(id: String, ready: Boolean) {}
    suspend fun setTaskStatus(id: String, status: String) {}
    suspend fun deleteTask(id: String) {}
    suspend fun promptNow(id: String) {}
    suspend fun setTaskHost(host: String?) {}
    suspend fun setTick(interval: String?) {}

    /**
     * Subscribe to [sid] replaying only its log from seq [from] on (a live
     * session followed for notifications needs no history).
     */
    suspend fun openSessionFrom(sid: Sid, from: Long): Flow<SessionUpdate> = openSession(sid)

    /** Drop [sid]'s subscription: it has finished and nothing more will come. */
    suspend fun closeSession(sid: Sid) {}

    /** Every session this ship hosts or mirrors, from `/x/sessions`. */
    suspend fun sessions(): List<SessionSummary> = emptyList()

    /** Ask our ship to forget a finished session (and its host, if we control it). */
    suspend fun forgetSession(host: String, sid: Sid) = do_(host, forgetSession(sid))

    /** Ask our ship to forget every finished session we control, or those idle longer than [olderThanDays]. */
    suspend fun forgetFinished(olderThanDays: Int?) {}

    /** Pause, drain or resume [ship] (`set-device-state`); the ship refuses one it does not watch. */
    suspend fun setDeviceState(ship: String, state: MachineState) {}

    /** Retire [ship] (`forget-device`); without [force] the ship refuses while it has live sessions or open tasks. */
    suspend fun forgetDevice(ship: String, force: Boolean) {}

    /** The sessions our ship forgets, as it forgets them (`/sessions`). */
    suspend fun openForgotten(): Flow<List<Sid>> = emptyFlow()

    /** Raw JSON facts on `/sessions` (forgotten sessions and cross-device read marks), or null to use [openForgotten]. */
    suspend fun openSessionFacts(): Flow<kotlinx.serialization.json.JsonElement>? = null

    /** Fleet dispatch ranking from `/x/dispatch`. */
    suspend fun dispatch(): Dispatch = Dispatch(emptyList(), emptyList(), emptyList())

    /**
     * Poke our ship's message queue (`reins-queue`, v0.2.16). Throws
     * [PokeRefused] when refused, as an older desk does (no such mark).
     */
    suspend fun queueDo(body: JsonObject) { throw PokeRefused("no queue here") }

    /** Tell our ship a session was read (`reins-seen`, state-22); an older desk refuses it. */
    suspend fun seen(body: JsonObject) {}

    /** Star or unstar a session (`set-starred` on `reins-admin`, state-25); an older desk refuses it. */
    suspend fun setStarred(sid: Sid, starred: Boolean) {}

    /** Every session's queue now, then each change (`/queue`); an older desk refuses it. */
    suspend fun openQueues(): Flow<kotlinx.serialization.json.JsonElement> = emptyFlow()

    /** Every session's queue now (`/x/queue`); a session with none is absent. */
    suspend fun queues(): Map<Sid, List<QueuedMsg>> = throw UnsupportedOperationException("no queue scry")
}

/**
 * Per-session UI projection: ordered log + latest status + any open permission
 * prompt. [error] is a non-null degraded marker (F4/F5): set when the SSE feed
 * drops or when backfill gives up, so the UI can show the breakage and offer a
 * reload instead of silently freezing.
 */
data class SessionUiState(
    val log: List<Pair<Long, SessionEvent>> = emptyList(),
    val status: String = "",
    val pendingPermission: SessionEvent.PermissionRequest? = null,
    val error: String? = null,
    /** The latest model the agent reported; null until it reports one. */
    val model: String? = null,
    /** The latest permission mode the agent reported; null if it has none. */
    val mode: String? = null,
    /** The feed dropped and is being retried; non-fatal, cleared on recovery. */
    val reconnecting: Boolean = false,
    /** The start went unacked and the ship does not list the session: offer a retry. */
    val startUnconfirmed: Boolean = false,
    /**
     * When each logged entry happened, by seq, in unix ms: when the ship
     * logged it, or, until that is known, when it arrived here live.
     * Entries from before either was known have none.
     */
    val stamps: Map<Long, Long> = emptyMap(),
    /** A change to a queued message that could not be made, and why; null when none. */
    val notice: QueueNotice? = null,
    /**
     * The last few entries logged before a live-only follow began, so the
     * session list can say what the session asks or last said. [log] does not
     * hold them (it stays without gaps); empty once the history is loaded.
     */
    val tail: List<Pair<Long, SessionEvent>> = emptyList(),
) {
    /** The latest entries known, for the session list. */
    fun recent(): List<Pair<Long, SessionEvent>> = if (tail.isEmpty()) log else tail + log
}

/**
 * Why a change to a queued message was not made, to show: [resend] is
 * the edited text, offered to send as a new message.
 */
data class QueueNotice(val text: String, val resend: String? = null)

/** The ship refused a subscription (a nacked watch), e.g. an older desk without the path. */
class SubscribeRefused(message: String) : java.io.IOException(message)

/** What a session was started with, kept so Resume can repeat it. */
data class StartInfo(
    val host: String, val cwd: String, val account: String?, val project: String?,
    val mode: String? = null,
    val model: String? = null,
    val agent: String? = null,
    val general: Boolean = false,
)

/** How often the Devices screen may fetch health history: the ship's sampling interval. */
const val HISTORY_MAX_AGE_MS = 300_000L

/** How long a put or check waits for its host to answer before the list is read again. */
const val CONNECTION_CHECK_WAIT_MS = 4_000L

/** The Claude session id to resume, only when the start is known and the session is dead. */
fun resumeOffer(info: StartInfo?, status: String, log: List<Pair<Long, SessionEvent>>): String? =
    if (info != null && status in setOf("orphaned", "failed")) claudeSessionId(log) else null

/**
 * Observable state holder for reins sessions. Owns a [CoroutineScope] (its
 * dispatcher is injected so tests can drive it with a TestDispatcher);
 * [dispose] cancels it and every session-collect job.
 *
 * Threading contract (F3): the injected [dispatcher] MUST be single-threaded
 * (each platform passes a single-thread executor's dispatcher; tests pass
 * the runTest StandardTestDispatcher). All mutation of the cross-session
 * maps [nextExpected], [collectJobs] and [gaveUpBackfill] is confined to
 * coroutines launched on [scope], so those plain HashMaps are never touched
 * concurrently. Do NOT pass a multithreaded dispatcher.
 *
 * Seq bookkeeping per session: [nextExpected] tracks the next contiguous seq.
 * In-order facts (seq == next) append; duplicates (seq < next) are dropped;
 * a gap (seq > next) pauses and calls [SessionFeed.sessionLog] from `next` to
 * backfill the hole, then applies the buffered fact. A retry cap stops a
 * persistently-gapped backfill from looping forever; once it exhausts without
 * progress the session latches [gaveUpBackfill] so later facts neither
 * re-scry-storm nor append out of order, and is marked degraded (F5).
 */
class ReinsStore(
    private val feed: SessionFeed,
    private val dispatcher: CoroutineDispatcher,
    /** Our patp; the controller half of every minted [Sid]. */
    private val controller: String,
    /** Milliseconds now; injected so tests can drive the turn-length rule. */
    private val clock: () -> Long = { System.currentTimeMillis() },
    /**
     * After an unacked turn or start, the waits between looks at the ship
     * for it (the mirror can take a while to catch up): about 10 s in all.
     */
    private val confirmDelaysMs: List<Long> = listOf(1_000, 2_000, 3_000, 4_000),
    /** Told of every exception the store's coroutines did not handle (the error log). */
    private val onError: (Throwable) -> Unit = {},
    /** The most events kept in memory per session; see [boundLog]. */
    private val maxLog: Int = MAX_LOG_EVENTS,
    /** Where the sends waiting for a connection are kept across restarts; null keeps them in memory alone. */
    private val outboxFile: OutboxFile? = null,
    /** The outbox's file is written on this (it is read once, at construction, on the caller's thread). */
    private val outboxIo: CoroutineDispatcher = kotlinx.coroutines.Dispatchers.IO,
) {
    private val job = SupervisorJob()

    private val _problem = MutableStateFlow<String?>(null)
    /** The last poke the ship rejected or left unconfirmed, to show; null when none. */
    val problem: StateFlow<String?> = _problem.asStateFlow()
    fun clearProblem() { _problem.value = null; _problemDetail.value = null }

    private val _problemDetail = MutableStateFlow<String?>(null)
    /** The whole text behind [problem] (a refusal's tang), for the error log; null when none. */
    val problemDetail: StateFlow<String?> = _problemDetail.asStateFlow()

    /** Show [msg]; [cause]'s whole text goes to [problemDetail] for the log. */
    private fun showProblem(msg: String, cause: Throwable? = null) {
        _problemDetail.value = cause?.message?.takeIf { it != msg }
        _problem.value = msg
        Actions.record("error.shown", "reason" to msg)
    }

    // Nothing a poke throws may take the app down: whatever slips past the
    // call sites' own handling is shown instead.
    private val handler = CoroutineExceptionHandler { _, e ->
        showProblem(describe("command", e), e)
        runCatching { onError(e) }
    }
    private val scope = CoroutineScope(job + dispatcher + handler)

    private fun describe(what: String, e: Throwable): String = when (e) {
        is PokeRefused -> queueRefusal(e)?.let { friendlyRefusal(it) ?: "$what refused: $it" } ?: "$what rejected by the host"
        is PokeUnconfirmed -> "$what unconfirmed: the ship did not answer; check before trying again"
        is PokeOffline -> "$what failed: the ship could not be reached; try again once the connection is back"
        else -> "$what failed: ${shipMessage(e.message) ?: e::class.simpleName}"
    }

    /**
     * Run a poke, showing a rejection or a lost ack (on [sid]'s screen too)
     * rather than throwing it. [undo] rolls back what the caller assumed.
     */
    // An older desk refused reins-seen: stop sending until [reconnectNow].
    private var seenUnsupported = false

    /**
     * [sid] was read up to [active] on this device: our ship keeps the newest
     * mark, so the session reads as read on our other devices too. Quiet on
     * failure, and the local mark still holds. A refusal is an older desk,
     * which will refuse again until reconnect; anything else calls [onFail],
     * so it is sent again on the next sync.
     */
    fun markSeen(sid: Sid, active: Long, onFail: () -> Unit) {
        scope.launch {
            if (seenUnsupported) return@launch
            try {
                feed.seen(seenDo(sid, active))
                applySeen(sid, active)
            } catch (c: CancellationException) {
                throw c
            } catch (_: PokeRefused) {
                seenUnsupported = true
            } catch (_: Exception) {
                onFail()
            }
        }
    }

    // Monotonic mutation sequence for summary overlays so a stale /x/sessions
    // scry that started before an optimistic toggle or live /sessions fact
    // never overwrites newer starred or seen state.
    private val summaryMutationGen = java.util.concurrent.atomic.AtomicLong(0L)
    private val latestStar = java.util.concurrent.ConcurrentHashMap<Sid, Pair<Long, Boolean>>()
    private val pendingStarOp = java.util.concurrent.ConcurrentHashMap<Sid, Long>()
    private val knownSeen = java.util.concurrent.ConcurrentHashMap<Sid, Long>()

    private fun applySeen(sid: Sid, active: Long) {
        knownSeen.merge(sid, active, ::maxOf)
        _summaries.update { list ->
            var changed = false
            val next = list.map { s ->
                if (s.sid == sid && (s.seen ?: Long.MIN_VALUE) < active) {
                    changed = true
                    s.copy(seen = active)
                } else s
            }
            if (changed) next else list
        }
    }

    /**
     * Star or unstar [sid] on our ship (`set-starred`, state-25). Updates the
     * summary list optimistically; an older desk refuses with [PokeRefused],
     * reverts the summary field, and invokes [onRefused] so the client can
     * fall back to local prefs.
     */
    fun setStarred(sid: Sid, starred: Boolean, onRefused: () -> Unit = {}) {
        val before = _summaries.value.firstOrNull { it.sid == sid }?.starred
        val op = summaryMutationGen.incrementAndGet()
        pendingStarOp[sid] = op
        applyStarred(sid, starred, op)
        scope.launch {
            try {
                feed.setStarred(sid, starred)
                pendingStarOp.remove(sid, op)
            } catch (c: CancellationException) {
                pendingStarOp.remove(sid, op)
                throw c
            } catch (_: PokeRefused) {
                if (pendingStarOp.remove(sid, op) && before != null) {
                    applyStarred(sid, before, summaryMutationGen.incrementAndGet())
                }
                onRefused()
            } catch (e: Exception) {
                if (pendingStarOp.remove(sid, op) && before != null) {
                    applyStarred(sid, before, summaryMutationGen.incrementAndGet())
                }
                showProblem(describe(if (starred) "star" else "unstar", e), e)
            }
        }
    }

    private fun applyStarred(sid: Sid, starred: Boolean, gen: Long = summaryMutationGen.incrementAndGet()) {
        latestStar.compute(sid) { _, prev ->
            if (prev == null || gen >= prev.first) gen to starred else prev
        }
        _summaries.update { list ->
            var changed = false
            val next = list.map { s ->
                if (s.sid == sid && s.starred != starred) {
                    changed = true
                    s.copy(starred = starred)
                } else s
            }
            if (changed) next else list
        }
    }

    private fun launchPoke(
        what: String, sid: Sid? = null,
        undo: (SessionUiState) -> SessionUiState = { it },
        block: suspend () -> Unit,
    ) {
        scope.launch {
            try {
                block()
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                val msg = describe(what, e)
                showProblem(msg, e)
                if (sid != null) update(sid) { undo(it).copy(error = msg) }
            }
        }
    }

    private val _devices = MutableStateFlow<List<Device>>(emptyList())
    val devices: StateFlow<List<Device>> = _devices.asStateFlow()

    private val _selfHealth = MutableStateFlow<Health?>(null)
    /** This ship's own machine health, from its harness; null until reported. */
    val selfHealth: StateFlow<Health?> = _selfHealth.asStateFlow()

    private val _deviceInfo = MutableStateFlow<DeviceInfo?>(null)
    /** `/x/devices` whole, for the version banner; null until first read. */
    val deviceInfo: StateFlow<DeviceInfo?> = _deviceInfo.asStateFlow()

    private val _watchdog = MutableStateFlow<Map<String, WatchdogHost>>(emptyMap())
    /** Fleet watchdog status (`/x/watchdog`, protocol 22) by ship. */
    val watchdog: StateFlow<Map<String, WatchdogHost>> = _watchdog.asStateFlow()

    // Confined to [scope], like the other cross-call maps.
    private val healthAlerts = HealthAlerts()

    // P2: fires a notice once each time a machine first crosses a threshold.
    private val healthThresholdAlerts = HealthThresholdAlerts()

    private val _dispatch = MutableStateFlow<Dispatch?>(null)
    val dispatch: StateFlow<Dispatch?> = _dispatch.asStateFlow()

    fun refreshDispatch() {
        scope.launch { runCatching { feed.dispatch() }.onSuccess { _dispatch.value = it } }
    }

    private val _inventoryByShip = MutableStateFlow<Map<String, List<AgentDesc>>>(emptyMap())
    val inventoryByShip: StateFlow<Map<String, List<AgentDesc>>> = _inventoryByShip.asStateFlow()

    private val _sessions = MutableStateFlow<Map<Sid, SessionUiState>>(emptyMap())
    val sessions: StateFlow<Map<Sid, SessionUiState>> = _sessions.asStateFlow()

    private val _summaries = MutableStateFlow<List<SessionSummary>>(emptyList())
    /** The ship's session list, as of the last [refreshSessions]. */
    val summaries: StateFlow<List<SessionSummary>> = _summaries.asStateFlow()

    // F3: the needs-attention reason each session last carried, so a fresh
    // list only notifies on a false->true edge (not every refresh)
    private var needsAttentionSeen: Map<Sid, String> = emptyMap()

    // Single-flight coalescing for refreshSessions(): concurrent callers set
    // refreshAgain so at most one /x/sessions scry runs at a time and older
    // responses never overwrite newer ones or in-flight optimistic updates.
    private var refreshJob: Job? = null
    private var refreshAgain = false

    // Sessions whose end-session poke was acked, awaiting the harness's
    // terminal status so rows drop out of Idle right away without bouncing back
    // on an immediate refresh before the harness finishes shutting down.
    // Maps sid to (ackedAtMs, displayStatus), updated if live "done" arrives.
    private val pendingEnd = java.util.concurrent.ConcurrentHashMap<Sid, Pair<Long, String>>()

    private fun markEnding(sid: Sid) {
        pendingEnd[sid] = clock() to "killed"
        _summaries.update { list -> list.map { if (it.sid == sid && it.isLive()) it.copy(status = "killed") else it } }
    }

    /** Load the ship's list and follow its running sessions, for notifications. */
    fun refreshSessions() {
        scope.launch {
            if (refreshJob?.isActive == true) {
                refreshAgain = true
                return@launch
            }
            refreshJob = scope.launch {
                do {
                    refreshAgain = false
                    val startGen = summaryMutationGen.get()
                    runCatching { feed.sessions() }.onSuccess { all ->
                        val now = clock()
                        // a pseudo-agent's short looks (the Changes panel) are no one's sessions
                        val list = all.filterNot { it.agentId in HIDDEN_AGENTS }.map { s ->
                            val starOverlay = latestStar[s.sid]
                            val starred = if (starOverlay != null && (starOverlay.first > startGen || pendingStarOp.containsKey(s.sid))) {
                                starOverlay.second
                            } else {
                                if (starOverlay != null && starOverlay.first <= startGen) latestStar.remove(s.sid, starOverlay)
                                s.starred
                            }
                            if (s.seen != null) knownSeen.merge(s.sid, s.seen, ::maxOf)
                            val seen = knownSeen[s.sid]?.let { maxOf(it, s.seen ?: Long.MIN_VALUE) } ?: s.seen
                            val endEntry = pendingEnd[s.sid]
                            val status = when {
                                endEntry == null -> s.status
                                !s.isLive() || now - endEntry.first >= PENDING_END_GRACE_MS -> {
                                    pendingEnd.remove(s.sid, endEntry)
                                    s.status
                                }
                                else -> endEntry.second
                            }
                            if (starred != s.starred || seen != s.seen || status != s.status) {
                                s.copy(starred = starred, seen = seen, status = status)
                            } else s
                        }
                        val listedSids = list.map { it.sid }.toSet()
                        pendingEnd.keys.retainAll(listedSids)
                        _summaries.value = list
                        // F3: a session raising its hand since the last list notifies once
                        val (raised, seen) = needsAttentionNotices(needsAttentionSeen, list, focused.value, notifyPrefs)
                        needsAttentionSeen = seen
                        raised.forEach { _notices.tryEmit(it) }
                        // a feed the ship refused stays unasked while it is listed, for a while
                        feedRefused.keys.retainAll(listedSids)
                        feedRefused.values.removeAll { now - it >= FEED_REFUSED_RETRY_MS }
                        toFollow(list, collectJobs.filterValues { it.isActive }.keys + feedRefused.keys).forEach { followLive(it) }
                    }
                } while (refreshAgain)
            }
        }
    }

    /**
     * Follow a running session from its current end, for its notifications:
     * no history is fetched until the session is opened ([openExisting]).
     */
    private fun followLive(s: SessionSummary) {
        val sid = s.sid
        if (sid !in nextExpected) {
            nextExpected[sid] = s.events
            if (s.events > 0L) head[sid] = s.events
        }
        quietBelow[sid] = maxOf(quietBelow[sid] ?: 0L, s.events)
        if (sid !in _sessions.value) _sessions.value = _sessions.value + (sid to SessionUiState())
        collectJobs[sid] = scope.launch {
            follow(sid, runCatching { openFrom(sid, nextExpected[sid] ?: 0L) }.getOrNull())
        }
        if (s.events > 0L) scope.launch { peekTail(sid) }
    }

    // one at a time: a start follows every running session at once
    private val peeking = kotlinx.coroutines.sync.Mutex()

    /**
     * Read the last [TAIL_PEEK] entries before the first one held, for the
     * session list: the request it waits on, or its last words. Once per
     * session. Best effort: without them the row offers to open the session
     * instead.
     */
    private suspend fun peekTail(sid: Sid) = peeking.withLock {
        val upTo = head[sid] ?: return@withLock
        if (_sessions.value[sid]?.tail?.isNotEmpty() == true) return@withLock
        val entries = try {
            feed.sessionLog(sid, maxOf(0L, upTo - TAIL_PEEK))
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            return@withLock
        }.filter { it.seq < upTo }.sortedBy { it.seq }.map { it.seq to it.event }
        if (sid !in head) return@withLock   // opened meanwhile: the history is loaded or loading
        update(sid) { st ->
            // one that came live is newer, and is gone here once answered
            val prompt = if (st.log.any { it.second is SessionEvent.PermissionRequest }) st.pendingPermission
                else (entries + st.log).fold(SessionUiState()) { acc, (_, ev) -> applyEventState(acc, ev) }.pendingPermission
            st.copy(tail = entries, pendingPermission = prompt)
        }
    }

    // Sessions whose base path the ship refused, and when: [refreshSessions]
    // does not follow them again while they are listed, until
    // [FEED_REFUSED_RETRY_MS] has passed or [reconnectNow] runs (a refusal
    // may have been passing). Confined to [scope].
    private val feedRefused = mutableMapOf<Sid, Long>()

    // An older ship nacked the /from session path: use the base path from
    // now on (it replays the whole log; seq dedupe drops what we hold).
    @Volatile private var fromRefused = false

    /**
     * Subscribe to [sid] from seq [from], or on the base path when that was
     * refused. A refusal of the /from path surfaces as [FromPathRefused], so
     * [follow] can tell it from the base path's own.
     */
    private suspend fun openFrom(sid: Sid, from: Long): Flow<SessionUpdate> =
        if (from > 0 && !fromRefused) {
            feed.openSessionFrom(sid, from).catch { e -> throw if (e is SubscribeRefused) FromPathRefused(e) else e }
        } else feed.openSession(sid)

    /** The ship refused a session's /from path: an older desk, so the base path is next. */
    private class FromPathRefused(cause: SubscribeRefused) : Exception(cause)

    // Per session followed from its current end: the first seq held, so
    // opening it later fetches the history before. Confined to [scope].
    private val head = mutableMapOf<Sid, Long>()
    private val headJobs = mutableMapOf<Sid, Job>()
    // Separate reconnecting reasons so history-load and live-feed recovery
    // never clear each other's reconnecting flag. Confined to [scope].
    private val headReconnecting = mutableSetOf<Sid>()
    private val feedReconnecting = mutableSetOf<Sid>()

    private fun setReconnecting(sid: Sid, bucket: MutableSet<Sid>, on: Boolean) {
        if (on) bucket += sid else bucket -= sid
        val want = sid in headReconnecting || sid in feedReconnecting
        if (_sessions.value[sid]?.reconnecting != want) update(sid) { it.copy(reconnecting = want) }
    }

    /**
     * Prepend the logged entries before [upTo] that a live-only follow
     * skipped, retrying with backoff on transient failure so a slow or busy
     * ship at boot never leaves a session blank. Also folds status, model,
     * mode and any open permission prompt from the loaded history.
     */
    private fun startFillHead(sid: Sid, upTo: Long, fetchAllStamps: Boolean) {
        if (headJobs[sid]?.isActive == true) return
        lateinit var me: Job
        me = scope.launch {
            var attempt = 0
            try {
                while (isActive) {
                    val older = try {
                        feed.sessionLog(sid, 0L)
                    } catch (c: CancellationException) {
                        throw c
                    } catch (_: Throwable) {
                        setReconnecting(sid, headReconnecting, true)
                        backoff(attempt++)
                        continue
                    }
                    head.remove(sid)
                    val entries = older.filter { it.seq < upTo }.map { it.seq to it.event }
                    val hist = entries.fold(SessionUiState()) { acc, (_, ev) -> applyEventState(acc, ev) }
                    headReconnecting -= sid
                    val stillReconnecting = sid in feedReconnecting
                    update(sid) { st ->
                        val liveHasPrompt = st.log.any { it.second is SessionEvent.PermissionRequest }
                        val prompt = if (liveHasPrompt) st.pendingPermission
                            else st.log.fold(hist) { acc, (_, ev) -> applyEventState(acc, ev) }.pendingPermission
                        val merged = (entries + st.log).distinctBy { it.first }.sortedBy { it.first }
                        val log = boundLog(merged, maxLog, 0)
                        st.copy(
                            log = log,
                            stamps = boundStamps(st.stamps, log),
                            status = st.status.ifEmpty { hist.status },
                            model = st.model ?: hist.model,
                            mode = st.mode ?: hist.mode,
                            pendingPermission = prompt,
                            reconnecting = stillReconnecting,
                            tail = emptyList(),
                        )
                    }
                    fetchStamps(sid, whole = fetchAllStamps)
                    return@launch
                }
            } finally {
                if (headJobs[sid] === me) headJobs.remove(sid)
            }
        }
        headJobs[sid] = me
    }

    private val _notices = MutableSharedFlow<Notice>(extraBufferCapacity = 64)
    /** Notifications to raise; see [noticeFor]. */
    val notices: SharedFlow<Notice> = _notices.asSharedFlow()

    private val _forgotten = MutableSharedFlow<Set<Sid>>(extraBufferCapacity = 64)
    /**
     * Sessions forgotten for good: cleared here, or said forgotten by the
     * ship. The only word that a session is gone. Its absence from
     * [summaries] or [sessions] is not: both are empty when the app starts
     * and after a reconnect, and a list can be fetched before a session is
     * in it.
     */
    val forgotten: SharedFlow<Set<Sid>> = _forgotten.asSharedFlow()

    /** The session open on screen with the window focused; it never notifies. */
    val focused = MutableStateFlow<Sid?>(null)

    /** Which notifications to raise. */
    @Volatile var notifyPrefs: NotifyPrefs = NotifyPrefs()

    // Per session: events below this seq were logged before we followed it
    // (a replay), and when its current turn was sent. Confined to [scope].
    // Read off the store's dispatcher too (the screen's working row), so concurrent.
    private val quietBelow = java.util.concurrent.ConcurrentHashMap<Sid, Long>()
    private val turnStart = mutableMapOf<Sid, Long>()

    private fun maybeNotify(sid: Sid, seq: Long, event: SessionEvent) {
        if (seq < (quietBelow[sid] ?: 0L)) return
        val now = clock()
        if ((event as? SessionEvent.Output)?.content is OutputContent.User) {
            turnStart[sid] = now // a later turn restarts the clock
            return
        }
        val n = noticeFor(sid, event, turnStart[sid], now, focused.value, notifyPrefs)
        if (isTurnEnd(event)) turnStart.remove(sid)
        n?.let { _notices.tryEmit(it) }
    }

    /**
     * Follow a session this client did not start here (from the session
     * list, or after a restart): load its history and subscribe from its end.
     * With [quietLoaded], entries already on the ship when loaded never fire
     * notifications even if [quietBelow] was not known yet (e.g. a restored
     * workspace pane opening before the session list arrives).
     */
    fun openExisting(sid: Sid, quietBelow: Long = 0, quietLoaded: Boolean = false) {
        scope.launch {
            this@ReinsStore.quietBelow[sid] = maxOf(this@ReinsStore.quietBelow[sid] ?: 0L, quietBelow)
            if (sid !in _sessions.value) _sessions.value = _sessions.value + (sid to SessionUiState())
            val pendingHead = head[sid]
            // the first open asks for every stamp held: a live follow knew only its own
            val whole = stampsOpened.add(sid)
            if (pendingHead != null) {
                startFillHead(sid, pendingHead, fetchAllStamps = whole)
                if (collectJobs[sid]?.isActive == true) return@launch
            } else if (collectJobs[sid]?.isActive == true) {
                if (whole) fetchStamps(sid, true)
                return@launch
            }
            if (quietLoaded && sid in feedRefused) return@launch
            nextExpected.getOrPut(sid) { 0L }
            if (_sessions.value[sid]?.status in FINISHED_STATUSES) { // finished: nothing to follow
                try {
                    catchUp(sid, quiet = quietLoaded)
                    if (quietLoaded) raiseQuiet(sid)
                    fetchStamps(sid, whole)
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Throwable) {}
                return@launch
            }
            collectJobs[sid] = scope.launch {
                follow(sid, first = null, catchUpBeforeOpen = true, quietInitial = quietLoaded, wholeStamps = whole)
            }
        }
    }

    private val _startInfo = MutableStateFlow<Map<Sid, StartInfo>>(emptyMap())
    val startInfo: StateFlow<Map<Sid, StartInfo>> = _startInfo.asStateFlow()

    // Cluster tasks keyed by task id, and the task host/tick. Seeded by the
    // `/x/tasks` + `/x/task-host` scries and kept current by the `/tasks` feed.
    private val _tasks = MutableStateFlow<Map<String, Task>>(emptyMap())
    val tasks: StateFlow<Map<String, Task>> = _tasks.asStateFlow()

    private val _taskHost = MutableStateFlow<TaskHost?>(null)
    val taskHost: StateFlow<TaskHost?> = _taskHost.asStateFlow()

    // Non-null degraded marker for the `/tasks` feed (F4): set when the
    // subscription's flow drops so the UI can show the breakage and offer a
    // reconnect instead of silently freezing the list.
    private val _tasksError = MutableStateFlow<String?>(null)
    val tasksError: StateFlow<String?> = _tasksError.asStateFlow()

    // The single `/tasks` collect job; [connectTasks] is idempotent.
    private var taskCollectJob: Job? = null

    // Next contiguous seq expected per session; collect jobs keyed by sid.
    // Confined to the single-threaded [scope] — see class threading contract.
    private val nextExpected = mutableMapOf<Sid, Long>()
    private val collectJobs = mutableMapOf<Sid, Job>()

    // Per-session latch: backfill exhausted its retries without progress, so we
    // stop re-scrying on every subsequent fact and the session is degraded (F5).
    private val gaveUpBackfill = mutableSetOf<Sid>()

    /**
     * Mint a session, subscribe (awaiting the subscribe PUT), start collecting
     * its update flow, THEN poke start-session.
     *
     * Subscribe-before-poke is load-bearing (F2): an Urbit subscribe established
     * after the agent emits its first fact would miss it (subscribes don't
     * replay). We do the subscribe and the start poke in ONE coroutine so the
     * poke PUT cannot beat the subscribe PUT onto the wire — [openSession]
     * suspends until the subscribe is registered.
     */
    fun startSession(host: String, agentId: String, cwd: String, opts: String = "",
                     sid: Sid = Sid(controller, UvKey.random()),
                     /** The first message, sent once the ship has the start; blank for none. */
                     first: String = ""): Sid {
        val command = startSession(sid, agentId, cwd, opts)
        // shown at once, as any send is, and kept with a Retry if the start fails
        if (first.isNotBlank()) firstSends[sid] = newSend(sid, host, first)
        // Confine the cross-session map and flow writes to the single store
        // thread (threading contract); the sid is returned synchronously.
        scope.launch {
            nextExpected[sid] = 0L
            feedRefused -= sid
            val o = runCatching { Json.parseToJsonElement(opts) as? JsonObject }.getOrNull()
            _startInfo.update { it +
                (sid to StartInfo(
                    host, cwd, o?.get("account").asStr(), o?.get("project").asStr(),
                    o?.get("permissionMode").asStr(), o?.get("model").asStr(), agentId,
                    general = o?.get("general").asBool() == true,
                )) }
            _sessions.update { it + (sid to SessionUiState()) }
            startCommands[sid] = host to command
            collectJobs[sid] = scope.launch {
                val flow = runCatching { feed.openSession(sid) }.getOrNull() // suspends until subscribed (F2)
                pokeStart(sid, host, command) // poke only after
                follow(sid, flow)
            }
        }
        return sid
    }

    // Each session started here: its host and start command, for a retry.
    private val startCommands = java.util.concurrent.ConcurrentHashMap<Sid, Pair<String, JsonObject>>()

    // Each session's first message, until its start is known to have landed.
    private val firstSends = java.util.concurrent.ConcurrentHashMap<Sid, TurnSend>()

    /** [sid]'s start landed, or did not ([ok]): its first message goes, or says it has not (its Retry, or the start's, sends it). */
    private suspend fun started(sid: Sid, host: String, ok: Boolean) {
        val send = firstSends[sid] ?: return
        val now = _turnSends.value[sid]?.firstOrNull { it.id == send.id }
        if (!ok) { if (now?.state == SendState.Pending) setSend(sid, now.copy(state = SendState.Failed)); return }
        firstSends.remove(sid)
        when (now?.state) {
            SendState.Pending -> deliver(sid, host, now)
            SendState.Failed -> retryTurn(sid, host, now.id)
            else -> {}
        }
    }

    /**
     * Poke a start. Never resent by itself: a second start resets the
     * ship's mirror and gets the live session reaped. Unacked, the ship's
     * session list says whether it started; if it never lists it, the
     * screen offers [retryStart].
     */
    private suspend fun pokeStart(sid: Sid, host: String, command: JsonObject) {
        try {
            feed.do_(host, command)
            started(sid, host, true)
        } catch (c: CancellationException) {
            throw c
        } catch (e: java.io.IOException) {
            if (e !is PokeUnconfirmed && e !is PokeOffline) {
                val msg = describe("start", e)
                showProblem(msg, e)
                update(sid) { it.copy(error = msg) }
                started(sid, host, false)
                return
            }
            // out of reach, it may still have landed (a PUT that timed out)
            scope.launch {
                val listed = confirm { feed.sessions().any { it.sid == sid } }
                val landed = listed || !_sessions.value[sid]?.log.isNullOrEmpty()
                started(sid, host, landed)
                if (!landed) {
                    update(sid) {
                        it.copy(startUnconfirmed = true,
                            error = "start unconfirmed: the ship did not answer and does not list the session")
                    }
                }
            }
        } catch (e: Exception) {
            val msg = describe("start", e)
            showProblem(msg, e)
            update(sid) { it.copy(error = msg) }
            started(sid, host, false)
        }
    }

    /** The user dismissed [sid]'s error: gone for good, not only off the screen it was shown on. */
    fun clearError(sid: Sid) {
        if (_sessions.value[sid]?.error == null) return
        update(sid) { it.copy(error = null) }
    }

    /**
     * Send an unconfirmed start again, at the user's word. Only once per
     * unconfirmed start: a double tap must not send two (a second start
     * resets the ship's mirror), so the flag is taken atomically.
     */
    fun retryStart(sid: Sid) {
        val (host, command) = startCommands[sid] ?: return
        var took = false
        _sessions.update { cur ->
            val st = cur[sid]
            took = st?.startUnconfirmed == true
            if (st == null || !took) cur else cur + (sid to st.copy(startUnconfirmed = false, error = null))
        }
        if (!took) return
        // its first message is on its way with it: no Retry of its own meanwhile
        firstSends[sid]?.let { f ->
            _turnSends.value[sid]?.firstOrNull { it.id == f.id && it.state == SendState.Failed }?.let { setSend(sid, it.copy(state = SendState.Pending)) }
        }
        scope.launch { pokeStart(sid, host, command) }
    }

    /**
     * Send [send], a first message whose start failed, again: the start goes
     * first, unless the session runs after all (a second start would reset it).
     */
    private fun retryFirst(sid: Sid, send: TurnSend) {
        val (host, command) = startCommands[sid] ?: return
        setSend(sid, send.copy(startedAt = clock(), state = SendState.Pending))
        Actions.record("send.retry", "sid" to sid, "id" to send.id, "was" to "unstarted")
        update(sid) { it.copy(startUnconfirmed = false, error = null) }
        scope.launch {
            val up = try {
                feed.sessions().any { it.sid == sid && it.isLive() }
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                // not known: not started twice on a guess
                val msg = describe("start", e)
                showProblem(msg, e)
                update(sid) { it.copy(startUnconfirmed = true, error = msg) }
                started(sid, host, false)
                return@launch
            }
            if (up) started(sid, host, true) else pokeStart(sid, host, command)
        }
    }

    /** Look for something on the ship after each of [confirmDelaysMs]; true once found. */
    private suspend fun confirm(found: suspend () -> Boolean): Boolean {
        for (d in confirmDelaysMs) {
            kotlinx.coroutines.delay(d)
            if (runCatching { found() }.getOrDefault(false)) return true
        }
        return false
    }

    /**
     * Update [ship]'s harness: like [startSession], subscribe to the
     * update's session first, then ask our ship for it; its progress
     * streams as the session's output and status. [UpdateMode.WhenIdle]
     * starts the session as a plain start-session with `{"whenIdle":true}`:
     * the desk's update poke carries only force.
     */
    fun updateHarness(ship: String, mode: UpdateMode): Sid {
        val sid = Sid(controller, UvKey.random())
        scope.launch {
          nextExpected[sid] = 0L
          _startInfo.update { it + (sid to StartInfo(ship, "", null, null)) }
          _sessions.update { it + (sid to SessionUiState()) }
          collectJobs[sid] = scope.launch {
            val flow = runCatching { feed.openSession(sid) }.getOrNull()
            try {
                if (mode == UpdateMode.WhenIdle) feed.do_(ship, startSession(sid, UPDATE_HARNESS_AGENT, "", WHEN_IDLE_OPTS))
                else feed.updateHarness(ship, sid.key, mode == UpdateMode.Force)
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                val msg = describe("harness update", e)
                showProblem(msg, e)
                update(sid) { it.copy(error = msg) }
            }
            follow(sid, flow)
          }
        }
        return sid
    }

    /**
     * Collect [sid]'s feed for as long as the session is open. A drop (SSE
     * death, kick, clean close) marks the session reconnecting and retries
     * with backoff: re-subscribe via [SessionFeed.openSession], then backfill
     * from [nextExpected] so the facts missed while down land in order.
     */
    private suspend fun follow(
        sid: Sid,
        first: Flow<SessionUpdate>?,
        catchUpBeforeOpen: Boolean = false,
        quietInitial: Boolean = false,
        wholeStamps: Boolean = false,
    ) {
        try {
            followLoop(sid, first, catchUpBeforeOpen, quietInitial, wholeStamps)
        } finally {
            // finished or dropped: let go of the subscription rather than
            // hold it open forever, even when cancelled. On dispose the
            // channel goes whole, so there is nothing to unsubscribe.
            liveTimes.remove(sid)
            if (!disposed) withContext(NonCancellable) { runCatching { feed.closeSession(sid) } }
        }
    }

    private suspend fun followLoop(
        sid: Sid,
        first: Flow<SessionUpdate>?,
        catchUpBeforeOpen: Boolean = false,
        quietInitial: Boolean = false,
        wholeStamps: Boolean = false,
    ) {
        var flow: Flow<SessionUpdate>? = first
        var scryFirst = catchUpBeforeOpen
        var quiet = quietInitial
        var allStamps = wholeStamps
        var attempt = 0
        while (true) {
            try {
                val f = flow ?: if (scryFirst) {
                    // Load history over HTTP first so opening a long session
                    // subscribes from its current end instead of replaying
                    // thousands of individual SSE facts on Eyre.
                    catchUp(sid, quiet = quiet)
                    if (quiet) { raiseQuiet(sid); quiet = false }
                    fetchStamps(sid, whole = allStamps)
                    allStamps = false
                    scryFirst = false
                    if (_sessions.value[sid]?.status in FINISHED_STATUSES) throw Finished
                    openFrom(sid, nextExpected[sid] ?: 0L).also {
                        setReconnecting(sid, feedReconnecting, false)
                        kickOutbox() // back: what waits for a connection goes
                    }
                } else {
                    openFrom(sid, nextExpected[sid] ?: 0L).also {
                        catchUp(sid)
                        fetchStamps(sid, whole = allStamps)
                        allStamps = false
                        setReconnecting(sid, feedReconnecting, false)
                        kickOutbox() // back: what waits for a connection goes
                    }
                }
                flow = null
                f.collect { u ->
                    // only new data proves the feed is healthy; a replayed
                    // backlog right before another kick must keep backing off
                    if (u.seq >= (nextExpected[sid] ?: 0L)) attempt = 0
                    if (sid in feedReconnecting) setReconnecting(sid, feedReconnecting, false)
                    // a feed refused before has come through: that error is stale
                    if (_sessions.value[sid]?.error?.startsWith(FEED_REFUSED) == true)
                        update(sid) { if (it.error?.startsWith(FEED_REFUSED) == true) it.copy(error = null) else it }
                    applyUpdate(u)
                    if (_sessions.value[sid]?.status in FINISHED_STATUSES) throw Finished
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Finished) {
                break
            } catch (_: FromPathRefused) {
                // an older ship: retry at once on the base path
                fromRefused = true
                flow = null
                continue
            } catch (e: SubscribeRefused) {
                // the base path itself refused: asking every 30 s will not change that
                feedRefused[sid] = clock()
                feedReconnecting -= sid
                val stillReconnecting = sid in headReconnecting
                update(sid) { it.copy(reconnecting = stillReconnecting, error = "$FEED_REFUSED: ${shipMessage(e.message) ?: "no reason given"}") }
                break
            } catch (_: Throwable) {
                // the feed dropped or the retry failed; fall through to the backoff
            }
            flow = null
            if (_sessions.value[sid]?.status in FINISHED_STATUSES) break // nothing more will come
            setReconnecting(sid, feedReconnecting, true)
            backoff(attempt++)
        }
    }

    /** Thrown out of a session's collect to stop following it once it has finished. */
    private object Finished : RuntimeException() {
        private fun readResolve(): Any = Finished
    }

    /** Apply every logged entry from [nextExpected] on that is contiguous. */
    private suspend fun catchUp(sid: Sid, quiet: Boolean = false) {
        val entries = feed.sessionLog(sid, nextExpected[sid] ?: 0L).sortedBy { it.seq }
        skipTrimmed(sid, entries)
        for (e in entries) {
            val exp = nextExpected[sid] ?: 0L
            if (e.seq < exp) continue
            if (e.seq > exp) break
            appendEvent(sid, e.seq, e.event, notify = !quiet)
            nextExpected[sid] = e.seq + 1
        }
    }

    private fun raiseQuiet(sid: Sid) {
        val next = nextExpected[sid] ?: 0L
        quietBelow[sid] = maxOf(quietBelow[sid] ?: 0L, next)
    }

    // Bumped by [reconnectNow]; a backoff wait ends early when it changes.
    private val wake = MutableStateFlow(0L)

    /** Wait 1s, 2s, 4s ... capped at 30s, or until [reconnectNow]. */
    private suspend fun backoff(attempt: Int) {
        val seen = wake.value
        val ms = (1_000L shl attempt.coerceAtMost(5)).coerceAtMost(MAX_BACKOFF_MS)
        withTimeoutOrNull(ms) { wake.first { it != seen } }
    }

    /**
     * Retry every dropped feed now instead of waiting out its backoff (app
     * resume, a fresh channel); a refused one, at the next [refreshSessions].
     */
    fun reconnectNow() {
        wake.update { it + 1 }
        scope.launch { feedRefused.clear(); stampsUnsupported = false; seenUnsupported = false }
        refreshSessions()
        kickOutbox(recheck = true)
    }

    // Per-session composer draft: typed-but-unsent text kept here so it
    // survives the pane's composition being disposed (a full-screen overlay
    // opening, a pane/tab switch). Keyed by Sid; touched only from the UI
    // thread via the composer. A blank string clears it.
    private val drafts = mutableMapOf<Sid, String>()

    /** [sid]'s unsent composer text, or "" when none was kept. */
    fun draftOf(sid: Sid): String = drafts[sid] ?: ""

    /** Keep (or, with "", clear) [sid]'s unsent composer text. */
    fun setDraft(sid: Sid, text: String) {
        if (text.isEmpty()) drafts.remove(sid) else drafts[sid] = text
    }

    private val _sentTurns = MutableStateFlow<Map<Sid, List<SentTurn>>>(emptyMap())
    /** Turns sent from here with images, per session, so the log can show their thumbnails. */
    val sentTurns: StateFlow<Map<Sid, List<SentTurn>>> = _sentTurns.asStateFlow()

    private val _turnSends = MutableStateFlow<Map<Sid, List<TurnSend>>>(emptyMap())
    /** Each turn sent from here, per session, and whether the ship has it yet. */
    val turnSends: StateFlow<Map<Sid, List<TurnSend>>> = _turnSends.asStateFlow()
    private val nextSendId = java.util.concurrent.atomic.AtomicLong(1)
    // unique to this store, so a send's cid is unique across clients
    private val cidBase = java.util.UUID.randomUUID().toString().take(8)

    /**
     * Send a turn; [now] puts it into the running turn instead of after it
     * ("send now"). Behind one of the session's waiting for a connection
     * it waits too, in its order (a send now as well: offline, there is no
     * running turn to join).
     */
    fun sendTurn(sid: Sid, host: String, text: String, images: List<PendingImage> = emptyList(), now: Boolean = false) {
        if (images.isNotEmpty()) {
            _sentTurns.update { it + (sid to (it[sid].orEmpty() + SentTurn(text, images)).takeLast(MAX_SENT_TURNS)) }
        }
        val send = newSend(sid, host, text, images, now)
        if (send.state == SendState.Offline) kickOutbox() else scope.launch { deliver(sid, host, send, now) }
    }

    /** A turn on the session's list of sends, pending, or offline behind another that waits. */
    private fun newSend(sid: Sid, host: String, text: String, images: List<PendingImage> = emptyList(), now: Boolean = false): TurnSend {
        val n = nextSendId.getAndIncrement()
        val fresh = TurnSend(n, text, images, clock(), SendState.Pending, cid = "$cidBase.$n", host = host)
        var send = fresh
        _turnSends.update { m ->
            val cur = m[sid].orEmpty()
            send = if (cur.any { it.state == SendState.Offline }) fresh.copy(state = SendState.Offline, waited = true) else fresh
            m + (sid to boundSends(cur + send))
        }
        Actions.record("send.new", "sid" to sid, "id" to n, "state" to send.state.name.lowercase(),
            "images" to images.size.takeIf { it > 0 }, "now" to now.takeIf { it })
        return send
    }

    // -- the outbox: sends waiting for a connection ---------------------------

    // The outbox's worker, while one runs, and what wakes it early: a
    // reconnect or a new send. Confined to [scope].
    private var outboxJob: Job? = null
    private val outboxNudge = MutableStateFlow(0L)
    // a reconnect asked for: unconfirmed sends are looked at again too
    @Volatile private var recheckUnconfirmed = false

    /**
     * Send what waits for a connection, now: the connection is back, or
     * may be. [recheck] (a reconnect) looks at the unconfirmed sends too.
     * One worker sends them, oldest first; while the ship stays out of
     * reach it waits out a backoff, cut short by the next kick.
     */
    private fun kickOutbox(recheck: Boolean = false) {
        if (recheck) recheckUnconfirmed = true
        scope.launch {
            outboxNudge.update { it + 1 }
            if (outboxJob?.isActive == true) return@launch
            if (_turnSends.value.values.none { l -> l.any { it.state == SendState.Offline || (recheckUnconfirmed && it.state == SendState.Unconfirmed) } }) {
                recheckUnconfirmed = false
                return@launch
            }
            outboxJob = scope.launch {
                var attempt = 0
                while (isActive) {
                    val seen = outboxNudge.value
                    val unconfirmed = recheckUnconfirmed.also { recheckUnconfirmed = false }
                    if (flushOutbox(unconfirmed)) {
                        // a kick while it ran may have brought more
                        if (outboxNudge.value == seen && !recheckUnconfirmed) break
                        attempt = 0
                        continue
                    }
                    val ms = (1_000L shl attempt++.coerceAtMost(5)).coerceAtMost(MAX_BACKOFF_MS)
                    withTimeoutOrNull(ms) { outboxNudge.first { it != seen } }
                }
            }
        }
    }

    /**
     * Send the outbox in order, one after another, each as a plain send
     * with its cid; with [unconfirmed], the unconfirmed sends too. One
     * that may have landed (tried before) is looked for first and only
     * sent if neither the queue nor the log has it. False when the ship
     * could not be reached (what is left waits); true when nothing is.
     */
    private suspend fun flushOutbox(unconfirmed: Boolean): Boolean {
        val done = mutableSetOf<Long>()
        while (true) {
            val (sid, send) = _turnSends.value.flatMap { (s, l) -> l.map { s to it } }
                .filter { (_, t) ->
                    t.id !in done && (t.state == SendState.Offline || (unconfirmed && t.state == SendState.Unconfirmed))
                }
                .minByOrNull { it.second.id } ?: return true
            done += send.id
            if (send.tried) when (landed(sid, send)) {
                true -> {
                    val st = landedState(sid, send)
                    setSend(sid, send.copy(state = st))
                    Actions.record("send.result", "sid" to sid, "id" to send.id, "state" to st.name.lowercase(), "found" to true)
                    continue
                }
                null -> return false // the log is out of reach too
                false -> {}
            }
            // [from] as [deliver] will have it, so that the file's copy of
            // one on its way (kept as tried) is looked for from the same seq
            val again = send.copy(startedAt = clock(), state = SendState.Pending, waited = true,
                from = if (send.tried) send.from else nextExpected[sid] ?: 0L)
            setSend(sid, again)
            // on file as tried before its poke goes, so that after a
            // restart it is looked for first, not blindly sent again
            outboxFile?.let { withContext(outboxIo) { saveOutbox(it) } }
            if (deliver(sid, send.host, again, fromOutbox = true) == SendState.Offline) return false
        }
    }

    // What the outbox's file last held (or was read as), so only a change
    // is written; null when it must be written whatever it holds. Under
    // [outboxLock]: the writer and [dispose] may both be at it.
    private var outboxSaved: List<Pair<Sid, TurnSend>>? = null
    private val outboxLock = Any()

    /** Write the outbox's file if what it should hold changed. Blocking. */
    private fun saveOutbox(file: OutboxFile) = synchronized(outboxLock) {
        val want = outboxToSave(_turnSends.value)
        if (want == outboxSaved) return
        outboxSaved = want
        file.save(controller, want.map { (s, t) -> savedSend(s, t) })
    }

    // declared above the block that sets it: an initializer below it would
    // run after, and put it back to false
    private var outboxRestored = false
    // The outbox across restarts: read back here, before anything is sent
    // (each send with the cid it had, so the ship's queue still knows one
    // that landed just before the app went), then kept to its file at
    // every change: a send that waits, one edited or taken back, one gone.
    init {
        outboxFile?.let { file ->
            val read = file.load(controller, clock())
            val back = read.sends.mapIndexed { i, s -> Sid(s.controller, s.key) to restoredSend(s, i + 1L) }
            if (read.corrupt || read.expired > 0 || back.isNotEmpty()) Actions.record("outbox.restore",
                "sends" to back.size, "expired" to read.expired.takeIf { it > 0 },
                "days" to (OUTBOX_MAX_AGE_MS / 86_400_000).takeIf { read.expired > 0 },
                "unreadable" to read.corrupt.takeIf { it })
            if (back.isNotEmpty()) {
                nextSendId.set(back.size + 1L)
                _turnSends.value = back.groupBy({ it.first }, { it.second })
                _sentTurns.value = back.filter { it.second.images.isNotEmpty() }
                    .groupBy({ it.first }, { SentTurn(it.second.typed, it.second.images) })
            }
            // as the file stands; with some too old, it is written again
            outboxSaved = if (read.expired > 0) null else outboxToSave(_turnSends.value)
            scope.launch { _turnSends.collect { withContext(outboxIo) { saveOutbox(file) } } }
            // sent from the init at the end of the class: the worker reads
            // state declared below this block, not set yet at this point
            outboxRestored = back.isNotEmpty()
        }
    }

    /**
     * Whether a send that may have landed did: the ship's queue has its
     * cid, or the session's log has its turn since it was sent; null when
     * the log could not be read.
     */
    private suspend fun landed(sid: Sid, send: TurnSend): Boolean? {
        if (_queues.value[sid].orEmpty().any { it.cid == send.cid }) return true
        val log = try {
            feed.sessionLog(sid, send.from)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
            return null
        }
        if (_queues.value[sid].orEmpty().any { it.cid == send.cid }) return true
        return log.any { it.seq >= send.from && userText(it.event) == send.text }
    }

    /** Where a send that landed stands: waiting in the queue, or delivered. */
    private fun landedState(sid: Sid, send: TurnSend): SendState =
        if (_queues.value[sid].orEmpty().any { it.cid == send.cid && !it.sending }) SendState.Queued else SendState.Acked

    /** Change a send waiting for a connection; nothing goes to the ship. */
    fun editOffline(sid: Sid, id: Long, text: String) {
        Actions.record("send.edit-offline", "sid" to sid, "id" to id)
        _turnSends.update { m ->
            val l = m[sid] ?: return@update m
            m + (sid to l.map {
                if (it.id == id && it.state == SendState.Offline && (text.isNotBlank() || it.images.isNotEmpty())) it.copy(text = text) else it
            })
        }
    }

    /** Take back a send waiting for a connection; it is never sent. */
    fun deleteOffline(sid: Sid, id: Long) {
        Actions.record("send.withdraw", "sid" to sid, "id" to id)
        _turnSends.update { m ->
            val l = m[sid] ?: return@update m
            m + (sid to l.map { if (it.id == id && it.state == SendState.Offline) it.copy(state = SendState.Withdrawn) else it })
        }
    }

    // -- the message queue (v0.2.16) -----------------------------------------

    private val _queues = MutableStateFlow<Map<Sid, List<QueuedMsg>>>(emptyMap())
    /** Each session's messages queued on our ship, oldest first; a session with none is absent. */
    val queues: StateFlow<Map<Sid, List<QueuedMsg>>> = _queues.asStateFlow()

    // false once the ship refused /queue (an older desk): sends go directly
    @Volatile private var queueRefused = false
    private var queuesJob: Job? = null

    /** Follow our ship's queues, so an edit from any client shows here. */
    fun connectQueues() {
        if (queuesJob != null) return
        queuesJob = scope.launch {
            var attempt = 0
            while (isActive) {
                try {
                    feed.openQueues().collect { el ->
                        attempt = 0
                        queueRefused = false
                        parseQueue(el)?.let { (s, q) -> setQueue(s, q) }
                        kickOutbox() // the queue's feed is back: so is the ship
                    }
                } catch (c: CancellationException) {
                    throw c
                } catch (_: SubscribeRefused) {
                    queueRefused = true
                    return@launch   // an older ship: no queue
                } catch (_: Throwable) {}
                backoff(attempt++)
            }
        }
    }

    private fun setQueue(s: Sid, q: List<QueuedMsg>) {
        _queues.update { if (q.isEmpty()) it - s else it + (s to q) }
        // a send from here now waiting there (by its id, not its text) is
        // shown there, not as "sending"; one being sent is still sending.
        // one waiting for a connection, or unconfirmed, that is there landed
        val waiting = q.filter { !it.sending && it.cid.isNotEmpty() }.map { it.cid }.toSet()
        val sending = q.filter { it.sending && it.cid.isNotEmpty() }.map { it.cid }.toSet()
        val unsure = setOf(SendState.Offline, SendState.Unconfirmed)
        _turnSends.update { m ->
            val sends = m[s] ?: return@update m
            m + (s to sends.map {
                when {
                    it.cid in waiting && (it.state == SendState.Pending || it.state == SendState.Acked || it.state in unsure) ->
                        it.copy(state = SendState.Queued)
                    it.cid in sending && it.state in unsure -> it.copy(state = SendState.Acked)
                    else -> it
                }
            })
        }
    }

    /**
     * Edit a queued message: shown edited at once, until the ship's queue
     * says otherwise. Refused, the edit is taken back; one sent meanwhile
     * (an outage hid it) is a notice offering the edited text as a new
     * message.
     */
    fun editQueued(sid: Sid, id: String, text: String) {
        Actions.record("queue.edit", "sid" to sid, "id" to id)
        val before = _queues.value[sid]?.firstOrNull { it.id == id }?.text
        if (before != null) setQueueText(sid, id, from = before, to = text)
        scope.launch {
            try {
                feed.queueDo(queueEdit(sid, id, text))
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                if (before != null) setQueueText(sid, id, from = text, to = before)
                queueChangeFailed(sid, "edit", e, edited = text)
            }
        }
    }

    /** Delete a queued message: gone at once, back should the ship refuse. */
    fun deleteQueued(sid: Sid, id: String) {
        Actions.record("queue.delete", "sid" to sid, "id" to id)
        val before = _queues.value[sid].orEmpty()
        val at = before.indexOfFirst { it.id == id }
        if (at >= 0) _queues.update { m -> m[sid]?.let { q -> (q.filterNot { it.id == id }).let { if (it.isEmpty()) m - sid else m + (sid to it) } } ?: m }
        scope.launch {
            try {
                feed.queueDo(queueDelete(sid, id))
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                // one sent meanwhile stays gone
                val gone = (e as? PokeRefused)?.let { queueRefusal(it) } == QUEUE_GONE
                if (at >= 0 && !gone) _queues.update { m ->
                    val q = m[sid].orEmpty()
                    if (q.any { it.id == id }) m else m + (sid to q.toMutableList().apply { add(at.coerceAtMost(size), before[at]) })
                }
                queueChangeFailed(sid, "delete", e, edited = null)
            }
        }
    }

    /** [sid]'s queued message [id] shown with [to], if it still shows [from]. */
    private fun setQueueText(sid: Sid, id: String, from: String, to: String) {
        _queues.update { m ->
            val q = m[sid] ?: return@update m
            m + (sid to q.map { if (it.id == id && it.text == from) it.copy(text = to) else it })
        }
    }

    /**
     * An edit (of to [edited]) or delete the ship refused or that did not
     * get there. Gone from the queue or being sent: the queue and the
     * session are read again and a notice says so. Else, as any refusal.
     */
    private suspend fun queueChangeFailed(sid: Sid, what: String, e: Exception, edited: String?) {
        val why = (e as? PokeRefused)?.let { queueRefusal(it) }
        Actions.record("queue.refused", "sid" to sid, "what" to what, "reason" to (why ?: e::class.simpleName))
        val notice = when (why) {
            QUEUE_GONE -> if (edited != null) QueueNotice(EDIT_GONE, resend = edited) else QueueNotice(DELETE_GONE)
            QUEUE_SENDING -> QueueNotice(CHANGE_SENDING)
            else -> null
        }
        if (notice == null) {
            val msg = describe(what, e)
            showProblem(msg, e)
            update(sid) { it.copy(error = msg) }
            return
        }
        update(sid) { it.copy(notice = notice) }
        refreshQueue(sid)
    }

    /** Read [sid]'s queue, and its log if followed, again: a change found them stale. */
    private suspend fun refreshQueue(sid: Sid) {
        try {
            setQueue(sid, feed.queues()[sid].orEmpty())
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {}
        if (sid in nextExpected) runCatching { catchUp(sid) }
    }

    /** The user dismissed [sid]'s notice, or acted on it. */
    fun clearNotice(sid: Sid) {
        if (_sessions.value[sid]?.notice == null) return
        update(sid) { it.copy(notice = null) }
    }
    fun moveQueued(sid: Sid, id: String, to: Int) = launchPoke("move", sid) { feed.queueDo(queueMove(sid, id, to)) }
    fun sendQueuedNow(sid: Sid, id: String) = launchPoke("send now", sid) { feed.queueDo(queueNow(sid, id)) }

    /** A restart of [old] as [new] takes over what [old] had queued. */
    fun adoptQueue(old: Sid, new: Sid) {
        if (_queues.value[old].isNullOrEmpty()) return
        launchPoke("queue move", new) { feed.queueDo(queueAdopt(old, new)) }
    }

    /**
     * Send a turn that was not delivered (or not confirmed) again, at the
     * user's word. An unconfirmed one is looked for first: found, it landed.
     */
    fun retryTurn(sid: Sid, host: String, id: Long) {
        val send = _turnSends.value[sid]?.firstOrNull {
            it.id == id && (it.state == SendState.Failed || it.state == SendState.Unconfirmed)
        } ?: return
        if (firstSends[sid]?.id == id) return retryFirst(sid, send)
        val again = send.copy(startedAt = clock(), state = SendState.Pending, host = host)
        setSend(sid, again)
        Actions.record("send.retry", "sid" to sid, "id" to id, "was" to send.state.name.lowercase())
        scope.launch {
            if (send.state == SendState.Unconfirmed && landed(sid, send) == true) {
                setSend(sid, again.copy(state = landedState(sid, send)))
                return@launch
            }
            deliver(sid, host, again)
        }
    }

    private fun setSend(sid: Sid, send: TurnSend) {
        _turnSends.update { m -> m + (sid to m[sid].orEmpty().map { if (it.id == send.id) send else it }) }
    }

    /**
     * Poke the turn and await its ack, and say where it stands. Unacked,
     * it most likely landed (Eyre applies a PUT on a clogged channel), so
     * the session's log, from where it stood at send time, is watched for
     * it for a while; if it never shows, it is "unconfirmed", with a Retry
     * (and a look again at the next reconnect). One whose PUT failed (the
     * ship out of reach) waits for the connection, in the outbox.
     */
    private suspend fun deliver(sid: Sid, host: String, send: TurnSend, now: Boolean = false, fromOutbox: Boolean = false): SendState {
        turnStart[sid] = clock()
        // a resend is looked for in the log from where the first went
        val from = if (send.tried) send.from else nextExpected[sid] ?: 0L
        val state = try {
            // through our ship's queue (it queues while the session works);
            // an older desk refuses that, and the turn goes as before. the
            // queue's own refusals (full, too long) are shown, not routed around
            val queued = !queueRefused && try {
                feed.queueDo(queueSend(sid, send.text, send.images, now, send.cid)); true
            } catch (e: PokeRefused) {
                queueRefusal(e)?.let { why ->
                    showProblem("send refused: $why", e)
                    update(sid) { it.copy(error = "send refused: $why") }
                    throw e
                }
                false
            }
            if (!queued) feed.do_(host, sendTurn(sid, send.text, send.images))
            SendState.Acked
        } catch (c: CancellationException) {
            throw c
        } catch (_: PokeUnconfirmed) {
            val landed = confirm {
                lastUserTurn(feed.sessionLog(sid, from).map { it.event }) == send.text ||
                    _queues.value[sid].orEmpty().any { it.cid == send.cid }
            }
            if (landed) SendState.Acked else SendState.Unconfirmed
        } catch (_: PokeRefused) {
            SendState.Failed
        } catch (_: java.io.IOException) {
            SendState.Offline // out of reach: it waits for the connection
        } catch (_: Exception) {
            SendState.Failed
        }
        // the queue's fact may come before the ack: queued stays queued
        val queued = state == SendState.Acked && (
            _turnSends.value[sid]?.firstOrNull { it.id == send.id }?.state == SendState.Queued ||
                _queues.value[sid].orEmpty().any { it.cid == send.cid && !it.sending })
        val final = if (queued) SendState.Queued else state
        setSend(sid, send.copy(state = final, tried = true, from = from))
        Actions.record("send.result", "sid" to sid, "id" to send.id, "state" to final.name.lowercase(),
            "outbox" to fromOutbox.takeIf { it })
        if (final == SendState.Offline && !fromOutbox) kickOutbox()
        return final
    }

    /**
     * Answer a permission request and wait for the ship's ack, for a
     * notification action; throws when the answer did not get through.
     */
    suspend fun answerPermissionNow(sid: Sid, reqId: String, host: String, allow: Boolean) {
        // a session followed here whose prompt is gone (or another): answered already
        val st = _sessions.value[sid]
        if (st != null && st.pendingPermission?.reqId != reqId) {
            Actions.record("permission.answer", "sid" to sid, "verdict" to if (allow) "allow" else "deny", "from" to "notification", "result" to "already-answered")
            throw io.nisfeb.reins.ui.AlreadyAnswered()
        }
        Actions.record("permission.answer", "sid" to sid, "verdict" to if (allow) "allow" else "deny", "from" to "notification")
        feed.do_(host, answerPermission(sid, reqId, allow))
        update(sid) { st -> if (st.pendingPermission?.reqId == reqId) st.copy(pendingPermission = null) else st }
    }

    fun answerPermission(sid: Sid, reqId: String, host: String, allow: Boolean) {
        // Optimistically clear the prompt; the verdict travels to the host.
        // Should it not get there, the prompt comes back to be answered again,
        // unless the session has logged anything since (that settles it).
        // An unacked answer most likely landed, and answering twice is not
        // harmless: it comes back only when the ship's log, looked at for a
        // while, shows nothing past the prompt.
        val before = _sessions.value[sid]
        val prompt = before?.pendingPermission?.takeIf { it.reqId == reqId }
        val lastSeq = before?.recent()?.lastOrNull()?.first
        Actions.record("permission.answer", "sid" to sid, "verdict" to if (allow) "allow" else "deny", "from" to "screen")
        update(sid) { it.copy(pendingPermission = null) }
        launchPoke("answer", sid, undo = { st ->
            if (prompt != null && st.pendingPermission == null && st.recent().lastOrNull()?.first == lastSeq)
                st.copy(pendingPermission = prompt) else st
        }) {
            try {
                feed.do_(host, answerPermission(sid, reqId, allow))
            } catch (e: PokeUnconfirmed) {
                // a later prompt (a parallel tool call's) is no sign this one
                // was answered: the agent asks them all before it goes on
                val after = (lastSeq ?: -1L) + 1
                if (!confirm {
                        feed.sessionLog(sid, after).any { it.seq >= after && it.event !is SessionEvent.PermissionRequest }
                    }) throw e
            }
        }
    }

    /** Ask the host to switch [sid]'s permission mode; the agent reports it back. */
    fun setMode(sid: Sid, host: String, mode: String) {
        launchPoke("mode change", sid) { feed.do_(host, setMode(sid, mode)) }
    }

    /** Switch [sid]'s model quietly (protocol 13); the new model lands as the session's own output. */
    fun setModel(sid: Sid, host: String, model: String) {
        launchPoke("model change", sid) { feed.do_(host, setModel(sid, model)) }
    }

    /**
     * Rename [sid] on its host; a blank [title] gives it back to the generated
     * labels. Our ship keeps the title as it takes the poke, so the list is
     * read again at once (it used to wait for the next refresh, and the old
     * title stayed on screen).
     */
    fun setTitle(sid: Sid, host: String, title: String) {
        launchPoke("rename", sid) { feed.do_(host, setTitle(sid, title)); refreshSessions() }
    }

    fun endSession(sid: Sid, host: String) {
        launchPoke("end", sid) {
            feed.do_(host, endSession(sid))
            markEnding(sid)
        }
    }

    /**
     * End several sessions in bulk (e.g. "End idle"). Runs with bounded
     * concurrency so one slow host does not stall the rest without flooding
     * Eyre, marks acked targets finished optimistically, reports any failures
     * once, then refreshes the session list.
     */
    fun endSessions(targets: List<Pair<Sid, String>>): Job = scope.launch {
        val unique = targets.distinctBy { it.first }
        if (unique.isEmpty()) return@launch
        val gate = Semaphore(4)
        val failures = coroutineScope {
            unique.map { (sid, host) ->
                async {
                    gate.withPermit {
                        try {
                            feed.do_(host, endSession(sid))
                            markEnding(sid)
                            null
                        } catch (c: CancellationException) {
                            throw c
                        } catch (e: Exception) {
                            update(sid) { it.copy(error = describe("end", e)) }
                            sid to e
                        }
                    }
                }
            }.awaitAll().filterNotNull()
        }
        if (failures.isNotEmpty()) {
            val first = failures.first().second
            val msg = if (failures.size == 1) describe("end", first)
            else "Couldn't end ${failures.size} of ${unique.size} sessions: ${describe("end", first)}"
            showProblem(msg, first)
        }
        refreshSessions()
    }

    /** Stop a session's current turn and its subagents; the session stays. */
    fun interrupt(sid: Sid, host: String) {
        launchPoke("stop", sid) { feed.do_(host, interrupt(sid)) }
    }

    /**
     * [ship]'s harness sha as the ship knows it now, the device list
     * refreshed to ask. Callable from any thread: the list is taken on the
     * store's own, where [applyDevices]'s alert maps live.
     */
    suspend fun harnessShaOf(ship: String): String? {
        val info = feed.deviceInfo()
        withContext(dispatcher) { applyDevices(info) }
        return info.devices.firstOrNull { it.ship == ship }?.harnessVersion?.sha
    }

    fun refreshDevices() {
        scope.launch {
            runCatching { feed.deviceInfo() }.onSuccess { applyDevices(it) }
            runCatching { feed.watchdog() }.onSuccess { _watchdog.value = it }
        }
    }

    /** Mute watchdog alerts for [ship] (or one [check] on it) for [minutes] (null = until unmuted). */
    fun muteWatchdog(ship: String, check: String? = null, minutes: Int? = null) {
        launchPoke("muting watchdog on $ship") {
            feed.watchdogDo(watchdogMute(ship, check, minutes))
            runCatching { feed.watchdog() }.onSuccess { _watchdog.value = it }
        }
    }

    /** Unmute watchdog alerts for [ship] (or one [check] on it). */
    fun unmuteWatchdog(ship: String, check: String? = null) {
        launchPoke("unmuting watchdog on $ship") {
            feed.watchdogDo(watchdogUnmute(ship, check))
            runCatching { feed.watchdog() }.onSuccess { _watchdog.value = it }
        }
    }

    /** Take a device list; a machine turning red raises a health notice. */
    private fun applyDevices(info: DeviceInfo) {
        _devices.value = info.devices
        _selfHealth.value = info.self
        _deviceInfo.value = info
        val now = clock() / 1000
        val statuses = info.devices.associate { it.ship to healthStatus(it.online, it.harness, it.health, now) } +
            (controller to healthStatus(true, "unknown", info.self, now))
        val raised = healthAlerts.update(statuses)
        if (notifyPrefs.health) raised.forEach { _notices.tryEmit(it) }

        // P2: threshold crossings per machine, from the latest sample and usage.
        val healthByShip = info.devices.associate { it.ship to it.health } + (controller to info.self)
        val alerts = healthByShip.mapValues { (ship, h) ->
            machineAlerts(h, _history.value[ship]?.lastOrNull(), usageLimited(_usage.value[ship]))
        }
        healthThresholdAlerts.update(alerts, notifyPrefs).forEach { _notices.tryEmit(it) }
    }

    /**
     * Add a device to the cluster: allow it, then watch it. Allowing alone
     * doesn't subscribe to its inventory/sessions, so both pokes are needed.
     * Refreshes the device list after so the UI reflects the new row.
     */
    fun addDevice(ship: String) {
        launchPoke("adding $ship") {
            feed.admin("allow", ship)
            feed.admin("watch-device", ship)
            runCatching { feed.deviceInfo() }.onSuccess { applyDevices(it) }
        }
    }

    // What a machine's state decides, read again: the devices, where new
    // work may go (dispatch) and which tasks are held.
    private suspend fun refreshFleet() {
        runCatching { feed.deviceInfo() }.onSuccess { applyDevices(it) }
        runCatching { feed.watchdog() }.onSuccess { _watchdog.value = it }
        runCatching { feed.dispatch() }.onSuccess { _dispatch.value = it }
        runCatching { feed.tasks() }.onSuccess { ts -> _tasks.value = ts.associateBy { it.id } }
        runCatching { feed.sheets() }.onSuccess { if (it != null) _sheets.value = it }
    }

    /**
     * Make [ship] an owner of [host] (null: our own machine), or stop it. Only an owner of the
     * machine may, and the ship refuses to leave it with no owner.
     */
    fun setOwner(host: String?, ship: String, owner: Boolean) {
        launchPoke("${if (owner) "add" else "remove"} owner $ship${host?.let { " on $it" }.orEmpty()}") {
            feed.ownerAct(if (owner) "own" else "disown", ship, host)
            refreshFleet()
        }
    }

    /** Arm a copy of projects, schedules and connections from [ship] to this ship, for an hour. */
    fun acceptCopyFrom(ship: String) {
        launchPoke("accept a copy from $ship") { feed.copyAct("accept-copy", ship) }
    }

    /** Send this ship's projects, schedules and connections to [ship], which must have armed it. */
    fun copyTo(ship: String) {
        launchPoke("copy to $ship") { feed.copyAct("copy-to", ship) }
    }

    /**
     * Pause, drain or resume [ship]: no new sessions or tasks start on a
     * machine that is not active; what runs there carries on. A refusal
     * (a ship that is not a device) shows as a problem.
     */
    fun setDeviceState(ship: String, state: MachineState) {
        launchPoke("${machineStateVerb(state)} $ship") {
            feed.setDeviceState(ship, state)
            refreshFleet()
        }
    }

    /**
     * Retire [ship]: the controller stops watching it and forgets its
     * sessions (each announced on the forgotten feed). Without [force] the
     * ship refuses while the machine has live sessions or open tasks, and
     * its reason is shown; with it those tasks are cancelled.
     */
    fun forgetDevice(ship: String, force: Boolean) {
        scope.launch {
            try {
                feed.forgetDevice(ship, force)
                refreshFleet()
                refreshSessions()
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                val what = "retire $ship"
                showProblem((e as? PokeRefused)?.let { retireRefusal(ship, it.message) } ?: describe(what, e), e)
                // what blocked it may have changed under us: show it as it is now
                refreshFleet()
                refreshSessions()
            }
        }
    }

    /**
     * Move [task] to [device]: the ship has no reassign, so the task is
     * added again with the new machine (same project, item, agent and
     * model; its checkout there as the working directory) and only then is
     * the old one deleted. A refused add leaves the old task as it was.
     */
    fun reassignTask(task: Task, device: String) {
        launchPoke("task reassign") {
            val t = reassignedTask(task, device, _dispatch.value)
            feed.addTask(t.project, t.item, t.assignee, t.cwd)
            feed.deleteTask(task.id)
        }
    }

    /** Read the tasks again: which are held changes with their machines' states, and no fact says so. */
    fun refreshTasks() {
        scope.launch { runCatching { feed.tasks() }.onSuccess { ts -> _tasks.value = ts.associateBy { it.id } } }
    }

    // when each machine's inventory was last asked for, ms; confined to the UI thread
    private val inventoryAsked = mutableMapOf<String, Long>()

    /** Refresh [ship]'s inventory (its agents, Claude's cost caps) unless it was asked for in the last [maxAgeMs]. */
    fun refreshInventoryIfStale(ship: String, maxAgeMs: Long = 60_000) {
        val now = clock()
        if ((inventoryAsked[ship] ?: Long.MIN_VALUE / 2) > now - maxAgeMs) return
        inventoryAsked[ship] = now
        refreshInventory(if (ship == controller) null else ship)
    }

    private val _history = MutableStateFlow<Map<String, List<Sample>>>(emptyMap())

    /** Each machine's health history by ship, for its sparklines. */
    val history: StateFlow<Map<String, List<Sample>>> = _history.asStateFlow()

    // when history was last asked for, ms; confined to the UI thread
    private var historyAsked = Long.MIN_VALUE / 2

    /**
     * Fetch [history] unless it was asked for in the last [maxAgeMs]: the
     * ship samples every 5 minutes, so the device polls never fetch it.
     */
    fun refreshHistoryIfStale(maxAgeMs: Long = HISTORY_MAX_AGE_MS) {
        val now = clock()
        if (historyAsked > now - maxAgeMs) return
        historyAsked = now
        scope.launch { runCatching { feed.history() }.onSuccess { _history.value = it } }
    }

    private val _usage = MutableStateFlow<Map<String, DeviceUsage>>(emptyMap())

    /** Per-machine Claude usage windows + spend by ship, for the providers pane. */
    val usage: StateFlow<Map<String, DeviceUsage>> = _usage.asStateFlow()

    fun refreshUsage() {
        scope.launch { runCatching { feed.usage() }.onSuccess { _usage.value = it } }
    }

    private val _logins = MutableStateFlow<Map<String, List<LoginResult>>>(emptyMap())

    /** Per-machine login-verification results by ship (v0.2.34); the Accounts screen surfaces them. */
    val logins: StateFlow<Map<String, List<LoginResult>>> = _logins.asStateFlow()

    private val _schedules = MutableStateFlow<List<Schedule>?>(null)
    /** Our scheduled runs, as of the last [refreshSchedules]; null until read, or from an older desk. */
    val schedules: StateFlow<List<Schedule>?> = _schedules.asStateFlow()

    private val _sheets = MutableStateFlow<SheetsResponse?>(null)
    /** Collaborative Lattice workstream sheets (`/x/sheets`, protocol 23); null until read, or from an older desk. */
    val sheets: StateFlow<SheetsResponse?> = _sheets.asStateFlow()

    fun refreshSheets() {
        scope.launch { runCatching { feed.sheets() }.onSuccess { if (it != null) _sheets.value = it } }
    }

    /** Create a new collaborative Lattice workstream sheet, refreshing sheets afterward. */
    fun createSheet(name: String, concurrency: Int, defaults: SheetDefaults) {
        launchPoke("creating sheet") {
            feed.sheetDo(sheetCreate(name, concurrency, defaults))
            runCatching { feed.sheets() }.onSuccess { if (it != null) _sheets.value = it }
            runCatching { feed.tasks() }.onSuccess { ts -> _tasks.value = ts.associateBy { it.id } }
        }
    }

    /** Update an existing workstream sheet's name, concurrency, or execution defaults. */
    fun updateSheet(id: String, name: String, concurrency: Int, defaults: SheetDefaults) {
        launchPoke("updating sheet") {
            feed.sheetDo(sheetUpdate(id, name, concurrency, defaults))
            runCatching { feed.sheets() }.onSuccess { if (it != null) _sheets.value = it }
            runCatching { feed.tasks() }.onSuccess { ts -> _tasks.value = ts.associateBy { it.id } }
        }
    }

    /** Request an immediate reconciliation sync from Lattice for [id]. */
    fun syncSheet(id: String) {
        launchPoke("syncing sheet") {
            feed.sheetDo(sheetSync(id))
            runCatching { feed.sheets() }.onSuccess { if (it != null) _sheets.value = it }
            runCatching { feed.tasks() }.onSuccess { ts -> _tasks.value = ts.associateBy { it.id } }
        }
    }

    /** Archive a workstream sheet: stops syncing and hides its cards automatically. */
    fun archiveSheet(id: String) {
        launchPoke("archiving sheet") {
            feed.sheetDo(sheetArchive(id))
            runCatching { feed.sheets() }.onSuccess { if (it != null) _sheets.value = it }
            runCatching { feed.tasks() }.onSuccess { ts -> _tasks.value = ts.associateBy { it.id } }
        }
    }

    /** Acknowledge a post-start sheet spec edit, optionally spawning a draft follow-up task. */
    fun ackSpecEdit(taskId: String, spawn: Boolean) {
        launchPoke(if (spawn) "creating follow-up task" else "dismissing spec edit") {
            feed.sheetDo(sheetAckSpecEdit(taskId, spawn))
            runCatching { feed.tasks() }.onSuccess { ts -> _tasks.value = ts.associateBy { it.id } }
            runCatching { feed.sheets() }.onSuccess { if (it != null) _sheets.value = it }
        }
    }

    private val _connections = MutableStateFlow<List<Connection>?>(null)
    /** Our service connections, as of the last [refreshConnections]; null until read, or from an older desk. */
    val connections: StateFlow<List<Connection>?> = _connections.asStateFlow()

    fun refreshConnections() {
        scope.launch { runCatching { feed.connections() }.onSuccess { _connections.value = it } }
    }

    /** A connection's activity, read now; null when it can't be. */
    suspend fun connectionLog(id: String): List<ConnEvent>? = runCatching { feed.connectionLog(id) }.getOrNull()

    /**
     * Change our connections ([connectionPut] and the rest), then read them
     * again. A put or check is answered by its host's harness a moment
     * later, so those read once more after a pause. A put carries a
     * password: [label] must never name it, and nothing here logs [json].
     */
    fun connectionDo(json: JsonObject, label: String) {
        launchPoke(label) {
            feed.connectionDo(json)
            runCatching { feed.connections() }.onSuccess { _connections.value = it }
            val action = (json["action"] as? kotlinx.serialization.json.JsonPrimitive)?.content
            if (action == "put" || action == "check") {
                kotlinx.coroutines.delay(CONNECTION_CHECK_WAIT_MS)
                runCatching { feed.connections() }.onSuccess { _connections.value = it }
            }
        }
    }

    fun refreshSchedules() {
        scope.launch { runCatching { feed.schedules() }.onSuccess { _schedules.value = it } }
    }

    /** Change our schedules ([scheduleSave] and the rest), then read them again. */
    fun scheduleDo(json: JsonObject, label: String) {
        launchPoke(label) {
            feed.scheduleDo(json)
            runCatching { feed.schedules() }.onSuccess { _schedules.value = it }
        }
    }

    fun refreshLogins() {
        scope.launch { runCatching { feed.logins() }.onSuccess { _logins.value = it } }
    }

    /**
     * Store a Claude setup-token for [account] on [host] and verify it (v0.2.34).
     * The token is a secret: it travels straight to the host's harness, is never
     * kept here, and never logged. The result comes back on `/x/logins`; callers
     * refresh it (and usage) after. An older desk nacks it, surfaced as a problem.
     */
    fun login(host: String, account: String, token: String) {
        launchPoke("log in $account") {
            feed.do_(host, login(account, token))
            // give the harness a moment to verify, then pull the result
            runCatching { feed.logins() }.onSuccess { _logins.value = it }
        }
    }

    /**
     * Pull the harness status + agent list for [ship] (null = our local
     * machine) into [inventoryByShip]. The key is the ship's patp, or
     * [controller] when [ship] is null. Best-effort: a malformed/unreachable
     * inventory leaves the prior value untouched.
     */
    fun refreshInventory(ship: String? = null) {
        scope.launch {
            runCatching { feed.inventory(ship) }.onSuccess { (_, agents) ->
                _inventoryByShip.value = _inventoryByShip.value + ((ship ?: controller) to agents)
                advertiseModels(_inventoryByShip.value.values)
            }
        }
    }

    // -- tasks (Task 4) -----------------------------------------------------

    private var forgottenJob: Job? = null

    /** Follow `/sessions` facts: forgotten sessions and cross-device read marks. */
    fun connectForgotten() {
        if (forgottenJob != null) return
        forgottenJob = scope.launch {
            var attempt = 0
            while (isActive) {
                try {
                    val raw = feed.openSessionFacts()
                    if (raw != null) {
                        raw.collect { el ->
                            attempt = 0
                            val gone = parseForgotten(el)
                            if (gone.isNotEmpty()) drop(gone.toSet())
                            parseSeenFact(el)?.let { (sid, active) -> applySeen(sid, active) }
                            parseStarredFact(el)?.let { (sid, st) -> applyStarred(sid, st) }
                        }
                    } else {
                        feed.openForgotten().collect { sids -> attempt = 0; drop(sids.toSet()) }
                    }
                } catch (c: CancellationException) {
                    throw c
                } catch (_: SubscribeRefused) {
                    return@launch   // an older ship: no such path
                } catch (_: Throwable) {}
                backoff(attempt++)
            }
        }
    }

    // Called from the UI (forget/forgetFinished) and from the store thread (the
    // openForgotten collector); confine the collectJobs mutation and the flow
    // writes to the single store thread either way.
    private fun drop(sids: Set<Sid>) {
        if (sids.isEmpty()) return
        // said before the lists change, so who shows these sessions can let go
        _forgotten.tryEmit(sids)
        scope.launch {
            _summaries.update { it.filterNot { s -> s.sid in sids } }
            _sessions.update { it - sids }
            _startInfo.update { it - sids }
            _sentTurns.update { it - sids }
            _turnSends.update { it - sids }
            for (sid in sids) {
                latestStar.remove(sid)
                pendingStarOp.remove(sid)
                knownSeen.remove(sid)
                // cancelling the follow unsubscribes it (see [follow])
                collectJobs.remove(sid)?.cancel()
                headJobs.remove(sid)?.cancel()
                headReconnecting.remove(sid)
                feedReconnecting.remove(sid)
                nextExpected.remove(sid)
                head.remove(sid)
                quietBelow.remove(sid)
                turnStart.remove(sid)
                gaveUpBackfill.remove(sid)
                startCommands.remove(sid)
                firstSends.remove(sid)
                liveTimes.remove(sid)
                stampedTo.remove(sid)
                stampsOpened.remove(sid)
            }
        }
    }

    private val _handoff = MutableStateFlow<HandoffProgress?>(null)
    /** The handoff in progress, or its outcome; null when none was asked for. */
    val handoffProgress: StateFlow<HandoffProgress?> = _handoff.asStateFlow()
    fun clearHandoff() { _handoff.value = null }

    private class HandoffFailed(message: String) : Exception(message)

    /** Wait until [sid]'s status meets [ok]; a finished status that does not fails the step with its detail. */
    private suspend fun awaitStatus(sid: Sid, step: String, timeoutMs: Long, ok: (String) -> Boolean): String {
        val st = withTimeoutOrNull(timeoutMs) {
            _sessions.map { it[sid] }.first { s -> s != null && (ok(s.status) || s.status in FINISHED_STATUSES) }
        } ?: throw HandoffFailed("$step: no answer (its harness may need an update)")
        if (!ok(st.status)) {
            val detail = latestStatus(st.log)?.detail
            throw HandoffFailed("$step: ${detail?.ifBlank { null } ?: st.status}")
        }
        return st.status
    }

    /**
     * Move a Claude session to another machine and/or account (see [HandoffRequest]).
     * Progress and the outcome land in [handoffProgress]; the helper sessions are
     * cleared once it is done (a failed one is left to look at).
     */
    fun handoff(r: HandoffRequest): Job = scope.launch {
        fun step(t: String) { _handoff.value = HandoffProgress.Step(t) }
        val helpers = mutableListOf<Pair<Sid, String>>()
        var stopped = false
        try {
            step("finding the Claude session")
            val claude = r.claudeSession ?: claudeSessionOf(r.sid) ?: throw HandoffFailed("no Claude session id to hand off")
            val status = _sessions.value[r.sid]?.status ?: _summaries.value.firstOrNull { it.sid == r.sid }?.status
            if (status in RUNNING_STATUSES) {
                step("stopping it on ${shortShip(r.host)}")
                feed.do_(r.host, endSession(r.sid))
                stopped = true
                awaitStatus(r.sid, "stopping it", STEP_MS) { it in FINISHED_STATUSES }
            }
            if (r.host == r.toHost) {
                val what = "copying the transcript to ${r.toAccount}"
                step(what)
                val c = Sid(controller, UvKey.random()).also { helpers += it to r.host }
                startSession(r.host, "handoff-copy", r.cwd, sid = c, opts = buildJsonObject {
                    put("fromAccount", r.account ?: ""); put("toAccount", r.toAccount); put("cwd", r.cwd); put("claudeSession", claude)
                }.toString())
                awaitStatus(c, what, STEP_MS) { it == "done" }
            } else {
                val reading = "reading the transcript on ${shortShip(r.host)}"
                step(reading)
                // recorded before the start, so a start that fails is still cleared
                val ex = Sid(controller, UvKey.random()).also { helpers += it to r.host }
                startSession(r.host, "handoff-export", r.cwd, sid = ex, opts = buildJsonObject {
                    put("account", r.account ?: ""); put("cwd", r.cwd); put("claudeSession", claude)
                }.toString())
                awaitStatus(ex, reading, STEP_MS) { it == "done" }
                val (chunks, sha, _) = handoffChunks(_sessions.value[ex]?.log.orEmpty())
                    ?: throw HandoffFailed("$reading: the transcript came incomplete")
                val sending = "sending it to ${shortShip(r.toHost)}"
                step(sending)
                val im = Sid(controller, UvKey.random()).also { helpers += it to r.toHost }
                startSession(r.toHost, "handoff-import", r.toCwd, sid = im, opts = buildJsonObject {
                    put("account", r.toAccount); put("cwd", r.toCwd); put("srcCwd", r.cwd); put("claudeSession", claude)
                    put("n", chunks.size); put("sha256", sha)
                }.toString())
                awaitStatus(im, sending, STEP_MS) { it == "running" || it == "done" }
                // one at a time, in order: each waits for the ship's ack, or times out
                chunks.forEachIndexed { i, c ->
                    step("$sending (${i + 1} of ${chunks.size})")
                    withTimeoutOrNull(CHUNK_MS) { feed.do_(r.toHost, sendTurn(im, c)) }
                        ?: throw HandoffFailed("$sending: chunk ${i + 1} of ${chunks.size} was not answered")
                }
                awaitStatus(im, sending, STEP_MS) { it == "done" }
            }
            step("starting it on ${shortShip(r.toHost)}")
            val note = "handed off from ${shortShip(r.host)}/${r.account ?: "default"}"
            val new = startSession(r.toHost, "claude-code", r.toCwd,
                withNote(startOpts(r.toAccount, r.project, r.model, claude, r.mode, general = r.general), note))
            refreshSessions()
            _handoff.value = HandoffProgress.Done(new, r.toHost)
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            val why = if (e is HandoffFailed) e.message ?: "handoff failed" else describe("handoff", e)
            _handoff.value = HandoffProgress.Failed(
                if (stopped) "$why. The session was stopped on ${shortShip(r.host)}; restart it to go on there." else why,
                stopped = stopped)
        } finally {
            // the helpers' logs hold the transcript: clear them however it ended
            withContext(NonCancellable) {
                for ((h, host) in helpers) {
                    if (_sessions.value[h]?.status !in FINISHED_STATUSES) {
                        runCatching { feed.do_(host, endSession(h)) }
                        withTimeoutOrNull(10_000) { _sessions.map { it[h]?.status }.first { it in FINISHED_STATUSES } }
                    }
                    forget(h, host)
                }
            }
        }
    }

    // -- session move (harness move.ts) --

    private val _move = MutableStateFlow<MoveProgress?>(null)
    /** The move in progress, the look it waits on the user for, or its outcome; null when none was asked for. */
    val moveProgress: StateFlow<MoveProgress?> = _move.asStateFlow()
    private val _moveRows = MutableStateFlow<List<MoveRow>>(emptyList())
    /** A list of sessions being moved one after another, each with how far it is. */
    val moveRows: StateFlow<List<MoveRow>> = _moveRows.asStateFlow()
    private var moveAnswer: CompletableDeferred<Boolean>? = null
    private var moveBusy = false

    /** The user has read what a move will carry: go on, or stop with nothing pushed. */
    fun confirmMove(go: Boolean) { moveAnswer?.complete(go) }
    /** Forget a finished move's outcome (a running one goes on). */
    fun clearMove() {
        if (moveBusy) return
        _move.value = null
        _moveRows.value = emptyList()
    }

    /** Move a Claude session to another machine with its work (see [MoveRequest]); it lands in [moveProgress]. */
    fun move(r: MoveRequest): Job = scope.launch {
        if (moveBusy) return@launch
        moveBusy = true
        val out = try { moveOne(r, auto = false) { _move.value = it } } finally { moveBusy = false }
        _move.value = out
    }

    /**
     * Move sessions one after another to one machine; each lands in its row
     * of [moveRows]. A session with untracked files to carry waits for the
     * user ([confirmMove]) as a single move does; the others go at once.
     */
    fun moveAll(rs: List<MoveRequest>): Job = scope.launch {
        if (moveBusy || rs.isEmpty()) return@launch
        moveBusy = true
        try {
            _moveRows.value = rs.map { MoveRow(it, null) }
            rs.forEachIndexed { i, r ->
                val set = { p: MoveProgress? -> _moveRows.update { rows -> rows.mapIndexed { j, row -> if (j == i) row.copy(state = p) else row } } }
                val out = moveOne(r, auto = true, set) ?: MoveProgress.Failed("skipped")
                // what was queued for it here goes on there, as a single move does
                (out as? MoveProgress.Done)?.let { adoptQueue(r.sid, it.sid) }
                set(out)
            }
        } finally { moveBusy = false }
    }

    /** Wait until [sid]'s log says what [f] looks for; a session that ends first fails the step with its detail. */
    private suspend fun <T : Any> awaitSaid(sid: Sid, step: String, timeoutMs: Long, f: (List<Pair<Long, SessionEvent>>) -> T?): T {
        val st = withTimeoutOrNull(timeoutMs) {
            _sessions.map { it[sid] }.first { s -> s != null && (f(s.log) != null || s.status in FINISHED_STATUSES) }
        } ?: throw HandoffFailed("$step: no answer (its harness may need an update)")
        return f(st!!.log) ?: throw HandoffFailed("$step: ${latestStatus(st.log)?.detail?.ifBlank { null } ?: st.status}")
    }

    /** A relayed chunk's bytes dropped from the export's log here: a long transcript is never held whole. */
    private fun scrubChunk(sid: Sid, i: Int) {
        _sessions.update { all ->
            val st = all[sid] ?: return@update all
            all + (sid to st.copy(log = st.log.map { (seq, e) ->
                val raw = ((e as? SessionEvent.Output)?.content as? OutputContent.Raw)?.json
                if (raw != null && isMoveChunk(raw, i)) seq to SessionEvent.Output(OutputContent.Raw("""{"handoffChunk":{"i":$i}}""")) else seq to e
            }))
        }
    }

    /**
     * One move, start to end; [show] gets each step. The outcome, or null
     * when the user stopped it at the look. However it ends short of done,
     * the source is told to stop (it deletes its temporary branch and the
     * session there takes turns again) and a session started on the target
     * that never came up is ended.
     */
    private suspend fun moveOne(r: MoveRequest, auto: Boolean, show: (MoveProgress?) -> Unit): MoveProgress? {
        fun step(t: String) = show(MoveProgress.Step(t))
        fun logOf(sid: Sid) = _sessions.value[sid]?.log.orEmpty()
        val helpers = mutableListOf<Pair<Sid, String>>()
        var ex: Sid? = null        // the export, while the source has not been told the move is done
        var started: Sid? = null   // the session started on the target, until it is up
        var keepTemp = false       // the target's restore did not match: the temporary branch stays
        try {
            val looking = "looking at the session on ${shortShip(r.host)}"
            step(looking)
            val claude = r.claudeSession ?: claudeSessionOf(r.sid)
            // recorded before the start, so a start that fails is still cleared
            val e = Sid(controller, UvKey.random()).also { helpers += it to r.host }
            startSession(r.host, MOVE_EXPORT, r.cwd, sid = e, opts = moveExportOpts(r, claude))
            ex = e
            val pre = awaitSaid(e, looking, STEP_MS) { movePreflight(it) }
            if (!auto || pre.untracked > 0) {
                val answer = CompletableDeferred<Boolean>()
                moveAnswer = answer
                show(MoveProgress.Confirm(r, pre))
                val go = withTimeoutOrNull(CONFIRM_MS) { answer.await() } ?: false
                moveAnswer = null
                if (!go) return null
            }
            val carrying = "carrying the work from ${shortShip(r.host)}"
            step(carrying)
            feed.do_(r.host, sendTurn(e, "go"))
            val t = awaitSaid(e, carrying, LONG_STEP_MS) { moveTranscript(it) }
            val work = moveWork(logOf(e)) ?: throw HandoffFailed("$carrying: the work came incomplete")
            val preparing = "getting the project ready on ${shortShip(r.toHost)}"
            step(preparing)
            val im = Sid(controller, UvKey.random()).also { helpers += it to r.toHost }
            startSession(r.toHost, MOVE_IMPORT, r.cwd, sid = im, opts = moveImportOpts(r.toAccount, t, work))
            val prep = try { awaitSaid(im, preparing, LONG_STEP_MS) { movePrepared(it) } }
                catch (f: HandoffFailed) { keepTemp = moveTempLeft(logOf(im)) != null; throw f }
            val sending = "sending the conversation to ${shortShip(r.toHost)}"
            // one at a time, in order: each waits for the ship's ack, or times out
            for (i in 0 until t.n) {
                step("$sending (${i + 1} of ${t.n})")
                // until it is in the export's log, or the export has ended without it
                val c = withTimeoutOrNull(CHUNK_MS) {
                    _sessions.map { it[e] }.first { st -> st == null || st.status in FINISHED_STATUSES || moveChunk(st.log, i) != null }
                }?.let { moveChunk(it.log, i) } ?: throw HandoffFailed("$sending: chunk ${i + 1} of ${t.n} did not come")
                withTimeoutOrNull(CHUNK_MS) { feed.do_(r.toHost, sendTurn(im, c)) }
                    ?: throw HandoffFailed("$sending: chunk ${i + 1} of ${t.n} was not answered")
                scrubChunk(e, i)
                if (moveAsksMore(i, t)) feed.do_(r.host, sendTurn(e, "more"))
            }
            awaitStatus(im, if (t.n > 0) sending else preparing, LONG_STEP_MS) { it == "done" }
            val starting = "starting it on ${shortShip(r.toHost)}"
            step(starting)
            val base = startOpts(r.toAccount, r.project, r.model, if (r.fresh) null else t.claudeSession.ifBlank { null }, r.mode)
            val opts = withPreamble(base, if (!r.fresh) moveTell(t.srcCwd, prep.cwd)
                else moveSummary(logOf(e)) ?: throw HandoffFailed("$carrying: no summary came"))
            val new = startSession(r.toHost, "claude-code", prep.cwd, withReady(withNote(opts, moveNote(r, prep))))
            started = new
            // up: the CLI there has answered, which a conversation it cannot find never does
            awaitSaid(new, starting, STEP_MS) { log -> if (moveIsUp(log)) true else null }
            started = null
            step("closing it on ${shortShip(r.host)}")
            // ex stays set until the source has taken this: if it cannot be told, it is told to stop instead
            withTimeoutOrNull(CHUNK_MS) { feed.do_(r.host, sendTurn(e, "done")) }
                ?: throw HandoffFailed("it is running on ${shortShip(r.toHost)}, but ${shortShip(r.host)} did not answer: end the session there by hand")
            ex = null
            runCatching { awaitStatus(e, "closing it", STEP_MS) { it in FINISHED_STATUSES } }
            refreshSessions()
            return MoveProgress.Done(new, r.toHost, prep.note)
        } catch (c: CancellationException) {
            throw c
        } catch (x: Exception) {
            val why = if (x is HandoffFailed) x.message ?: "move failed" else describe("move", x)
            val offer = moveOffer(helpers.firstNotNullOfOrNull { moveRefusal(logOf(it.first)) })
            return MoveProgress.Failed(moveFailureText(why, offer), offer)
        } finally {
            withContext(NonCancellable) {
                moveAnswer = null
                started?.let { runCatching { feed.do_(r.toHost, endSession(it)) } }
                ex?.let { e ->
                    if (_sessions.value[e]?.status !in FINISHED_STATUSES) {
                        runCatching { withTimeoutOrNull(CHUNK_MS) { feed.do_(r.host, sendTurn(e, if (keepTemp) "abort keep" else "abort")) } }
                        withTimeoutOrNull(60_000) { _sessions.map { it[e]?.status }.first { it in FINISHED_STATUSES } }
                    }
                }
                // the helpers' logs hold the transcript: clear them however it ended
                for ((h, host) in helpers) {
                    if (_sessions.value[h]?.status !in FINISHED_STATUSES) {
                        runCatching { feed.do_(host, endSession(h)) }
                        withTimeoutOrNull(10_000) { _sessions.map { it[h]?.status }.first { it in FINISHED_STATUSES } }
                    }
                    forget(h, host)
                }
            }
        }
    }

    /** Clear a finished session: gone here at once, then the ship forgets it. */
    fun forget(sid: Sid, host: String) {
        drop(setOf(sid))
        scope.launch { runCatching { feed.forgetSession(host, sid) } }
    }

    /** Clear every unstarred finished session (idle longer than [olderThanDays], if given). */
    fun forgetFinished(olderThanDays: Int? = null) {
        val cut = olderThanDays?.let { clock() / 1000 - it * 86_400L }
        drop(_summaries.value.filter { !it.starred && it.status in CLEARABLE_STATUSES && (cut == null || it.active < cut) }
            .map { it.sid }.toSet())
        scope.launch { runCatching { feed.forgetFinished(olderThanDays) } }
    }

    /** The Claude session id a session logged, for Restart; fetched when not held. */
    suspend fun claudeSessionOf(sid: Sid): String? = resumeIdOf(sid, "claude-code")

    /** The conversation an [agentId] session logged, for Restart to resume; fetched when not held. */
    suspend fun resumeIdOf(sid: Sid, agentId: String): String? {
        val key = resumeKey(agentId) ?: return null
        return _sessions.value[sid]?.log?.let { loggedSessionId(it, key) }
            ?: runCatching { loggedSessionId(feed.sessionLog(sid, 0L).map { it.seq to it.event }, key) }.getOrNull()
    }

    /**
     * Subscribe to `/tasks`, seed [tasks]/[taskHost] from the scries, then
     * collect the feed. Subscribe FIRST (the subscribe replays the full task
     * set, and snapshots are idempotent by id) so no update is lost in the gap
     * between seeding and collecting. Idempotent: a second call is a no-op while
     * a collect is live. Mutations stay confined to the single-threaded [scope].
     */
    fun connectTasks() {
        if (taskCollectJob != null) return
        taskCollectJob = scope.launch {
            var attempt = 0
            try {
                // Self-healing loop: a dropped subscription (kick, blip, host
                // re-designation) — or a throw from the initial subscribe/scry —
                // sets the degraded marker and re-subscribes after a backoff,
                // instead of freezing the list forever. Cancellation (dispose)
                // breaks the loop via the CancellationException re-throw.
                while (isActive) {
                    try {
                        val flow = feed.openTasks() // suspends until subscribed
                        _tasks.value = feed.tasks().associateBy { it.id }
                        _taskHost.value = feed.taskHost()
                        runCatching { feed.sheets() }.onSuccess { if (it != null) _sheets.value = it }
                        _tasksError.value = null // connected: clear the degraded marker
                        attempt = 0
                        flow.collect { applyTaskUpdate(it) }
                        // collect returned without error → the feed completed
                        // (server-side close). Treat as a drop and reconnect.
                    } catch (c: CancellationException) {
                        throw c
                    } catch (e: Throwable) {
                        _tasksError.value = "feed error: ${shipMessage(e.message) ?: e::class.simpleName}"
                    }
                    if (!isActive) break
                    backoff(attempt++) // before re-subscribing
                }
            } finally {
                taskCollectJob = null // allow a fresh connectTasks after dispose/cancel
            }
        }
    }

    fun addTask(project: String, item: String, assignee: Assignee, cwd: String) {
        launchPoke("new task") { feed.addTask(project, item, assignee, cwd) }
    }

    /** Add a unified board card with optional title, opts, and explicit ready state (protocol 23). */
    fun addCard(
        project: String,
        title: String,
        item: String,
        assignee: Assignee,
        cwd: String,
        opts: String = "",
        ready: Boolean = true,
    ) {
        launchPoke("new task") {
            feed.addCard(project, title, item, assignee, cwd, opts, ready)
            runCatching { feed.tasks() }.onSuccess { ts -> _tasks.value = ts.associateBy { it.id } }
        }
    }

    /** Edit a board card's project, title, spec, assignee, cwd, or opts (protocol 23). */
    fun editTask(
        id: String,
        project: String,
        title: String,
        item: String,
        assignee: Assignee,
        cwd: String,
        opts: String = "",
    ) {
        launchPoke("edit task") {
            feed.editTask(id, project, title, item, assignee, cwd, opts)
            runCatching { feed.tasks() }.onSuccess { ts -> _tasks.value = ts.associateBy { it.id } }
        }
    }

    /** Explicitly mark a card Ready (moves Draft/Parked -> Queued) or back to Draft (protocol 23). */
    fun setTaskReady(id: String, ready: Boolean) {
        launchPoke(if (ready) "mark ready" else "mark draft") {
            feed.setTaskReady(id, ready)
            runCatching { feed.tasks() }.onSuccess { ts -> _tasks.value = ts.associateBy { it.id } }
            runCatching { feed.sheets() }.onSuccess { if (it != null) _sheets.value = it }
        }
    }

    fun markDone(id: String) {
        launchPoke("task update") { feed.setTaskStatus(id, "done") }
    }

    fun cancel(id: String) {
        launchPoke("task update") { feed.setTaskStatus(id, "cancelled") }
    }

    /** Set a task aside: the host stops driving it, and its session's turn, until it is resumed (protocol 15). */
    fun park(id: String) {
        launchPoke("task update") { feed.setTaskStatus(id, "parked") }
    }

    /** Open a parked task again; the host's next tick picks it up. */
    fun resume(id: String) {
        launchPoke("task update") { feed.setTaskStatus(id, "open") }
    }

    fun deleteTask(id: String) {
        launchPoke("task delete") { feed.deleteTask(id) }
    }

    /** Run an open task now, as the host's tick would; the host refuses one within 30 s of the last. */
    fun runNow(id: String) {
        scope.launch {
            try {
                feed.promptNow(id)
            } catch (c: CancellationException) {
                throw c
            } catch (e: PokeRefused) {
                showProblem(if ("just prompted" in e.message.orEmpty()) "Run now: just prompted; try again in a moment"
                    else describe("Run now", e), e)
            } catch (e: Exception) {
                showProblem(describe("Run now", e), e)
            }
        }
    }

    // Designate the host / arm the tick. Optimistically reflected, and the
    // host and tick are not read back after: the poke awaits its ack, so an
    // accepted set stands as made. A NACKED admin poke shows as a problem
    // (launchPoke) but leaves the optimistic value until the next reconnect
    // re-seeds taskHost (the /tasks feed carries no host/tick facts). Rare in
    // practice: the host picker only offers known ships and the tick hint
    // matches the @dr parser. A remote host's later refusal is read back by
    // [recheckTaskHost], its problems and unmoved tasks only.
    //
    // The optimistic writes run on the CALLER thread while the reconnect loop
    // seeds _taskHost on the store scope — `update` (CAS) keeps the
    // read-modify-write atomic so a concurrent seed isn't silently reverted.

    /** Designate (or, with null, clear) the cluster task host. */
    fun setTaskHost(host: String?) {
        _taskHost.update { (it ?: TaskHost(null, null)).copy(host = host) }
        launchPoke("task host") { feed.setTaskHost(host); recheckTaskHost() }
    }

    /**
     * A remote host answers a designation (or a moved task) seconds after
     * our own ship took the set: read its report of problems and unmoved
     * tasks a little later, and say so when something was refused. Only
     * those fields are taken, so the optimistic host and tick stand.
     */
    private fun recheckTaskHost() {
        scope.launch {
            for (wait in listOf(5_000L, 15_000L)) {
                delay(wait)
                val h = runCatching { feed.taskHost() }.getOrNull() ?: continue
                val before = _taskHost.value?.problems.orEmpty()
                _taskHost.update { (it ?: h).copy(problems = h.problems, unmoved = h.unmoved) }
                h.problems.firstOrNull()?.takeIf { it !in before }?.let {
                    _problem.value = "Task host: $it"
                    Actions.record("error.shown", "reason" to "Task host: $it")
                }
            }
        }
    }

    /** Set (or, with null, clear) the dispatch tick interval. */
    fun setTick(interval: String?) {
        _taskHost.update { (it ?: TaskHost(null, null)).copy(tick = interval) }
        launchPoke("dispatch tick") { feed.setTick(interval); recheckTaskHost() }
    }

    private fun applyTaskUpdate(u: TaskUpdate) {
        when (u) {
            // a snapshot never carries the result: the task keeps the one it had,
            // and its held mark while it is still open with no session
            is TaskUpdate.Snapshot -> {
                val had = _tasks.value[u.task.id]
                _tasks.value = _tasks.value + (u.task.id to u.task.copy(
                    result = u.task.result ?: had?.result,
                    held = u.task.held ?: had?.held?.takeIf { u.task.status == "open" && u.task.session == null },
                    meta = u.task.meta ?: had?.meta,
                ))
            }
            is TaskUpdate.Removed -> _tasks.value = _tasks.value - u.id
            // the host sends results after the tasks: one for a task we do not know is stale
            is TaskUpdate.Result -> _tasks.value[u.id]?.let { _tasks.value = _tasks.value + (u.id to it.copy(result = u.result)) }
            is TaskUpdate.Meta -> _tasks.value[u.id]?.let { _tasks.value = _tasks.value + (u.id to it.copy(meta = u.meta)) }
        }
    }

    /**
     * What [sid]'s turn is doing right now (P1): the latest tool's label, or
     * null when idle/unknown. Derived from the log the store already holds, so
     * the working row and the fleet grid (F1) share one source of truth.
     */
    fun activityOf(sid: Sid): String? =
        _sessions.value[sid]?.log?.let { io.nisfeb.reins.ui.activityLabel(it) }

    // Set by [dispose]: the follows then end without unsubscribing one by one.
    @Volatile private var disposed = false

    /** Cancel the owning scope and all session-collect jobs. */
    fun dispose() {
        disposed = true
        scope.cancel()
        // a change the writer had not got to yet is not lost with it
        outboxFile?.let { saveOutbox(it) }
        liveTimes.clear()
    }

    // -- internals ----------------------------------------------------------

    private suspend fun applyUpdate(u: SessionUpdate) {
        val sid = u.sid
        val expected = nextExpected[sid] ?: 0L
        when {
            u.seq < expected -> return // duplicate / already applied
            u.seq == expected -> {
                appendEvent(sid, u.seq, u.event, live = true)
                nextExpected[sid] = u.seq + 1
            }
            else -> { // gap: backfill [expected, u.seq) then apply u
                // F5: once we've given up backfilling this session, don't
                // re-scry on every fact (that was a scry-storm + permanent
                // wedge). Drop the out-of-order fact; the session is degraded.
                if (sid in gaveUpBackfill) return
                backfill(sid, expected, u.seq)
                fetchStamps(sid)
                if ((nextExpected[sid] ?: 0L) == u.seq) {
                    appendEvent(sid, u.seq, u.event, live = true)
                    nextExpected[sid] = u.seq + 1
                }
                // If still gapped after the capped backfill, drop u rather than
                // append out of order; the next contiguous fact (or a later
                // backfill) heals it — unless backfill latched gaveUpBackfill.
            }
        }
    }

    /**
     * The ship answers a log read with every entry it has from the asked seq
     * on, so one that starts later has dropped the older ones (a shell
     * session keeps only its tail): carry on from its oldest. True on a skip.
     */
    private fun skipTrimmed(sid: Sid, entries: List<LogEntry>): Boolean {
        val first = entries.firstOrNull()?.seq ?: return false
        if (first <= (nextExpected[sid] ?: 0L)) return false
        nextExpected[sid] = first
        return true
    }

    /**
     * Fetch missing entries to close the gap up to (but excluding) [target].
     * Capped to avoid an infinite loop if the host keeps returning a still-gapped
     * log (e.g. entries genuinely pruned); on exhaustion we log and give up.
     */
    private suspend fun backfill(sid: Sid, from: Long, target: Long) {
        var attempts = 0
        while ((nextExpected[sid] ?: 0L) < target && attempts < MAX_BACKFILL_ATTEMPTS) {
            attempts++
            val cur = nextExpected[sid] ?: 0L
            val entries = feed.sessionLog(sid, cur).sortedBy { it.seq }
            var progressed = skipTrimmed(sid, entries)
            for (e in entries) {
                val exp = nextExpected[sid] ?: 0L
                if (e.seq < exp) continue
                if (e.seq == exp && e.seq < target) {
                    appendEvent(sid, e.seq, e.event)
                    nextExpected[sid] = e.seq + 1
                    progressed = true
                } else if (e.seq > exp) {
                    break // still gapped; retry caps the loop
                }
            }
            if (!progressed) break // no forward progress — avoid spinning
        }
        if ((nextExpected[sid] ?: 0L) < target) {
            // F5: exhausted retries without closing the gap. Latch so we never
            // backfill this session again (no scry-storm on every later fact)
            // and mark it degraded so the UI can offer a reload.
            gaveUpBackfill.add(sid)
            update(sid) {
                it.copy(error = "log gap at ${nextExpected[sid]}; backfill gave up — reload to recover")
            }
            runCatching { onError(IllegalStateException("backfill for $sid stalled at ${nextExpected[sid]} (target $target)")) }
        }
    }

    // Per session: the newest seq the ship's stamps were asked up to, so a
    // later ask starts past it; and the sessions opened (asked whole) once.
    // Confined to [scope].
    private val stampedTo = mutableMapOf<Sid, Long>()
    private val stampsOpened = mutableSetOf<Sid>()

    // The ship failed the stamps scry (an older desk): not asked again until [reconnectNow].
    @Volatile private var stampsUnsupported = false

    /**
     * Take the ship's stamps for [sid]'s entries: from the oldest held when
     * [whole] or never asked, else from past the last ask. The ship's stamp
     * replaces one taken here on arrival. Only entries held, or yet to
     * come, are kept, so the stamps stay as bounded as the log.
     */
    private suspend fun fetchStamps(sid: Sid, whole: Boolean = false) {
        if (stampsUnsupported) return
        val log = _sessions.value[sid]?.log.orEmpty()
        if (log.isEmpty()) return
        // past the cap the oldest few are pins (see [boundLog]): not worth the ask
        val oldest = log[(log.size - maxLog).coerceAtLeast(0)].first
        val from = if (whole) oldest else stampedTo[sid]?.let { it + 1 } ?: oldest
        val got = try {
            feed.sessionStamps(sid, from)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
            stampsUnsupported = true
            return
        }
        val newest = log.last().first
        stampedTo[sid] = maxOf(stampedTo[sid] ?: -1L, newest, got.keys.maxOrNull() ?: -1L)
        if (got.isEmpty()) return
        update(sid) { st ->
            val held = st.log.mapTo(HashSet()) { it.first }
            val top = st.log.lastOrNull()?.first ?: -1L
            val keep = got.filterKeys { it in held || it > top }
            if (keep.isEmpty()) st else st.copy(stamps = st.stamps + keep)
        }
    }

    /** When the latest user turn and the newest output of a session arrived live (seq to ms). */
    private data class LiveTimes(val turn: Pair<Long, Long>? = null, val output: Pair<Long, Long>? = null)

    // Per session, only what the working row needs, and only events seen
    // live, not a replay of what was logged before it followed (see
    // [quietBelow]); dropped once the session finishes.
    private val liveTimes = java.util.concurrent.ConcurrentHashMap<Sid, LiveTimes>()

    /** When this client saw [sid]'s event [seq] arrive live: its latest user turn or newest output. */
    fun eventSeenAt(sid: Sid, seq: Long): Long? = liveTimes[sid]?.let { t ->
        t.turn?.takeIf { it.first == seq }?.second ?: t.output?.takeIf { it.first == seq }?.second
    }

    private fun noteLive(sid: Sid, seq: Long, event: SessionEvent) {
        if (seq < (quietBelow[sid] ?: 0L)) return
        if (event is SessionEvent.Status && event.status in FINISHED_STATUSES) { liveTimes.remove(sid); return }
        val content = (event as? SessionEvent.Output)?.content ?: return
        val at = seq to clock()
        liveTimes.compute(sid) { _, t ->
            val cur = t ?: LiveTimes()
            if (content is OutputContent.User) cur.copy(turn = at) else cur.copy(output = at)
        }
    }

    /** Pure state projection of one logged event onto [state] (status, model, mode, pending permission). */
    private fun applyEventState(state: SessionUiState, event: SessionEvent): SessionUiState {
        var next = state
        // anything logged proves an unconfirmed start went through
        if (next.startUnconfirmed) next = next.copy(startUnconfirmed = false, error = null)
        when (event) {
            is SessionEvent.PermissionRequest -> next = next.copy(pendingPermission = event)
            // any status but running means the harness let go of the session,
            // and with it any prompt it was waiting on (the SDK asks again)
            is SessionEvent.Status -> next = next.copy(status = event.status,
                pendingPermission = if (event.status == "running") next.pendingPermission else null)
            is SessionEvent.Output -> when (val c = event.content) {
                is OutputContent.Mode -> next = next.copy(mode = c.mode)
                is OutputContent.Model -> next = next.copy(model = c.model)
                is OutputContent.Label -> {}
                // the harness's own lines, not the agent's: a turn marked
                // working or unknown (a quiet turn waiting on a prompt is
                // marked unknown), the echo of a message sent, a prompt
                // queued behind the turn, spend and the command list.
                // None of them means the prompt was answered
                is OutputContent.Turn ->
                    if (c.working == false) next = next.copy(pendingPermission = null)
                // and a peer review's cards and notes, which the harness
                // writes while the agent may still be waiting on a prompt
                is OutputContent.User, is OutputContent.Spend, is OutputContent.Commands, is OutputContent.Review -> {}
                is OutputContent.Note ->
                    if (!c.text.startsWith("queued:") && !isReviewNote(c.text)) next = next.copy(pendingPermission = null)
                // any other output means the agent proceeded past any prompt
                // it was blocked on (answered here, elsewhere, or auto-
                // allowed), so a lingering request is resolved. The agent
                // emits nothing while a permission is genuinely pending.
                else -> next = next.copy(pendingPermission = null)
            }
            else -> {}
        }
        return next
    }

    /** Append a logged entry; one that came [live] (not a replay) is stamped now unless the ship's stamp is known. */
    private fun appendEvent(sid: Sid, seq: Long, event: SessionEvent, live: Boolean = false, notify: Boolean = true) {
        if (notify) noteLive(sid, seq, event)
        val now = clock()
        update(sid) { state ->
            val log = boundLog(state.log + (seq to event), maxLog)
            var stamps = if (log.size <= state.log.size) boundStamps(state.stamps, log) else state.stamps
            if (live && seq >= (quietBelow[sid] ?: 0L) && seq !in stamps) stamps = stamps + (seq to now)
            applyEventState(state.copy(log = log, stamps = stamps), event)
        }
        if (live && event is SessionEvent.Status && (event.status == "done" || event.status == "killed")) {
            pendingEnd.computeIfPresent(sid) { _, cur -> cur.first to event.status }
            _summaries.update { list ->
                list.map { if (it.sid == sid && (it.isLive() || pendingEnd.containsKey(sid))) it.copy(status = event.status) else it }
            }
        }
        // Keep /x/sessions fresh on async titles and turn completions so
        // read marks pick up the ship's exact active time right away.
        val out = (event as? SessionEvent.Output)?.content
        if (live && (out is OutputContent.Label || (out is OutputContent.Turn && out.working == false))) {
            refreshSessions()
        }
        if (notify) maybeNotify(sid, seq, event)
    }

    // Atomic read-modify-write: callable from any thread without losing a
    // concurrent append (the store thread) or clear (a UI action).
    private fun update(sid: Sid, transform: (SessionUiState) -> SessionUiState) {
        _sessions.update { cur -> cur + (sid to transform(cur[sid] ?: SessionUiState())) }
    }

    private companion object {
        const val MAX_BACKFILL_ATTEMPTS = 5

        // ponytail: a request older than this many entries stays unknown to
        // the list (its row offers Open); raise it if that happens in use
        const val TAIL_PEEK = 40L

        // Longest wait between reconnect attempts after a feed drop.
        const val MAX_BACKOFF_MS = 30_000L

        // The error a session whose feed the ship refused shows.
        const val FEED_REFUSED = "the ship refused this session's feed"

        // How long a session whose feed the ship refused goes unfollowed.
        const val FEED_REFUSED_RETRY_MS = 5 * 60_000L

        // how long one handoff step may take before it counts as unanswered
        const val STEP_MS = 120_000L

        // how long one transcript chunk may wait for its ack
        const val CHUNK_MS = 60_000L

        // a move's slow steps: a push or a clone of a large project, a long transcript unpacked
        const val LONG_STEP_MS = 15 * 60_000L

        // how long a move waits for the user to read what it will carry
        // (the harness gives up on its own after 30 minutes)
        const val CONFIRM_MS = 25 * 60_000L
    }

    // last, so every property above is set before the outbox worker reads any
    init { if (outboxRestored) kickOutbox() }
}

/**
 * Events kept in memory per session. The ship holds the whole log (its
 * own cap aside); seq bookkeeping lives in the store's maps, not the
 * list, so trimming the oldest here never re-fetches them.
 */
const val MAX_LOG_EVENTS = 5_000

/**
 * [log] with its oldest events dropped once it holds more than [max] +
 * [slack], so a long session does not grow without end and the trim
 * (a copy) runs once per [slack] appends, not on each. What the dropped
 * events stood for is kept ahead of the rest (see [pinnedOf]), so the
 * session's state reads the same from the shorter log.
 */
fun boundLog(log: List<Pair<Long, SessionEvent>>, max: Int, slack: Int = max / 10): List<Pair<Long, SessionEvent>> {
    if (log.size <= max + slack) return log
    val cut = log.size - max
    val kept = log.subList(cut, log.size)
    // once pinned they lead the list, so a later trim folds them in again
    return pinnedOf(log.subList(0, cut), kept) + kept
}

/** [stamps] for only the entries [log] still holds, or that are yet to come (past its newest). */
fun boundStamps(stamps: Map<Long, Long>, log: List<Pair<Long, SessionEvent>>): Map<Long, Long> {
    if (stamps.isEmpty()) return stamps
    val held = log.mapTo(HashSet()) { it.first }
    val top = log.lastOrNull()?.first ?: -1L
    return stamps.filterKeys { it in held || it > top }
}

private fun contentOf(e: SessionEvent): OutputContent? = (e as? SessionEvent.Output)?.content

/**
 * What a trim of [dropped] must keep, in seq order: the first event naming
 * the Claude or ACP session (Resume and Restart), the newest turn and status
 * events unless [kept] has newer ones, the newest commands block with
 * every description the dropped blocks gave (the slash menu), and one
 * usage block summing the dropped ones (the session's spend).
 */
private fun pinnedOf(
    dropped: List<Pair<Long, SessionEvent>>, kept: List<Pair<Long, SessionEvent>>,
): List<Pair<Long, SessionEvent>> {
    val pins = mutableListOf<Pair<Long, SessionEvent>>()
    dropped.firstOrNull { e -> listOf("claudeSession", "acpSession").any { loggedSessionId(listOf(e), it) != null } }?.let { pins += it }
    if (kept.none { contentOf(it.second) is OutputContent.Turn })
        dropped.lastOrNull { contentOf(it.second) is OutputContent.Turn }?.let { pins += it }
    if (kept.none { it.second is SessionEvent.Status })
        dropped.lastOrNull { it.second is SessionEvent.Status }?.let { pins += it }
    val blocks = dropped.filter { contentOf(it.second) is OutputContent.Commands }
    if (blocks.isNotEmpty()) {
        val all = blocks.map { (it.first to (contentOf(it.second) as OutputContent.Commands).commands) }
        val described = all.flatMap { it.second }.filter { it.description.isNotBlank() }.associate { it.name to it.description }
        val (seq, latest) = all.last()
        val merged = latest.map { c -> c.copy(description = c.description.ifBlank { described[c.name] ?: "" }) }
        pins += seq to SessionEvent.Output(OutputContent.Commands(merged))
    }
    val usage = dropped.filter { contentOf(it.second) is OutputContent.Usage }
    if (usage.isNotEmpty()) {
        val us = usage.map { contentOf(it.second) as OutputContent.Usage }
        val costs = us.mapNotNull { it.costUsd }
        pins += usage.last().first to SessionEvent.Output(OutputContent.Usage(
            us.sumOf { it.inputTokens }, us.sumOf { it.outputTokens }, us.sumOf { it.cacheRead },
            if (costs.isEmpty()) null else costs.sum(), us.sumOf { it.cacheWrite },
        ))
    }
    return pins.distinctBy { it.first }.sortedBy { it.first }
}

/** Image turns kept per session for thumbnails; older ones show as "[N images]". */
const val MAX_SENT_TURNS = 50

/** How long an acked end-session poke keeps a session shown as killed across immediate refreshes. */
const val PENDING_END_GRACE_MS = 10_000L

/**
 * Where a turn sent from here stands: awaiting its ack, acked (or found in
 * the log), refused or failed, unacked and never seen in the log, waiting
 * in our ship's queue (shown there, not in the transcript), waiting here
 * for the connection (the outbox, shown with the queue), or taken back
 * from the outbox before it went.
 */
enum class SendState { Pending, Acked, Failed, Unconfirmed, Queued, Offline, Withdrawn }

/** A turn sent from here: its text and images, when it was (last) sent, and its [state]. */
data class TurnSend(
    val id: Long,
    val text: String,
    val images: List<PendingImage>,
    val startedAt: Long,
    val state: SendState,
    /** Ours for it, carried through our ship's queue, so we know our own send there. */
    val cid: String = "",
    /** The session's host, for a send from the outbox. */
    val host: String = "",
    /** A poke of it went, so it may have landed: looked for before it goes again. */
    val tried: Boolean = false,
    /** The session's next seq when it was first sent: its turn is looked for from here. */
    val from: Long = 0,
    /** Its text as it was typed (the transcript's echo of it); [text] may since be edited in the outbox. */
    val typed: String = text,
    /** When it was first sent ([startedAt] moves with each try): one kept across restarts ages from here. */
    val createdAt: Long = startedAt,
    /** It has waited for a connection: on its way from the outbox, it stays in the outbox's file until that send settles. */
    val waited: Boolean = false,
)

/** [sends] bounded to [MAX_SENT_TURNS], the oldest going first; none waiting for a connection goes. */
fun boundSends(sends: List<TurnSend>): List<TurnSend> {
    var extra = sends.size - MAX_SENT_TURNS
    if (extra <= 0) return sends
    return sends.filter { if (extra > 0 && it.state != SendState.Offline) { extra--; false } else true }
}

/** An edit of a queued message sent meanwhile. */
const val EDIT_GONE = "That message was already sent, so your edit wasn't applied."
/** A delete of a queued message sent meanwhile. */
const val DELETE_GONE = "That message was already sent."
/** An edit or delete of the queued message being sent. */
const val CHANGE_SENDING = "That message is being sent and can't be changed now."

/** The text of a user turn, if [e] is one. */
private fun userText(e: SessionEvent): String? = ((e as? SessionEvent.Output)?.content as? OutputContent.User)?.text

/** The text of the last user turn among [events], if any. */
fun lastUserTurn(events: List<SessionEvent>): String? =
    events.lastNotNullOfOrNull { ((it as? SessionEvent.Output)?.content as? OutputContent.User)?.text }

private inline fun <T, R : Any> List<T>.lastNotNullOfOrNull(f: (T) -> R?): R? {
    for (i in indices.reversed()) f(this[i])?.let { return it }
    return null
}
