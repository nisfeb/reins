package io.nisfeb.reins

import android.Manifest
import android.content.Intent
import androidx.activity.result.contract.ActivityResultContracts
import io.nisfeb.reins.reins.Sid
import android.net.Uri
import android.os.Build
import android.os.Bundle
import io.nisfeb.reins.ui.readImageUri
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import io.nisfeb.reins.ui.App
import io.nisfeb.reins.urbit.AndroidPrefs
import io.nisfeb.reins.urbit.AndroidSessionStore
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableSharedFlow
import okhttp3.OkHttpClient
import java.util.concurrent.Executors

/** Prefs key: the notification permission has been asked for once. */
private const val NOTIFY_ASKED = "notifyAsked"

/**
 * What outlives any one activity, made once per process: the HTTP client
 * and the store's thread. An activity recreated anyway (the manifest's
 * configChanges keep most changes in place) reuses them rather than
 * leaving a thread and a connection pool behind each time.
 */
private object ProcessScoped {
    val http = OkHttpClient()

    // Single-threaded dispatcher for ReinsStore (F3), shared by every store
    // this process makes (one at a time). A daemon thread, so it never
    // keeps the process alive; nothing to shut down.
    val storeDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "reins-store").apply { isDaemon = true }
    }.asCoroutineDispatcher()
}

class MainActivity : ComponentActivity() {

    private val http = ProcessScoped.http
    private val storeDispatcher = ProcessScoped.storeDispatcher

    // Each ON_RESUME, so the store retries dropped feeds without waiting.
    private val resumed = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val foreground = kotlinx.coroutines.flow.MutableStateFlow(true)

    // Images from the system Share sheet; App attaches them to a session.
    private val shared = MutableStateFlow<List<ByteArray>>(emptyList())

    // A tapped session notification; App opens it and clears this.
    private val openRequest = MutableStateFlow<Sid?>(null)

    // Volume keys step the session text size while a session shows; elsewhere
    // they keep their normal job.
    private val textSteps = MutableSharedFlow<Int>(extraBufferCapacity = 8)
    @Volatile private var sessionShowing = false

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0)
            io.nisfeb.reins.ui.HeadsetLog.add("key: ${android.view.KeyEvent.keyCodeToString(event.keyCode)} " +
                "(${event.device?.name ?: "no device"}${if (event.device?.isExternal == true) ", external" else ""})")
        if (io.nisfeb.reins.ui.Headset.key(event)) return true
        val dir = when (event.keyCode) {
            android.view.KeyEvent.KEYCODE_VOLUME_UP -> 1
            android.view.KeyEvent.KEYCODE_VOLUME_DOWN -> -1
            else -> 0
        }
        if (dir == 0 || !sessionShowing || !builtIn(event)) return super.dispatchKeyEvent(event)
        // take both down and up, so the volume panel never shows
        if (event.action == android.view.KeyEvent.ACTION_DOWN) textSteps.tryEmit(dir)
        return true
    }

    // The phone's own volume buttons, not a headset's (Bluetooth glasses send
    // volume keys of their own, which must stay volume).
    private fun builtIn(event: android.view.KeyEvent): Boolean {
        val dev = event.device ?: return false
        if (dev.isVirtual) return false
        return android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q || !dev.isExternal
    }

    // Whether SessionsService is up, as far as we have told it.
    private var serviceUp = false

    // Hands-free, and whether VoiceService is up: it can only start while
    // the app is in front, so a refused start is tried again on return.
    private var handsFree = false
    private var voiceUp = false

    private val askNotify = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
    // registers its permission prompts, so it is made before the activity starts
    private val glasses = MetaGlasses(this)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeShare(intent)
        sessionOf(intent)?.let { openRequest.value = it }
        setIntent(Intent())
    }

    /** On Android 13+, ask once, after saying why, to post notifications. */
    private fun askNotifyOnce(prefs: AndroidPrefs) {
        if (Build.VERSION.SDK_INT < 33 || canNotify(this) || prefs.get(NOTIFY_ASKED) == "true") return
        prefs.put(NOTIFY_ASKED, "true")
        android.app.AlertDialog.Builder(this)
            .setTitle("Notifications")
            .setMessage(
                "reins can tell you when a session asks for permission, finishes a long " +
                    "turn, or ends, and shows one quiet notification while sessions run.",
            )
            .setPositiveButton("Continue") { _, _ -> askNotify.launch(Manifest.permission.POST_NOTIFICATIONS) }
            .setNegativeButton("Not now", null)
            .show()
    }

    @Suppress("DEPRECATION")
    private fun sharedUris(intent: Intent): List<Uri> = when (intent.action) {
        Intent.ACTION_SEND -> listOfNotNull(
            if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else intent.getParcelableExtra(Intent.EXTRA_STREAM),
        )
        Intent.ACTION_SEND_MULTIPLE ->
            (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)).orEmpty()
        else -> emptyList()
    }

    private fun takeShare(intent: Intent?) {
        val uris = intent?.let { sharedUris(it) }.orEmpty()
        if (uris.isEmpty()) return
        // read off the main thread; App downscales them
        Thread {
            val bytes = uris.mapNotNull { readImageUri(contentResolver, it) }
            if (bytes.isNotEmpty()) shared.value = shared.value + bytes
        }.start()
    }

    override fun onDestroy() {
        // the store (and its feeds) live in this activity's composition:
        // once it finishes there is nothing left for the service to keep alive
        if (isFinishing) {
            serviceUp = SessionsService.sync(applicationContext, 0, serviceUp)
            voiceUp = VoiceService.sync(applicationContext, false, voiceUp)
        }
        super.onDestroy()
    }

    // ON_START: back in the foreground. The app checks its channel, which
    // may have gone stale (Eyre clogs a stream nobody reads) while away.
    override fun onStart() {
        super.onStart()
        foreground.value = true
        resumed.tryEmit(Unit)
    }

    // back from the microphone permission's dialog: hands-free may start now
    override fun onResume() {
        super.onResume()
        voiceUp = VoiceService.sync(applicationContext, handsFree, voiceUp)
    }

    override fun onStop() {
        foreground.value = false
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // draw behind the system bars; Scaffold and imeAbove inset the content,
        // so the keyboard resizes the screen instead of panning it away
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val sessions = AndroidSessionStore(applicationContext)
        val errorLog = Reports.log(applicationContext)
        val prefs = AndroidPrefs(applicationContext)
        // sends waiting for a connection, a file per ship, kept across restarts
        val outbox = io.nisfeb.reins.reins.OutboxFile(java.io.File(applicationContext.filesDir, "outbox"))
        // once per share: a rotation recreates the activity with the same intent
        if (savedInstanceState == null) {
            takeShare(intent)
            sessionOf(intent)?.let { openRequest.value = it }
            setIntent(Intent())
        }
        createChannels(applicationContext)
        askNotifyOnce(prefs)
        setContent {
            App(
                sessionStore = sessions,
                errorLog = errorLog,
                platform = Reports.platform,
                storeDispatcher = storeDispatcher,
                httpClient = http,
                prefs = prefs,
                outbox = outbox,
                appResumed = resumed,
                inForeground = foreground,
                sharedImages = shared,
                glasses = glasses,
                notifier = { n -> notifySession(applicationContext, n) },
                onPermissionSettled = { sid, req -> cancelPermissionNotification(applicationContext, sid, req) },
                openRequest = openRequest,
                onRunningChanged = { n -> serviceUp = SessionsService.sync(applicationContext, n, serviceUp) },
                textSteps = textSteps,
                onSessionShowing = { sessionShowing = it },
                onHandsFree = { on ->
                    handsFree = on
                    voiceUp = VoiceService.sync(applicationContext, on, voiceUp)
                },
            )
        }
    }
}
