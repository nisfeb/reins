package io.nisfeb.reins.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/**
 * Hands-free on the session list (see VoiceLoop.kt): a button that does
 * what a tap on the headset does, so the phone alone can start it. On
 * the list that reads the live sessions out, those that need the user
 * first, and listens for a number or a name to open.
 */
@Composable
fun HandsFreeSessionPicker() {
    val loop = LocalVoiceLoop.current ?: return
    val running by loop.running.collectAsState()
    val at by loop.at.collectAsState()
    val busy = running && at == null
    OutlinedButton(
        onClick = { if (busy) loop.quiet() else loop.tap() },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).testTag("handsFreeList"),
    ) {
        Icon(MicGlyph, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text(if (busy) "Stop" else "Talk: hear sessions and pick one")
    }
}
