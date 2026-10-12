package io.nisfeb.reins

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.nisfeb.reins.reins.ServiceAction
import io.nisfeb.reins.reins.serviceAction

/**
 * Keeps the process, and so the Eyre channel, alive while at least one
 * session is running, behind one low-priority ongoing notification. It
 * holds no state of its own: the app tells it the count, and it stops
 * itself at zero.
 */
class SessionsService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    /**
     * Android 15 caps a dataSync service's daily run time and calls this when
     * it is spent; stop rather than be killed as an ANR. The next running-count
     * change starts it again if the system allows.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** The app was swiped away: its store and feeds are gone, so is our reason to run. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val running = intent?.getIntExtra(EXTRA_RUNNING, 0) ?: 0
        if (running <= 0) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        createChannels(this)
        ServiceCompat.startForeground(
            this, ONGOING_ID, ongoing(this, running),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
        return START_NOT_STICKY
    }

    companion object {
        private const val EXTRA_RUNNING = "running"
        private const val ONGOING_ID = 1

        fun ongoing(ctx: Context, running: Int): Notification {
            val open = PendingIntent.getActivity(
                ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
            )
            return NotificationCompat.Builder(ctx, CHANNEL_RUNNING)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle("reins: $running ${if (running == 1) "session" else "sessions"} running")
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(open)
                .build()
        }

        /** Start, update or stop the service for [running] sessions; returns whether it is now up. */
        fun sync(ctx: Context, running: Int, up: Boolean): Boolean = when (serviceAction(running, up)) {
            ServiceAction.Start -> runCatching {
                ContextCompat.startForegroundService(
                    ctx, Intent(ctx, SessionsService::class.java).putExtra(EXTRA_RUNNING, running),
                )
            }.isSuccess // a start from the background is refused; the next change retries
            ServiceAction.Update -> {
                // repost the ongoing notification; no service start needed
                if (canNotify(ctx)) runCatching { NotificationManagerCompat.from(ctx).notify(ONGOING_ID, ongoing(ctx, running)) }
                true
            }
            ServiceAction.Stop -> {
                ctx.stopService(Intent(ctx, SessionsService::class.java))
                false
            }
            ServiceAction.None -> false
        }
    }
}
