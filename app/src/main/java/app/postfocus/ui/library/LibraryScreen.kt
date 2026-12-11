package app.postfocus.ui.library

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.postfocus.appContainer
import app.postfocus.core.blur.BlurModel
import app.postfocus.core.store.DepthSource
import app.postfocus.core.store.PhotoMeta
import app.postfocus.ui.MessagePane
import app.postfocus.ui.PfScaffold
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Photos déjà traitées (carte de profondeur + réglages en stockage interne) et import d'une photo
 * quelconque via le sélecteur système (aucune permission de stockage nécessaire).
 */
@Composable
fun LibraryScreen(onBack: () -> Unit, onOpen: (Uri) -> Unit) {
    val context = LocalContext.current
    val container = context.appContainer
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<PhotoMeta>?>(null) }
    var importing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { items = withContext(Dispatchers.IO) { container.depthStore.list() } }

    // Import : la photo choisie est COPIÉE dans Pictures/PostFocus (l'original n'est jamais modifié) :
    // l'accès accordé par le sélecteur système est temporaire, la copie reste ouvrable plus tard.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { picked ->
        if (picked != null) {
            importing = true
            error = null
            scope.launch {
                try {
                    val copy = withContext(Dispatchers.IO) { container.photos.importCopy(picked) }
                    onOpen(copy)
                } catch (e: Exception) {
                    error = "Import impossible : ${e.message ?: e.javaClass.simpleName}"
                } finally {
                    importing = false
                }
            }
        }
    }

    PfScaffold(title = "Mes photos", onBack = onBack) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                enabled = !importing,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (importing) "Import en cours…" else "Importer une photo de la galerie") }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            val list = items
            when {
                list == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                list.isEmpty() -> MessagePane(
                    "Aucune photo traitée",
                    "Prenez une photo avec PostFocus (ou importez-en une) : elle apparaîtra ici avec sa carte de profondeur.",
                )
                else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(list, key = { it.photoName }) { meta -> PhotoRow(meta, onOpen) }
                }
            }
        }
    }
}

@Composable
private fun PhotoRow(meta: PhotoMeta, onOpen: (Uri) -> Unit) {
    val container = LocalContext.current.appContainer
    var thumb by remember(meta.photoUri) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(meta.photoUri) {
        thumb = withContext(Dispatchers.IO) { container.photos.loadThumbnail(Uri.parse(meta.photoUri), 192) }
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth().clickable { onOpen(Uri.parse(meta.photoUri)) },
    ) {
        Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(72.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                thumb?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            }
            Column {
                Text(meta.photoName, style = MaterialTheme.typography.titleSmall)
                Text(
                    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(meta.createdAtMs)) +
                        " · ${BlurModel.label(meta.fNumber)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    when (meta.depthSource) {
                        DepthSource.FOCUS_STACK -> "Profondeur : rafale macro"
                        DepthSource.FALLBACK_RAMP -> "Profondeur : repli (modèle absent)"
                        else -> "Profondeur : modèle Depth Anything V2"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
