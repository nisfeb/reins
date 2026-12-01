package io.nisfeb.reins.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.nisfeb.reins.reins.CLIENT_PROTOCOL
import io.nisfeb.reins.reins.CLIENT_VERSION
import io.nisfeb.reins.reins.HarnessVersion

/** Something reins ships that is someone else's work, credited under its license. */
data class Credit(val what: String, val by: String, val license: String, val url: String)

/** The third-party work bundled into this platform's build, shown on the About screen. */
expect val bundledCredits: List<Credit>

/** Where the source and releases live, offered as the repo link. */
const val REINS_REPO_URL = "https://github.com/nisfeb/reins"

/**
 * The About screen's rows, as label/value pairs, assembled from what the app
 * knows: this client's version and desk protocol, the platform it runs on, the
 * connected ship and its desk protocol, and this machine's harness (version and
 * short sha) when it reports one. The harness row is omitted when [selfHarness]
 * is null. Pure, so a test can check which rows appear.
 */
fun aboutInfo(
    version: String,
    protocol: Long,
    platform: String,
    ourPatp: String,
    shipProtocol: Long?,
    selfHarness: HarnessVersion?,
): List<Pair<String, String>> = buildList {
    add("Version" to version)
    add("Protocol" to protocol.toString())
    if (platform.isNotBlank()) add("Platform" to platform)
    add("Ship" to ourPatp)
    add("Ship protocol" to (shipProtocol?.toString() ?: "unknown"))
    selfHarness?.let { h ->
        val sha = h.sha.take(7)
        add("Harness" to if (sha.isNotBlank()) "${h.version} ($sha)" else h.version)
    }
}

/**
 * The About pane: the reins mark and name, the release version shown large, and
 * a card of the app/connection info from [aboutInfo], then a link to the repo
 * and releases (opened through the platform's uri handler, as other screens do).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(
    platform: String,
    ourPatp: String,
    shipProtocol: Long?,
    selfHarness: HarnessVersion?,
    onBack: () -> Unit,
    /** Rendered inside the Settings nav: drop the Scaffold + top bar, show just the body. */
    embedded: Boolean = false,
) {
    val body: @Composable (PaddingValues) -> Unit = { pad ->
        val uri = androidx.compose.ui.platform.LocalUriHandler.current
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            ReinsLogo(size = 72.dp)
            Spacer(Modifier.height(8.dp))
            Text("reins", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            // The release version, prominent.
            Text(
                CLIENT_VERSION,
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(20.dp))
            Card(Modifier.fillMaxWidth().widthIn(max = 480.dp), shape = CornerSharp) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    aboutInfo(CLIENT_VERSION, CLIENT_PROTOCOL, platform, ourPatp, shipProtocol, selfHarness)
                        .forEach { (label, value) -> InfoRow(label, value) }
                }
            }
            Spacer(Modifier.height(16.dp))
            TextButton(onClick = { runCatching { uri.openUri(REINS_REPO_URL) } }) {
                Text("Source and releases", color = MaterialTheme.colorScheme.primary)
            }
            if (bundledCredits.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                Card(Modifier.fillMaxWidth().widthIn(max = 480.dp), shape = CornerSharp) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text("Credits", style = MaterialTheme.typography.titleMedium)
                        bundledCredits.forEach { c -> CreditRow(c) { runCatching { uri.openUri(c.url) } } }
                    }
                }
            }
        }
    }
    if (embedded) { body(PaddingValues(0.dp)); return }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text("About") },
            navigationIcon = { BackIcon(onBack) },
        )
    }) { pad -> body(pad) }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun CreditRow(c: Credit, open: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(c.what, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        Text("${c.by}. ${c.license}.", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = open, contentPadding = PaddingValues(0.dp)) {
            Text(c.url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
    }
}
