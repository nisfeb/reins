package io.nisfeb.reins

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.ui.NoticeContent
import io.nisfeb.reins.ui.PermissionAsk

/** Channel for per-session notifications: permission requests, turns, endings. */
const val CHANNEL_SESSIONS = "sessions"

/** Low-priority channel for the ongoing "N sessions running" notification. */
const val CHANNEL_RUNNING = "running"

/** The intent action a tapped session notification opens the app with. */
const val ACTION_OPEN_SESSION = "io.nisfeb.reins.OPEN_SESSION"
const val EXTRA_CONTROLLER = "controller"
const val EXTRA_KEY = "key"

fun createChannels(ctx: Context) {
    if (Build.VERSION.SDK_INT < 26) return
    val nm = ctx.getSystemService(NotificationManager::class.java)
    nm.createNotificationChannel(
        NotificationChannel(CHANNEL_SESSIONS, "Sessions", NotificationManager.IMPORTANCE_DEFAULT)
            .apply { description = "Permission requests, finished turns and ended sessions" },
    )
    nm.createNotificationChannel(
        NotificationChannel(CHANNEL_RUNNING, "Running sessions", NotificationManager.IMPORTANCE_LOW)
            .apply { description = "Shown while reins keeps a running session's feed open" },
    )
}

fun canNotify(ctx: Context): Boolean =
    Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED

/** An intent that opens the app on [sid]. */
fun openSessionIntent(ctx: Context, sid: Sid): PendingIntent {
    val i = Intent(ctx, MainActivity::class.java).apply {
        action = ACTION_OPEN_SESSION
        putExtra(EXTRA_CONTROLLER, sid.controller)
        putExtra(EXTRA_KEY, sid.key)
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }
    return PendingIntent.getActivity(
        ctx, sid.hashCode(), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

/** The session a tapped notification's intent names, if it is one. */
fun sessionOf(intent: Intent?): Sid? {
    if (intent?.action != ACTION_OPEN_SESSION) return null
    val c = intent.getStringExtra(EXTRA_CONTROLLER) ?: return null
    val k = intent.getStringExtra(EXTRA_KEY) ?: return null
    return Sid(c, k)
}

/**
 * One notification per session (a newer one replaces it); tapping opens the
 * session. A permission request it can answer gets Allow and Deny, which
 * answer without opening the app (see [PermissionActionReceiver]). Without
 * a sid (a machine's health) it is one per title and tapping opens the app.
 */
fun notifySession(ctx: Context, n: NoticeContent) {
    if (!canNotify(ctx)) return
    val sid = n.sid
    val text = listOfNotNull(n.body, n.detail).joinToString("\n")
    val b = NotificationCompat.Builder(ctx, CHANNEL_SESSIONS)
        .setSmallIcon(R.drawable.ic_launcher_foreground)
        .setContentTitle(n.title)
        .setContentText(n.detail?.let { "${n.body} · $it" } ?: n.body)
        .setStyle(NotificationCompat.BigTextStyle().bigText(text))
        .setAutoCancel(true)
    if (sid != null) b.setContentIntent(openSessionIntent(ctx, sid))
    else b.setContentIntent(
        PendingIntent.getActivity(
            ctx, n.title.hashCode(),
            Intent(ctx, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        ),
    )
    n.ask?.let { ask ->
        b.addAction(0, "Allow", answerIntent(ctx, ask, n.title, allow = true))
        b.addAction(0, "Deny", answerIntent(ctx, ask, n.title, allow = false))
    }
    runCatching { NotificationManagerCompat.from(ctx).notify(sid?.hashCode() ?: n.title.hashCode(), b.build()) }
}

/** Replaces [sid]'s notification with what answering it came to. */
fun notifyAnswered(ctx: Context, sid: Sid, title: String, outcome: String) {
    if (!canNotify(ctx)) return
    val b = NotificationCompat.Builder(ctx, CHANNEL_SESSIONS)
        .setSmallIcon(R.drawable.ic_launcher_foreground)
        .setContentTitle(title)
        .setContentText(outcome)
        .setContentIntent(openSessionIntent(ctx, sid))
        .setOnlyAlertOnce(true)
        .setAutoCancel(true)
    runCatching { NotificationManagerCompat.from(ctx).notify(sid.hashCode(), b.build()) }
}

const val EXTRA_REQ_ID = "reqId"
const val EXTRA_HOST = "host"
const val EXTRA_ALLOW = "allow"
const val EXTRA_TITLE = "title"

/** The broadcast an Allow or Deny sends: immutable, its own request code per request and verdict. */
private fun answerIntent(ctx: Context, ask: PermissionAsk, title: String, allow: Boolean): PendingIntent {
    val i = Intent(ctx, PermissionActionReceiver::class.java).apply {
        putExtra(EXTRA_CONTROLLER, ask.sid.controller)
        putExtra(EXTRA_KEY, ask.sid.key)
        putExtra(EXTRA_REQ_ID, ask.reqId)
        putExtra(EXTRA_HOST, ask.host)
        putExtra(EXTRA_ALLOW, allow)
        putExtra(EXTRA_TITLE, title)
    }
    val code = "${ask.sid.controller}/${ask.sid.key}/${ask.reqId}/$allow".hashCode()
    return PendingIntent.getBroadcast(ctx, code, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
}
