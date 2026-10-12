package io.nisfeb.reins.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.OutputContent
import io.nisfeb.reins.reins.ScaffoldHost
import io.nisfeb.reins.reins.SessionEvent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

private val PROJECT_NAME = Regex("[a-z][a-z0-9-]*")

/**
 * Why [name] cannot be a new project, or null. new-project wants
 * `[a-z][a-z0-9-]*` and refuses an existing project dir; [existing] are
 * dispatch's project names (`root/name`), so a clash shows before the run.
 */
fun projectNameError(name: String, existing: Collection<String>): String? = when {
    name.isEmpty() -> "a name is needed"
    !PROJECT_NAME.matches(name) -> "lowercase letters, digits and -, starting with a letter"
    existing.any { it.substringAfterLast('/') == name } -> "$name already exists"
    else -> null
}

/** The host with the most free memory (a new set's build is heavy); unknown memory counts as none. */
fun pickScaffoldHost(hosts: List<ScaffoldHost>): String? = hosts.maxByOrNull { it.memFreeMb ?: -1 }?.ship

/**
 * Scaffold a project with hoon-development's new-project on a machine whose
 * harness offers it: a name (checked as you type), the machine, and whether
 * to push a private repo to GitHub (off by default).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewProjectScreen(
    dispatch: Dispatch?,
    onRefresh: () -> Unit,
    onStart: (ship: String, name: String, github: Boolean) -> Unit,
    onBack: () -> Unit,
) {
    LaunchedEffect(Unit) { onRefresh() }
    var name by remember { mutableStateOf("") }
    var github by remember { mutableStateOf(false) }
    var ship by remember { mutableStateOf<String?>(null) }
    val hosts = dispatch?.scaffold.orEmpty()
    LaunchedEffect(hosts) { if (ship == null || hosts.none { it.ship == ship }) ship = pickScaffoldHost(hosts) }

    Scaffold(topBar = {
        TopAppBar(title = { Text("New project") },
            navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
            actions = { TextButton(onClick = onRefresh) { Text("Refresh") } })
    }) { pad ->
        Column(Modifier.padding(pad).imeAbove(pad).padding(16.dp).fillMaxSize()) {
            if (dispatch == null) { Text("Loading…"); return@Column }
            val error = projectNameError(name, dispatch.projects.map { it.name })
            OutlinedTextField(
                name, { name = it.trim() },
                label = { Text("Project name") },
                singleLine = true,
                isError = name.isNotEmpty() && error != null,
                supportingText = { if (name.isNotEmpty() && error != null) Text(error) },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            Text("Machine", style = MaterialTheme.typography.titleSmall)
            if (hosts.isEmpty()) {
                Text("No machine with its harness up offers new-project. Set newProject in its harness.json.",
                    color = MaterialTheme.colorScheme.error)
            }
            hosts.forEach { h ->
                Row(Modifier.fillMaxWidth().clickable { ship = h.ship }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = ship == h.ship, onClick = { ship = h.ship },
                        modifier = Modifier.semantics { contentDescription = "Machine ${h.ship}" })
                    OneLine("${io.nisfeb.reins.reins.shortShip(h.ship)}: " + (h.memFreeMb?.let { "${it} MB free" } ?: "memory unknown"))
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.clickable { github = !github }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = github, onCheckedChange = { github = it },
                    modifier = Modifier.semantics { contentDescription = "Push to GitHub" })
                Text("Push a private repo to GitHub (nisfeb)")
            }
            Spacer(Modifier.height(8.dp))
            Text("Takes 8-10 minutes: a repo, a desk, a fleet set built from the platform, and tests.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(16.dp))
            val target = ship
            Button(enabled = error == null && target != null, onClick = {
                if (target != null && error == null) onStart(target, name, github)
            }) { Text("Start") }
        }
    }
}

/**
 * Did the harness mark this run as one it may clean up? It emits
 * `{"newProject":{"cleanupEligible":true,"name":…}}` only for a run it
 * started that failed after making something; a refusal never gets it, so
 * Clean up can never delete an earlier good project of the same name.
 */
fun cleanupEligible(log: List<Pair<Long, SessionEvent>>, name: String): Boolean =
    log.any { (_, e) ->
        val raw = ((e as? SessionEvent.Output)?.content as? OutputContent.Raw)?.json ?: return@any false
        val np = runCatching { (Json.parseToJsonElement(raw) as? JsonObject)?.get("newProject") as? JsonObject }
            .getOrNull() ?: return@any false
        (np["cleanupEligible"] as? JsonPrimitive)?.booleanOrNull == true &&
            (np["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content == name
    }

/** Under a new-project run: what to do once it ends. Clean up only for an eligible failure. */
@Composable
fun ScaffoldActions(status: String, cleanupEligible: Boolean, onStartClaude: () -> Unit, onCleanup: () -> Unit) {
    when {
        status == "done" -> Button(onClick = onStartClaude, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
            Text("Start a Claude session here")
        }
        (status == "failed" || status == "killed") && cleanupEligible -> Button(onClick = onCleanup, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
            Text("Clean up")
        }
        else -> {}
    }
}
