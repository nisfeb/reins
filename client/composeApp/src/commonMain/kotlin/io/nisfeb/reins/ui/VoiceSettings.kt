package io.nisfeb.reins.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.urbit.Prefs

/** An example for the dictation command's field: a local whisper.cpp. */
const val DICTATION_COMMAND_EXAMPLE = "whisper-cli -m ~/models/ggml-base.en.bin -nt -f {file}"

/**
 * This device's voice settings, kept in [prefs] and held as Compose
 * state so a change shows at once wherever it is read.
 */
class VoiceSettings(private val prefs: Prefs) : VoicePrefs {
    private var send by mutableStateOf(prefs.get(KEY_SEND) == "true")
    private var used by mutableStateOf(prefs.get(KEY_USED) == "true")
    // null until the user picks one: the default follows [dictationUsed]
    private var picked by mutableStateOf(prefs.get(KEY_READ_BACK)?.let { n -> ReadBackMode.entries.firstOrNull { it.name == n } })
    private var command by mutableStateOf(prefs.get(KEY_COMMAND).orEmpty())
    private var free by mutableStateOf(prefs.get(KEY_HANDS_FREE) == "true")
    private var logOn by mutableStateOf(prefs.get(KEY_LOG) == "true")
    private var pace by mutableStateOf(prefs.get(KEY_SPEED)?.toFloatOrNull()?.takeIf { it in VOICE_SPEEDS.map { s -> s.first } } ?: 1.0f)
    private var confirm by mutableStateOf(prefs.get(KEY_CONFIRM) == "true")
    private var serverUrl by mutableStateOf(prefs.get(KEY_SERVER_URL).orEmpty())
    private var serverVoice by mutableStateOf(prefs.get(KEY_SERVER_VOICE)?.takeIf { it.isNotBlank() } ?: DEFAULT_REMOTE_VOICE)

    init { HeadsetLog.on = logOn }

    /** Keep a step-by-step log of the voice, the microphone and the headset's buttons. */
    var voiceLog: Boolean
        get() = logOn
        set(on) { logOn = on; HeadsetLog.on = on; prefs.put(KEY_LOG, on.toString()) }

    /** How fast reins's own voice speaks: 1 is its natural pace. */
    override var voiceSpeed: Float
        get() = pace
        set(v) { pace = v; prefs.put(KEY_SPEED, v.toString()) }

    /** Hands-free reads a dictated message back and waits for "send" before sending it. */
    override var confirmBeforeSend: Boolean
        get() = confirm
        set(on) { confirm = on; prefs.put(KEY_CONFIRM, on.toString()) }

    /** Send the draft when a dictation ends, instead of leaving it to edit. */
    var sendOnStop: Boolean
        get() = send
        set(on) { send = on; prefs.put(KEY_SEND, on.toString()) }

    /** Dictation has put words in a draft on this device at least once. */
    val dictationUsed: Boolean get() = used
    fun noteDictationUsed() {
        if (used) return
        used = true
        prefs.put(KEY_USED, "true")
    }

    /** When replies are read aloud: the user's pick, else for dictated messages once dictation has been used. */
    var readBack: ReadBackMode
        get() = picked ?: if (used) ReadBackMode.Dictated else ReadBackMode.Off
        set(mode) { picked = mode; prefs.put(KEY_READ_BACK, mode.name) }

    /**
     * Hands-free conversation (see HandsFree.kt): a dictated message sends
     * when the speaker stops, its reply is read, and the microphone opens
     * again; a headset's mic and play/pause button are used. Sessions
     * are briefed on open, permissions answered by voice, and the list
     * read out to pick from.
     */
    var handsFree: Boolean
        get() = free
        set(on) { free = on; prefs.put(KEY_HANDS_FREE, on.toString()) }

    /** Send when a dictation ends: the setting, or always while hands-free. */
    val sendsOnStop: Boolean get() = send || free

    /** Read-back as it applies now: hands-free reads at least the replies to dictated messages. */
    val readBackNow: ReadBackMode
        get() = readBack.let { if (free && it == ReadBackMode.Off) ReadBackMode.Dictated else it }

    /** The desktop's speech-to-text command line; blank leaves dictation off there. */
    var dictationCommand: String
        get() = command
        set(c) { command = c; prefs.put(KEY_COMMAND, c) }

    /** Optional remote OpenAI-compatible STT/TTS server (e.g. a local GPU host over Tailscale); blank uses built-in offline models. */
    var voiceServerUrl: String
        get() = serverUrl
        set(u) { serverUrl = u; prefs.put(KEY_SERVER_URL, u); RemoteVoiceApi.resetCooldown() }

    /** Voice name requested from the remote TTS server (e.g. am_michael, af_heart). */
    var voiceServerVoice: String
        get() = serverVoice
        set(v) { serverVoice = v; prefs.put(KEY_SERVER_VOICE, v) }

    private companion object {
        const val KEY_SEND = "voice.sendOnStop"
        const val KEY_USED = "voice.dictationUsed"
        const val KEY_READ_BACK = "voice.readBack"
        const val KEY_COMMAND = "voice.dictationCommand"
        const val KEY_HANDS_FREE = "voice.handsFree"
        const val KEY_LOG = "voice.log"
        const val KEY_SPEED = "voice.speed"
        const val KEY_CONFIRM = "voice.confirmBeforeSend"
        const val KEY_SERVER_URL = "voice.serverUrl"
        const val KEY_SERVER_VOICE = "voice.serverVoice"
    }
}

/** The voice's paces offered, as speed and name. */
val VOICE_SPEEDS = listOf(0.85f to "Slower", 1.0f to "Normal", 1.15f to "Faster", 1.3f to "Fastest")

/** The app's voice settings; null (a bare screen in a test) reads as the defaults. */
val LocalVoiceSettings = staticCompositionLocalOf<VoiceSettings?> { null }

/** The Voice section of Settings: dictation and reading replies aloud; each change applies at once. */
@Composable
fun VoiceSettingsContent(settings: VoiceSettings, dictation: Dictation?, speech: Speech?) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 560.dp),
    ) {
        FieldHeader("Dictation")
        Spacer(Modifier.height(4.dp))
        if (isDictationByCommand) {
            // typed freely, kept as typed; saved on each change
            var command by remember { mutableStateOf(settings.dictationCommand) }
            OutlinedTextField(
                value = command,
                onValueChange = { command = it; settings.dictationCommand = it.trim() },
                label = { Text("Speech-to-text command") },
                placeholder = { Text(DICTATION_COMMAND_EXAMPLE) },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier.fillMaxWidth().testTag("dictation-command"),
            )
            Hint("Leave it empty to use reins's own recognizer. Or a command to run on a recording of what you say, " +
                "with {file} as its WAV path; what it prints is the text. For example: $DICTATION_COMMAND_EXAMPLE")
        }
        if (dictation?.available != true) Hint(
            if (isDictationByCommand) "Dictation is off until a microphone is found."
            else "This device has no speech recognizer, so there is no microphone button.")
        Toggle("Send when I stop speaking", settings.sendOnStop) { settings.sendOnStop = it }
        Spacer(Modifier.height(16.dp))
        FieldHeader("Read replies aloud")
        if (speech?.available != true) Hint("Nothing on this device can read text aloud.")
        ReadBackMode.entries.forEach { mode ->
            Row(
                Modifier.fillMaxWidth().selectable(selected = settings.readBack == mode, onClick = { settings.readBack = mode }),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = settings.readBack == mode, onClick = null, modifier = Modifier.padding(8.dp))
                Text(mode.label)
            }
        }
        Hint("A session's own switch, in its top bar or menu, turns this on or off for the moment.")
        run {
            Spacer(Modifier.height(16.dp))
            FieldHeader("Hands-free")
            Toggle("Hands-free conversation", settings.handsFree) { settings.handsFree = it }
            Hint("For a headset such as Ray-Ban Meta glasses. Dictate a message and it sends when you stop; " +
                "the reply is read aloud, with a tone when the turn is done, then the microphone opens again. " +
                "Silence ends it. A tap on the headset (play/pause) starts listening, or stops what is being read. " +
                "It keeps working with the screen off or the window in the background, and the microphone stays open between turns. " +
                "Opening a session reads its state and last reply. Permission requests are read out: say allow or " +
                "deny. Other sessions are announced when they need you or finish. On the session list a tap reads " +
                "the live sessions; say a number or a name to open one. A long reply is read in part: say \"more\" " +
                "for the rest. You can also say \"read that again\", \"slower\", \"faster\", \"next session\", " +
                "\"sessions\" for the list, or \"that's all\" to stop.")
            Toggle("Read my message back before sending", settings.confirmBeforeSend) { settings.confirmBeforeSend = it }
            Hint("Hands-free says what it heard and sends it when you say \"send\". Say \"cancel\" to drop it, " +
                "or say the message again.")
        }
        if (speech?.paced == true) {
            Spacer(Modifier.height(16.dp))
            FieldHeader("Voice speed")
            VOICE_SPEEDS.forEach { (speed, name) ->
                Row(
                    Modifier.fillMaxWidth().selectable(selected = settings.voiceSpeed == speed, onClick = { settings.voiceSpeed = speed }),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = settings.voiceSpeed == speed, onClick = null, modifier = Modifier.padding(8.dp))
                    Text(name)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        FieldHeader("Remote voice server")
        Spacer(Modifier.height(4.dp))
        var serverInput by remember { mutableStateOf(settings.voiceServerUrl) }
        OutlinedTextField(
            value = serverInput,
            onValueChange = { serverInput = it; settings.voiceServerUrl = it.trim() },
            label = { Text("Voice server URL") },
            placeholder = { Text(REMOTE_VOICE_EXAMPLE) },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            modifier = Modifier.fillMaxWidth().testTag("voice-server-url"),
        )
        Hint("Optional OpenAI-compatible STT and TTS server (for example $REMOTE_VOICE_EXAMPLE over Tailscale). " +
            "Falls back automatically to reins's built-in offline models when unreachable.")
        if (settings.voiceServerUrl.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            REMOTE_VOICE_OPTIONS.forEach { (id, label) ->
                Row(
                    Modifier.fillMaxWidth().selectable(selected = settings.voiceServerVoice == id, onClick = { settings.voiceServerVoice = id }),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = settings.voiceServerVoice == id, onClick = null, modifier = Modifier.padding(8.dp))
                    Text(label)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Toggle("Voice log", settings.voiceLog) { settings.voiceLog = it }
        val lines by HeadsetLog.events.collectAsState()
        Hint(if (settings.voiceLog) "Each step of the voice, the microphone and the headset's buttons, newest first:\n" +
            lines.ifEmpty { listOf("none yet") }.joinToString("\n")
            else "Off: only problems are kept." + if (lines.isEmpty()) "" else "\n" + lines.joinToString("\n"))
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 4.dp))
}

@Composable
private fun Toggle(label: String, on: Boolean, onToggle: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = onToggle)
    }
}
