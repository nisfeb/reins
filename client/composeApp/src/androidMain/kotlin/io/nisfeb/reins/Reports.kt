package io.nisfeb.reins

import android.content.Context
import android.os.Build
import io.nisfeb.reins.reins.ActionLog
import io.nisfeb.reins.reins.Actions
import io.nisfeb.reins.reins.CLIENT_VERSION
import io.nisfeb.reins.reins.ErrorLog
import io.nisfeb.reins.reins.installCrashHandler
import java.io.File

/**
 * The process's error log, in app storage, made once with its crash
 * handler: a crash is written before Android ends the process, so the
 * next launch shows it under Reports; and the action log beside it.
 */
object Reports {
    val platform: String = "android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"

    @Volatile private var made: ErrorLog? = null

    fun log(ctx: Context): ErrorLog = made ?: synchronized(this) {
        made ?: ErrorLog(File(ctx.filesDir, "reports.json")).also {
            installCrashHandler(it, CLIENT_VERSION, platform)
            // the bounded action log for bug reports, in app storage
            Actions.install(ActionLog(File(ctx.filesDir, "actions.log")))
            Actions.record("app.start", "version" to CLIENT_VERSION, "platform" to platform)
            made = it
        }
    }
}
