package io.nisfeb.reins.ui

import io.nisfeb.reins.reins.FINISHED_STATUSES
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.SessionEvent
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.displayTitle
import io.nisfeb.reins.reins.isGeneral
import io.nisfeb.reins.reins.isLive
import io.nisfeb.reins.reins.isWorking
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/*
 * The hands-free conversation (see HandsFree.kt), run apart from any
 * screen so it carries on with the screen off: Compose stops drawing
 * then, and a loop kept in the session screen stopped with it. The
 * screens tell it where the user is ([VoiceLoop.enter], [VoiceLoop.leave])
 * and the headset's button taps it; it reads from and writes to the
 * store through [VoiceDesk].
 */

/** The store and the navigation, as hands-free uses them. */
interface VoiceDesk {
    val sessions: StateFlow<Map<Sid, SessionUiState>>
    val summaries: StateFlow<List<SessionSummary>>
    /** Show [sid], following its feed. */
    fun open(sid: Sid)
    /** Show the session list. */
    fun list()
    fun send(sid: Sid, text: String, images: List<PendingImage> = emptyList())
    fun answer(sid: Sid, reqId: String, allow: Boolean)
    fun title(sid: Sid): String
    fun cwd(sid: Sid): String
    /** The user heard this session's output up to [events] entries aloud. */
    fun markRead(sid: Sid, events: Long) {}
    /** Unsent text currently in [sid]'s composer, or "" when none. */
    fun draft(sid: Sid): String = ""
    /** Clear [sid]'s unsent composer text once hands-free has sent it. */
    fun clearDraft(sid: Sid) {}
}

/** The voice settings hands-free reads, and the pace it changes. */
interface VoicePrefs {
    val confirmBeforeSend: Boolean
    var voiceSpeed: Float
}

/** What hands-free is doing, for the screen to show. */
enum class VoiceDoing { Idle, Starting, Speaking, Listening, Waiting }

/** Something said that is not a message. */
enum class VoiceCommand { Send, Cancel, StartOver, Again, Slower, Faster, Sessions, Next, Stop }

/** Where in the conversation words were heard: what they can mean depends on it. */
enum class VoiceStage {
    /** Listening for the next message. */
    Talk,
    /** A dictation was read back: "send" sends it. */
    Confirm,
}

private fun phrases(vararg p: String) = p.toSet()

// Commands are whole utterances, and only ones unlikely as a message to
// the agent: "no" said to a question is a reply, not a command. "Stop" is
// one: it is how people end a conversation, and the screen's Stop button
// is there to stop the agent.
private val TALK = mapOf(
    VoiceCommand.Again to phrases("read that again", "say that again", "repeat that", "read it again", "what was that", "come again"),
    VoiceCommand.Slower to phrases("slower", "slow down", "speak slower", "talk slower", "read slower"),
    VoiceCommand.Faster to phrases("faster", "speed up", "speak faster", "talk faster", "read faster"),
    VoiceCommand.Sessions to phrases(
        "sessions", "list sessions", "show sessions", "session list", "switch session", "switch sessions",
        "other sessions", "back to sessions", "go to sessions", "back to the list", "back to list", "the list",
    ),
    VoiceCommand.Next to phrases("next session", "the next session", "go to the next session", "next one"),
    VoiceCommand.Stop to phrases(
        "stop", "stop it", "stop listening", "stop talking", "quit listening", "that's all", "thats all",
        "that's it", "thats it", "that's it for now", "i'm done", "im done", "we're done", "were done", "all done",
        "done", "quiet", "be quiet", "shut up", "go to sleep", "hang up", "exit", "goodbye", "good bye", "bye",
        "never mind", "nevermind", "end conversation", "hands free off",
    ),
)
private val CONFIRM = mapOf(
    VoiceCommand.Send to phrases("send", "send it", "send that", "yes", "yeah", "yep", "go ahead", "okay", "ok", "sure", "yes send it"),
    VoiceCommand.Cancel to phrases("cancel", "cancel that", "cancel it", "no", "nope", "don't send", "dont send", "don't send it", "never mind", "nevermind", "scratch that"),
    VoiceCommand.StartOver to phrases("start over", "start again", "say it again", "again", "redo", "try again"),
)

private fun said(heard: String): String =
    heard.lowercase().replace(Regex("[^a-z0-9' ]"), " ").split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        .removePrefix("okay ").removePrefix("ok ").removePrefix("please ").removeSuffix(" please")

/** The command [heard] is at [stage], or null for a message (or an answer). */
fun voiceCommand(heard: String, stage: VoiceStage = VoiceStage.Talk): VoiceCommand? {
    val s = said(heard)
    val table = when (stage) {
        VoiceStage.Talk -> TALK
        VoiceStage.Confirm -> CONFIRM + TALK.filterKeys { it == VoiceCommand.Slower || it == VoiceCommand.Faster || it == VoiceCommand.Stop }
    }
    return table.entries.firstOrNull { s in it.value }?.key
}

/**
 * The agent's replies in [log] after [mark], as words to say, code named
 * rather than dropped, and where a peer review stands. With [review] (a
 * review asked for by voice), what the harness answers it with too.
 */
fun spokenReplies(log: List<Pair<Long, SessionEvent>>, mark: Long, review: Boolean = false): List<Pair<Long, String>> =
    log.filter { it.first > mark }.sortedBy { it.first }.distinctBy { it.first }.mapNotNull { (seq, e) ->
        val words = when (val c = (e as? SessionEvent.Output)?.content) {
            is OutputContent.Text -> speechText(c.text, codeSaid = true)
            is OutputContent.Review -> spokenReview(c)
            is OutputContent.Note -> if (review) spokenReviewNote(c) else null
            else -> null
        }
        words?.takeIf { it.isNotBlank() }?.let { seq to it }
    }

/** The longest a message may be dictated for before it is given up. */
const val LISTEN_MAX_MS = 120_000L

/** At night, how long after the user last spoke a reply may still be read. */
const val QUIET_GRACE_MS = 2 * 60_000L

private data class Notice(val sid: Sid, val cue: Cue, val text: String)

/**
 * Hands-free, the conversation itself. Nothing is read unasked: opening
 * a session says nothing, and a tap on the headset (or the microphone)
 * starts the conversation there. A message heard (read back first when
 * [VoicePrefs.confirmBeforeSend]) is sent, the turn's replies read in
 * full as they come, a permission asked aloud, and when the turn ends
 * a tone plays and the microphone opens again. Silence ends it. A tap
 * on the headset stops what is being said and ends the conversation,
 * finishes what is being heard, or otherwise starts listening. Other
 * sessions that come to need the user or finish a turn get a tone;
 * their names are said the next time the microphone opens.
 *
 * At night ([night]: the screen off and Do Not Disturb on) it says nothing
 * the user did not just ask for: announcements wait for the next time
 * the microphone opens, and a turn still running [QUIET_GRACE_MS] after
 * the user last spoke ends without a sound, its replies kept for "read
 * that again".
 */
class VoiceLoop(
    private val desk: VoiceDesk,
    private val speech: Speech,
    private val dictation: Dictation,
    private val prefs: VoicePrefs,
    private val scope: CoroutineScope,
    /** Whether to keep quiet now: the screen off and Do Not Disturb on. */
    private val night: () -> Boolean = { false },
    private val clock: () -> Long = { System.currentTimeMillis() },
    /** The glasses' camera, for "look"; null where there is none. */
    private val glasses: GlassesCamera? = null,
) {
    private val _at = MutableStateFlow<Sid?>(null)
    /** The session hands-free is in; null on the list. */
    val at: StateFlow<Sid?> = _at

    private val _doing = MutableStateFlow(VoiceDoing.Idle)
    val doing: StateFlow<VoiceDoing> = _doing

    private val _heard = MutableStateFlow("")
    /** The words heard so far while listening. */
    val heard: StateFlow<String> = _heard

    private val _running = MutableStateFlow(false)
    /** A conversation, a list reading or an announcement is under way. */
    val running: StateFlow<Boolean> = _running

    private val _drafting = MutableStateFlow(false)
    /** True while listening for the next message in [at] (not a permission, confirmation or list pick). */
    val drafting: StateFlow<Boolean> = _drafting

    private val _draftCleared = MutableStateFlow<Map<Sid, Long>>(emptyMap())
    /** Incremented for a session each time hands-free sends and clears its composer draft. */
    val draftCleared: StateFlow<Map<Sid, Long>> = _draftCleared

    private var job: Job? = null
    private var watcher: Job? = null
    private var lastNoticed: Sid? = null
    private var lastReplies: List<String> = emptyList()
    private var lastRepliesSid: Sid? = null
    private var lastRepliesSeq: Long = -1L
    // the message hands-free last sent in each session, to tell a dictated turn from a typed one
    // when the user last spoke to it or tapped: what follows soon after was asked for
    private var lastAsked = Long.MIN_VALUE / 2
    private val spoken = mutableMapOf<Sid, String>()

    /** Hands-free is on: off stops everything. */
    var enabled: Boolean = false
        set(on) {
            if (field == on) return
            field = on
            if (on) watch() else { quiet(); watcher?.cancel(); watcher = null; _at.value = null }
        }

    // -- what the screens and the headset say

    /**
     * The user opened [sid]: hands-free is there, quietly. Nothing is read
     * and nothing listens until the user taps; what is looked at is not
     * read aloud. Kept even before hands-free is on: the screen opens a
     * session before the switch reaches the loop, and a tap then must
     * talk there, not read the list.
     */
    fun enter(sid: Sid) {
        if (_at.value == sid) return
        if (enabled) {
            HeadsetLog.add("hands-free: in ${desk.title(sid)}")
            if (_at.value != null) quiet()
        }
        _at.value = sid
    }

    /** The screen for [sid] closed: back on the list, quiet. */
    fun leave(sid: Sid) {
        if (_at.value != sid) return
        _at.value = null
        quiet()
    }

    /**
     * The user typed in [sid]'s composer or sent from it: hands are on the
     * keyboard, so hands-free there stops talking and listening, and the
     * turn is not one whose reply is read.
     */
    fun typed(sid: Sid, sent: Boolean = false) {
        if (!enabled) return
        if (sent) spoken.remove(sid)
        if (_at.value == sid && (job != null || speech.speaking.value || dictation.state.value.active)) {
            HeadsetLog.add("hands-free: typing in ${desk.title(sid)}, quiet")
            quiet()
        }
    }

    /** The headset's button or the screen's microphone. */
    fun tap() {
        if (!enabled) return
        lastAsked = clock()
        val d = dictation.state.value
        when {
            speech.speaking.value -> { HeadsetLog.add("hands-free: tap stops the reading"); quiet() }
            // a tap before anything is heard ends the conversation; once
            // words are coming it finishes them
            d is DictationState.Listening && _heard.value.isBlank() -> { HeadsetLog.add("hands-free: tap stops listening"); quiet() }
            d is DictationState.Listening -> dictation.stop()
            d.active -> quiet()
            else -> start()
        }
    }

    /** Start talking where hands-free is: the next message in a session, or the list read out. */
    fun start() {
        if (!enabled) return
        val sid = _at.value
        if (sid == null) launch("list") { pickFromList() } else launch("talk") { converse(sid, brief = false) }
    }

    /** Stop whatever is said or heard, and the conversation with it; nothing listens after. */
    fun quiet() {
        job?.cancel()
        job = null
        _running.value = false
        _doing.value = VoiceDoing.Idle
        _drafting.value = false
        _heard.value = ""
        speech.stop()
        if (dictation.state.value.active) dictation.cancel()
    }

    private fun launch(what: String, block: suspend () -> Unit) {
        job?.cancel()
        if (dictation.state.value.active) dictation.cancel()
        val me = scope.launch(start = CoroutineStart.LAZY) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                HeadsetLog.problem("hands-free: $what failed: ${t.message ?: t}")
                speech.cue(Cue.Error)
            } finally {
                if (job === coroutineContext[Job]) {
                    job = null
                    _running.value = false
                    _doing.value = VoiceDoing.Idle
                    _drafting.value = false
                    _heard.value = ""
                }
            }
        }
        job = me
        _running.value = true
        me.start()
    }

    private fun consumeDraft(sid: Sid) {
        desk.clearDraft(sid)
        _draftCleared.update { it + (sid to ((it[sid] ?: 0L) + 1L)) }
    }

    // -- the conversation

    private fun state(sid: Sid): SessionUiState? = desk.sessions.value[sid]
    private fun summary(sid: Sid): SessionSummary? = desk.summaries.value.firstOrNull { it.sid == sid }

    private suspend fun loaded(sid: Sid): SessionUiState? =
        withTimeoutOrNull(10_000) {
            desk.sessions.map { it[sid] }.first { st -> st != null && (st.log.isNotEmpty() || (summary(sid)?.events ?: 0L) == 0L) }
        } ?: state(sid)

    private suspend fun say(text: String) {
        _doing.value = VoiceDoing.Speaking
        speech.sayAndWait(text)
        _doing.value = VoiceDoing.Idle
    }

    // until what was queued has been said
    private suspend fun heardOut() {
        withTimeoutOrNull(30 * 60_000L) { speech.speaking.first { !it } }
    }

    /** One dictation's words, the partial ones shown as they come; null for silence. */
    private suspend fun listen(): String? {
        delay(HANDS_FREE_LISTEN_DELAY_MS)
        if (withTimeoutOrNull(3_000) { dictation.state.first { !it.active } } == null) return null
        _heard.value = ""
        _doing.value = VoiceDoing.Starting
        val got = CompletableDeferred<String>()
        dictation.start(onPartial = { _heard.value = it }, onFinal = { got.complete(it) })
        // Only advertise Listening once the microphone is genuinely receiving audio
        // (DictationState.Listening), never during Starting/Bluetooth setup or Working.
        val mirror = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            dictation.state.collect { st ->
                _doing.value = when (st) {
                    DictationState.Starting -> VoiceDoing.Starting
                    DictationState.Listening -> VoiceDoing.Listening
                    DictationState.Working, DictationState.Idle, is DictationState.Error -> VoiceDoing.Idle
                }
            }
        }
        try {
            if (withTimeoutOrNull(5_000) { dictation.state.first { it.active } } == null) return null
            if (withTimeoutOrNull(LISTEN_MAX_MS) { dictation.state.first { !it.active } } == null) { dictation.cancel(); return null }
        } finally {
            mirror.cancel()
            _doing.value = VoiceDoing.Idle
        }
        val words = if (got.isCompleted) got.await().trim() else ""
        HeadsetLog.add("hands-free: heard ${if (words.isEmpty()) "nothing" else "\"$words\""}")
        if (words.isNotEmpty()) lastAsked = clock()
        return words.takeIf { it.isNotEmpty() }
    }

    /** Listen for the next user message in a session, clearing stale partials before advertising [drafting]. */
    private suspend fun listenForMessage(): String? {
        _heard.value = ""
        _drafting.value = true
        return try {
            listen()
        } finally {
            _drafting.value = false
        }
    }

    private suspend fun converse(sid: Sid, brief: Boolean) {
        val first = loaded(sid)
        if (first == null) { say("That session hasn't loaded."); return }
        // the last reply is part of the briefing only when it answers words spoken here
        if (brief) say(sessionBriefing(desk.title(sid), first, summary(sid), withLast = askedAloud(first.log, spoken[sid])))
        val asked = mutableSetOf<String>()
        var next: String? = null   // words heard at a prompt that turned out to be a message
        while (true) {
            val st = state(sid) ?: return
            val p = st.pendingPermission
            if (p != null && p.reqId !in asked) {
                asked += p.reqId
                if (!askPermission(sid, p)) return
                if (!follow(sid, lastSeq(state(sid)?.log.orEmpty()), asked)) return
                continue
            }
            val heard = next ?: listenForMessage() ?: return
            next = null
            when (voiceCommand(heard)) {
                VoiceCommand.Again -> { readAgain(sid); continue }
                VoiceCommand.Slower -> { pace(-1); continue }
                VoiceCommand.Faster -> { pace(1); continue }
                VoiceCommand.Sessions -> { toList(); return }
                VoiceCommand.Next -> { nextSession(sid); return }
                VoiceCommand.Stop -> { say("Okay."); return }
                else -> {}
            }
            val initialDraft = desk.draft(sid)
            // "review this", "have Neon review PR 12", "stop the review": a
            // control turn, sent at once, and the whole review followed aloud.
            // With a typed draft present, keep "/review stop" working (without
            // touching the draft), and treat review-start phrases as spoken text
            // appended to the draft.
            val review = reviewVoiceTurn(heard)?.takeIf { initialDraft.isBlank() || it == "/review stop" }
            if (review != null) {
                val sum = summary(sid)
                if (sum != null && (reviewerFor(sum.agentId) == null || sum.isGeneral())) {
                    say("Only a Claude or Antigravity project session can be reviewed.")
                    continue
                }
                val mark = lastSeq(state(sid)?.log.orEmpty())
                HeadsetLog.add("hands-free: ${review.removePrefix("/")}")
                // drop whitespace-only draft when starting or stopping a review, but keep non-blank typed text
                val curDraft = desk.draft(sid)
                if (curDraft.isNotEmpty() && curDraft.isBlank()) consumeDraft(sid)
                desk.send(sid, review)
                speech.cue(Cue.Sent)
                if (!follow(sid, mark, asked, review = true)) return
                continue
            }
            // "look", "take a picture and read the sign": a picture from the
            // glasses goes with the words, sent at once
            val looked = lookVoiceTurn(heard)
            if (looked != null) {
                if (!look(sid, looked, asked)) return
                continue
            }
            val spokenText = if (prefs.confirmBeforeSend) {
                when (val c = confirm(sid, heard)) {
                    is Confirmed.Send -> c.text
                    Confirmed.Cancelled -> { say("Cancelled."); continue }
                    Confirmed.Silence -> { say("Not sent."); return }
                }
            } else heard
            // re-read the draft right before sending so anything typed during confirm is included, never silently wiped
            val draft = desk.draft(sid)
            val text = appendDictation(draft, spokenText)
            val mark = lastSeq(state(sid)?.log.orEmpty())
            HeadsetLog.add("hands-free: sending")
            spoken[sid] = text
            if (draft.isNotEmpty()) consumeDraft(sid)
            desk.send(sid, text)
            speech.cue(Cue.Sent)
            if (!follow(sid, mark, asked)) return
        }
    }

    // a picture from the glasses, sent with [text]; false when the
    // conversation should end there
    private suspend fun look(sid: Sid, text: String, asked: MutableSet<String>): Boolean {
        val cam = glasses?.takeIf { it.available }
        if (cam == null) { say("There's no glasses camera here."); return true }
        say("Looking.")
        HeadsetLog.add("hands-free: glasses picture")
        val shot = cam.capture(interactive = false).mapCatching { raw -> prepareImage(raw).getOrThrow() }
        val image = shot.getOrElse { e ->
            say("No picture: ${e.message ?: "the glasses didn't answer"}.")
            return true
        }
        val draft = desk.draft(sid)
        val combined = appendDictation(draft, text)
        val mark = lastSeq(state(sid)?.log.orEmpty())
        spoken[sid] = combined
        if (draft.isNotEmpty()) consumeDraft(sid)
        desk.send(sid, combined, listOf(image))
        speech.cue(Cue.Sent)
        return follow(sid, mark, asked)
    }

    private sealed interface Confirmed {
        data class Send(val text: String) : Confirmed
        data object Cancelled : Confirmed
        data object Silence : Confirmed
    }

    // the dictation (including any typed draft prefix) read back; "send" sends it, anything else said replaces the spoken part
    private suspend fun confirm(sid: Sid, heard: String): Confirmed {
        var text = heard
        var first = true
        while (true) {
            val preview = appendDictation(desk.draft(sid), text)
            say(if (first) "$preview. Say send, cancel, or say it again." else "$preview. Send it?")
            first = false
            val h = listen() ?: return Confirmed.Silence
            when (voiceCommand(h, VoiceStage.Confirm)) {
                VoiceCommand.Send -> return Confirmed.Send(text)
                VoiceCommand.Cancel -> return Confirmed.Cancelled
                VoiceCommand.Stop -> return Confirmed.Silence
                VoiceCommand.StartOver -> { say("Go ahead."); text = listen() ?: return Confirmed.Silence }
                VoiceCommand.Slower -> pace(-1)
                VoiceCommand.Faster -> pace(1)
                else -> text = h
            }
        }
    }

    /**
     * Follow the turn after [mark] to its end, reading its replies as they
     * come and asking its permissions. False when the conversation should
     * end there (a request left to the screen, an error).
     */
    /** Night, and the user has not spoken for a while: nothing is said. */
    private fun hushed(): Boolean = night() && clock() - lastAsked > QUIET_GRACE_MS

    private suspend fun follow(sid: Sid, mark: Long, asked: MutableSet<String>, review: Boolean = false): Boolean {
        _doing.value = VoiceDoing.Waiting
        var readTo = mark
        val said = mutableListOf<String>()
        val kept = mutableListOf<String>()   // arrived while hushed: kept for "read that again"
        var lastSpokenSeq = -1L
        var lastKeptSeq = -1L
        var turnEndSeq = -1L
        val error = state(sid)?.error
        while (true) {
            val st = state(sid) ?: return false
            val hush = hushed()
            for ((seq, words) in spokenReplies(st.log, readTo, review)) {
                if (hush) {
                    kept += words
                    lastKeptSeq = maxOf(lastKeptSeq, seq)
                    continue
                }
                speech.enqueue(words)
                said += words
                lastSpokenSeq = maxOf(lastSpokenSeq, seq)
            }
            readTo = maxOf(readTo, lastSeq(st.log))
            if (st.error != null && st.error != error) {
                if (hush) return asleep(sid, said + kept, maxOf(lastSpokenSeq, lastKeptSeq))
                heardOut()
                speech.cue(Cue.Error)
                say("That didn't work: ${gist(st.error, 160)}")
                return false
            }
            val p = st.pendingPermission
            if (p != null && p.reqId !in asked) {
                asked += p.reqId
                // asleep: the request waits on the screen, unasked
                if (hush) return asleep(sid, said + kept, maxOf(lastSpokenSeq, lastKeptSeq))
                heardOut()
                if (!askPermission(sid, p)) return false
                _doing.value = VoiceDoing.Waiting
                continue
            }
            // a review runs over many turns: it is followed to its end
            val end = lastTurnEnd(st.log)
            // (an older harness gives the agent the turn instead: when it ends
            // unanswered by a review, none is coming)
            if (review) {
                if (reviewOver(st.log, mark) || st.status in FINISHED_STATUSES ||
                    (end != null && end > mark && !reviewHeard(st.log, mark))) {
                    if (end != null && end > mark) turnEndSeq = end
                    break
                }
            }
            else if ((end != null && end > mark) || st.status in FINISHED_STATUSES) {
                if (end != null && end > mark) turnEndSeq = end
                break
            }
            desk.sessions.first { it[sid] !== st }
        }
        val heardSeq = maxOf(lastSpokenSeq, turnEndSeq)
        if (kept.isNotEmpty() || hushed()) return asleep(sid, said + kept, maxOf(lastSpokenSeq, lastKeptSeq, turnEndSeq))
        heardOut()
        if (said.isNotEmpty() && lastSpokenSeq >= 0L) {
            lastReplies = said
            lastRepliesSid = sid
            lastRepliesSeq = heardSeq
            desk.markRead(sid, heardSeq + 1L)
        }
        speech.cue(Cue.Done)
        return true
    }

    // the turn ended (or stopped on something) while the user sleeps: no
    // tone, no question, the microphone stays shut; the replies wait for "again"
    private fun asleep(sid: Sid, replies: List<String>, upToSeq: Long): Boolean {
        HeadsetLog.add("hands-free: quiet (screen off, Do Not Disturb): ${replies.size} replies kept")
        speech.stop()
        if (replies.isNotEmpty()) {
            lastReplies = replies
            lastRepliesSid = sid
            lastRepliesSeq = upToSeq
        }
        return false
    }

    // read out, a piece at a time, until all of it has been said
    private suspend fun read(texts: List<String>) {
        if (texts.isEmpty()) return
        _doing.value = VoiceDoing.Speaking
        texts.forEach { speech.enqueue(it) }
        heardOut()
        _doing.value = VoiceDoing.Idle
    }

    private suspend fun readAgain(sid: Sid) {
        val pair = if (lastReplies.isNotEmpty() && lastRepliesSid == sid) {
            lastReplies to lastRepliesSeq
        } else {
            val log = state(sid)?.log.orEmpty()
            spokenReplies(log, -1L).lastOrNull()?.let { (seq, words) ->
                val turnEnd = log.firstOrNull { it.first > seq && (it.second as? SessionEvent.Output)?.content == OutputContent.Turn(false) }?.first
                listOf(words) to maxOf(seq, turnEnd ?: seq)
            }
        }
        if (pair == null) say("Nothing to read yet.") else {
            read(pair.first)
            if (pair.second >= 0L) desk.markRead(sid, pair.second + 1L)
        }
    }

    private suspend fun pace(step: Int) {
        if (!speech.paced) { say("This voice's speed can't be changed here."); return }
        val speeds = VOICE_SPEEDS.map { it.first }
        val now = speeds.indexOfFirst { it >= prefs.voiceSpeed }.takeIf { it >= 0 } ?: speeds.lastIndex
        val to = (now + step).coerceIn(speeds.indices)
        if (to == now) { say(if (step < 0) "That's the slowest." else "That's the fastest."); return }
        prefs.voiceSpeed = speeds[to]
        say(if (step < 0) "Slower." else "Faster.")
    }

    /** A permission request asked aloud and answered: false when left to the screen. */
    private suspend fun askPermission(sid: Sid, p: SessionEvent.PermissionRequest): Boolean {
        speech.cue(Cue.NeedsYou)
        val prompt = toolPrompt(p.tool, p.input, desk.cwd(sid))
        for (again in listOf(false, true)) {
            say(permissionQuestion(prompt, again))
            if (state(sid)?.pendingPermission?.reqId != p.reqId) return true   // answered on the screen
            val h = listen() ?: break
            if (state(sid)?.pendingPermission?.reqId != p.reqId) return true
            val allow = permissionAnswer(h) ?: continue
            desk.answer(sid, p.reqId, allow)
            say(if (allow) "Allowed." else "Denied.")
            return true
        }
        say("Answer on the screen.")
        return false
    }

    // -- the list

    private fun waiting(s: SessionSummary): Boolean = state(s.sid)?.pendingPermission != null

    private suspend fun toList() {
        _at.value = null
        desk.list()
        pickFromList()
    }

    private suspend fun pickFromList() {
        val live = desk.summaries.value.filter { it.isLive() }.sortedByDescending { it.active }
        val spoken = spokenSessions(live, ::waiting)
        HeadsetLog.add("hands-free: reading ${spoken.size} of ${live.size}")
        say(sessionsBriefing(spoken, live.size))
        if (spoken.isEmpty()) return
        for (attempt in 0..1) {
            val h = listen() ?: return
            when (voiceCommand(h)) {
                VoiceCommand.Stop -> { say("Okay."); return }
                VoiceCommand.Again -> { say(sessionsBriefing(spoken, live.size)); continue }
                else -> {}
            }
            val i = pickSession(h, spoken.map { it.summary.displayTitle() })
            if (i != null) { go(spoken[i].summary.sid); return }
            say(if (attempt == 0) "I didn't catch which. Say a number or a name." else "I didn't catch which session. Tap to try again.")
        }
    }

    private suspend fun nextSession(from: Sid) {
        val live = desk.summaries.value.filter { it.isLive() && it.sid != from }
        val pick = lastNoticed?.takeIf { n -> live.any { it.sid == n } }
            ?: spokenSessions(live.sortedByDescending { it.active }, ::waiting).firstOrNull()?.summary?.sid
        if (pick == null) { say("No other live sessions."); return }
        go(pick)
    }

    // to [sid], on the screen too, and talk there
    private suspend fun go(sid: Sid) {
        HeadsetLog.add("hands-free: opening ${desk.title(sid)}")
        _at.value = sid
        if (lastNoticed == sid) lastNoticed = null
        desk.open(sid)
        converse(sid, brief = true)
    }

    // -- the other sessions

    private fun needsYou(s: SessionSummary, states: Map<Sid, SessionUiState>): Boolean =
        states[s.sid]?.pendingPermission != null || !s.needsAttention.isNullOrBlank()

    private fun watch() {
        watcher?.cancel()
        watcher = scope.launch {
            var before: Map<Sid, Pair<Boolean, Boolean>>? = null
            combine(desk.summaries, desk.sessions) { sums, states -> sums to states }.collect { (sums, states) ->
                val now = sums.filter { it.isLive() }.associate { it.sid to (needsYou(it, states) to it.isWorking()) }
                val was = before
                before = now
                if (was == null) return@collect
                for (s in sums) {
                    if (s.sid == _at.value) continue
                    val (needs, working) = now[s.sid] ?: continue
                    val (needed, worked) = was[s.sid] ?: continue
                    val name = spokenName(s.displayTitle()).trimEnd('.')
                    when {
                        needs && !needed -> notice(Notice(s.sid, Cue.NeedsYou, "$name needs you."))
                        worked && !working && !needs -> notice(Notice(s.sid, Cue.Done, "$name finished."))
                    }
                }
            }
        }
    }

    private fun notice(n: Notice) {
        HeadsetLog.add("hands-free: notice: ${n.text}")
        lastNoticed = n.sid
        // only a tone, never words: a tap is to talk where the user is, and
        // "sessions" or "next session" goes to the news. At night not even
        // the tone.
        if (night()) { HeadsetLog.add("hands-free: quiet, no tone"); return }
        if (!speech.speaking.value && !dictation.state.value.active) speech.cue(n.cue)
    }
}
