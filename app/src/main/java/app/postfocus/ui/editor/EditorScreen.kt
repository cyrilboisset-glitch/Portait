package app.postfocus.ui.editor

import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.postfocus.core.blur.BlurModel
import app.postfocus.core.store.DepthSource
import app.postfocus.ui.MessagePane
import app.postfocus.ui.PfScaffold
import app.postfocus.ui.appViewModel
import kotlin.math.min

@Composable
fun EditorScreen(uri: Uri, onBack: () -> Unit) {
    // Clé unique par ouverture : chaque entrée dans l'éditeur a son propre ViewModel (et son contexte GPU).
    val key = remember { "editor-${System.nanoTime()}" }
    val vm = appViewModel(key = key) {
        EditorViewModel(uri, it.depth, it.depthStore, it.images, it.photos, it::newRenderer)
    }
    DisposableEffect(vm) { onDispose { vm.release() } }
    val ui by vm.state.collectAsStateWithLifecycle()

    PfScaffold(title = ui.photoName.ifEmpty { "Flou après coup" }, onBack = onBack) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            when (val p = ui.phase) {
                is EditorViewModel.Phase.Loading -> Column(
                    Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator()
                    Text(p.stage, modifier = Modifier.padding(top = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                EditorViewModel.Phase.ModelMissing -> Column(Modifier.fillMaxSize()) {
                    MessagePane(
                        title = "Modèle de profondeur absent",
                        message = "Le modèle Depth Anything V2 Small n'est pas dans l'application (voir le README : " +
                            "scripts/fetch_model.sh puis recompiler). En attendant, vous pouvez utiliser une profondeur " +
                            "de repli très simple : le bas de l'image est considéré proche, le haut lointain " +
                            "(utile pour un paysage, pas pour un portrait).",
                        actionLabel = "Utiliser le repli « sol »",
                        onAction = vm::useFallback,
                    )
                }

                is EditorViewModel.Phase.Error -> MessagePane(
                    title = "Impossible d'ouvrir la photo",
                    message = p.message,
                    actionLabel = "Réessayer",
                    onAction = { vm.load(force = false, allowFallback = false) },
                )

                EditorViewModel.Phase.Ready -> EditorContent(ui, vm)
            }
        }
    }
}

@Composable
private fun EditorContent(ui: EditorViewModel.UiState, vm: EditorViewModel) {
    Column(Modifier.fillMaxSize()) {
        PreviewArea(ui, onTap = vm::setFocusPoint, modifier = Modifier.weight(1f).fillMaxWidth())

        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Ouverture", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(BlurModel.label(ui.fNumber), style = MaterialTheme.typography.titleMedium)
            }
            Slider(
                value = BlurModel.sliderFromAperture(ui.fNumber),
                onValueChange = { vm.setAperture(BlurModel.apertureFromSlider(it)) },
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                for (stop in BlurModel.STOPS) {
                    Text(BlurModel.label(stop).removePrefix("f/"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Maintenir appuyé : affiche l'original pour comparer.
                OutlinedButton(
                    onClick = {},
                    modifier = Modifier.pointerInput(Unit) {
                        detectTapGestures(onPress = {
                            vm.setShowOriginal(true)
                            tryAwaitRelease()
                            vm.setShowOriginal(false)
                        })
                    },
                ) { Text("Maintenir : original") }
                Text("Profondeur", style = MaterialTheme.typography.labelLarge)
                Switch(checked = ui.showDepth, onCheckedChange = vm::setShowDepth)
            }

            Text(
                "Touchez l'image pour choisir le plan net." + when (ui.depthSource) {
                    DepthSource.FALLBACK_RAMP -> "  ⚠ Profondeur de repli (modèle absent) : bas = proche."
                    DepthSource.FOCUS_STACK -> "  Profondeur mesurée par la rafale macro."
                    else -> ""
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )

            if (ui.exporting) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
            ui.note?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
            }

            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = vm::export, enabled = !ui.exporting, modifier = Modifier.weight(1f)) {
                    Text("Enregistrer (pleine résolution)")
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = vm::invertDepth, enabled = !ui.exporting) { Text("Inverser la profondeur") }
                TextButton(onClick = vm::recompute, enabled = !ui.exporting) { Text("Recalculer la profondeur") }
            }
        }
    }
}

/** Image + marqueur du point net ; un toucher fixe le plan net (coordonnées converties dans l'image). */
@Composable
private fun PreviewArea(ui: EditorViewModel.UiState, onTap: (Float, Float) -> Unit, modifier: Modifier) {
    val bitmap = if (ui.showOriginal) ui.original else (ui.preview ?: ui.original)
    val imageBitmap = remember(bitmap) { bitmap?.asImageBitmap() }
    var box by remember { mutableStateOf(IntSize.Zero) }

    // Rectangle occupé par l'image dans la zone (ContentScale.Fit, centrée).
    fun fitRect(): androidx.compose.ui.geometry.Rect? {
        val b = bitmap ?: return null
        if (box.width == 0 || box.height == 0) return null
        val scale = min(box.width / b.width.toFloat(), box.height / b.height.toFloat())
        val w = b.width * scale
        val h = b.height * scale
        val left = (box.width - w) / 2f
        val top = (box.height - h) / 2f
        return androidx.compose.ui.geometry.Rect(left, top, left + w, top + h)
    }

    Box(
        modifier
            .onSizeChanged { box = it }
            .pointerInput(bitmap?.width, bitmap?.height, box) {
                detectTapGestures { pos ->
                    val r = fitRect() ?: return@detectTapGestures
                    if (r.contains(pos)) onTap((pos.x - r.left) / r.width, (pos.y - r.top) / r.height)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (imageBitmap != null) {
            Image(imageBitmap, contentDescription = "Aperçu", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        }
        Canvas(Modifier.fillMaxSize()) {
            val r = fitRect() ?: return@Canvas
            val c = Offset(r.left + ui.focusX * r.width, r.top + ui.focusY * r.height)
            drawCircle(Color.White, radius = 22.dp.toPx(), center = c, style = Stroke(width = 2.dp.toPx()))
            drawCircle(Color(0xFF7FB2FF), radius = 4.dp.toPx(), center = c)
        }
    }
}
