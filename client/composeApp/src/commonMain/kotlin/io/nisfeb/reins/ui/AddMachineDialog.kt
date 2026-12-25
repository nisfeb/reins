package io.nisfeb.reins.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.Device
import io.nisfeb.reins.reins.NewMachineState
import io.nisfeb.reins.reins.addMachineCommand
import io.nisfeb.reins.reins.addMachineNameError
import io.nisfeb.reins.reins.addMachinePortError
import io.nisfeb.reins.reins.addMachineTargetError
import io.nisfeb.reins.reins.newMachinesSince

/**
 * Add machine: the three things it takes (ssh access from the main machine,
 * the script's command with the target and name filled in, the Claude login
 * afterwards), then the machines that appeared since this dialog opened, with
 * their health as it arrives. [devices] is the Machines list's own, which the
 * screen refreshes every 10 s; the app itself runs nothing.
 */
@Composable
fun AddMachineDialog(devices: List<Device>, onAddShip: (String) -> Unit = {}, onDismiss: () -> Unit) {
    var ship by remember { mutableStateOf("") }
    // the machines there were when the dialog opened; anything else is new
    val before = remember { devices.map { it.ship }.toSet() }
    var target by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("") }
    var copied by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val command = addMachineCommand(target, name, port)
    // an empty target is not shown as an error until something is typed
    val targetError = if (target.isBlank()) null else addMachineTargetError(target)
    val nameError = addMachineNameError(name)
    val portError = addMachinePortError(port)
    val canCopy = addMachineTargetError(target) == null && nameError == null && portError == null
    val small = MaterialTheme.typography.bodySmall
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("addMachineDialog"),
        title = { Text("Add machine") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Text("1. ssh access", fontWeight = FontWeight.SemiBold)
                Text(
                    "The main machine (the one with the reins checkout and the fleet registry) must reach the new " +
                        "Linux machine over ssh with a key, no password prompt.",
                    style = small, color = muted,
                )
                Text("2. Run the script on the main machine", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
                Text(
                    "It checks the machine, boots its comet, installs the desk and the harness, and registers it. " +
                        "It stops and asks before it writes to the controller, and can be run again if it stops midway.",
                    style = small, color = muted,
                )
                OutlinedTextField(
                    target, { target = it; copied = false },
                    label = { Text("ssh target (user@host)") }, singleLine = true, isError = targetError != null,
                    supportingText = targetError?.let { e -> { Text(e) } },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("addMachineTarget"),
                )
                Row(Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        name, { name = it; copied = false },
                        label = { Text("name") }, singleLine = true, isError = nameError != null,
                        supportingText = nameError?.let { e -> { Text(e) } },
                        modifier = Modifier.weight(2f).testTag("addMachineName"),
                    )
                    Spacer(Modifier.width(8.dp))
                    OutlinedTextField(
                        port, { port = it; copied = false },
                        label = { Text("ssh port (22)") }, singleLine = true, isError = portError != null,
                        supportingText = portError?.let { e -> { Text(e) } },
                        modifier = Modifier.weight(1f).testTag("addMachinePort"),
                    )
                }
                Surface(shape = CornerSoft, tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    Row(Modifier.padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        SelectionContainer(Modifier.weight(1f)) {
                            Text(
                                command,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                modifier = Modifier.testTag("addMachineCommand"),
                            )
                        }
                        TextButton(
                            onClick = { clipboard.setText(AnnotatedString(command)); copied = true },
                            enabled = canCopy,
                            modifier = Modifier.testTag("addMachineCopy"),
                        ) { Text(if (copied) "Copied" else "Copy") }
                    }
                }
                Text("3. Log Claude in", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
                Text(
                    "When the machine is listed below, open Accounts and give it a setup token " +
                        "(from `claude setup-token`). A machine with no login cannot run Claude sessions.",
                    style = small, color = muted,
                )
                Text("Already running reins?", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
                Text("A ship with the %reins desk and its harness, which allows this ship, is added by its name.", style = small, color = muted)
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(ship, { ship = it }, label = { Text("~ship") }, singleLine = true,
                        modifier = Modifier.weight(1f).testTag("addShip"))
                    TextButton(onClick = { onAddShip(ship.trim()); ship = "" }, enabled = ship.trim().let { it.startsWith("~") && it.length > 1 },
                        modifier = Modifier.testTag("addShipConfirm")) { Text("Add") }
                }
                Text("New machines", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
                val fresh = newMachinesSince(before, devices, System.currentTimeMillis() / 1000)
                if (fresh.isEmpty()) {
                    Text(
                        "Waiting for the machine to appear. The script takes several minutes; this list refreshes by itself.",
                        style = small, color = muted, modifier = Modifier.testTag("addMachineWaiting"),
                    )
                }
                fresh.forEach { m ->
                    Row(
                        Modifier.fillMaxWidth().padding(top = 4.dp).testTag("addMachineNew:${m.ship}"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ShipLabel(m.ship, Modifier.weight(1f))
                        Text(
                            m.label, style = MaterialTheme.typography.labelMedium,
                            color = when (m.state) {
                                NewMachineState.Healthy -> MaterialTheme.colorScheme.tertiary
                                NewMachineState.Unhealthy -> MaterialTheme.colorScheme.error
                                else -> muted
                            },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}
