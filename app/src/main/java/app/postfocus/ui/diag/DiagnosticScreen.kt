package app.postfocus.ui.diag

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.postfocus.core.diag.CameraReport
import app.postfocus.core.diag.DiagFormatter
import app.postfocus.ui.FactRow
import app.postfocus.ui.MessagePane
import app.postfocus.ui.PfScaffold
import app.postfocus.ui.appViewModel

@Composable
fun DiagnosticScreen(onBack: () -> Unit) {
    val vm = appViewModel { DiagnosticViewModel(it.diagnostics) }
    val state by vm.state.collectAsStateWithLifecycle()

    PfScaffold(title = "Diagnostic caméra", onBack = onBack) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            when (val s = state) {
                DiagnosticViewModel.State.Loading -> Column(
                    Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) { CircularProgressIndicator() }

                is DiagnosticViewModel.State.Failed -> MessagePane(
                    "Lecture impossible",
                    "Le diagnostic a échoué : ${s.message}",
                    actionLabel = "Réessayer",
                    onAction = vm::refresh,
                )

                is DiagnosticViewModel.State.Ready -> ReportList(s, onRefresh = vm::refresh)
            }
        }
    }
}

@Composable
private fun ReportList(s: DiagnosticViewModel.State.Ready, onRefresh: () -> Unit) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.padding(16.dp)) {
                    Text("${s.device.manufacturer} ${s.device.model}", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Android ${s.device.androidRelease} (API ${s.device.sdkInt}) · " +
                            "${s.cameras.size} caméra(s) visible(s) par les applications",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "Les caméras physiques d'une caméra logique ne sont lisibles que si le constructeur " +
                            "les expose aux applications tierces.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        }
        items(s.cameras, key = { it.id }) { cam ->
            CameraCard(cam, title = "Caméra ${cam.id} · ${cam.facing}")
            for (p in cam.physical) {
                Column(Modifier.padding(start = 16.dp, top = 8.dp)) {
                    CameraCard(p, title = "↳ Physique ${p.id} (dans la caméra ${cam.id})")
                }
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Texte complet (copiable)", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { copyToClipboard(context, s.text); copied = true }) {
                            Text(if (copied) "Copié ✓" else "Copier")
                        }
                        OutlinedButton(onClick = { share(context, s.text) }) { Text("Partager") }
                        OutlinedButton(onClick = onRefresh) { Text("Actualiser") }
                    }
                    // SelectionContainer : on peut aussi sélectionner un passage au doigt.
                    SelectionContainer {
                        Text(s.text, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun CameraCard(c: CameraReport, title: String) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                (if (c.isLogical) "Caméra logique (physiques : ${c.physicalIds.joinToString()})" else "Caméra simple / physique") +
                    " · niveau ${c.hardwareLevel}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            val focal = c.focalLengthsMm.firstOrNull()
            FactRow(
                "Focale",
                if (focal == null) "inconnue" else "%.1f mm".format(java.util.Locale.FRANCE, focal) +
                    (c.equivFocalMm?.let { " (≈ ${it.toInt()} mm éq.)" } ?: ""),
            )
            FactRow("Ouverture", c.apertures.firstOrNull()?.let { "f/%.1f".format(java.util.Locale.FRANCE, it) } ?: "inconnue")
            FactRow("Mise au point minimale", DiagFormatter.focusDistanceText(c.minFocusDiopters), ok = c.minFocusDiopters > 0f)
            FactRow("Mise au point manuelle", c.manualFocus.message, ok = c.manualFocus.isSupported)
            FactRow(
                "Capture RAW (DNG)",
                if (c.rawSupported) "oui · ${c.rawMaxSize}" else "non",
                ok = c.rawSupported,
            )
            FactRow(
                "Profondeur native",
                if (c.nativeDepthSupported) "oui" else "non",
                ok = c.nativeDepthSupported,
            )
            FactRow("JPEG maximal", c.jpegMaxSize?.toString() ?: "inconnu")
        }
    }
}

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("Diagnostic caméra", text))
}

private fun share(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
        putExtra(Intent.EXTRA_SUBJECT, "Diagnostic caméra PostFocus")
    }
    context.startActivity(Intent.createChooser(send, "Partager le diagnostic").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
