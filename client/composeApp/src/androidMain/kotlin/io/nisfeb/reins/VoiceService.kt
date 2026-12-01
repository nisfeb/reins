package io.nisfeb.reins

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.nisfeb.reins.ui.HeadsetLog

/**
 * Keeps hands-free working with the screen off: Android lets an app use
 * the microphone from the background only under a foreground service of
 * the microphone type, started while the app is in front, and the CPU
 * sleeps without a wake lock. It holds both while hands-free is on, behind
 * one quiet notification. The conversation itself is the app's.
 */
class VoiceService : Service() {
    private var lock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannels(this)
        val up = runCatching {
            ServiceCompat.startForeground(
                this, ONGOING_ID, ongoing(this),
                if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0,
            )
        }.onFailure { HeadsetLog.problem("hands-free: no background microphone: ${it.message ?: it}") }.isSuccess
        if (!up) { stopSelf(); return START_NOT_STICKY }
        if (lock == null) {
            lock = getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "reins:hands-free")
                ?.apply { setReferenceCounted(false); acquire() }
        }
        HeadsetLog.add("hands-free: background microphone held")
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        lock?.let { runCatching { if (it.isHeld) it.release() } }
        lock = null
        super.onDestroy()
    }

    companion object {
        private const val ONGOING_ID = 2

        private fun ongoing(ctx: Context): Notification {
            val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            return NotificationCompat.Builder(ctx, CHANNEL_RUNNING)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle("reins: hands-free on")
                .setContentText("Listening for your headset, screen on or off")
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(open)
                .build()
        }

        /**
         * Start or stop the service for hands-free [on], from the foreground;
         * returns whether it is now up. Without the microphone permission
         * yet it stays down, and the next call (the next return to the app)
         * tries again.
         */
        fun sync(ctx: Context, on: Boolean, up: Boolean): Boolean {
            if (!on) {
                if (up) ctx.stopService(Intent(ctx, VoiceService::class.java))
                return false
            }
            if (up) return true
            if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return false
            return runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, VoiceService::class.java)) }.isSuccess
        }
    }
}
