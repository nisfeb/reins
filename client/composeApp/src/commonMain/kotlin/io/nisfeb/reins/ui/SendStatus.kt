package io.nisfeb.reins.ui

import io.nisfeb.reins.reins.SendState
import io.nisfeb.reins.reins.TurnSend

/** A send unacked for this long is likely waiting out a reconnect. */
const val SEND_SLOW_MS = 3_000L

/** The latest send of [text], if any. */
fun sendFor(text: String, sends: List<TurnSend>): TurnSend? = sends.lastOrNull { it.text == text }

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
    send.state == SendState.Pending && now - send.startedAt >= SEND_SLOW_MS -> "reconnecting…"
    else -> "sending…"
}
