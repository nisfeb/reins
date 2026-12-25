package io.nisfeb.reins.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.FleetPlan
import io.nisfeb.reins.reins.MachinePlan
import io.nisfeb.reins.reins.StepState
import io.nisfeb.reins.reins.fleetSummary
import io.nisfeb.reins.reins.shortShip

/**
 * Update all: first what will change (each host's harness checkout, its
 * desk protocol and the sessions an update would end), then on Update
 * all, each host in turn with its progress (a host with sessions working
 * updates when idle, and is pending until then), and a summary at the end. Our own ship's desk is
 * deployed by hand, as the plan says.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun FleetUpdateScreen(
    plan: FleetPlan,
    steps: List<Pair<String, StepState>>,
    onStart: () -> Unit,
    onBack: () -> Unit,
    /** A run is under way: no second start. */
    running: Boolean = false,
    /** Rendered inside the Settings nav: drop the Scaffold + top bar, show just the body. */
    embedded: Boolean = false,
) {
    val byShip = steps.toMap()
    val started = steps.isNotEmpty()
    val finished = started && steps.none { (_, s) -> s is StepState.Waiting || s is StepState.Updating || s is StepState.Restarting }
    val body: @Composable (PaddingValues) -> Unit = { padding ->
        LazyColumn(
            Modifier.fillMaxSize().readable().padding(padding),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(plan.machines, key = { it.ship }) { m -> MachineCard(m, byShip[m.ship]) }
            item {
                Text(plan.shipNote, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(4.dp))
            }
            item {
                when {
                    // a run that ended (a failure to fix, a host to retry) can be run again
                    finished -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(fleetSummary(steps), style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(4.dp))
                        Button(onClick = onStart, enabled = !running) { Text("Update again") }
                    }
                    !started -> Button(onClick = onStart, enabled = plan.machines.isNotEmpty() && !running) { Text("Update all") }
                }
            }
        }
    }
    if (embedded) { body(PaddingValues(0.dp)); return }
    Scaffold(
        topBar = {
            ReinsTopBar(
                title = { Text("Fleet update") },
                navigationIcon = { BackIcon(onClick = onBack) },
            )
        },
    ) { padding -> body(padding) }
}

@Composable
private fun MachineCard(m: MachinePlan, step: StepState?) {
    ReinsCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(shortShip(m.ship), style = MaterialTheme.typography.bodyMedium)
            val harness = when {
                !m.online -> "offline"
                m.sha == null -> "harness too old to update itself"
                else -> "harness ${m.version} (${m.sha})" + if (m.shaDiffers) " · differs from the fleet" else ""
            }
            Text("$harness · desk protocol ${m.protocol ?: "?"}", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(if (m.running == 0) "no sessions running" else "${m.running} session${if (m.running == 1) "" else "s"} running",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            m.behind?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            step?.let {
                val (text, bad) = when (it) {
                    StepState.Waiting -> "waiting" to false
                    is StepState.Updating -> "updating…" to false
                    is StepState.Restarting -> "restarting" + (it.target?.let { t -> " onto $t" } ?: "") + "…" to false
                    StepState.Done -> "updated" to false
                    StepState.UpToDate ->
                        if (m.behind == null) "already up to date" to false
                        else "nothing newer on its git origin, which is behind the release: push the release there, then update again" to true
                    is StepState.Pending -> "update pending: ${it.why.removePrefix("update ready; ").removePrefix("update merged; ")}" to false
                    is StepState.Failed -> "failed: ${it.why}" to true
                    is StepState.Skipped -> "skipped: ${it.why}" to false
                }
                Text(text, style = MaterialTheme.typography.labelMedium,
                    color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            }
        }
    }
}
