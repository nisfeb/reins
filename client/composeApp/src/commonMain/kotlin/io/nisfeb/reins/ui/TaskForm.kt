package io.nisfeb.reins.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import io.nisfeb.reins.reins.Dispatch
import io.nisfeb.reins.reins.MODELS

// The new-task form's choices, as New Session makes them: the project from
// the dispatch list, its checkout on the chosen machine as the working
// directory, the best machine with it, Claude Code, and the account default
// model.

/**
 * The working directory: [project]'s checkout on [device] from dispatch;
 * otherwise the Advanced [override], or /tmp as before when that is blank.
 */
fun taskCwd(project: String, device: String, dispatch: Dispatch?, override: String): String =
    dispatch?.projects?.firstOrNull { it.name == project }?.machines?.firstOrNull { it.ship == device }?.path
        ?: override.trim().ifBlank { "/tmp" }

/** Whether dispatch knows [project] on [device], so no working directory need be given. */
fun projectCheckedOut(project: String, device: String, dispatch: Dispatch?): Boolean =
    dispatch?.projects?.firstOrNull { it.name == project }?.machines?.any { it.ship == device } == true

/** The dispatch's best machine for [project] among [devices], or null when none has it. */
fun suggestDevice(project: String, dispatch: Dispatch?, devices: List<String>): String? =
    dispatch?.projects?.firstOrNull { it.name == project }?.machines?.firstOrNull { it.ship in devices }?.ship

/** Claude Code when the machine offers it, else its first agent. */
fun suggestAgent(agents: List<String>): String =
    if ("claude-code" in agents) "claude-code" else agents.firstOrNull().orEmpty()

/** The model as the task carries it: blank for the account's default. */
fun modelWire(choice: String): String = choice.trim().takeUnless { it.isEmpty() || it == "default" }.orEmpty()

/** Project names, most recently active first, filtered by [query] as New Session does. */
fun projectOptions(dispatch: Dispatch?, lastUsed: Map<String, Long>, query: String): List<String> =
    fuzzyFilter(sortProjects(dispatch?.projects.orEmpty(), lastUsed), query).map { it.name }

/** The model aliases matching [query], or a full claude-* id typed in as is. */
fun modelOptions(query: String): List<String> {
    val q = query.trim()
    val aliases = fuzzyFilterBy(MODELS, q) { listOf(it.first, it.second) }.map { it.first }
    // a full custom claude-* id typed in is offered as is, but only when nothing
    // matches — a partial prefix like "claude-opus" must still show the matches
    return if (q.startsWith("claude-") && aliases.isEmpty()) listOf(q) else aliases
}

/**
 * A text field that filters [options] as it is typed into, the matches in
 * a menu under it; picking one sets the field. What is typed stands too.
 */
@Composable
fun SearchPicker(
    label: String,
    value: String,
    options: (String) -> List<String>,
    onValue: (String) -> Unit,
    modifier: Modifier = Modifier,
    onPick: (String) -> Unit = onValue,
    // cap on dropdown rows: 8 suits long lists (projects); a curated list like
    // the models should pass its own size so none are hidden.
    maxShown: Int = 8,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedTextField(
            value, { onValue(it); open = true }, label = { Text(label) }, singleLine = true,
            textStyle = MaterialTheme.typography.bodySmall,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp).onFocusChanged { open = it.isFocused },
        )
        val shown = if (open) options(value).take(maxShown) else emptyList()
        DropdownMenu(
            expanded = shown.isNotEmpty() && !(shown.size == 1 && shown[0] == value),
            onDismissRequest = { open = false },
            // typing goes on in the field while the menu is up
            properties = PopupProperties(focusable = false),
        ) {
            shown.forEach { opt ->
                DropdownMenuItem(text = { OneLine(opt) }, onClick = { open = false; onPick(opt) })
            }
        }
    }
}
