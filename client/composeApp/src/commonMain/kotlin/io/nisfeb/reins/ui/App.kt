package io.nisfeb.reins.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import io.nisfeb.reins.reins.SessionSummary
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import io.nisfeb.reins.reins.GEMINI_SESSION_MODELS
import io.nisfeb.reins.reins.ReinsApi
import io.nisfeb.reins.reins.ErrorLog
import io.nisfeb.reins.reins.ErrorReport
import io.nisfeb.reins.reins.REPORTS_PROJECT
import io.nisfeb.reins.reins.reportAssignee
import io.nisfeb.reins.reins.reportFrom
import io.nisfeb.reins.reins.reportsTaskItem
import io.nisfeb.reins.reins.DEFAULT_PERMISSION_MODE
import io.nisfeb.reins.reins.SessionUiState
import io.nisfeb.reins.reins.Sid
import io.nisfeb.reins.reins.NotifyPrefs
import io.nisfeb.reins.reins.CLIENT_PROTOCOL
import io.nisfeb.reins.reins.ownerReasonFor
import io.nisfeb.reins.reins.CLIENT_VERSION
import io.nisfeb.reins.reins.versionWarnings
import io.nisfeb.reins.reins.canUpdateHarness
import io.nisfeb.reins.reins.runningOn
import io.nisfeb.reins.reins.cleanupOpts
import io.nisfeb.reins.reins.displayTitle
import io.nisfeb.reins.reins.isLive
import io.nisfeb.reins.reins.newProjectOpts
import io.nisfeb.reins.reins.noticeText
import io.nisfeb.reins.reins.runningCount
import io.nisfeb.reins.reins.resumeOffer
import io.nisfeb.reins.reins.toStartInfo
import io.nisfeb.reins.reins.loggedSessionId
import io.nisfeb.reins.reins.resumeKey
import io.nisfeb.reins.reins.withResume
import io.nisfeb.reins.reins.restartLabel
import io.nisfeb.reins.reins.sessionProject
import io.nisfeb.reins.reins.sessionSubtitle
import io.nisfeb.reins.reins.sessionSummaryTitle
import io.nisfeb.reins.reins.shortShip
import io.nisfeb.reins.reins.resumeInfo
import io.nisfeb.reins.reins.startOpts
import io.nisfeb.reins.reins.isWorking
import io.nisfeb.reins.ui.theme.PrefsThemePreference
import io.nisfeb.reins.ui.theme.ReinsTheme
import io.nisfeb.reins.ui.theme.ThemePreference
import io.nisfeb.reins.ui.theme.accentOverride
import io.nisfeb.reins.ui.theme.parseHexColor
import io.nisfeb.reins.ui.theme.resolveDark
import io.nisfeb.reins.urbit.MemoryPrefs
import io.nisfeb.reins.urbit.TalonSettingsSync
import io.nisfeb.reins.urbit.TalonUiPrefs
import androidx.compose.foundation.isSystemInDarkTheme
import kotlinx.coroutines.launch
import io.nisfeb.reins.urbit.Prefs
import io.nisfeb.reins.urbit.SessionStore
import io.nisfeb.reins.urbit.UrbitSession
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient

/** Navigation targets. A simple back stack of these lives in [App]. */
sealed interface Screen {
    /** The desktop home: the open sessions, tiled. */
    data object Workspace : Screen
    /** The desktop's sessions page: every session at a glance. */
    data object Overview : Screen
    /** The phone's home: its sessions page. */
    data object Devices : Screen
    data class Machines(val accounts: Boolean = false) : Screen
    /** The phone's last place: settings and the rest. */
    data object More : Screen
    data object Tasks : Screen
    data object Schedules : Screen
    /** The settings, open at [section]; null shows the first (desktop) or the list (phone). */
    data class Settings(val section: SettingsSection? = null) : Screen
    /** [project]/[ship] preselect a project, e.g. one new-project just made. */
    data class NewSession(val project: String? = null, val ship: String? = null) : Screen
    data object NewProject : Screen
    data object FleetUpdate : Screen
    data class HarnessSettings(val ship: String) : Screen
    /** A session's commits and diffs, read only (the host's changes agent). */
    data class Changes(val sid: Sid, val host: String, val title: String) : Screen
    data class Agents(val ship: String) : Screen
    /** [scaffold]: the project a new-project session is making, or with [cleanup], undoing. */
    data class Session(
        val sid: Sid, val host: String, val title: String,
        val scaffold: String? = null, val cleanup: Boolean = false,
        /** Just started from this client (New session, /clear, Resume, ...): the composer takes focus. */
        val fresh: Boolean = false,
    ) : Screen
}

/** The pages the sidebar or the bottom bar opens: they have no way back but another place. */
private fun Screen.isPlace() = this is Screen.Workspace || this is Screen.Overview || this is Screen.Devices ||
    this is Screen.Tasks || this is Screen.Schedules || this is Screen.Machines || this is Screen.Settings || this is Screen.More

/** Whether [stack]'s top is a place reached from the bar, not a page opened from another. */
fun atRootPage(stack: List<Screen>): Boolean = stack.size == 1 || (stack.size == 2 && stack.last().isPlace())

/** The place [stack] is in, for the bar to mark: that of its first page past home. */
fun navDest(stack: List<Screen>, phone: Boolean): NavDest = when (stack.getOrNull(1) ?: stack.first()) {
    is Screen.Tasks -> NavDest.Board
    is Screen.Schedules -> NavDest.Schedules
    is Screen.Machines, is Screen.Agents, is Screen.HarnessSettings, is Screen.FleetUpdate -> NavDest.Machines
    is Screen.Settings, is Screen.More -> if (phone) NavDest.More else NavDest.Settings
    else -> NavDest.Sessions
}

/**
 * Root composable. Owns the [UrbitSession] (constructed against the platform
 * [sessionStore]) and, once logged in, a fresh [ReinsApi] + [ReinsStore] per
 * active ship — rebuilt by the `key(activeShip)` block so logout/login can't
 * leak one ship's state into another. The store's single-threaded
 * [storeDispatcher] is supplied by the platform entry point (F3).
 */
@Composable
fun App(
    sessionStore: SessionStore,
    /** The client's local error log (crashes, caught errors, refused actions); null keeps none. */
    errorLog: ErrorLog? = null,
    /** This platform, for error reports, e.g. "android 15" or "desktop Linux". */
    platform: String = "",
    storeDispatcher: CoroutineDispatcher,
    httpClient: OkHttpClient = OkHttpClient(),
    prefs: Prefs = MemoryPrefs(),
    /** Where each ship's sends waiting for a connection are kept across restarts; null keeps them in memory alone. */
    outbox: io.nisfeb.reins.reins.OutboxFile? = null,
    /** Fires when the app comes back to the foreground; dropped feeds retry at once. */
    appResumed: Flow<Unit> = emptyFlow(),
    /** Whether the app is in the foreground (Android: between ON_START and ON_STOP). */
    inForeground: StateFlow<Boolean> = MutableStateFlow(true),
    /** Raw images shared into the app (Android Share sheet); the app takes and clears them. */
    sharedImages: MutableStateFlow<List<ByteArray>> = MutableStateFlow(emptyList()),
    /** Shows a system notification: its session (null for a machine's), title and body. */
    /** Shows a system notification: a session's (or a machine's), with Allow and Deny for a permission request. */
    notifier: (NoticeContent) -> Unit = {},
    /** A permission request answered or cleared in the app: its notification can go. */
    onPermissionSettled: (Sid, String) -> Unit = { _, _ -> },
    /** A session to open, e.g. from a tapped notification; the app takes and clears it. */
    openRequest: MutableStateFlow<Sid?> = MutableStateFlow(null),
    /** How many sessions are running, whenever it changes (Android's keep-alive service). */
    onRunningChanged: (Int) -> Unit = {},
    /** Text size steps from outside (Android's volume keys while a session shows): +1 or -1. */
    textSteps: Flow<Int> = emptyFlow(),
    /** Whether a session screen is showing, whenever it changes (Android takes the volume keys then). */
    onSessionShowing: (Boolean) -> Unit = {},
    /** Whether hands-free is on, whenever it changes (Android keeps the microphone with the screen off then). */
    onHandsFree: (Boolean) -> Unit = {},
    /** The camera on Meta glasses (Android), for the composer and hands-free. */
    glasses: GlassesCamera? = null,
) {
    var activeShip by remember { mutableStateOf(sessionStore.active()?.ship) }

    val voice = remember { VoiceSettings(prefs) }
    val speech = rememberSpeech(voice)
    val foreground by inForeground.collectAsState()
    androidx.compose.runtime.CompositionLocalProvider(
        LocalSpeech provides speech, LocalVoiceSettings provides voice, LocalForeground provides foreground,
        LocalGlassesCamera provides glasses,
    ) {
    // inside the provider: the desktop's dictation reads its command from the voice settings
    val dictation = rememberDictation()
    androidx.compose.runtime.CompositionLocalProvider(LocalDictation provides dictation) {
    // Talon's theme: the light/dark/system mode is this device's; the custom
    // themes and accent are talon's synced %settings entries (last seen kept
    // in prefs, refreshed from the ship once logged in).
    val themePreference = remember { PrefsThemePreference(prefs) }
    val uiPrefs = remember { TalonUiPrefs(prefs) }
    val themeMode by themePreference.mode.collectAsState()
    val themes by uiPrefs.themes.collectAsState()
    val accent by uiPrefs.accent.collectAsState()
    val profileColor by uiPrefs.profileColor.collectAsState()
    val multiShip = remember(activeShip) { sessionStore.all().size >= 2 }
    val darkTheme = resolveDark(themeMode, isSystemInDarkTheme())
    // text sizes are this device's, apart from the theme
    val textSizes = remember { TextSizes(prefs) }
    // motion and density are this device's too
    val designPrefs = remember { io.nisfeb.reins.ui.theme.DesignPrefs(prefs) }
    val design by designPrefs.design.collectAsState()

    ReinsTheme(
        darkTheme = darkTheme,
        accentOverride = accentOverride(accent, multiShip, profileColor?.let(::parseHexColor)),
        customTheme = themes.active,
        textScale = textSizes.ui,
    ) {
    androidx.compose.runtime.CompositionLocalProvider(LocalTextSizes provides textSizes, io.nisfeb.reins.ui.theme.LocalDesign provides design) {
    Surface(modifier = Modifier.fillMaxSize()) {
        key(activeShip ?: "__loggedout__") {
                val session = remember {
                    UrbitSession(httpClient, sessionStore).also { s ->
                        activeShip?.let { s.tryRestore(it) }
                    }
                }

                val current = activeShip
                if (current == null) {
                    LoginScreen(
                        session = session,
                        onLoggedIn = { activeShip = it },
                    )
                } else {
                    LoggedIn(
                        session = session,
                        ourPatp = current,
                        storeDispatcher = storeDispatcher,
                        prefs = prefs,
                        outbox = outbox,
                        appResumed = appResumed,
                        inForeground = inForeground,
                        sharedImages = sharedImages,
                        notifier = notifier,
                        onPermissionSettled = onPermissionSettled,
                        openRequest = openRequest,
                        onRunningChanged = onRunningChanged,
                        textSteps = textSteps,
                        onSessionShowing = onSessionShowing,
                        onHandsFree = onHandsFree,
                        themePreference = themePreference,
                        designPrefs = designPrefs,
                        uiPrefs = uiPrefs,
                        multiShip = multiShip,
                        errorLog = errorLog,
                        platform = platform,
                        onLogout = {
                            session.logout()
                            activeShip = sessionStore.activeShip()
                        },
                    )
                }
        }
    }
    }
    }
    }
    }
}

@Composable
private fun LoggedIn(
    session: UrbitSession,
    ourPatp: String,
    storeDispatcher: CoroutineDispatcher,
    prefs: Prefs,
    outbox: io.nisfeb.reins.reins.OutboxFile?,
    appResumed: Flow<Unit>,
    inForeground: StateFlow<Boolean>,
    sharedImages: MutableStateFlow<List<ByteArray>>,
    notifier: (NoticeContent) -> Unit,
    onPermissionSettled: (Sid, String) -> Unit,
    openRequest: MutableStateFlow<Sid?>,
    onRunningChanged: (Int) -> Unit,
    textSteps: Flow<Int>,
    onSessionShowing: (Boolean) -> Unit,
    onHandsFree: (Boolean) -> Unit,
    themePreference: ThemePreference,
    designPrefs: io.nisfeb.reins.ui.theme.DesignPrefs,
    uiPrefs: TalonUiPrefs,
    multiShip: Boolean,
    errorLog: ErrorLog?,
    platform: String,
    onLogout: () -> Unit,
) {
    // Fresh api+store for this ship; disposed when this block leaves composition
    // (logout re-keys the parent, dropping us).
    val api = remember { ReinsApi(session) }
    val store = remember {
        io.nisfeb.reins.reins.ReinsStore(api, storeDispatcher, ourPatp, onError = { e ->
            errorLog?.add(reportFrom(e, "error", "store", CLIENT_VERSION, platform, System.currentTimeMillis()))
        }, outboxFile = outbox)
    }
    // a notification's Allow or Deny answers over this login's channel
    androidx.compose.runtime.DisposableEffect(Unit) {
        val answerer: PermissionAnswerer = { sid, reqId, host, allow -> store.answerPermissionNow(sid, reqId, host, allow) }
        LiveAnswerer.current = ourPatp to answerer
        onDispose { if (LiveAnswerer.current?.second === answerer) LiveAnswerer.current = null }
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            store.dispose()
            api.dispose() // the channel goes too, not only our end of it
        }
    }
    // Follow talon's synced theme settings on the ship for this login.
    val settingsSync = remember { TalonSettingsSync(api, uiPrefs) }
    androidx.compose.runtime.LaunchedEffect(Unit) { settingsSync.run(wake = api.reconnected) }
    // The connection pip: the channel, any slow send, and a session's host.
    fun pipFor(sid: Sid?, host: String?): Pip {
        val ch = api.channelStatus()
        val now = System.currentTimeMillis()
        val sends = if (sid != null) store.turnSends.value[sid].orEmpty() else store.turnSends.value.values.flatten()
        val slow = sends.any { it.state == io.nisfeb.reins.reins.SendState.Pending && now - it.startedAt >= SEND_SLOW_MS }
        val reconnecting = if (sid != null) store.sessions.value[sid]?.reconnecting == true else store.tasksError.value != null
        val device = host?.let { h -> store.devices.value.firstOrNull { it.ship == h } }
        return connectionPip(ourPatp, ch.open, ch.lastActivityAt, now, reconnecting, slow, host, device?.online, device?.harness,
            everOpen = ch.everOpened, replacing = ch.replacing, channelCreatedAt = ch.createdAt)
    }
    val problem by store.problem.collectAsState()
    androidx.compose.runtime.LaunchedEffect(problem) {
        val p = problem ?: return@LaunchedEffect
        // refused and unconfirmed actions go in the error log too
        // the whole refusal (its tang) is kept, though only its reason shows
        val whole = store.problemDetail.value?.let { "$p\n\n$it" } ?: p
        errorLog?.add(ErrorReport(System.currentTimeMillis(), CLIENT_VERSION, platform, "refused", p, whole, ""))
        kotlinx.coroutines.delay(10_000)
        store.clearProblem()
    }
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    val devices by store.devices.collectAsState()
    val usage by store.usage.collectAsState()
    val selfHealth by store.selfHealth.collectAsState()
    val deviceInfo by store.deviceInfo.collectAsState()
    val watchdog by store.watchdog.collectAsState()
    val history by store.history.collectAsState()
    // a newer client release, asked of GitHub at most once a day
    var appUpdate by remember { mutableStateOf<io.nisfeb.reins.reins.AppRelease?>(null) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        appUpdate = io.nisfeb.reins.reins.UpdateCheck(prefs) { io.nisfeb.reins.reins.fetchLatestRelease(session.http) }.newer()
    }
    // Update all: one host's harness after another, through update-harness sessions
    val fleetUpdater = remember {
        io.nisfeb.reins.reins.FleetUpdater(
            start = { ship, mode -> store.updateHarness(ship, mode).also { store.refreshSessions() } },
            status = { sid ->
                store.sessions.map { m ->
                    val st = m[sid] ?: return@map null
                    // a poke the ship refused or never answered ends the step at once
                    st.error?.takeIf { st.status.isBlank() }?.let { return@map "failed" to it }
                    st.status.takeIf { it.isNotBlank() }?.let {
                        it to (io.nisfeb.reins.reins.latestStatus(st.log)?.detail.orEmpty())
                    }
                }
            },
            harnessSha = { ship -> store.harnessShaOf(ship) },
        )
    }
    val fleetSteps by fleetUpdater.steps.collectAsState()
    val fleetRunning by fleetUpdater.running.collectAsState()
    var fleetPlanned by remember { mutableStateOf<io.nisfeb.reins.reins.FleetPlan?>(null) }
    val inventoryByShip by store.inventoryByShip.collectAsState()
    // a machine's harness notes: its checkout ahead of the code it runs, or
    // its release behind the newest known (a newer one found, else ours).
    // a watcher's probe version is not a harness release, so it is not compared
    fun harnessNotesFor(ship: String): List<String> = io.nisfeb.reins.reins.harnessNotes(
        inventoryByShip[ship],
        if (ship == ourPatp) deviceInfo?.selfHarness
        else deviceInfo?.devices?.firstOrNull { it.ship == ship }?.takeUnless { it.isWatcher }?.harnessVersion,
        appUpdate?.tag ?: CLIENT_VERSION,
    )
    val sessions by store.sessions.collectAsState()
    val dispatch by store.dispatch.collectAsState()
    val startInfo by store.startInfo.collectAsState()
    val summaries by store.summaries.collectAsState()
    val tasks by store.tasks.collectAsState()
    val taskHost by store.taskHost.collectAsState()
    val tasksError by store.tasksError.collectAsState()
    val sentTurns by store.sentTurns.collectAsState()
    val turnSends by store.turnSends.collectAsState()
    val queues by store.queues.collectAsState()

    // Shared images wait here until a session screen takes them.
    val shared by sharedImages.collectAsState()
    var heldShare by remember { mutableStateOf<List<PendingImage>>(emptyList()) }
    var shareNote by remember { mutableStateOf<String?>(null) }
    androidx.compose.runtime.LaunchedEffect(shared) {
        if (shared.isEmpty()) return@LaunchedEffect
        val raws = shared
        sharedImages.value = emptyList()
        val results = withContext(Dispatchers.Default) { raws.map { prepareImage(it) } }
        heldShare = heldShare + results.mapNotNull { it.getOrNull() }
        shareNote = results.firstNotNullOfOrNull { it.exceptionOrNull()?.message }
    }

    val backStack = remember { mutableStateListOf<Screen>(if (isDesktopWorkspace) Screen.Workspace else Screen.Devices) }
    val screen = backStack.last()
    // Desktop workspace: open sessions tile into resizable panes; persisted so
    // the layout survives a restart (debounced, so a divider drag writes once).
    var workspace by remember { mutableStateOf(WorkspaceState.fromJson(prefs.get(WORKSPACE_PREF))) }
    androidx.compose.runtime.LaunchedEffect(workspace) {
        kotlinx.coroutines.delay(500)
        prefs.put(WORKSPACE_PREF, workspace.toJson())
    }
    var paneOpen by remember { mutableStateOf(prefs.get(PANE_OPEN_PREF) != "false") }
    // Copy diagnostics: the app, ship, machines, layout, errors and action log, for a bug report
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    fun copyDiagnostics() {
        val info = deviceInfo
        val machines = buildList {
            add(io.nisfeb.reins.reins.DiagMachine(ourPatp, self = true, online = true,
                harness = if (inventoryByShip[ourPatp] != null) "up" else "unknown",
                version = info?.selfHarness, notes = harnessNotesFor(ourPatp)))
            devices.forEach { d ->
                add(io.nisfeb.reins.reins.DiagMachine(d.ship, self = false, online = d.online, harness = d.harness,
                    version = d.harnessVersion, notes = harnessNotesFor(d.ship)))
            }
        }
        val text = io.nisfeb.reins.reins.diagnosticsText(io.nisfeb.reins.reins.DiagnosticsInfo(
            now = System.currentTimeMillis(), version = CLIENT_VERSION, platform = platform,
            ship = ourPatp, shipProtocol = info?.protocol, machines = machines,
            workspace = workspace.takeIf { isDesktopWorkspace },
            errors = errorLog?.reports?.value.orEmpty(),
            actions = io.nisfeb.reins.reins.Actions.log.entries(),
        ))
        clipboard.setText(androidx.compose.ui.text.AnnotatedString(text))
        io.nisfeb.reins.reins.Actions.record("diagnostics.copied", "chars" to text.length)
    }
    // the side pane's width, dragged by its inner divider; persisted debounced so
    // a drag writes once (like the workspace), clamped to the pane's sane range
    var sidePaneWidth by remember {
        mutableStateOf(clampSidePaneWidth(prefs.get(SIDE_PANE_WIDTH_PREF)?.toFloatOrNull() ?: SIDE_PANE_WIDTH_DEFAULT))
    }
    androidx.compose.runtime.LaunchedEffect(sidePaneWidth) {
        kotlinx.coroutines.delay(500)
        prefs.put(SIDE_PANE_WIDTH_PREF, sidePaneWidth.toString())
    }
    // the pane whose composer takes focus on open (a freshly spawned session)
    var freshSid by remember { mutableStateOf<Sid?>(null) }
    // the desktop keyboard shortcuts, persisted as a prefs string; rebinds write at once
    var keymap by remember { mutableStateOf(Keymap.parse(prefs.get(KEYMAP_PREF))) }
    // which pane's composer a Ctrl+L focus request targets, bumped to re-fire
    // whether the desktop's "Go to anything" is open
    val goToOpen = remember { mutableStateOf(false) }
    var focusComposer by remember { mutableStateOf<Pair<Sid, Int>?>(null) }
    // desktop: the cursor follows the workspace's focus. Whatever moves it (a
    // pane or tab key, a click, opening a session) puts the cursor in that
    // pane's composer, not just a border on the pane.
    // A pane focused from inside (the user clicked into its composer or a
    // field) already has the cursor where they want it: leave it there.
    var focusedFromInside by remember { mutableStateOf<Sid?>(null) }
    if (isDesktopWorkspace) androidx.compose.runtime.LaunchedEffect(workspace.activeTab, workspace.focused) {
        val f = workspace.focused
        if (f != null && f == focusedFromInside) focusedFromInside = null
        else f?.let { focusComposer = it to ((focusComposer?.second ?: 0) + 1) }
    }

    fun push(s: Screen) {
        io.nisfeb.reins.reins.Actions.record("screen.open", "screen" to s::class.simpleName, "sid" to (s as? Screen.Session)?.sid)
        backStack.add(s)
    }
    fun pop(by: String = "back") {
        if (backStack.size <= 1) return
        val s = backStack.removeAt(backStack.size - 1)
        io.nisfeb.reins.reins.Actions.record("screen.close", "screen" to s::class.simpleName, "sid" to (s as? Screen.Session)?.sid, "by" to by)
    }
    fun popToHome() { while (backStack.size > 1) backStack.removeAt(backStack.size - 1) }
    // a press on a place: from home straight to it, whatever was open
    fun goTo(d: NavDest) {
        val from = backStack.last()
        popToHome()
        when (d) {
            // on the desktop the sessions page, and a second press the open sessions again
            NavDest.Sessions -> if (isDesktopWorkspace && from != Screen.Overview) push(Screen.Overview)
            NavDest.Board -> push(Screen.Tasks)
            NavDest.Schedules -> push(Screen.Schedules)
            NavDest.Machines -> push(Screen.Machines())
            NavDest.Settings -> push(Screen.Settings())
            NavDest.More -> push(Screen.More)
        }
    }
    // Open or spawn a session. Desktop tiles it into the workspace and drops any
    // overlay; the phone pushes it onto the back stack. One path so Restart,
    // /clear, handoff and the task/agent screens all land the same way.
    fun navigateToSession(sid: Sid, host: String, title: String, fresh: Boolean = false) {
        if (isDesktopWorkspace) {
            store.openExisting(sid, store.summaries.value.firstOrNull { it.sid == sid }?.events ?: 0)
            if (fresh) freshSid = sid
            workspace = workspace.openBy(sid, "navigate")
            while (backStack.size > 1) backStack.removeAt(backStack.size - 1)
        } else push(Screen.Session(sid, host, title, fresh = fresh))
    }
    // The session text size, stepped by Ctrl+=/-/0 or Android's volume keys, or set in Settings.
    val textSizes = LocalTextSizes.current ?: remember { TextSizes(prefs) }
    val textScale = textSizes.conversation
    fun stepText(dir: Int) = textSizes.stepConversation(dir)
    // which sessions' news this device has read
    val readMarks = remember {
        io.nisfeb.reins.reins.ReadMarks(prefs, share = store::markSeen, requestRefresh = store::refreshSessions)
    }
    // starred/bookmarked sessions (ship-synced on state-25, local fallback on older desks)
    val starredSessions = remember {
        io.nisfeb.reins.reins.StarredSessions(prefs, share = store::setStarred)
    }
    androidx.compose.runtime.LaunchedEffect(summaries) {
        readMarks.reconcile(summaries)
        starredSessions.reconcile(summaries)
    }
    androidx.compose.runtime.LaunchedEffect(textSteps) { textSteps.collect { stepText(it) } }
    val onSession = screen is Screen.Session
    androidx.compose.runtime.LaunchedEffect(onSession) { onSessionShowing(onSession) }
    // logging out leaves no session showing: the volume keys go back to volume
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { onSessionShowing(false) } }
    // Restart a finished session in the same place: Claude Code and the ACP
    // agents resume their conversation (its logged id, fetched if not held),
    // else a fresh start.
    val restartScope = androidx.compose.runtime.rememberCoroutineScope()
    fun restart(old: Sid, agentId: String, host: String, cwd: String, account: String?, project: String?,
                model: String?, mode: String?, rawOpts: String, general: Boolean = io.nisfeb.reins.reins.isGeneralOpts(rawOpts)) {
        restartScope.launch {
            val claude = agentId == "claude-code"
            val resume = store.resumeIdOf(old, agentId)
            val opts = if (claude) startOpts(account, project, model, resume, mode, general = general)
                else withResume(rawOpts.ifBlank { if (general) """{"general":true}""" else "{}" }, resume)
            val sid = store.startSession(host, agentId, cwd, opts)
            store.adoptQueue(old, sid)   // what was queued for the old one goes on here
            store.refreshSessions()
            navigateToSession(sid, host, "${project ?: if (general) "General" else agentId} @ ${shortShip(host)}", fresh = true)
        }
    }
    // Carry a long Claude session on in a fresh one: the host has the old one
    // write a handoff summary and end, and starts this one with it
    // (rolloverFrom, harness v0.2.62). Same machine, directory and settings.
    fun rollover(old: Sid, host: String, cwd: String, account: String?, project: String?, model: String?, mode: String?, general: Boolean = false) {
        restartScope.launch {
            val opts = io.nisfeb.reins.reins.rolloverOpts(startOpts(account, project, model, null, mode, general = general), old)
            val sid = store.startSession(host, "claude-code", cwd, opts)
            store.adoptQueue(old, sid)
            store.refreshSessions()
            navigateToSession(sid, host, "${project ?: if (general) "General" else "claude-code"} @ ${shortShip(host)}", fresh = true)
        }
    }
    // A session handoff: the dialog for the session it is asked on, and its progress.
    var handoffFor by remember { mutableStateOf<Screen.Session?>(null) }
    val handoffProgress by store.handoffProgress.collectAsState()
    androidx.compose.runtime.LaunchedEffect(handoffProgress) {
        val done = handoffProgress as? io.nisfeb.reins.reins.HandoffProgress.Done ?: return@LaunchedEffect
        handoffFor = null
        store.clearHandoff()
        pop("handoff"); navigateToSession(done.sid, done.host, "handed off @ ${shortShip(done.host)}", fresh = true)
    }
    handoffFor?.let { hs ->
        val sum = summaries.firstOrNull { it.sid == hs.sid }
        val info = resumeInfo(sum, startInfo[hs.sid])
        if (info != null) HandoffDialog(
            project = info.project, host = info.host, account = info.account, dispatch = dispatch,
            progress = handoffProgress,
            onGo = { toHost, toCwd, toAccount ->
                val st = sessions[hs.sid]
                store.handoff(io.nisfeb.reins.reins.HandoffRequest(
                    hs.sid, info.host, info.cwd, info.account, info.project, st?.model ?: info.model, st?.mode ?: info.mode,
                    toHost = toHost, toCwd = if (toHost == info.host) info.cwd else toCwd, toAccount = toAccount,
                    general = info.general,
                ))
            },
            onDismiss = { handoffFor = null; store.clearHandoff() },
            // each target's own Claude accounts, from its inventory's claude-code meta
            accountsOf = { ship -> claudeAccounts(inventoryByShip[if (ship == ourPatp) ourPatp else ship]) },
            labelOf = { h, a -> accountLabel(claudeLogins(inventoryByShip[h]), a) },
            onRestartSource = {
                handoffFor = null; store.clearHandoff()
                val st = sessions[hs.sid]
                restart(hs.sid, "claude-code", info.host, info.cwd, info.account, info.project,
                    st?.model ?: info.model, st?.mode ?: info.mode, sum?.opts ?: "", info.general)
            },
            general = info.general,
            stateOf = { ship ->
                io.nisfeb.reins.reins.machineStateOf(ship, ourPatp, deviceInfo?.selfState ?: io.nisfeb.reins.reins.MachineState.Active, devices)
            },
        )
        // the targets' inventories, for their accounts
        androidx.compose.runtime.LaunchedEffect(hs.sid) {
            io.nisfeb.reins.reins.handoffTargets(info?.project, dispatch, general = info?.general == true).forEach { (ship, _) ->
                store.refreshInventory(if (ship == ourPatp) null else ship)
            }
        }
    }
    // A session move: the dialog for the session it is asked on, or for every
    // session of a machine (from Machines), and its progress.
    var moveFor by remember { mutableStateOf<Screen.Session?>(null) }
    var moveAllFrom by remember { mutableStateOf<String?>(null) }
    val moveProgress by store.moveProgress.collectAsState()
    val moveRows by store.moveRows.collectAsState()
    val moveMachines = (listOf(ourPatp) + devices.map { it.ship }).distinct()
    // a paused or draining machine takes no move; one can still be moved off
    val moveInto = moveMachines.filter { m ->
        (if (m == ourPatp) deviceInfo?.selfState else devices.firstOrNull { it.ship == m }?.state)
            .let { it == null || it == io.nisfeb.reins.reins.MachineState.Active }
    }
    // asked from a drain checklist: the checklist stays up when the move is done
    var moveStays by remember { mutableStateOf(false) }
    val moveAble: (String) -> Boolean = { io.nisfeb.reins.reins.MOVE_FEATURE in io.nisfeb.reins.reins.harnessFeatures(inventoryByShip[it]) }
    val moveAccounts = dispatch?.accounts.orEmpty().map { it.account }
    androidx.compose.runtime.LaunchedEffect(moveProgress) {
        val done = moveProgress as? io.nisfeb.reins.reins.MoveProgress.Done ?: return@LaunchedEffect
        val old = moveFor ?: return@LaunchedEffect
        moveFor = null
        store.clearMove()
        store.adoptQueue(old.sid, done.sid)   // what was queued for it here goes on there
        if (moveStays) { moveStays = false; store.refreshSessions(); return@LaunchedEffect }
        pop("move"); navigateToSession(done.sid, done.host, "moved @ ${shortShip(done.host)}", fresh = true)
    }
    moveFor?.let { ms ->
        val sum = summaries.firstOrNull { it.sid == ms.sid }
        val info = resumeInfo(sum, startInfo[ms.sid])
        if (info != null) {
            val st = sessions[ms.sid]
            fun request(toHost: String, toAccount: String, fresh: Boolean = false) = io.nisfeb.reins.reins.MoveRequest(
                ms.sid, info.host, info.cwd, info.account, info.project, st?.model ?: info.model, st?.mode ?: info.mode,
                toHost = toHost, toAccount = toAccount, fresh = fresh)
            MoveDialog(
                project = info.project, account = info.account,
                targets = io.nisfeb.reins.reins.moveTargets(info.project, info.host, moveInto, dispatch, moveAble).filter { it.host in moveInto },
                progress = moveProgress,
                onGo = { toHost, toAccount -> store.move(request(toHost, toAccount)) },
                onConfirm = { store.confirmMove(it) },
                onDismiss = { moveFor = null; moveStays = false; store.clearMove() },
                accountsOf = { ship -> claudeAccounts(inventoryByShip[ship]) },
                knownAccounts = moveAccounts,
                labelOf = { h, a -> accountLabel(claudeLogins(inventoryByShip[h]), a) },
                // the transcript alone, to a machine or for a project a move cannot reach
                onHandoff = { moveFor = null; moveStays = false; store.clearMove(); handoffFor = ms },
                onFresh = { toHost, toAccount -> store.move(request(toHost, toAccount, fresh = true)) },
            )
        }
    }
    moveAllFrom?.let { from ->
        val movable = io.nisfeb.reins.reins.movableSessions(summaries, from)
        MoveAllDialog(
            host = from, titles = movable.map { it.displayTitle() },
            targets = io.nisfeb.reins.reins.moveTargets(null, from, moveInto, dispatch, moveAble).filter { it.host in moveInto },
            rows = moveRows,
            targetsFor = { project -> io.nisfeb.reins.reins.moveTargets(project, from, moveInto, dispatch, moveAble).filter { it.host in moveInto } },
            onGo = { toHost, toAccount ->
                store.moveAll(movable.mapNotNull { s ->
                    val info = resumeInfo(s, startInfo[s.sid]) ?: return@mapNotNull null
                    val st = sessions[s.sid]
                    io.nisfeb.reins.reins.MoveRequest(s.sid, info.host, info.cwd, info.account, info.project,
                        st?.model ?: info.model, st?.mode ?: info.mode, toHost = toHost, toAccount = toAccount, title = s.displayTitle())
                })
            },
            onConfirm = { store.confirmMove(it) },
            onDismiss = { moveAllFrom = null; store.clearMove(); store.refreshSessions() },
            accountsOf = { ship -> claudeAccounts(inventoryByShip[ship]) },
            knownAccounts = moveAccounts,
            labelOf = { h, a -> accountLabel(claudeLogins(inventoryByShip[h]), a) },
        )
    }
    // Android back walks the app's own stack; only home lets it leave the app.
    // Screens with steps of their own (New session's project pick) handle it first.
    // the system back, too, puts the keyboard away before the screen goes
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    PlatformBackHandler(enabled = afterBack(backStack) != null) {
        keyboard?.hide()
        focusManager.clearFocus(force = true)
        pop("system-back")
    }
    // a fresh session raises the keyboard once; popping back to it later does not
    androidx.compose.runtime.LaunchedEffect(screen) {
        val settled = screen.settled()
        if (settled != screen && backStack.lastOrNull() == screen) backStack[backStack.lastIndex] = settled
    }

    // Every machine's inventory as the device list comes and goes, at most
    // every 10 minutes each: the model pickers list what the harnesses offer.
    androidx.compose.runtime.LaunchedEffect(devices) { devices.forEach { store.refreshInventoryIfStale(it.ship, 10 * 60_000) } }
    // Always know our own local inventory for the "this machine" row, and keep
    // the cluster task feed live for the whole logged-in session.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        store.refreshInventory(null)
        store.connectTasks()
        store.connectForgotten()
        store.connectQueues()
    }
    // Device health, for its alerts, whatever screen is up (the Devices
    // tab polls faster while shown).
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) {
            store.refreshDevices()
            kotlinx.coroutines.delay(30_000)
        }
    }
    androidx.compose.runtime.LaunchedEffect(appResumed) {
        appResumed.collect {
            // a channel that went quiet while away is replaced first
            api.checkStale()
            readMarks.resetInFlight()
            starredSessions.onReconnect()
            store.reconnectNow()
        }
    }
    // A replaced channel: every dropped feed resubscribes now, not after its backoff.
    androidx.compose.runtime.LaunchedEffect(api) {
        api.reconnected.collect {
            readMarks.resetInFlight()
            starredSessions.onReconnect()
            store.reconnectNow()
        }
    }

    // The session list, and with it a feed on every live session so their
    // events can notify, kept fresh while logged in.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) {
            store.refreshSessions()
            kotlinx.coroutines.delay(30_000)
        }
    }
    fun titleOf(sid: Sid): String =
        store.summaries.value.firstOrNull { it.sid == sid }?.displayTitle()
            ?: store.startInfo.value[sid]?.let { it.project ?: if (it.general) "General @ ${shortShip(it.host)}" else "session @ ${shortShip(it.host)}" }
            ?: "reins session"
    fun hostOf(sid: Sid): String =
        store.summaries.value.firstOrNull { it.sid == sid }?.host
            ?: store.startInfo.value[sid]?.host
            ?: sid.controller
    // Hands-free (VoiceLoop.kt): the conversation runs here, above the
    // screens, so it goes on with the screen off; the headset's button
    // goes to it from any screen.
    val voice = LocalVoiceSettings.current
    val speech = LocalSpeech.current?.takeIf { it.available }
    val dictation = LocalDictation.current?.takeIf { it.available }
    val voiceScope = androidx.compose.runtime.rememberCoroutineScope()
    // asleep (screen off, Do Not Disturb on): hands-free says nothing unasked
    val quietNow = rememberQuietNow()
    val glasses = LocalGlassesCamera.current
    val voiceLoop = remember(speech, dictation) {
        if (voice == null || speech == null || dictation == null) return@remember null
        VoiceLoop(object : VoiceDesk {
            override val sessions get() = store.sessions
            override val summaries get() = store.summaries
            override fun open(sid: Sid) {
                store.openExisting(sid, store.summaries.value.firstOrNull { it.sid == sid }?.events ?: 0)
                if (isDesktopWorkspace) { popToHome(); workspace = workspace.openBy(sid, "voice"); return }
                if ((backStack.last() as? Screen.Session)?.sid == sid) return
                // one session in place of another, so Back still leads to the list
                if (backStack.last() is Screen.Session) pop("voice")
                push(Screen.Session(sid, hostOf(sid), titleOf(sid)))
            }
            override fun list() { while (backStack.size > 1) pop("voice") }
            override fun send(sid: Sid, text: String, images: List<PendingImage>) = store.sendTurn(sid, hostOf(sid), text, images)
            override fun answer(sid: Sid, reqId: String, allow: Boolean) = store.answerPermission(sid, reqId, hostOf(sid), allow)
            override fun title(sid: Sid) = titleOf(sid)
            override fun cwd(sid: Sid) = store.summaries.value.firstOrNull { it.sid == sid }?.cwd.orEmpty()
            override fun markRead(sid: Sid, events: Long) {
                readMarks.see(sid, store.summaries.value.firstOrNull { it.sid == sid }, events)
            }
            override fun draft(sid: Sid) = store.draftOf(sid)
            override fun clearDraft(sid: Sid) = store.setDraft(sid, "")
        }, speech, dictation, voice, voiceScope, night = quietNow, glasses = glasses)
    }
    val handsFreeOn = voiceLoop != null && voice?.handsFree == true
    androidx.compose.runtime.LaunchedEffect(voiceLoop, handsFreeOn) { voiceLoop?.enabled = handsFreeOn }
    androidx.compose.runtime.DisposableEffect(voiceLoop) { onDispose { voiceLoop?.enabled = false } }
    val voiceTaps = rememberHeadsetTaps(handsFreeOn)
    androidx.compose.runtime.LaunchedEffect(voiceTaps, voiceLoop) {
        val loop = voiceLoop ?: return@LaunchedEffect
        voiceTaps?.collect { HeadsetLog.add("hands-free: tap"); loop.tap() }
    }
    androidx.compose.runtime.LaunchedEffect(handsFreeOn) { onHandsFree(handsFreeOn) }
    // no channel is replaced while the app is away; on return a stale one is.
    // Hands-free keeps the app awake behind a dark screen, so it counts as here.
    androidx.compose.runtime.LaunchedEffect(api, handsFreeOn) { inForeground.collect { api.setForeground(it || handsFreeOn) } }
    var notifyPrefs by remember { mutableStateOf(NotifyPrefs.load(prefs)) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        store.notices.collect { n ->
            val log = n.sid?.let { store.sessions.value[it]?.log }.orEmpty()
            notifier(noticeContent(n, n.sid?.let(::titleOf) ?: "reins", lastOutputLine(log), n.sid?.let(::hostOf), ourPatp))
        }
    }
    // a request answered or cleared here takes its notification with it
    androidx.compose.runtime.LaunchedEffect(Unit) {
        var before = emptyMap<Sid, String?>()
        store.sessions.collect { m ->
            val after = m.mapValues { it.value.pendingPermission?.reqId }
            settledPermissions(before, after).forEach { (sid, req) -> onPermissionSettled(sid, req) }
            before = after
        }
    }
    androidx.compose.runtime.LaunchedEffect(notifyPrefs) { store.notifyPrefs = notifyPrefs }
    // Only the session on screen while the window has focus stays quiet.
    val windowFocused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
    androidx.compose.runtime.LaunchedEffect(screen, windowFocused, workspace) {
        store.focused.value = when {
            !windowFocused -> null
            screen is Screen.Session -> screen.sid
            screen is Screen.Workspace -> workspace.focused
            else -> null
        }
    }
    // A session forgotten closes any pane showing it. Only that: a session
    // missing from the lists is not gone (they are empty at start and after
    // a reconnect), and closing on that lost panes in tabs not on screen.
    androidx.compose.runtime.LaunchedEffect(store) {
        store.forgotten.collect { sids -> workspace = workspace.closeForgotten(sids) }
    }
    val running = runningCount(summaries, sessions.mapValues { it.value.status })
    androidx.compose.runtime.LaunchedEffect(running) { onRunningChanged(running) }
    val wanted by openRequest.collectAsState()
    androidx.compose.runtime.LaunchedEffect(wanted) {
        val sid = wanted ?: return@LaunchedEffect
        openRequest.value = null
        store.openExisting(sid, store.summaries.value.firstOrNull { it.sid == sid }?.events ?: 0)
        if (isDesktopWorkspace) {
            popToHome()
            workspace = workspace.openBy(sid, "open-request")
        } else {
            if ((backStack.last() as? Screen.Session)?.sid == sid) return@LaunchedEffect
            push(Screen.Session(sid, hostOf(sid), titleOf(sid)))
        }
    }
    // The settings' section, kept across opens on the desktop.
    var settingsSection by remember { mutableStateOf(SettingsSection.Theme) }

    // Each settings section's render, with the exact wiring (and refresh effects)
    // the standalone Screen.X branches use. Factored here so both the standalone
    // branch and the Settings content lambda call one source of truth; [embedded]
    // drops each screen's own Scaffold/top bar when it sits inside the Settings nav.
    @Composable
    fun MachinesContent() {
        // each machine's inventory, for its Claude cost caps
        androidx.compose.runtime.LaunchedEffect(devices) { devices.forEach { store.refreshInventoryIfStale(it.ship) } }
        // health history on opening, then at most every 5 minutes while open
        androidx.compose.runtime.LaunchedEffect(Unit) {
            while (true) { store.refreshHistoryIfStale(); kotlinx.coroutines.delay(60_000) }
        }
        // free up space: a scan session on the machine, then a clean of what was chosen
        var reclaimShip by remember { mutableStateOf<String?>(null) }
        var reclaimScan by remember { mutableStateOf<Sid?>(null) }
        var reclaimClean by remember { mutableStateOf<Sid?>(null) }
        reclaimShip?.let { ship ->
            ReclaimDialog(
                ship = ship,
                scan = io.nisfeb.reins.reins.reclaimView(reclaimScan?.let { sessions[it] }),
                clean = reclaimClean?.let { io.nisfeb.reins.reins.reclaimView(sessions[it]) },
                onClean = { ids ->
                    reclaimClean = store.startSession(ship, io.nisfeb.reins.reins.RECLAIM_AGENT, "", io.nisfeb.reins.reins.reclaimCleanOpts(ids))
                },
                onDismiss = { reclaimShip = null; reclaimScan = null; reclaimClean = null },
            )
        }
        // the drain checklist of a draining machine: a scan session there, then what is left
        var drainShip by remember { mutableStateOf<String?>(null) }
        var drainScan by remember { mutableStateOf<Sid?>(null) }
        val selfState = deviceInfo?.selfState ?: io.nisfeb.reins.reins.MachineState.Active
        val startDrainScan = { ship: String ->
            drainScan = store.startSession(ship, io.nisfeb.reins.reins.DRAIN_AGENT, "", io.nisfeb.reins.reins.DRAIN_SCAN_OPTS)
        }
        // retired (or gone from the list): the checklist closes with it, and stays closed if the machine is added again
        androidx.compose.runtime.LaunchedEffect(drainShip, devices) {
            if (drainShip != null && devices.none { it.ship == drainShip }) { drainShip = null; drainScan = null }
        }
        devices.firstOrNull { it.ship == drainShip }?.let { device ->
            val ship = device.ship
            val view = drainScan?.let { io.nisfeb.reins.reins.drainView(sessions[it]) }
            // the sessions and tasks move under the checklist: keep them fresh while it is open
            androidx.compose.runtime.LaunchedEffect(ship) {
                while (true) { store.refreshSessions(); store.refreshTasks(); kotlinx.coroutines.delay(5_000) }
            }
            // the scan's own session has ended: the list should stop counting it
            androidx.compose.runtime.LaunchedEffect(view?.loading) { if (view?.loading == false) store.refreshSessions() }
            DrainDialog(
                device = device,
                scan = view,
                scanBlocker = io.nisfeb.reins.reins.drainScanBlocker(device, inventoryByShip[ship]),
                sessions = io.nisfeb.reins.reins.liveSessionsOn(ship, summaries, sessions.mapValues { it.value.status }),
                tasks = io.nisfeb.reins.reins.openTasksOn(ship, tasks.values),
                reassignTargets = { t -> io.nisfeb.reins.reins.reassignTargets(t, ourPatp, selfState, devices) },
                onRescan = if (io.nisfeb.reins.reins.canDrainScan(inventoryByShip[ship])) { { startDrainScan(ship) } } else null,
                onEndSession = { s -> store.endSession(s.sid, s.host); store.refreshSessions() },
                onReassign = { t, to -> store.reassignTask(t, to) },
                onRetire = { store.forgetDevice(ship, force = false) },
                onForceRetire = { store.forgetDevice(ship, force = true) },
                onDismiss = { drainShip = null; drainScan = null },
                // a Claude session goes to another machine with its work, where both harnesses can
                onMoveSession = if (io.nisfeb.reins.reins.canMove(ship, moveInto + ship, moveAble)) {
                    { s -> store.clearMove(); moveStays = true; moveFor = Screen.Session(s.sid, s.host, s.displayTitle()) }
                } else null,
            )
        }
        DevicesScreen(
            ourPatp = ourPatp,
            owners = OwnersUi(
                selfOwners = deviceInfo?.selfOwners,
                onSetOwner = { host, who, on -> store.setOwner(host, who, on) },
                onAcceptCopy = { store.acceptCopyFrom(it) },
                onCopyTo = { store.copyTo(it) },
            ),
            watchdog = watchdog,
            onMuteWatchdog = { ship, check, mins -> store.muteWatchdog(ship, check, mins) },
            onUnmuteWatchdog = { ship, check -> store.unmuteWatchdog(ship, check) },
            devices = devices,
            localAgents = inventoryByShip[ourPatp],
            selfState = selfState,
            // an older desk keeps no machine states and would refuse the pokes: nothing is offered
            onMachineAction = if (deviceInfo?.hasStates != true) null else { ship, action ->
                when (action) {
                    io.nisfeb.reins.reins.MachineAction.Pause -> store.setDeviceState(ship, io.nisfeb.reins.reins.MachineState.Paused)
                    io.nisfeb.reins.reins.MachineAction.Resume -> store.setDeviceState(ship, io.nisfeb.reins.reins.MachineState.Active)
                    io.nisfeb.reins.reins.MachineAction.Drain -> store.setDeviceState(ship, io.nisfeb.reins.reins.MachineState.Draining)
                    io.nisfeb.reins.reins.MachineAction.Checklist -> {
                        drainScan = null
                        // scanned as it opens, where the machine is up and its harness can
                        val d = devices.firstOrNull { it.ship == ship }
                        if (d != null && io.nisfeb.reins.reins.drainScanBlocker(d, inventoryByShip[ship]) == null) startDrainScan(ship)
                        drainShip = ship
                    }
                }
            },
            freeSpaceOf = { ship ->
                if (!io.nisfeb.reins.reins.canReclaim(inventoryByShip[ship])) null
                else {
                    {
                        reclaimClean = null
                        reclaimScan = store.startSession(ship, io.nisfeb.reins.reins.RECLAIM_AGENT, "", io.nisfeb.reins.reins.RECLAIM_SCAN_OPTS)
                        reclaimShip = ship
                    }
                }
            },
            // where this machine and another can move a session, and a Claude session runs here
            moveAllOf = { ship ->
                if (!io.nisfeb.reins.reins.canMove(ship, moveInto, moveAble) || io.nisfeb.reins.reins.movableSessions(summaries, ship).isEmpty()) null
                else { { store.clearMove(); moveAllFrom = ship } }
            },
            capsOf = { ship -> io.nisfeb.reins.reins.capsLine(io.nisfeb.reins.reins.claudeCaps(inventoryByShip[ship])) },
            harnessNotesOf = { ship -> harnessNotesFor(ship) },
            // P2: threshold crossings per machine, derived from its latest health, sample and usage.
            alertsOf = { ship ->
                val health = if (ship == ourPatp) selfHealth else devices.firstOrNull { it.ship == ship }?.health
                io.nisfeb.reins.reins.machineAlerts(
                    health, history[ship]?.lastOrNull(), io.nisfeb.reins.reins.usageLimited(usage[ship]),
                )
            },
            selfHealth = selfHealth,
            selfHarness = deviceInfo?.selfHarness,
            history = history,
            versionLine = "client $CLIENT_VERSION · protocol $CLIENT_PROTOCOL · ship protocol ${deviceInfo?.protocol ?: "?"}",
            versionWarnings = deviceInfo?.let { versionWarnings(ourPatp, it) }.orEmpty(),
            onRefresh = { store.refreshDevices() },
            onAddDevice = { store.addDevice(it) },
            onSelectDevice = { push(Screen.Agents(it)) },
            banner = problem,
            appUpdate = appUpdate,
        )
    }
    @Composable
    fun FleetUpdateContent(embedded: Boolean) {
        androidx.compose.runtime.LaunchedEffect(Unit) { store.refreshDevices(); store.refreshSessions() }
        // the plan as it stands now, for a fresh run; the screen shows the last
        // run's plan beside its steps until another starts
        val current = io.nisfeb.reins.reins.fleetPlan(
            ourPatp, deviceInfo ?: io.nisfeb.reins.reins.DeviceInfo(devices), summaries, sessions.mapValues { it.value.status },
            sessions.mapValues { io.nisfeb.reins.reins.turnState(it.value.log) },
            newest = appUpdate?.tag ?: CLIENT_VERSION,
        )
        FleetUpdateScreen(
            plan = fleetPlanned ?: current,
            steps = fleetSteps,
            running = fleetRunning,
            // each run, a first or another after one ended, starts from the fleet as it is now
            onStart = {
                if (fleetUpdater.begin(scope, current)) fleetPlanned = current
            },
            onBack = { pop() },
            embedded = embedded,
        )
    }
    @Composable
    fun BackupsContent(embedded: Boolean) {
        // each look (and a prune) is a short session with the backups agent here
        var backupsSid by remember { mutableStateOf<Sid?>(null) }
        fun backups(action: String) {
            backupsSid = store.startSession(ourPatp, BACKUPS_AGENT, "", "{\"action\":\"$action\"}")
        }
        androidx.compose.runtime.LaunchedEffect(Unit) { backups("list") }
        BackupsScreen(
            view = backupsView(backupsSid?.let { sessions[it] }),
            onRefresh = { backups("list") },
            onPrune = { backups("prune") },
            onBack = { pop() },
            embedded = embedded,
        )
    }
    @Composable
    fun ReportsContent(embedded: Boolean) {
        val log = errorLog
        if (log != null) {
            val reports by log.reports.collectAsState()
            androidx.compose.runtime.LaunchedEffect(Unit) {
                store.refreshDispatch()
                store.refreshInventory(null)
                devices.forEach { store.refreshInventory(it.ship) }
            }
            ReportsScreen(
                reports = reports,
                onSend = { rs ->
                    val (who, cwd) = reportAssignee(dispatch, listOf(ourPatp) + devices.map { it.ship }, inventoryByShip, ourPatp)
                    store.addTask(REPORTS_PROJECT, reportsTaskItem(rs), who, cwd)
                },
                onClear = { log.clear() },
                onCopyDiagnostics = ::copyDiagnostics,
                onBack = { pop() },
                embedded = embedded,
            )
        }
    }
    /** One entry per Claude account: its account-global limits once, each machine's login state. */
    fun accountEntries(): List<io.nisfeb.reins.reins.AccountEntry> {
        // every machine the client knows: our own plus the reported devices.
        val hosts = (listOf(ourPatp) + devices.map { it.ship }).distinct()
        return io.nisfeb.reins.reins.accountEntries(
            hosts = hosts,
            accountsOf = { claudeAccounts(inventoryByShip[it]).orEmpty() },
            usage = usage,
            // out when a session on it last failed logged-out, or when the
            // machine checked its logins and this one isn't among them
            loggedOutOn = { h, a ->
                io.nisfeb.reins.reins.accountLoggedOut(a, h, summaries, sessions) ||
                    claudeLogins(inventoryByShip[h])?.let { a !in it } == true
            },
            // grouped by the real login where the machine reports it, so an id
            // mapped to different logins on two machines can't mix their limits
            loginOf = { h, a -> claudeLogins(inventoryByShip[h])?.get(a)?.ifBlank { null } },
        ) + listOfNotNull(io.nisfeb.reins.reins.antigravityEntry(hosts, { h ->
            // a machine runs Antigravity when its inventory lists the agent
            inventoryByShip[h]?.firstOrNull { it.id == "antigravity" }?.meta
        }))
    }
    // answering from the list: what each session wants, and what its buttons do
    fun askOf(s: SessionSummary): RowAsk? =
        rowAsk(s, sessions[s.sid], readMarks.unread(s), "ship" in io.nisfeb.reins.reins.harnessFeatures(inventoryByShip[s.host]))
    val askActions = AskActions(
        answer = { s, reqId, allow -> store.answerPermission(s.sid, reqId, s.host, allow) },
        send = { s, text -> readMarks.see(s); store.sendTurn(s.sid, s.host, text) },
        reply = { s ->
            readMarks.see(s)
            store.openExisting(s.sid, s.events)
            navigateToSession(s.sid, s.host, s.sessionSummaryTitle())
            focusComposer = s.sid to ((focusComposer?.second ?: 0) + 1)
        },
    )
    fun openFromList(s: SessionSummary) {
        readMarks.see(s)
        store.openExisting(s.sid, s.events)
        navigateToSession(s.sid, s.host, s.displayTitle())
    }
    // the desktop's sessions page, beside the sidebar's list
    @Composable
    fun OverviewContent(live: List<SessionSummary>) {
        androidx.compose.runtime.LaunchedEffect(Unit) { store.refreshUsage() }
        SessionsOverview(
            sessions = live,
            statusOf = { s ->
                val log = sessions[s.sid]?.recent()
                io.nisfeb.reins.reins.rowStatus(s, sessions[s.sid]?.pendingPermission != null, log?.let { activityLabel(it) },
                    log?.let { lastOutputLines(it) }, readMarks.unread(s))
            },
            ask = ::askOf, askActions = askActions,
            onOpen = ::openFromList,
            accounts = accountEntries(),
            onAccounts = { push(Screen.Machines(accounts = true)) },
            onGoToAnything = { goToOpen.value = true },
            banner = if (heldShare.isNotEmpty()) "Pick a session for this image" else shareNote,
        )
    }
    // the phone's home
    @Composable
    fun SessionsContent() {
        SessionsPage(
            onNewSession = { push(Screen.NewSession()) },
            banner = if (heldShare.isNotEmpty()) "Pick a session for this image" else shareNote ?: problem,
        ) { header ->
            SessionsList(
                header = header,
                menuExtra = { close ->
                    androidx.compose.material3.DropdownMenuItem({ Text("Refresh") }, { close(); store.refreshDevices(); store.refreshSessions() })
                },
                ask = ::askOf, askActions = askActions,
                // what this client saw live is newer than the ship's list
                sessions = io.nisfeb.reins.reins.withLiveTurns(summaries, sessions),
                onOpen = ::openFromList,
                onClear = { store.forget(it.sid, it.host) },
                onClearFinished = { store.forgetFinished() },
                onRestart = { sum ->
                    val i = sum.toStartInfo()
                    restart(sum.sid, sum.agentId, sum.host, sum.cwd, i.account, i.project, i.model, i.mode, sum.opts)
                },
                onEndSession = { store.endSession(it.sid, it.host) },
                onEndIdle = { targets -> store.endSessions(targets.map { it.sid to it.host }) },
                preview = { sid -> sessions[sid]?.recent()?.let { lastOutputLines(it) } },
                activity = { sid -> sessions[sid]?.recent()?.let { activityLabel(it) } },
                waiting = { sid -> sessions[sid]?.pendingPermission != null },
                unread = readMarks::unread,
                starred = starredSessions::isStarred,
                onToggleStar = { starredSessions.toggle(it.sid, it) },
            )
        }
    }
    @Composable
    fun ThemeContent(embedded: Boolean) {
        val mode by themePreference.mode.collectAsState()
        val themes by uiPrefs.themes.collectAsState()
        val accent by uiPrefs.accent.collectAsState()
        val profileColor by uiPrefs.profileColor.collectAsState()
        ThemeScreen(
            mode = mode,
            onMode = { themePreference.setMode(it) },
            design = designPrefs.design.collectAsState().value,
            onDesign = { designPrefs.set(it) },
            themes = themes,
            onThemes = { t -> scope.launch { runCatching { settingsSync.setThemes(t) } } },
            accent = accent,
            onAccent = { a -> scope.launch { runCatching { settingsSync.setAccent(a) } } },
            multiShip = multiShip,
            profileAccentPreview = profileColor?.let(::parseHexColor),
            onBack = { pop() },
            themesKnown = settingsSync.themesKnown.collectAsState().value,
            accentKnown = settingsSync.accentKnown.collectAsState().value,
            embedded = embedded,
        )
    }
    @Composable
    fun KeyboardContent(embedded: Boolean) {
        KeymapSettingsScreen(
            keymap = keymap,
            onChange = { keymap = it; prefs.put(KEYMAP_PREF, it.serialize()) },
            onBack = { pop() },
            embedded = embedded,
        )
    }
    @Composable
    fun AboutContent(embedded: Boolean) {
        AboutScreen(
            platform = platform,
            ourPatp = ourPatp,
            shipProtocol = deviceInfo?.protocol,
            selfHarness = deviceInfo?.selfHarness,
            onBack = { pop() },
            embedded = embedded,
        )
    }
    // A session's changes: each look (the list, a commit, the working tree) is
    // a short session of the host's changes agent in the session's cwd. Its
    // result is kept here and its session forgotten once it ends, so none of
    // them linger on the ship (the store already hides them from every list).
    @Composable
    fun ChangesContent(s: Screen.Changes) {
        val sum = summaries.firstOrNull { it.sid == s.sid }
        val cwd = sum?.cwd?.ifBlank { null } ?: startInfo[s.sid]?.cwd.orEmpty()
        var listSid by remember(s.sid) { mutableStateOf<Sid?>(null) }
        var diffSid by remember(s.sid) { mutableStateOf<Sid?>(null) }
        var selected by remember(s.sid) { mutableStateOf<String?>(null) }
        var list by remember(s.sid) { mutableStateOf<io.nisfeb.reins.reins.Look<io.nisfeb.reins.reins.ChangesList>>(io.nisfeb.reins.reins.Look.Loading) }
        var diff by remember(s.sid) { mutableStateOf<io.nisfeb.reins.reins.Look<io.nisfeb.reins.reins.DiffText>?>(null) }
        fun look(opts: String): Sid = store.startSession(s.host, io.nisfeb.reins.reins.CHANGES_AGENT, cwd, opts)
        fun drop(sid: Sid?) { sid?.let { store.forget(it, s.host) } }
        fun loadDiff(which: String) {
            drop(diffSid)
            diff = io.nisfeb.reins.reins.Look.Loading
            diffSid = look(if (which == WORKTREE) io.nisfeb.reins.reins.changesOpts("worktree")
                           else io.nisfeb.reins.reins.changesOpts("show", sha = which))
        }
        fun refresh() {
            drop(listSid)
            list = io.nisfeb.reins.reins.Look.Loading
            listSid = look(io.nisfeb.reins.reins.changesOpts("list", of = s.sid, count = sum?.git?.commits ?: 0))
            selected?.let(::loadDiff)
        }
        androidx.compose.runtime.LaunchedEffect(s.sid) { refresh() }
        val listState = listSid?.let { sessions[it] }
        androidx.compose.runtime.LaunchedEffect(listState) {
            val l = io.nisfeb.reins.reins.changesListOf(listState)
            if (listSid != null && l !is io.nisfeb.reins.reins.Look.Loading) { list = l; drop(listSid); listSid = null }
        }
        val diffState = diffSid?.let { sessions[it] }
        androidx.compose.runtime.LaunchedEffect(diffState) {
            val d = io.nisfeb.reins.reins.diffOf(diffState)
            if (diffSid != null && d !is io.nisfeb.reins.reins.Look.Loading) { diff = d; drop(diffSid); diffSid = null }
        }
        ChangesScreen(
            title = s.title,
            list = list,
            selected = selected,
            diff = diff,
            onSelect = { which -> selected = which; if (which == null) diff = null else loadDiff(which) },
            onRefresh = ::refresh,
            onBack = { pop() },
            now = System.currentTimeMillis() / 1000,
        )
    }
    @Composable
    fun SchedulesContent(embedded: Boolean) {
        val schedules by store.schedules.collectAsState()
        val connections by store.connections.collectAsState()
        // the form's pickers: projects, their machines, accounts (as New session's)
        androidx.compose.runtime.LaunchedEffect(Unit) { store.refreshSchedules(); store.refreshDispatch(); store.refreshConnections() }
        SchedulesScreen(
            schedules = schedules,
            dispatch = dispatch,
            onSave = { d -> store.scheduleDo(d.toSave(), "saving the schedule") },
            onToggle = { s, on -> store.scheduleDo(io.nisfeb.reins.reins.scheduleToggle(s.id, on), "turning the schedule ${if (on) "on" else "off"}") },
            onRunNow = { s -> store.scheduleDo(io.nisfeb.reins.reins.scheduleRunNow(s.id), "running the schedule"); store.refreshSessions() },
            onRemove = { s -> store.scheduleDo(io.nisfeb.reins.reins.scheduleRemove(s.id), "deleting the schedule") },
            onBack = { pop() },
            now = System.currentTimeMillis() / 1000,
            embedded = embedded,
            onQuiet = { s, on -> store.scheduleDo(io.nisfeb.reins.reins.scheduleQuiet(s.id, on), if (on) "making the schedule quiet" else "making the schedule report every run") },
            onOpenRun = { s, r ->
                store.openExisting(r.sid)
                navigateToSession(r.sid, s.target.host, summaries.firstOrNull { it.sid == r.sid }?.displayTitle() ?: s.name.ifBlank { "scheduled run" })
            },
            connections = connections.orEmpty(),
            hookBase = session.baseUrl?.toString(),
            onRotateHook = { s -> store.scheduleDo(io.nisfeb.reins.reins.scheduleRotateHook(s.id), "making a new webhook URL") },
        )
    }
    @Composable
    fun ConnectionsContent(embedded: Boolean) {
        val connections by store.connections.collectAsState()
        androidx.compose.runtime.LaunchedEffect(Unit) { store.refreshConnections(); store.refreshDispatch(); store.refreshDevices() }
        ConnectionsScreen(
            connections = connections,
            machines = (listOf(ourPatp) + devices.map { it.ship }).distinct().filter { deviceInfo.ownerReasonFor(ourPatp, it) == null },
            lockedReason = if ((listOf(ourPatp) + devices.map { it.ship }).distinct().none { deviceInfo.ownerReasonFor(ourPatp, it) == null })
                io.nisfeb.reins.reins.OWNER_ONLY_REASON else null,
            projects = dispatch?.projects.orEmpty().map { it.name },
            actions = ConnectionActions(
                // the label never names the password
                put = { d -> store.connectionDo(d.toPut(), if (d.id == null) "adding ${d.name.trim()}" else "saving the new password") },
                putGmail = { d, token -> store.connectionDo(d.toPut(token), if (d.id == null) "adding ${d.name.trim()}" else "saving the new sign-in") },
                grant = { c, p, sc -> store.connectionDo(io.nisfeb.reins.reins.connectionGrant(c.id, p, sc), "changing who may use ${c.name}") },
                confirm = { c, sc -> store.connectionDo(io.nisfeb.reins.reins.connectionConfirm(c.id, sc), "changing what ${c.name} asks first") },
                allow = { c, l -> store.connectionDo(io.nisfeb.reins.reins.connectionAllow(c.id, l), "saving who ${c.name} may send to") },
                rename = { c, n -> store.connectionDo(io.nisfeb.reins.reins.connectionRename(c.id, n), "renaming ${c.name}") },
                check = { c -> store.connectionDo(io.nisfeb.reins.reins.connectionCheck(c.id), "checking ${c.name}") },
                remove = { c -> store.connectionDo(io.nisfeb.reins.reins.connectionRemove(c.id), "removing ${c.name}") },
                // the label never names the value
                putSecret = { d -> store.connectionDo(d.toPut(), if (d.id == null) "adding ${d.name.trim()}" else "saving the new value") },
                log = { c -> store.connectionLog(c.id) },
            ),
            onBack = { pop() },
            embedded = embedded,
            signIn = remember { io.nisfeb.reins.reins.googleSignIn() },
        )
    }
    @Composable
    fun AccountsContent(embedded: Boolean) {
        androidx.compose.runtime.LaunchedEffect(Unit) { store.refreshUsage(); store.refreshSessions(); store.refreshLogins() }
        AccountsScreen(
            accounts = accountEntries(),
            nowSec = System.currentTimeMillis() / 1000,
            embedded = embedded,
            onLogin = { host, account, token -> store.login(host, account, token) },
            onBack = { pop() },
            ownerReasonOf = { host -> deviceInfo.ownerReasonFor(ourPatp, host) },
        )
    }

    // every account shown by its machine's login (email), not its config id
    val accountLabelOf: (String, String) -> String = { h, a -> accountLabel(claudeLogins(inventoryByShip[h]), a) }
    // every clicked link in the app: web links out to the browser, lattice
    // pages to lattice's desktop app or to the web app on this ship
    val platformUri = androidx.compose.ui.platform.LocalUriHandler.current
    val linkHandler = remember(session, platformUri) {
        ReinsUriHandler(
            ourShip = { session.shipName ?: ourPatp },
            base = { session.baseUrl?.toString() },
            latticeApp = { latticeAppHandlesUrb() },
            open = { openOutside(it, platformUri) },
        )
    }
    androidx.compose.runtime.CompositionLocalProvider(
        LocalAccountLabel provides accountLabelOf,
        LocalVoiceLoop provides voiceLoop.takeIf { handsFreeOn },
        androidx.compose.ui.platform.LocalUriHandler provides linkHandler,
    ) {
    // the list with the turns seen live: the sidebar, panes and tabs all read it
    val liveSummaries = remember(summaries, sessions) { io.nisfeb.reins.reins.withLiveTurns(summaries, sessions) }
    @Composable
    fun ScreenContent(s: Screen) = when (s) {
        is Screen.Workspace -> Unit   // the shell's own
        is Screen.Overview, is Screen.Devices -> if (isDesktopWorkspace) OverviewContent(liveSummaries) else SessionsContent()
        is Screen.Machines -> {
            var accounts by remember(s) { mutableStateOf(s.accounts) }
            MachinesPage(accounts, { accounts = it }, onBack = { pop() }) {
                if (accounts) AccountsContent(embedded = true) else MachinesContent()
            }
        }
        is Screen.More -> MorePage(
            onSettings = { push(Screen.Settings()) },
            onAccounts = { popToHome(); push(Screen.Machines(accounts = true)) },
            onNotifications = { push(Screen.Settings(SettingsSection.Notifications)) },
            onReports = errorLog?.let { { push(Screen.Settings(SettingsSection.Reports)) } },
            ship = ourPatp, connection = { pipFor(null, null) },
        )
        is Screen.Settings -> {
            val sections = SettingsSection.entries.filter {
                when (it) {
                    SettingsSection.Keyboard -> isDesktopWorkspace   // shortcuts are desktop-only
                    SettingsSection.Voice -> LocalVoiceSettings.current != null
                    SettingsSection.Reports -> errorLog != null
                    // where this machine's harness offers the backups agent
                    SettingsSection.Backups -> inventoryByShip[ourPatp].orEmpty().any { a -> a.id == BACKUPS_AGENT }
                    else -> true
                }
            }
            androidx.compose.runtime.LaunchedEffect(s) { s.section?.let { settingsSection = it } }
            val mode by themePreference.mode.collectAsState()
            SettingsScreen(
                sections = sections,
                // a page that stops applying (the backups agent gone) falls back to the first
                selected = if (isDesktopWorkspace) settingsSection.takeIf { it in sections } ?: SettingsSection.Theme else s.section,
                onSelect = { if (isDesktopWorkspace) settingsSection = it else push(Screen.Settings(it)) },
                onLogout = onLogout,
                onBack = { pop() },
                value = { section ->
                    when (section) {
                        SettingsSection.Theme -> mode.name
                        SettingsSection.Text -> "${(textScale * 100).toInt()}%"
                        SettingsSection.Notifications -> notifyLabel(notifyPrefs)
                        SettingsSection.Reports -> errorLog?.reports?.value?.size?.let { if (it == 0) "None" else "$it" }
                        SettingsSection.About -> CLIENT_VERSION
                        else -> null
                    }
                },
            ) { section ->
                when (section) {
                    SettingsSection.Theme -> ThemeContent(embedded = true)
                    SettingsSection.Text -> TextSizeSettings(textSizes)
                    SettingsSection.Keyboard -> KeyboardContent(embedded = true)
                    SettingsSection.Voice -> LocalVoiceSettings.current?.let {
                        VoiceSettingsContent(it, LocalDictation.current, LocalSpeech.current)
                    }
                    SettingsSection.Notifications -> NotifySettingsContent(notifyPrefs) { notifyPrefs = it; it.save(prefs) }
                    SettingsSection.Connections -> ConnectionsContent(embedded = true)
                    SettingsSection.Reports -> ReportsContent(embedded = true)
                    SettingsSection.Backups -> BackupsContent(embedded = true)
                    SettingsSection.About -> AboutContent(embedded = true)
                }
            }
        }
        is Screen.NewSession -> run {
            val connections by store.connections.collectAsState()
            androidx.compose.runtime.LaunchedEffect(Unit) { store.refreshDevices(); store.refreshConnections() }   // our desk's protocol
            androidx.compose.runtime.LaunchedEffect(dispatch) {
                (dispatch?.projects?.flatMap { pc -> pc.machines.map { it.ship } }.orEmpty() +
                    io.nisfeb.reins.reins.generalMachines(dispatch).map { it.ship })
                    .distinct()
                    .forEach { store.refreshInventory(if (it == ourPatp) null else it) }
            }
            NewSessionScreen(
            dispatch = dispatch,
            // the shell is offered where a machine's harness advertises it
            shellMachines = shellMachines(inventoryByShip, deviceInfo?.protocol),
            antigravityMachines = antigravityMachines(inventoryByShip),
            // a paused or draining machine is not offered, whatever an older dispatch read says
            stateOf = { ship ->
                io.nisfeb.reins.reins.machineStateOf(ship, ourPatp, deviceInfo?.selfState ?: io.nisfeb.reins.reins.MachineState.Active, devices)
            },
            onRefresh = { store.refreshDispatch(); store.refreshDevices() },
            onStart = { host, agentId, cwd, opts ->
                val sid = store.startSession(host, agentId, cwd, opts)
                val label = if (io.nisfeb.reins.reins.isGeneralOpts(opts)) "General @ ${shortShip(host)}" else "$agentId @ ${shortShip(host)}"
                pop("started"); navigateToSession(sid, host, label, fresh = true)
            },
            onBack = { pop() },
            initialMode = prefs.get(MODE_PREF) ?: DEFAULT_PERMISSION_MODE,
            onModeChosen = { prefs.put(MODE_PREF, it) },
            lastUsed = readLastUsed(prefs),
            onProjectUsed = { name ->
                val used = readLastUsed(prefs) + (name to System.currentTimeMillis() / 1000)
                prefs.put(LAST_USED_PREF, JsonObject(used.mapValues { JsonPrimitive(it.value) }).toString())
            },
            effortFor = { name -> readProjectEfforts(prefs)[name] },
            onEffortUsed = { name, effort ->
                val all = readProjectEfforts(prefs).let { if (effort == "default") it - name else it + (name to effort) }
                prefs.put(PROJECT_EFFORT_PREF, JsonObject(all.mapValues { JsonPrimitive(it.value) }).toString())
            },
            onNewProject = { push(Screen.NewProject) },
            preselectProject = s.project,
            preselectShip = s.ship,
            connections = connections.orEmpty(),
        ) }
        is Screen.FleetUpdate -> FleetUpdateContent(embedded = false)
        is Screen.Changes -> ChangesContent(s)
        is Screen.NewProject -> NewProjectScreen(
            dispatch = dispatch,
            onRefresh = { store.refreshDispatch(); store.refreshInventory(null); devices.forEach { store.refreshInventory(it.ship) } },
            // a plain project's root picker reads the machine's reported roots
            // from its new-project agent meta
            rootsOf = { ship -> io.nisfeb.reins.reins.newProjectRoots(inventoryByShip[if (ship == ourPatp) ourPatp else ship]) },
            onStart = { ship, name, github, plain, root ->
                val sid = store.startSession(ship, "new-project", "", newProjectOpts(name, github, plain, root))
                store.refreshSessions()
                // open the scaffold session on top of the root, dropping the
                // New Session and New Project screens, so one Back from the
                // session lands on the session list (now showing the project)
                popToHome()
                push(Screen.Session(sid, ship, "new project $name @ ${shortShip(ship)}", scaffold = name, fresh = true))
            },
            onBack = { pop() },
        )
        is Screen.Schedules -> SchedulesContent(embedded = false)
        is Screen.Tasks -> {
            val sheets by store.sheets.collectAsState()
            // The agent picker needs each device's inventory; pull them on entry.
            androidx.compose.runtime.LaunchedEffect(devices) {
                store.refreshInventory(null)
                devices.forEach { store.refreshInventory(it.ship) }
            }
            // the project picker and the working directory come from dispatch
            // and which tasks are held, and which machines take new ones, from the devices' states
            androidx.compose.runtime.LaunchedEffect(Unit) {
                store.refreshDispatch()
                store.refreshDevices()
                store.refreshTasks()
                store.refreshSheets()
            }
            androidx.compose.runtime.LaunchedEffect(Unit) {
                while (true) {
                    kotlinx.coroutines.delay(10_000)
                    store.refreshSheets()
                    store.refreshTasks()
                }
            }
            TasksScreen(
                tasks = tasks,
                devices = devices,
                selfState = deviceInfo?.selfState ?: io.nisfeb.reins.reins.MachineState.Active,
                inventoryByShip = inventoryByShip,
                taskHost = taskHost,
                tasksError = tasksError,
                ourPatp = ourPatp,
                onAdd = { p, i, a, c -> store.addTask(p, i, a, c) },
                onAddCard = { p, title, item, a, cwd, opts, ready -> store.addCard(p, title, item, a, cwd, opts, ready) },
                onEditCard = { id, p, title, item, a, cwd, opts -> store.editTask(id, p, title, item, a, cwd, opts) },
                onSetReady = { id, ready -> store.setTaskReady(id, ready) },
                onMarkDone = { store.markDone(it) },
                onCancel = { store.cancel(it) },
                onPark = { store.park(it) },
                onResume = { store.resume(it) },
                onDelete = { store.deleteTask(it) },
                // what this client saw live is newer than the ship's list (as the workspace does)
                sessions = summaries.associate { sum ->
                    sum.sid to (sessions[sum.sid]?.log?.let { io.nisfeb.reins.reins.turnState(it) }?.let { sum.copy(turn = it) } ?: sum)
                },
                waiting = { sid -> sessions[sid]?.pendingPermission != null },
                preview = { sid -> sessions[sid]?.recent()?.let { lastOutputLines(it) } },
                onOpenChanges = { sid, host ->
                    push(Screen.Changes(sid, host, summaries.firstOrNull { it.sid == sid }?.displayTitle() ?: "task session"))
                },
                onOpenSession = { sid, host ->
                    store.openExisting(sid)
                    navigateToSession(sid, host, summaries.firstOrNull { it.sid == sid }?.displayTitle() ?: "task session")
                },
                onRunNow = { store.runNow(it) },
                liveClock = true,
                onSetTaskHost = { store.setTaskHost(it) },
                onSetTick = { store.setTick(it) },
                onBack = { pop() },
                dispatch = dispatch,
                lastUsed = readLastUsed(prefs),
                sheetsResponse = sheets,
                shipBaseUrl = session.baseUrl?.toString(),
                onCreateSheet = { name, concurrency, defaults -> store.createSheet(name, concurrency, defaults) },
                onUpdateSheet = { id, name, concurrency, defaults -> store.updateSheet(id, name, concurrency, defaults) },
                onSyncSheet = { store.syncSheet(it) },
                onArchiveSheet = { store.archiveSheet(it) },
                onAckSpecEdit = { id, spawn -> store.ackSpecEdit(id, spawn) },
            )
        }
        is Screen.Agents -> AgentsScreen(
            deviceShip = s.ship,
            agents = inventoryByShip[s.ship],
            onRefresh = { store.refreshInventory(if (s.ship == ourPatp) null else s.ship) },
            onStartSession = { agentId, cwd ->
                val sid = store.startSession(s.ship, agentId, cwd)
                navigateToSession(sid, s.ship, "$agentId @ ${shortShip(s.ship)}", fresh = true)
            },
            onBack = { pop() },
            // only a v0.2.0 harness (one that reports its version) can update itself
            onUpdateHarness = if (canUpdateHarness(s.ship, ourPatp, deviceInfo)) {
                { mode ->
                    val sid = store.updateHarness(s.ship, mode)
                    store.refreshSessions()
                    navigateToSession(sid, s.ship, "update harness @ ${shortShip(s.ship)}")
                }
            } else null,
            forceBlockedReason = deviceInfo.ownerReasonFor(ourPatp, s.ship),
            runningOnDevice = io.nisfeb.reins.reins.workingOn(s.ship, summaries, sessions.mapValues { it.value.status },
                sessions.mapValues { io.nisfeb.reins.reins.turnState(it.value.log) }),
            onOpenSettings = { push(Screen.HarnessSettings(s.ship)) },
            notes = harnessNotesFor(s.ship),
        )
        is Screen.HarnessSettings -> {
            // each look and each save is a short harness-config session on the machine
            val available = io.nisfeb.reins.reins.settingsAvailability(inventoryByShip[s.ship])
            var settingsSid by remember(s.ship) { mutableStateOf<Sid?>(null) }
            fun settings(opts: String) {
                settingsSid = store.startSession(s.ship, io.nisfeb.reins.reins.HARNESS_CONFIG_AGENT, "", opts)
            }
            androidx.compose.runtime.LaunchedEffect(s.ship, available) {
                if (available == io.nisfeb.reins.reins.SettingsAvailability.Unknown) store.refreshInventory(if (s.ship == ourPatp) null else s.ship)
                if (available == io.nisfeb.reins.reins.SettingsAvailability.Available && settingsSid == null) settings(io.nisfeb.reins.reins.GET_SETTINGS_OPTS)
            }
            HarnessSettingsScreen(
                ship = s.ship,
                view = if (available == io.nisfeb.reins.reins.SettingsAvailability.UpdateFirst) io.nisfeb.reins.reins.HarnessSettingsView(false, updateFirst = true)
                    else io.nisfeb.reins.reins.harnessSettingsView(settingsSid?.let { sessions[it] }),
                onSave = { settings(it) },
                onReload = { settings(io.nisfeb.reins.reins.GET_SETTINGS_OPTS) },
                onBack = { pop() },
                ownerReason = deviceInfo.ownerReasonFor(ourPatp, s.ship),
            )
        }
        // keyed by sid, as the desktop's panes are: a /clear, Restart, handoff
        // or notification tap swaps the session in place, and nothing the last
        // one remembered (echoes, attached images, search) may carry over
        is Screen.Session -> OneSession(s.sid) { SessionPane(
            s = s, store = store, ourPatp = ourPatp,
            sessions = sessions, summaries = summaries, startInfo = startInfo,
            inventoryByShip = inventoryByShip, devices = devices, usage = usage,
            sentTurns = sentTurns, turnSends = turnSends, queues = queues,
            heldShare = heldShare, textScale = textScale,
            onStepText = { stepText(it) },
            onHeldShareConsumed = { heldShare = emptyList(); shareNote = null },
            pipFor = ::pipFor,
            onSeen = readMarks::see,
            starred = starredSessions.isStarred(s.sid, summaries.firstOrNull { it.sid == s.sid }),
            onToggleStar = { starredSessions.toggle(s.sid, summaries.firstOrNull { it.sid == s.sid }) },
            restart = ::restart, rollover = ::rollover,
            onHandoff = { handoffFor = it },
            onMove = { store.clearMove(); moveStays = false; moveFor = it }, moveMachines = moveInto,
            onSpawn = { sid, h, t -> navigateToSession(sid, h, t, fresh = true) },
            onNavigate = { push(it) },
            onPop = { by -> pop(by) },
        ) }
    }
    // sessions that wait for you, tasks to look at, a machine to update
    val badges = NavBadges(
        needsYou = liveSummaries.count { it.isLive() && (sessions[it.sid]?.pendingPermission != null || it.needsAttention != null) },
        review = tasks.values.count { t ->
            io.nisfeb.reins.reins.taskColumn(t, liveSummaries.firstOrNull { it.sid == t.session },
                t.session?.let { sessions[it]?.pendingPermission } != null) == io.nisfeb.reins.reins.BoardColumn.Review
        },
        update = appUpdate != null || deviceInfo?.let { versionWarnings(ourPatp, it) }.orEmpty().isNotEmpty(),
    )
    val root = atRootPage(backStack)
    androidx.compose.runtime.CompositionLocalProvider(LocalRootPage provides root) {
    if (isDesktopWorkspace) {
        // the page the sidebar opened, or with nothing open the sessions page
        val shown = if (screen == Screen.Workspace && workspace.tabs.isEmpty()) Screen.Overview else screen
        val page: (@Composable () -> Unit)? = if (shown == Screen.Workspace) null else { { ScreenContent(shown) } }
        DesktopShell(
            workspace = workspace,
            onWorkspace = { workspace = it },
            onPaneFocusInside = { focusedFromInside = it },
            paneOpen = paneOpen,
            onTogglePane = { paneOpen = !paneOpen; prefs.put(PANE_OPEN_PREF, paneOpen.toString()) },
            sidePaneWidth = sidePaneWidth,
            onSidePaneWidth = { sidePaneWidth = clampSidePaneWidth(it) },
            // what this client saw live is newer than the ship's list (as Devices does)
            listSessions = liveSummaries,
            // the shell tiles it into the workspace (its split-direction / new-tab choice)
            onOpenSession = { sum ->
                readMarks.see(sum)
                store.openExisting(sum.sid, sum.events)
            },
            onClearSession = { store.forget(it.sid, it.host) },
            onClearFinished = { store.forgetFinished() },
            onRestartSession = { sum ->
                val i = sum.toStartInfo()
                restart(sum.sid, sum.agentId, sum.host, sum.cwd, i.account, i.project, i.model, i.mode, sum.opts)
            },
            onEndSession = { store.endSession(it.sid, it.host) },
            onEndIdle = { targets -> store.endSessions(targets.map { it.sid to it.host }) },
            // generated short titles for panes and tabs; project shown prominent separately
            titleOf = { sid -> summaries.firstOrNull { it.sid == sid }?.sessionSummaryTitle() ?: titleOf(sid) },
            projectOf = { sid ->
                summaries.firstOrNull { it.sid == sid }?.let {
                    it.project.ifBlank { if (io.nisfeb.reins.reins.isGeneralOpts(it.opts)) "General" else null }
                } ?: startInfo[sid]?.let { it.project ?: if (it.general) "General" else null }
            },
            waiting = { sid -> sessions[sid]?.pendingPermission != null },
            unread = readMarks::unread,
            starred = starredSessions::isStarred,
            onToggleStar = { starredSessions.toggle(it.sid, it) },
            working = { sid -> liveSummaries.firstOrNull { it.sid == sid }?.isWorking() == true },
            preview = { sid -> sessions[sid]?.recent()?.let { lastOutputLines(it) } },
            activity = { sid -> sessions[sid]?.recent()?.let { activityLabel(it) } },
            ask = ::askOf, askActions = askActions, goToOpen = goToOpen,
            problem = problem,
            onClearProblem = { store.clearProblem() },
            // full-text search over each session's transcript text; first matching line is the snippet
            search = { q ->
                val query = q.trim()
                sessions.entries.mapNotNull { (sid, st) ->
                    st.recent().firstNotNullOfOrNull { (_, e) ->
                        val content = (e as? io.nisfeb.reins.reins.SessionEvent.Output)?.content
                        val text = when (content) {
                            is io.nisfeb.reins.reins.OutputContent.Text -> content.text
                            is io.nisfeb.reins.reins.OutputContent.User -> content.text
                            else -> null
                        } ?: return@firstNotNullOfOrNull null
                        text.lineSequence().firstOrNull { it.contains(query, ignoreCase = true) }
                    }?.let { SessionSearchHit(sid, titleOf(sid), it.trim().take(140)) }
                }.take(50)
            },
            onOpenResult = { sid -> navigateToSession(sid, hostOf(sid), titleOf(sid)) },
            onOpenOverlay = { if (it.isPlace()) popToHome(); push(it) },
            dest = navDest(backStack, phone = false),
            onDest = ::goTo,
            badges = badges,
            ship = ourPatp,
            connection = { pipFor(null, null) },
            onShowPanes = ::popToHome,
            main = page,
            onLogout = onLogout,
            // the global keyboard shortcuts and the actions they drive
            keymap = keymap,
            onNewSession = { if (screen !is Screen.NewSession) push(Screen.NewSession()) },
            onNewProject = { if (screen != Screen.NewProject) push(Screen.NewProject) },
            onStopSession = { sid -> store.interrupt(sid, hostOf(sid)) },
            onFocusComposer = { sid -> focusComposer = sid to ((focusComposer?.second ?: 0) + 1) },
            pane = { sid ->
                SessionPane(
                    s = Screen.Session(sid, hostOf(sid), titleOf(sid), fresh = sid == freshSid),
                    store = store, ourPatp = ourPatp,
                    sessions = sessions, summaries = summaries, startInfo = startInfo,
                    inventoryByShip = inventoryByShip, devices = devices, usage = usage,
                    sentTurns = sentTurns, turnSends = turnSends, queues = queues,
                    heldShare = heldShare, textScale = textScale,
                    onStepText = { stepText(it) },
                    onHeldShareConsumed = { heldShare = emptyList(); shareNote = null },
                    pipFor = ::pipFor,
                    onSeen = readMarks::see,
                    starred = starredSessions.isStarred(sid, summaries.firstOrNull { it.sid == sid }),
                    onToggleStar = { starredSessions.toggle(sid, summaries.firstOrNull { it.sid == sid }) },
                    restart = ::restart, rollover = ::rollover,
                    onHandoff = { handoffFor = it },
            onMove = { store.clearMove(); moveStays = false; moveFor = it }, moveMachines = moveInto,
                    // the focused pane's composer takes the cursor when the signal
                    // names it (focus moved here, or Ctrl+L); a pane merely appearing
                    // (a tab switch shows them all) must not grab it
                    focusComposer = focusComposer?.takeIf { it.first == sid }?.second,
                    focusOnOpen = false,
                    inPane = true,
                    focusedPane = workspace.focused == sid,
                    // clear/cleanup spawn a new session into the workspace; other
                    // navigations (New session from a scaffold) stay full-window overlays
                    onSpawn = { s, h, t -> navigateToSession(s, h, t, fresh = true) },
                    onNavigate = { push(it) },
                    onPop = { by -> workspace = workspace.closeBy(sid, by) },
                )
            },
        )
    } else {
        // the keyboard covers the bar's place: no bar over it
        val typing = WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
        val bar = !typing && screen !is Screen.Session && screen !is Screen.NewSession && screen !is Screen.NewProject && screen !is Screen.Changes
        androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
            androidx.compose.foundation.layout.Box(Modifier.weight(1f).then(
                if (bar) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier)) {
                ScreenContent(screen)
            }
            if (bar) BottomBar(navDest(backStack, phone = true), ::goTo, badges)
        }
    }
    }
    }
}

/** One session's screen, its composition keyed by [sid] so its remembered state dies with it. */
@Composable
internal fun OneSession(sid: Sid, content: @Composable () -> Unit) = key(sid) { content() }

/**
 * One open session: the full session screen with its store wiring. Extracted
 * from [LoggedIn] so the desktop workspace can render several at once; the
 * phone's back stack renders exactly one. Navigation is handed in
 * ([onNavigate], [onPop], [restart], [onHandoff]) so the caller decides
 * whether an action pushes a screen or opens a workspace pane.
 */
@Composable
private fun SessionPane(
    s: Screen.Session,
    store: io.nisfeb.reins.reins.ReinsStore,
    ourPatp: String,
    sessions: Map<Sid, SessionUiState>,
    summaries: List<io.nisfeb.reins.reins.SessionSummary>,
    startInfo: Map<Sid, io.nisfeb.reins.reins.StartInfo>,
    inventoryByShip: Map<String, List<io.nisfeb.reins.reins.AgentDesc>>,
    devices: List<io.nisfeb.reins.reins.Device>,
    usage: Map<String, io.nisfeb.reins.reins.DeviceUsage>,
    sentTurns: Map<Sid, List<io.nisfeb.reins.reins.SentTurn>>,
    turnSends: Map<Sid, List<io.nisfeb.reins.reins.TurnSend>>,
    queues: Map<Sid, List<io.nisfeb.reins.reins.QueuedMsg>>,
    heldShare: List<PendingImage>,
    textScale: Float,
    onStepText: (Int) -> Unit,
    onHeldShareConsumed: () -> Unit,
    pipFor: (Sid?, String?) -> Pip,
    restart: (Sid, String, String, String, String?, String?, String?, String?, String, Boolean) -> Unit,
    /** Carry the session on in a fresh one: (old, host, cwd, account, project, model, mode, general). */
    rollover: (Sid, String, String, String?, String?, String?, String?, Boolean) -> Unit = { _, _, _, _, _, _, _, _ -> },
    onHandoff: (Screen.Session) -> Unit,
    /** Move the session to another machine with its work (offered where both ends can). */
    onMove: (Screen.Session) -> Unit = {},
    /** Every machine of the fleet, this one included: where a move could go. */
    moveMachines: List<String> = emptyList(),
    /** Bumped (Ctrl+L) to pull focus to this pane's composer; null means no request. */
    focusComposer: Int? = null,
    /** Whether the composer takes the cursor when the pane appears; null for the platform default. */
    focusOnOpen: Boolean? = null,
    /** Shown as a desktop workspace pane, which has its own close (no Back). */
    inPane: Boolean = false,
    /** A pane with the workspace's focus, where hands-free talks. */
    focusedPane: Boolean = false,
    /** A session this one spawns (/clear, cleanup): where to open it. */
    onSpawn: (Sid, String, String) -> Unit,
    onNavigate: (Screen) -> Unit,
    /** Leaves the session, saying what left it ("back", "end", "clear", ...). */
    onPop: (by: String) -> Unit,
    /** The session is on screen in a focused window: what it has done is read. */
    onSeen: (Sid, io.nisfeb.reins.reins.SessionSummary?, Long) -> Unit = { _, _, _ -> },
    starred: Boolean = false,
    onToggleStar: (() -> Unit)? = null,
) {
    val st = sessions[s.sid]
    // Load history whenever a pane mounts: restored desktop workspace panes
    // (and panes revealed on a tab switch) never went through the session
    // list's click handler, and refreshSessions follows running sessions from
    // their current end without history.
    androidx.compose.runtime.LaunchedEffect(s.sid) {
        if (!s.fresh) {
            store.openExisting(
                s.sid,
                quietBelow = store.summaries.value.firstOrNull { it.sid == s.sid }?.events ?: 0L,
                quietLoaded = true,
            )
        }
    }
    val seenSummary = summaries.firstOrNull { it.sid == s.sid }
    val seenFocused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
    val seenEvents = st?.log?.lastOrNull()?.first?.plus(1L) ?: 0L
    androidx.compose.runtime.LaunchedEffect(seenSummary?.active, seenSummary?.events, seenEvents, seenFocused) {
        if (seenFocused) onSeen(s.sid, seenSummary, seenEvents)
    }
    // the host's cost caps and spend: on entry, after each cap note, and every minute
    val capNotes = remember(st?.log) {
        st?.log?.count { (_, e) -> ((e as? io.nisfeb.reins.reins.SessionEvent.Output)?.content as? io.nisfeb.reins.reins.OutputContent.Note)?.text?.contains(" cap") == true } ?: 0
    }
    androidx.compose.runtime.LaunchedEffect(s.host, capNotes) { store.refreshInventoryIfStale(s.host, if (capNotes > 0) 0 else 60_000) }
    androidx.compose.runtime.LaunchedEffect(s.host) {
        while (true) { kotlinx.coroutines.delay(60_000); store.refreshInventoryIfStale(s.host) }
    }
    // the options the ship stored work after a restart and from any
    // device; what this device kept at start is the fallback
    val info = resumeInfo(summaries.firstOrNull { it.sid == s.sid }, startInfo[s.sid])
    // what the host's harness can do: an older one is offered no rollover or task stop
    val hostFeatures = io.nisfeb.reins.reins.harnessFeatures(inventoryByShip[s.host])
    val deviceInfo by store.deviceInfo.collectAsState()
    // this session's machine's accounts, named by their logins
    val labelOf = LocalAccountLabel.current
    val accountName: (String) -> String = { labelOf(s.host, it) }
    // the session last failed on an auth/login error
    val sessionLoggedOut = io.nisfeb.reins.reins.latestStatusDetail(st)
        ?.startsWith(io.nisfeb.reins.reins.LOGGED_OUT_PREFIX) == true
    val resumeId = st?.let { resumeOffer(info, it.status, it.log) }
    val summary = summaries.firstOrNull { it.sid == s.sid }
    // an Antigravity session switches between Gemini models, not Claude's
    val agentOf = summary?.agentId ?: startInfo[s.sid]?.agent
    androidx.compose.runtime.CompositionLocalProvider(
        LocalSessionModels provides (if (agentOf == ANTIGRAVITY) GEMINI_SESSION_MODELS else null),
    ) {
    val isGeneral = summary?.let { io.nisfeb.reins.reins.isGeneralOpts(it.opts) } == true || info?.general == true
    SessionScreen(
        shell = (summary?.agentId ?: startInfo[s.sid]?.agent) == "shell",
        title = sessionProject(summary?.project, startInfo[s.sid]?.project, summary?.cwd ?: info?.cwd ?: "", s.title, general = isGeneral),
        subtitle = sessionSubtitle(summary?.agentId, s.host, info?.account, st?.model ?: info?.model),
        state = st ?: SessionUiState(),
        // a finished session restarts from its footer: Claude Code and the
        // ACP agents resume their conversation when its id is known, anything
        // else starts afresh
        restartLabel = (summary?.agentId ?: "claude-code").let { agent ->
            restartLabel(agent, st?.status ?: "")?.let { l ->
                if (resumeId == null && st != null && resumeKey(agent)?.let { loggedSessionId(st.log, it) } == null) "Start again" else l
            }
        },
        onRestart = info?.let { i ->
            {
                restart(s.sid, summary?.agentId ?: "claude-code", i.host, i.cwd, i.account, i.project,
                    st?.model ?: i.model, st?.mode ?: i.mode, summary?.opts ?: "", isGeneral)
            }
        },
        draftKey = s.sid,
        sid = s.sid,
        voiceHere = if (inPane) focusedPane else null,
        initialDraft = store.draftOf(s.sid),
        onDraftChange = { store.setDraft(s.sid, it) },
        onSend = { store.sendTurn(s.sid, s.host, it) },
        onSendWithImages = { t, imgs -> store.sendTurn(s.sid, s.host, t, imgs) },
        sentTurns = sentTurns[s.sid].orEmpty(),
        turnSends = turnSends[s.sid].orEmpty(),
        onRetry = { store.retryTurn(s.sid, s.host, it.id) },
        queued = queues[s.sid].orEmpty(),
        onEditQueued = { id, t -> store.editQueued(s.sid, id, t) },
        onDeleteQueued = { store.deleteQueued(s.sid, it) },
        onMoveQueued = { id, to -> store.moveQueued(s.sid, id, to) },
        onSendQueuedNow = { store.sendQueuedNow(s.sid, it) },
        onEditOffline = { id, t -> store.editOffline(s.sid, id, t) },
        onDeleteOffline = { store.deleteOffline(s.sid, it) },
        onSendNow = { t, imgs -> store.sendTurn(s.sid, s.host, t, imgs, now = true) },
        incomingImages = heldShare,
        onIncomingConsumed = onHeldShareConsumed,
        onAnswerPermission = { reqId, allow ->
            store.answerPermission(s.sid, reqId, s.host, allow)
        },
        onSetMode = { store.setMode(s.sid, s.host, it) },
        starred = starred,
        onToggleStar = onToggleStar,
        onDismissError = { store.clearError(s.sid) },
        onDismissNotice = { store.clearNotice(s.sid) },
        // a quiet switch needs both our desk and the host's on protocol 13
        onSetModel = if (quietModelSwitch(deviceInfo?.protocol, devices.firstOrNull { it.ship == s.host }?.protocol, s.host == ourPatp)) {
            { m -> store.setModel(s.sid, s.host, m) }
        } else null,
        onRename = { store.setTitle(s.sid, s.host, it) },
        onHandoff = if ((summary?.agentId ?: "claude-code") == "claude-code" && info != null) {
            { onHandoff(s) }
        } else null,
        // a move carries the work too: offered where this machine's harness and another's can
        onMove = if ((summary?.agentId ?: "claude-code") == "claude-code" && info != null &&
            io.nisfeb.reins.reins.canMove(info.host, moveMachines) { io.nisfeb.reins.reins.MOVE_FEATURE in io.nisfeb.reins.reins.harnessFeatures(inventoryByShip[it]) }) {
            { onMove(s) }
        } else null,
        // a live Claude session can carry on in a fresh one; a long one is nudged to
        onRollover = if ((summary?.agentId ?: "claude-code") == "claude-code" && info != null &&
            "rollover" in hostFeatures && st?.status !in setOf("done", "failed", "killed")) {
            { rollover(s.sid, info.host, info.cwd, info.account, info.project, st?.model ?: info.model, st?.mode ?: info.mode, isGeneral) }
        } else null,
        longSession = io.nisfeb.reins.reins.isLongSession(summary?.events),
        canShip = "ship" in hostFeatures,
        // one background task stopped: a turn the harness takes itself, sent at once
        onStopTask = if ("stop-task" in hostFeatures) {
            { id -> store.sendTurn(s.sid, s.host, io.nisfeb.reins.reins.stopTaskText(id), now = true) }
        } else null,
        // a live Claude session's files can go back to before a message: both
        // steps are turns the harness takes itself, sent at once
        onRewind = if ((summary?.agentId ?: "claude-code") == "claude-code" && st?.status !in setOf("done", "failed", "killed")) {
            { text -> store.sendTurn(s.sid, s.host, text, now = true) }
        } else null,
        // switch account: the other Claude accounts on this machine, and a restart
        // under the chosen one (all else from the summary); Claude Code only.
        switchAccounts = if ((summary?.agentId ?: "claude-code") == "claude-code" && info != null) {
            claudeAccounts(inventoryByShip[s.host]).orEmpty().filter { it != info.account }
        } else emptyList(),
        onSwitchAccount = if ((summary?.agentId ?: "claude-code") == "claude-code" && info != null) {
            { acc -> restart(s.sid, summary?.agentId ?: "claude-code", info.host, info.cwd, acc, info.project,
                st?.model ?: info.model, st?.mode ?: info.mode, summary?.opts ?: "", isGeneral) }
        } else null,
        // surface the switch prominently when this account is blocked (logged out / rate-limited)
        accountBlocked = info?.account?.let { acc ->
            when (io.nisfeb.reins.reins.accountStatus(acc, usage[s.host], sessionLoggedOut)) {
                is io.nisfeb.reins.reins.AccountState.LoggedOut -> "${accountName(acc)} is logged out on ${shortShip(s.host)}."
                is io.nisfeb.reins.reins.AccountState.RateLimited -> "${accountName(acc)} is rate-limited."
                else -> null
            }
        },
        // and logging it back in, on this session's machine, while it is out
        onLogin = if (sessionLoggedOut && info != null) {
            { token -> store.login(info.host, info.account ?: "", token) }
        } else null,
        loginAccount = info?.account ?: "",
        accountName = accountName,
        cwd = info?.cwd ?: "",
        capsLine = io.nisfeb.reins.reins.capsLine(io.nisfeb.reins.reins.claudeCaps(inventoryByShip[s.host])),
        focusComposer = focusOnOpen ?: focusComposerOnOpen(s.fresh, desktop = isEnterToSendSupported),
        showBack = !inPane,
        refocusComposer = focusComposer,
        textScale = textScale,
        onTextScale = onStepText,
        onRetryStart = if (st?.startUnconfirmed == true) { { store.retryStart(s.sid) } } else null,
        statusPip = { ConnectionPip({ pipFor(s.sid, s.host) }) },
        knownAt = { seq -> store.eventSeenAt(s.sid, seq) },
        activeAt = summaries.firstOrNull { it.sid == s.sid }?.active?.takeIf { it > 0 }?.let { it * 1000 },
        details = sessionDetails(
            s.sid, summaries.firstOrNull { it.sid == s.sid }, startInfo[s.sid], st,
            devices, ourPatp, System.currentTimeMillis() / 1000,
            labelOf = labelOf,
        ),
        summary = summary,
        // the session's commits and diffs, where its machine's harness can show them
        onOpenChanges = if ((summary?.agentId ?: "claude-code") == "claude-code" && info != null && info.cwd.isNotBlank() &&
            !isGeneral && io.nisfeb.reins.reins.canShowChanges(inventoryByShip[s.host])) {
            { onNavigate(Screen.Changes(s.sid, s.host, s.title)) }
        } else null,
        onClear = info?.let { i ->
            {
                // same project (or general), machine, account, mode and model; a fresh conversation
                val agentId = summaries.firstOrNull { it.sid == s.sid }?.agentId ?: "claude-code"
                val sid = store.startSession(
                    i.host, agentId, i.cwd,
                    startOpts(i.account, i.project, st?.model ?: i.model, null, st?.mode ?: i.mode, general = isGeneral),
                )
                store.refreshSessions()
                onPop("clear"); onSpawn(sid, i.host, "${i.project ?: if (isGeneral) "General" else agentId} @ ${shortShip(i.host)}")
            }
        },
        onEnd = { store.endSession(s.sid, s.host); onPop("end") },
        onStop = { store.interrupt(s.sid, s.host) },
        onBack = { onPop("back") },
        footer = {
            // a cleanup run offers nothing further
            val name = s.scaffold
            if (name != null && !s.cleanup) ScaffoldActions(
                status = st?.status ?: "",
                cleanupEligible = cleanupEligible(st?.log.orEmpty(), name),
                onStartClaude = { onPop("start-claude"); onNavigate(Screen.NewSession(project = name, ship = s.host)) },
                onCleanup = {
                    val c = store.startSession(s.host, "new-project", "", cleanupOpts(name))
                    onPop("cleanup"); onSpawn(c, s.host, "clean up $name @ ${shortShip(s.host)}")
                },
            )
        },
    )
    }
}

/** Prefs key for the desktop workspace layout, as [WorkspaceState] JSON. */
private const val WORKSPACE_PREF = "desktopWorkspace"

/** Prefs key for whether the desktop session pane is open (default yes). */
private const val PANE_OPEN_PREF = "desktopPaneOpen"

/** Prefs key for the desktop keyboard shortcuts, as a [Keymap] string. */
private const val KEYMAP_PREF = "desktopKeymap"

/** Prefs key for the desktop side pane's dragged width in dp. */
private const val SIDE_PANE_WIDTH_PREF = "desktopSidePaneWidth"

/** Prefs key for the last permission mode picked for a new Claude Code session. */
private const val MODE_PREF = "permissionMode"

/** Prefs key for when each project was last started here: a JSON object of unix seconds. */
private const val LAST_USED_PREF = "projectLastUsed"

private const val PROJECT_EFFORT_PREF = "projectEffort"

/** Each project's last-started reasoning effort on this device; an unreadable pref reads as none. */
internal fun readProjectEfforts(prefs: Prefs): Map<String, String> =
    runCatching {
        (Json.parseToJsonElement(prefs.get(PROJECT_EFFORT_PREF) ?: "{}") as JsonObject)
            .mapNotNull { (k, v) -> (v as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?.takeIf { e -> io.nisfeb.reins.reins.EFFORT_LEVELS.any { it.first == e } }?.let { k to it } }
            .toMap()
    }.getOrDefault(emptyMap())

private fun readLastUsed(prefs: Prefs): Map<String, Long> =
    runCatching {
        (Json.parseToJsonElement(prefs.get(LAST_USED_PREF) ?: "{}") as JsonObject)
            .mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.toLongOrNull()?.let { k to it } }
            .toMap()
    }.getOrDefault(emptyMap())

/**
 * Whether a model switch can go as the desk's %set-model (protocol 13) rather
 * than a "/model" turn: our own desk must know it, and so must the session's
 * host desk unless the host is us. An unknown protocol counts as too old.
 */
fun quietModelSwitch(ours: Long?, host: Long?, hostIsUs: Boolean): Boolean =
    (ours ?: 0) >= 13 && (hostIsUs || (host ?: 0) >= 13)

