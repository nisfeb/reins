package io.nisfeb.reins.urbit

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okio.buffer
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

/**
 * One /~/channel/{uid} connection. Multiplexes subscriptions + pokes over
 * a single SSE stream. Call connect() to get a Flow of wire events; call
 * subscribe/poke/unsubscribe/ack to send messages back up the channel.
 *
 * Events are returned as raw JsonElements — the caller is responsible for
 * typed decoding per-agent.
 */
class UrbitChannel internal constructor(
    private val http: OkHttpClient,
    private val baseUrl: HttpUrl,
    private val ship: String,
) {
    private val channelId = "${System.currentTimeMillis()}-${Random.nextLong().toString(16).take(8)}"
    private val channelUrl: HttpUrl = baseUrl.newBuilder()
        .addPathSegments("~/channel/$channelId")
        .build()

    private val nextId = AtomicLong(1)

    /**
     * When any byte last arrived on the event stream, Eyre's heartbeat
     * comments included (they never surface as events), in epoch ms.
     */
    @Volatile var lastActivityAt: Long = System.currentTimeMillis()
        private set

    /**
     * Whether a PUT has created this channel on the ship. Eyre answers a GET
     * for a channel it does not have yet with a 404, so the stream must not
     * open before this.
     */
    @Volatile var created: Boolean = false
        private set

    /**
     * Whether [delete] has dropped this channel. Any PUT to a channel Eyre
     * no longer has would make it again, an orphan nothing reads, so none
     * goes after: a late ack is skipped, anything else throws.
     */
    val deleted: Boolean get() = closing

    // Every PUT but the delete's own registers here before it goes and the
    // delete waits until none is in flight, so none can land after it and
    // make the channel again. PUTs still run side by side.
    private val putLock = Any()
    @Volatile private var closing = false
    private var putsInFlight = 0
    private var drained: CompletableDeferred<Unit>? = null

    /** When this channel was made, epoch ms. */
    val createdAt: Long = System.currentTimeMillis()

    /** Whether the event stream has ever opened. */
    @Volatile var everOpened: Boolean = false
        private set

    /** Whether the event stream is open now. */
    @Volatile var streamOpen: Boolean = false
        private set

    // The event stream's client: a read that sees no byte, not even Eyre's
    // heartbeat (every ~20 s), for SSE_READ_TIMEOUT_SECS fails, so a dead
    // or clogged stream ends instead of hanging; every byte read marks
    // activity.
    private val sseHttp: OkHttpClient = http.newBuilder()
        .readTimeout(SSE_READ_TIMEOUT_SECS, java.util.concurrent.TimeUnit.SECONDS)
        .addNetworkInterceptor { chain ->
            val resp = chain.proceed(chain.request())
            val body = resp.body ?: return@addNetworkInterceptor resp
            val counted = object : okio.ForwardingSource(body.source()) {
                override fun read(sink: okio.Buffer, byteCount: Long): Long =
                    super.read(sink, byteCount).also { if (it > 0) lastActivityAt = System.currentTimeMillis() }
            }.buffer()
            resp.newBuilder().body(object : okhttp3.ResponseBody() {
                override fun contentType() = body.contentType()
                override fun contentLength() = body.contentLength()
                override fun source() = counted
            }).build()
        }
        .build()
    private val json = Json { ignoreUnknownKeys = true }

    /** Unique message id generator. Urbit requires monotonically-increasing ids. */
    private fun nextRequestId(): Long = nextId.getAndIncrement()

    /**
     * Opens the SSE stream. Hot flow — every collector shares the same
     * connection for the life of this UrbitChannel instance.
     *
     * Events are buffered through an UNLIMITED intermediate Channel so
     * that bursts (e.g. 10 messages delivered back-to-back after a
     * reconnect) never drop events due to downstream backpressure —
     * the writes in applyEvent are slow enough that the default
     * rendezvous/buffered channel would shed events under load.
     *
     * Acks are this flow's own job: every event id read off the stream,
     * one that fails to parse included, is acked by [ackLoop], coalesced
     * (Eyre's ack is cumulative: it drops every event up to the id) and
     * off the delivery path, so a slow or failed ack PUT neither holds up
     * nor ends the stream.
     */
    fun events(): Flow<UrbitEvent> = channelFlow {
        val inbox = Channel<UrbitEvent>(Channel.UNLIMITED)
        val seen = AtomicLong(0)
        val ackWake = Channel<Unit>(Channel.CONFLATED)
        val request = Request.Builder()
            .url(channelUrl)
            .header("Accept", "text/event-stream")
            .build()
        val listener = object : EventSourceListener() {
            override fun onOpen(source: EventSource, response: okhttp3.Response) {
                streamOpen = true
                everOpened = true
                lastActivityAt = System.currentTimeMillis()
                io.nisfeb.reins.reins.Actions.record("channel.open", "channel" to channelId)
            }
            override fun onEvent(source: EventSource, id: String?, type: String?, data: String) {
                // noted before parsing: an event we cannot read is acked all the same
                id?.toLongOrNull()?.let { n -> seen.accumulateAndGet(n, ::maxOf); ackWake.trySend(Unit) }
                val element = runCatching { json.parseToJsonElement(data) }.getOrNull() ?: return
                // inbox is UNLIMITED so trySend only fails after close,
                // at which point the whole flow is shutting down anyway.
                inbox.trySend(UrbitEvent(id?.toLongOrNull(), element))
            }
            override fun onFailure(source: EventSource, t: Throwable?, response: okhttp3.Response?) {
                streamOpen = false
                io.nisfeb.reins.reins.Actions.record("channel.failed", "channel" to channelId,
                    "reason" to (t?.let { it::class.simpleName } ?: "http ${response?.code}"))
                inbox.close(t ?: RuntimeException("SSE closed: ${response?.code}"))
            }
            override fun onClosed(source: EventSource) {
                streamOpen = false
                io.nisfeb.reins.reins.Actions.record("channel.closed", "channel" to channelId)
                inbox.close()
            }
        }
        val es = EventSources.createFactory(sseHttp).newEventSource(request, listener)
        // Drain the inbox into the channelFlow's send slot. Suspends when
        // the collector is slow, but inbox is unlimited so the SSE callback
        // never has to block on OkHttp's dispatcher thread.
        val forwarder = launch {
            for (event in inbox) send(event)
            close()
        }
        launch { ackLoop(seen, ackWake) }
        awaitClose {
            // es.cancel() stops new events at the SSE source.
            // inbox.close() terminates the forwarder's for-loop.
            // forwarder.cancel() is belt-and-suspenders: if the
            // forwarder is mid-send when the collector vanishes,
            // channelFlow's send() throws CancellationException
            // anyway and the loop unwinds naturally. The explicit
            // cancel here covers the narrow race where send was
            // about to be invoked. A double-deliver of one event
            // is theoretically possible, but every Urbit event we
            // ingest is idempotent (upserts on primary key),
            // so harmless in practice.
            es.cancel()
            streamOpen = false
            inbox.close()
            forwarder.cancel()
        }
    }

    /**
     * Ack the newest event id in [seen] whenever [wake] fires, after letting
     * a burst gather for up to [ACK_INTERVAL_MS] or [ACK_EVERY] events.
     * Eyre kicks a subscription only once 50 of its events sit unacked for
     * 30 s, so this stays well inside that. A failed ack is tried again a
     * beat later, with whatever id is newest then.
     */
    private suspend fun ackLoop(seen: AtomicLong, wake: Channel<Unit>) {
        var acked = 0L
        for (u in wake) {
            withTimeoutOrNull(ACK_INTERVAL_MS) { while (seen.get() - acked < ACK_EVERY) wake.receive() }
            val id = seen.get()
            if (id <= acked) continue
            try {
                ack(id)
                acked = id
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                wake.trySend(Unit)
            }
        }
    }

    /**
     * Subscribe to [app]'s [path] and return the subscription's id. [onId]
     * hears the id before the PUT goes, so a caller cancelled while it is
     * in flight (it may still land) can unsubscribe all the same.
     */
    suspend fun subscribe(app: String, path: String, onShip: String = ship, onId: (Long) -> Unit = {}): Long {
        val id = nextRequestId()
        onId(id)
        val msg = buildJsonObject {
            put("id", id)
            put("action", "subscribe")
            put("ship", onShip)
            put("app", app)
            put("path", path)
        }
        put(buildJsonArray { add(msg) })
        return id
    }

    suspend fun unsubscribe(subscriptionId: Long) {
        val id = nextRequestId()
        val msg = buildJsonObject {
            put("id", id)
            put("action", "unsubscribe")
            put("subscription", subscriptionId)
        }
        put(buildJsonArray { add(msg) })
    }

    suspend fun poke(
        app: String,
        mark: String,
        payload: JsonElement,
        onShip: String = ship,
    ): Long {
        val id = nextRequestId()
        val msg = buildJsonObject {
            put("id", id)
            put("action", "poke")
            put("ship", onShip)
            put("app", app)
            put("mark", mark)
            put("json", payload)
        }
        put(buildJsonArray { add(msg) })
        return id
    }

    /**
     * Ask Eyre to drop this channel and every subscription on it. Given up
     * (timed out) while a PUT in flight holds it, it has sent nothing, so the
     * channel stays live and a later delete goes.
     */
    suspend fun delete() {
        val wait = synchronized(putLock) {
            if (closing) return
            closing = true
            if (putsInFlight == 0) null else CompletableDeferred<Unit>().also { drained = it }
        }
        try {
            wait?.await()
        } catch (e: CancellationException) {
            synchronized(putLock) { closing = false; drained = null }
            throw e
        }
        putDelete()
    }

    private suspend fun putDelete() {
        val msg = buildJsonObject {
            put("id", nextRequestId())
            put("action", "delete")
        }
        put(buildJsonArray { add(msg) }, ending = true)
    }

    /** Ack every event up to [eventId]; nothing once the channel is deleted. */
    suspend fun ack(eventId: Long) {
        if (deleted) return
        val id = nextRequestId()
        val msg = buildJsonObject {
            put("id", id)
            put("action", "ack")
            put("event-id", eventId)
        }
        try {
            put(buildJsonArray { add(msg) })
        } catch (_: ChannelDeleted) {
        }
    }

    /**
     * Run a spider thread and return its output JSON. Threads are
     * one-shot RPCs that do synchronous work (like creating a group).
     * Path: `/spider/<desk>/<input-mark>/<thread-name>/<output-mark>.json`.
     */
    suspend fun runThread(
        desk: String,
        inputMark: String,
        threadName: String,
        outputMark: String,
        body: JsonElement,
    ): JsonElement = withContext(Dispatchers.IO) {
        val url = baseUrl.newBuilder()
            .addPathSegments("spider/$desk/$inputMark/$threadName/$outputMark.json")
            .build()
        val request = Request.Builder()
            .url(url)
            .put(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        http.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) error("thread $threadName: HTTP ${resp.code}")
            val text = resp.body?.string().orEmpty()
            if (text.isBlank()) JsonNull else json.parseToJsonElement(text)
        }
    }

    /**
     * Synchronous scry — reads a noun path without subscribing.
     *
     * [timeoutSecs] caps the *OkHttp* call duration. Defaults to
     * [RPC_TIMEOUT_SECS] for the bootstrap / poke paths that can
     * legitimately take a few seconds on a slow ship; tighter values
     * suit probes that iterate many shape-fallback paths where any
     * single one being slow blocks the loading indicator. A
     * coroutine-level [withTimeout] doesn't help here — OkHttp's
     * `execute()` is blocking and only `call.cancel()` (which the
     * per-call timeout triggers internally) actually unwinds an
     * in-flight request.
     */
    suspend fun scry(
        app: String,
        path: String,
        timeoutSecs: Long = RPC_TIMEOUT_SECS,
    ): JsonElement =
        withContext(Dispatchers.IO) {
            val url = baseUrl.newBuilder()
                .addPathSegments("~/scry/$app$path.json")
                .build()
            val request = Request.Builder().url(url).get().build()
            http.newCall(request).withRpcTimeout(timeoutSecs).execute().use { resp ->
                if (!resp.isSuccessful) error("scry $app$path: HTTP ${resp.code}")
                val body = resp.body?.string() ?: error("empty scry body")
                json.parseToJsonElement(body)
            }
        }

    /**
     * PUT a batch of channel actions. Runs on Dispatchers.IO. Throws
     * [ChannelDeleted] once [delete] has begun, unless this is its own PUT;
     * one already in flight holds the delete until it is done.
     */
    private suspend fun put(messages: JsonArray, ending: Boolean = false) {
        if (ending) return send(messages)
        synchronized(putLock) {
            if (closing) throw ChannelDeleted()
            putsInFlight++
        }
        try {
            send(messages)
        } finally {
            synchronized(putLock) { if (--putsInFlight == 0) drained?.complete(Unit) }
        }
    }

    private suspend fun send(messages: JsonArray) = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(channelUrl)
            .put(messages.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        http.newCall(request).withRpcTimeout().execute().use { resp ->
            if (!resp.isSuccessful) error("channel PUT: HTTP ${resp.code}")
            created = true
        }
    }

    /**
     * Cap one RPC call at [timeoutSecs]. The shared OkHttpClient uses
     * readTimeout=0 so the SSE channel can stay open indefinitely;
     * without a per-call cap, a hung scry or poke would wait forever
     * (e.g. when the ship returns intermittent 504s on overload).
     */
    private fun okhttp3.Call.withRpcTimeout(
        timeoutSecs: Long = RPC_TIMEOUT_SECS,
    ): okhttp3.Call = apply {
        timeout().timeout(timeoutSecs, java.util.concurrent.TimeUnit.SECONDS)
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json".toMediaType()
        private const val RPC_TIMEOUT_SECS = 30L
        private const val SSE_READ_TIMEOUT_SECS = 60L

        // An ack goes at most this long after an event, or sooner once
        // this many are waiting.
        private const val ACK_INTERVAL_MS = 1_000L
        private const val ACK_EVERY = 20L
    }
}

/** Raw SSE event: optional sequence id from the server, plus JSON payload. */
data class UrbitEvent(val id: Long?, val body: JsonElement)

/** A PUT asked of a channel already deleted, which would make it again. */
class ChannelDeleted : java.io.IOException("channel deleted")
