package app.postfocus.ui.capture

import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.postfocus.camera.CameraXController
import app.postfocus.depth.DepthRepository
import app.postfocus.ui.CameraPermissionGate
import app.postfocus.ui.appViewModel
import kotlinx.coroutines.delay

/** Anneau de mise au point affiché brièvement après un toucher. */
private data class FocusRing(val at: Offset, val ok: Boolean?, val token: Long)

@Composable
fun CaptureScreen(
    onBack: () -> Unit,
    onOpenMacro: () -> Unit,
    onEdit: (android.net.Uri) -> Unit,
) {
    CameraPermissionGate(onBack = onBack) {
        CaptureContent(onBack, onOpenMacro, onEdit)
    }
}

@Composable
private fun CaptureContent(
    onBack: () -> Unit,
    onOpenMacro: () -> Unit,
    onEdit: (android.net.Uri) -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val vm = appViewModel { CaptureViewModel(it.photos, it.lensCatalog, it.depth) }
    val ui by vm.state.collectAsStateWithLifecycle()
    val depthStatus by vm.depthStatus.collectAsStateWithLifecycle()

    val controller = remember { CameraXController(context) }
    val previewView = remember {
        PreviewView(context).apply { scaleType = PreviewView.ScaleType.FIT_CENTER }
    }
    var ring by remember { mutableStateOf<FocusRing?>(null) }

    DisposableEffect(Unit) {
        controller.startOrientationTracking()
        onDispose {
            controller.stopOrientationTracking()
            controller.unbind()
        }
    }

    // (Re)liaison de la caméra à chaque changement d'objectif.
    LaunchedEffect(ui.lensesLoaded, ui.selected, ui.rawEnabled) {
        if (!ui.lensesLoaded) return@LaunchedEffect
        try {
            controller.bind(owner, previewView, ui.selected, rawJpeg = ui.rawEnabled)?.let { vm.onError(it) }
            vm.onRawSupport(controller.rawSupported)
            if (ui.rawEnabled && !controller.rawActive) {
                vm.setRawEnabled(false)
                vm.onError("DNG indisponible avec cette version de CameraX : JPEG seul.")
            }
        } catch (e: Exception) {
            vm.onError("Impossible d'ouvrir cet objectif : ${e.message ?: e.javaClass.simpleName}")
        }
    }
    LaunchedEffect(ring?.token) {
        if (ring != null) {
            delay(1500)
            ring = null
        }
    }
    LaunchedEffect(ui.message) {
        if (ui.message != null) {
            delay(3500)
            vm.dismissMessage()
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())

        // Calque de gestes : toucher = mise au point + exposition à cet endroit.
        Box(
            Modifier.fillMaxSize().pointerInput(Unit) {
                detectTapGestures { offset ->
                    val token = System.nanoTime()
                    ring = FocusRing(offset, null, token)
                    controller.focusAt(previewView, offset.x, offset.y) { ok ->
                        if (ring?.token == token) ring = FocusRing(offset, ok, token)
                    }
                }
            },
        )
        ring?.let { r ->
            Canvas(Modifier.fillMaxSize()) {
                val color = when (r.ok) {
                    true -> Color(0xFF8FE3A2)
                    false -> Color(0xFFFFB4A8)
                    null -> Color.White
                }
                drawCircle(color, radius = 38.dp.toPx(), center = r.at, style = Stroke(width = 2.5.dp.toPx()))
            }
        }

        // Barre du haut.
        Row(
            Modifier.fillMaxWidth().safeDrawingPadding().padding(horizontal = 8.dp).align(Alignment.TopStart),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) { Text("‹ Retour", color = Color.White) }
            if (ui.rawSupported) {
                FilterChip(
                    selected = ui.rawEnabled,
                    onClick = { vm.setRawEnabled(!ui.rawEnabled) },
                    label = { Text(if (ui.rawEnabled) "DNG + JPEG" else "JPEG") },
                )
            }
            TextButton(onClick = onOpenMacro) { Text("Macro ›", color = Color.White) }
        }

        // Bas : message, choix d'objectif, miniature + déclencheur.
        Column(
            Modifier.fillMaxWidth().safeDrawingPadding().align(Alignment.BottomCenter).padding(bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ui.message?.let {
                Text(
                    it,
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(Color(0xAA000000)).padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
            depthStatusText(depthStatus)?.let {
                Text(
                    it,
                    color = Color(0xFFD7E3FF),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(Color(0x88000000)).padding(horizontal = 12.dp, vertical = 5.dp),
                )
            }
            if (ui.lensesLoaded && ui.lenses.isEmpty()) {
                Text(
                    "Aucun objectif arrière détecté : caméra par défaut utilisée.",
                    color = Color.White,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (ui.lenses.size > 1) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (lens in ui.lenses) {
                        FilterChip(
                            selected = lens == ui.selected,
                            onClick = { vm.selectLens(lens) },
                            label = { Text("${lens.role.label} · ${lens.equivMm.toInt()} mm", maxLines = 1) },
                        )
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 32.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Miniature de la dernière photo → ouvre l'éditeur de flou.
                Box(
                    Modifier.size(56.dp).clip(RoundedCornerShape(10.dp)).background(Color(0x33FFFFFF))
                        .clickable(enabled = ui.lastUri != null) { ui.lastUri?.let(onEdit) },
                    contentAlignment = Alignment.Center,
                ) {
                    ui.lastThumb?.let {
                        Image(it.asImageBitmap(), contentDescription = "Dernière photo", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    }
                }
                // Déclencheur.
                Box(
                    Modifier.size(78.dp).clip(CircleShape).border(4.dp, Color.White, CircleShape).padding(7.dp)
                        .clip(CircleShape).background(if (ui.capturing) Color.Gray else Color.White)
                        .clickable(enabled = !ui.capturing) {
                            vm.onCaptureStarted()
                            val name = vm.newPhotoName()
                            if (ui.rawEnabled && controller.rawActive) {
                                controller.takeRawJpeg(
                                    dng = vm.dngOptions(name),
                                    jpeg = vm.jpegOptions(name),
                                    onSaved = { vm.onRawSaved(name) },
                                    onError = { msg -> vm.onError(msg) },
                                )
                            } else {
                                controller.takePhoto(
                                    vm.jpegOptions(name),
                                    onSaved = { uri -> vm.onSaved(uri) },
                                    onError = { msg -> vm.onError(msg) },
                                )
                            }
                        },
                )
                Box(Modifier.size(56.dp)) // équilibre visuel
            }
        }
    }
}

/** Texte d'état du calcul de profondeur (null = rien à afficher). */
private fun depthStatusText(s: DepthRepository.Status): String? = when (s) {
    DepthRepository.Status.Idle -> null
    is DepthRepository.Status.Working -> "Profondeur : ${s.stage}"
    is DepthRepository.Status.Done -> "Profondeur prête ✓ (${s.photoName})"
    DepthRepository.Status.ModelMissing -> "Modèle de profondeur absent : photo enregistrée, voir le README (scripts/fetch_model.sh)"
    is DepthRepository.Status.Failed -> "Profondeur indisponible : ${s.message}"
}
