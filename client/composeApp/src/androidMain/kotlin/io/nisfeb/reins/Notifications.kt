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
 * session. Without a [sid] (a machine's health) it is one per title and
 * tapping opens the app.
 */
fun notifySession(ctx: Context, sid: Sid?, title: String, body: String) {
    if (!canNotify(ctx)) return
    val b = NotificationCompat.Builder(ctx, CHANNEL_SESSIONS)
        .setSmallIcon(R.drawable.ic_launcher_foreground)
        .setContentTitle(title)
        .setContentText(body)
        .setAutoCancel(true)
    if (sid != null) b.setContentIntent(openSessionIntent(ctx, sid))
    else b.setContentIntent(
        PendingIntent.getActivity(
            ctx, title.hashCode(),
            Intent(ctx, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        ),
    )
    runCatching { NotificationManagerCompat.from(ctx).notify(sid?.hashCode() ?: title.hashCode(), b.build()) }
}
