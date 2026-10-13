package io.nisfeb.reins.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** How the connection to the ship stands. */
enum class PipLevel { Green, Amber, Red }

/** The pip's colour level and its one-line explanation. */
data class Pip(val level: PipLevel, val text: String)

/** A channel not open this long after it was made has failed to reach the ship. */
const val CONNECT_GIVE_UP_MS = 20_000L

/** No byte from the ship (Eyre heartbeats included) for longer than this, and the pip turns amber. */
const val PIP_STALE_MS = 30_000L

/**
 * The connection pip for [ourShip]'s channel, and for a session, its
 * [host]'s harness (from `/x/devices`; null when unknown). Red when the
 * host is offline or its harness down; amber while reconnecting, while a
 * send waits past 3 s, while connecting (before the first channel opens or
 * while a replacement is on its way), or when the stream has gone quiet;
 * red when a stream that was open has closed with none coming; green
 * otherwise.
 */
fun connectionPip(
    ourShip: String,
    streamOpen: Boolean, lastActivityAt: Long, now: Long,
    reconnecting: Boolean, slowSend: Boolean,
    host: String? = null, hostOnline: Boolean? = null, hostHarness: String? = null,
    /** Whether the current channel's stream has opened yet (false before the first channel). */
    everOpen: Boolean = true,
    /** Whether a replacement channel is on its way. */
    replacing: Boolean = false,
    /** When the current channel was made, ms; null before there is one. */
    channelCreatedAt: Long? = null,
): Pip = when {
    host != null && hostOnline == false -> Pip(PipLevel.Red, "$host is offline")
    host != null && hostHarness == "down" -> Pip(PipLevel.Red, "harness down on $host")
    reconnecting || slowSend -> Pip(PipLevel.Amber, "reconnecting…")
    !streamOpen && !everOpen && channelCreatedAt != null && now - channelCreatedAt > CONNECT_GIVE_UP_MS ->
        Pip(PipLevel.Red, "can't reach $ourShip")
    !streamOpen && (!everOpen || replacing) -> Pip(PipLevel.Amber, "connecting…")
    !streamOpen -> Pip(PipLevel.Red, "disconnected from $ourShip")
    now - lastActivityAt > PIP_STALE_MS ->
        Pip(PipLevel.Amber, "no word from $ourShip for ${fmtDuration(now - lastActivityAt)}")
    else -> Pip(PipLevel.Green, "connected to $ourShip" +
        if (host != null && hostHarness != null) " · harness on $host $hostHarness" else "")
}

/**
 * A small dot in the theme's tertiary, warning amber or error; a tap shows
 * what it means. [pip] is read every 2 s.
 */
@Composable
fun ConnectionPip(pip: () -> Pip, modifier: Modifier = Modifier) {
    val read by rememberUpdatedState(pip)
    var shown by remember { mutableStateOf(read()) }
    LaunchedEffect(Unit) {
        while (true) {
            shown = read()
            delay(2_000)
        }
    }
    var open by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    val color = when (shown.level) {
        PipLevel.Green -> scheme.tertiary
        PipLevel.Amber -> terminalPalette(scheme).warn
        PipLevel.Red -> scheme.error
    }
    Box(
        modifier.size(32.dp).clickable { open = true }.semantics { contentDescription = "connection: ${shown.text}" },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Text(shown.text, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
        }
    }
}
