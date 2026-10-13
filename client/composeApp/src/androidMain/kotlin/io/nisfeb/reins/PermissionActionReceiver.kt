package io.nisfeb.reins

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.freshAnswerer
import io.nisfeb.reins.ui.ANSWER_FAILED
import io.nisfeb.reins.ui.LiveAnswerer
import io.nisfeb.reins.ui.answerFromNotification
import io.nisfeb.reins.urbit.AndroidSessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient

/**
 * A permission notification's Allow or Deny: answers without opening the
 * app, over the running app's channel when there is one, else a
 * short-lived one from the saved login, then says how it went in the
 * notification ("Allowed", "Denied", or that it could not).
 */
class PermissionActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val app = ctx.applicationContext
        val controller = intent.getStringExtra(EXTRA_CONTROLLER) ?: return
        val key = intent.getStringExtra(EXTRA_KEY) ?: return
        val reqId = intent.getStringExtra(EXTRA_REQ_ID) ?: return
        val host = intent.getStringExtra(EXTRA_HOST) ?: return
        val allow = intent.getBooleanExtra(EXTRA_ALLOW, false)
        val title = intent.getStringExtra(EXTRA_TITLE) ?: "reins"
        val sid = Sid(controller, key)
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                // well inside the ~30 s a receiver may run for
                val outcome = withTimeoutOrNull(ANSWER_TIMEOUT_MS) {
                    answerFromNotification(sid, reqId, host, allow, LiveAnswerer.current) {
                        freshAnswerer(AndroidSessionStore(app), OkHttpClient())
                    }
                } ?: ANSWER_FAILED
                notifyAnswered(app, sid, title, outcome)
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val ANSWER_TIMEOUT_MS = 25_000L
    }
}
