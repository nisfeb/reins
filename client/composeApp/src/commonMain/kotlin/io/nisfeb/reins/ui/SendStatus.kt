package io.nisfeb.reins.ui

import io.nisfeb.reins.reins.SendState
import io.nisfeb.reins.reins.TurnSend

/** A send unacked for this long is likely waiting out a reconnect. */
const val SEND_SLOW_MS = 3_000L

/** The latest send of [text] as it was typed, if any. */
fun sendFor(text: String, sends: List<TurnSend>): TurnSend? = sends.lastOrNull { it.typed == text }

/**
 * Whether a typed turn's echo stays out of the transcript: its send waits
 * in a queue (the ship's, or here for the connection, both shown with the
 * queue), was taken back, or was edited there (the edit is what is logged).
 */
fun echoHidden(send: TurnSend?): Boolean = send != null && (
    send.state == SendState.Queued || send.state == SendState.Offline || send.state == SendState.Withdrawn ||
        send.text != send.typed)

/**
 * What a turn not yet in the log says beside it: "sending…", then
 * "reconnecting…" once unacked past [SEND_SLOW_MS], "not sent" when it
 * was refused or failed, or "unconfirmed" when no ack came and the log
 * never showed it.
 */
fun sendLabel(send: TurnSend?, now: Long): String = when {
    send == null -> "sending…"
    send.state == SendState.Failed -> "not sent"
    send.state == SendState.Unconfirmed -> "unconfirmed"
    send.state == SendState.Offline -> "waiting for connection"
    send.state == SendState.Pending && now - send.startedAt >= SEND_SLOW_MS -> "reconnecting…"
    else -> "sending…"
}
