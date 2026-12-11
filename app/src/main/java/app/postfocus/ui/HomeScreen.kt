package app.postfocus.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun HomeScreen(onOpen: (Screen) -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Spacer(Modifier.height(24.dp))
        Text("PostFocus", style = MaterialTheme.typography.displaySmall)
        Text(
            "Photographiez net, choisissez la mise au point et l'ouverture après coup.\n" +
                "100 % hors ligne.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        Button(onClick = { onOpen(Screen.Capture) }, modifier = Modifier.fillMaxWidth()) {
            Text("Prendre une photo")
        }
        Button(onClick = { onOpen(Screen.Library) }, modifier = Modifier.fillMaxWidth()) {
            Text("Retoucher le flou d'une photo")
        }
        Button(onClick = { onOpen(Screen.Macro) }, modifier = Modifier.fillMaxWidth()) {
            Text("Mode macro (rafale de mise au point)")
        }
        OutlinedButton(onClick = { onOpen(Screen.Diagnostic) }, modifier = Modifier.fillMaxWidth()) {
            Text("Diagnostic caméra")
        }
    }
}
