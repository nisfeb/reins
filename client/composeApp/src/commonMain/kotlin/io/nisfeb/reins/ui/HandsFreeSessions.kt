package io.nisfeb.reins.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import io.nisfeb.reins.reins.SessionSummary
import io.nisfeb.reins.reins.displayTitle
import io.nisfeb.reins.reins.isLive
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Hands-free on the session list (see HandsFree.kt): a tap on the headset,
 * or "sessions" said in a session, reads the live sessions out, those
 * that need the user first, and listens for a number or a name to open.
 * A second tap while it runs stops it. Without a headset, the button it
 * draws over the list does the same, so the phone alone can start it.
 */
@Composable
fun HandsFreeSessionPicker(
    sessions: List<SessionSummary>,
    /** Whether a session waits on the user (a pending permission). */
    waiting: (SessionSummary) -> Boolean,
    onOpen: (SessionSummary) -> Unit,
) {
    val voice = LocalVoiceSettings.current
    val speech = LocalSpeech.current?.takeIf { it.available }
    val dictation = LocalDictation.current?.takeIf { it.available }
    val on = voice?.handsFree == true && speech != null && dictation != null && LocalForeground.current
    val latestSessions by rememberUpdatedState(sessions)
    val latestWaiting by rememberUpdatedState(waiting)
    val latestOpen by rememberUpdatedState(onOpen)
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var running by remember { mutableStateOf(false) }

    suspend fun pick() {
        val sp = speech ?: return
        val d = dictation ?: return
        val live = latestSessions.filter { it.isLive() }.sortedByDescending { it.active }
        val spoken = spokenSessions(live, latestWaiting)
        HeadsetLog.add("list: reading ${spoken.size} of ${latestSessions.size}")
        sp.sayAndWait(sessionsBriefing(spoken, live.size))
        HeadsetLog.add("list: read, speaking=${sp.speaking.value}")
        if (spoken.isEmpty()) return
        delay(HANDS_FREE_LISTEN_DELAY_MS)
        val heard = d.hearOnce()
        HeadsetLog.add("list: heard ${heard?.let { "\"$it\"" } ?: "nothing"} (${d.state.value})")
        if (heard == null) return
        val i = pickSession(heard, spoken.map { it.summary.displayTitle() })
        if (i == null) { sp.speak("I didn't catch which session. Tap to try again."); return }
        HeadsetLog.add("list: opening ${i + 1}")
        latestOpen(spoken[i].summary)
    }

    fun toggle() {
        val busy = job?.isActive == true
        HeadsetLog.add("list: tap (${if (busy) "stop" else "start"})")
        if (running) {
            job?.cancel()
            speech?.stop()
            dictation?.cancel()
            return
        }
        running = true
        job = scope.launch {
            try { pick() } catch (e: kotlinx.coroutines.CancellationException) { HeadsetLog.add("list: cancelled"); throw e }
            finally { running = false }
        }
    }

    val taps = rememberHeadsetTaps(on)
    LaunchedEffect(taps, on) {
        HeadsetLog.add("list: on=$on taps=${taps != null}")
        if (on) taps?.collect { toggle() }
    }
    LaunchedEffect(on, voice?.listRequested) {
        if (!on || voice?.listRequested != true) return@LaunchedEffect
        voice.listRequested = false
        toggle()
    }
    KeepScreenOn(on)
    if (on) {
        androidx.compose.material3.OutlinedButton(
            onClick = { toggle() },
            modifier = androidx.compose.ui.Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp).testTag("handsFreeList"),
        ) {
            androidx.compose.material3.Icon(MicGlyph, contentDescription = null)
            androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.width(8.dp))
            androidx.compose.material3.Text(if (running) "Stop" else "Talk: hear sessions and pick one")
        }
    }
}
