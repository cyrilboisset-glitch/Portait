@file:OptIn(ExperimentalMaterial3Api::class)

package app.postfocus.ui.macro

import android.net.Uri
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.postfocus.camera.CameraXController
import app.postfocus.camera.FocusMonitor
import app.postfocus.core.macro.FocusSweep
import app.postfocus.ui.CameraPermissionGate
import app.postfocus.ui.MessagePane
import app.postfocus.ui.appViewModel
import kotlinx.coroutines.delay

/** Mode macro : rafale de mise au point → profondeur réelle → flou réglable ou empilement. */
@Composable
fun MacroScreen(onBack: () -> Unit, onEdit: (Uri) -> Unit) {
    CameraPermissionGate(onBack = onBack) { MacroContent(onBack, onEdit) }
}

@Composable
private fun MacroContent(onBack: () -> Unit, onEdit: (Uri) -> Unit) {
    val vm = appViewModel { MacroViewModel(it.lensCatalog, it.photos, it.depthStore, it.macroProcessor, it.macroCacheDir) }
    val ui by vm.state.collectAsStateWithLifecycle()

    LaunchedEffect(ui.message) {
        if (ui.message != null && ui.phase == MacroViewModel.Phase.Setup) {
            delay(6000)
            vm.dismissMessage()
        }
    }

    when {
        !ui.loaded -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
        ui.lenses.isEmpty() -> MessagePane(
            title = "Mise au point manuelle indisponible",
            message = "Aucun objectif de cet appareil n'expose la mise au point manuelle (distance minimale " +
                "de mise au point nulle ou mode AF « désactivé » absent). Le mode macro ne peut pas balayer la " +
                "mise au point.\n\nRepli : prenez une photo normale (en vous approchant au plus près), puis réglez " +
                "le flou dans l'éditeur ; la profondeur sera estimée par le modèle.\n" +
                "Le diagnostic caméra détaille ce que chaque objectif permet.",
            actionLabel = "‹ Retour",
            onAction = onBack,
        )
        ui.phase == MacroViewModel.Phase.Result -> ResultPane(vm, onBack, onEdit)
        else -> CapturePane(vm, onBack)
    }
}

// ---------------------------------------------------------------------------------------------------------

@Composable
private fun CapturePane(vm: MacroViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val ui by vm.state.collectAsStateWithLifecycle()
    val controller = remember { CameraXController(context) }
    val monitor = remember { FocusMonitor() }
    val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FIT_CENTER } }

    DisposableEffect(Unit) {
        controller.startOrientationTracking()
        onDispose {
            controller.stopOrientationTracking()
            controller.unbind()
        }
    }
    // Liaison à l'objectif choisi ; l'écouteur d'aperçu sert à connaître la position réelle de l'objectif.
    LaunchedEffect(ui.selected) {
        val lens = ui.selected ?: return@LaunchedEffect
        try {
            controller.bind(owner, previewView, lens.lens, previewCallback = monitor, minimizeLatency = true)
                ?.let { vm.onCameraError(it) }
        } catch (e: Exception) {
            vm.onCameraError("Impossible d'ouvrir cet objectif : ${e.message ?: e.javaClass.simpleName}")
        }
    }

    val busy = ui.phase != MacroViewModel.Phase.Setup
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())

        Row(Modifier.fillMaxWidth().safeDrawingPadding().padding(horizontal = 8.dp).align(Alignment.TopStart)) {
            TextButton(onClick = { vm.cancel(); onBack() }) { Text("‹ Retour", color = Color.White) }
        }

        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .safeDrawingPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xCC000000))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ui.message?.let { Text(it, color = Color(0xFFFFD9A0), style = MaterialTheme.typography.bodySmall) }
            when (val p = ui.phase) {
                MacroViewModel.Phase.Setup -> SetupControls(vm, onStart = { vm.start(controller, monitor) })
                is MacroViewModel.Phase.Capturing -> {
                    Text(
                        "Rafale ${p.index + 1}/${p.total} · mise au point ${FocusSweep.cmLabel(p.diopters)}",
                        color = Color.White,
                    )
                    LinearProgressIndicator(progress = { (p.index + 1f) / p.total }, modifier = Modifier.fillMaxWidth())
                    Text("Ne bougez pas le téléphone.", color = Color.White, style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { vm.cancel() }) { Text("Annuler") }
                }
                is MacroViewModel.Phase.Processing -> {
                    Text(p.stage, color = Color.White)
                    LinearProgressIndicator(progress = { p.progress }, modifier = Modifier.fillMaxWidth())
                    OutlinedButton(onClick = { vm.cancel() }) { Text("Annuler") }
                }
                MacroViewModel.Phase.Result -> Unit
            }
        }
        if (busy) Box(Modifier.fillMaxSize()) // (l'aperçu reste visible ; les commandes sont dans le panneau)
    }
}

@Composable
private fun SetupControls(vm: MacroViewModel, onStart: () -> Unit) {
    val ui by vm.state.collectAsStateWithLifecycle()
    val lens = ui.selected ?: return
    val white = Color.White

    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (ui.lenses.size > 1) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (l in ui.lenses) {
                    FilterChip(
                        selected = l == lens,
                        onClick = { vm.selectLens(l) },
                        label = { Text("${l.lens.role.label} · dès ${FocusSweep.cmLabel(l.minDiopters)}", maxLines = 1) },
                    )
                }
            }
        }
        if (ui.rejected.isNotEmpty()) {
            Text(
                "Sans mise au point manuelle (non proposés) : " + ui.rejected.joinToString { it.role.label },
                color = Color(0xFFBBBBBB), style = MaterialTheme.typography.bodySmall,
            )
        }
        Text("Images : ${ui.frameCount}", color = white)
        Slider(
            value = ui.frameCount.toFloat(),
            onValueChange = { vm.setFrameCount(it.toInt()) },
            valueRange = FocusSweep.MIN_FRAMES.toFloat()..FocusSweep.MAX_FRAMES.toFloat(),
            steps = FocusSweep.MAX_FRAMES - FocusSweep.MIN_FRAMES - 1,
        )
        Text(
            "Plage : de ${FocusSweep.cmLabel(ui.nearDiopters)} à ${FocusSweep.cmLabel(ui.farDiopters)}",
            color = white,
        )
        RangeSlider(
            value = ui.farDiopters..ui.nearDiopters,
            onValueChange = { r -> if (r.endInclusive - r.start >= 0.3f) vm.setRange(r.start, r.endInclusive) },
            valueRange = 0f..lens.minDiopters,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Haute définition (≈ 24 Mpx, plus lent)", color = white, modifier = Modifier.weight(1f))
            Switch(checked = ui.highDefinition, onCheckedChange = vm::setHighDefinition)
        }
        Text(
            "Conseil : posez le téléphone (trépied, support) et le sujet immobile ; la rafale dure quelques secondes.",
            color = Color(0xFFBBBBBB), style = MaterialTheme.typography.bodySmall,
        )
        Button(onClick = onStart, modifier = Modifier.fillMaxWidth()) { Text("Lancer la rafale macro") }
    }
}

// ---------------------------------------------------------------------------------------------------------

@Composable
private fun ResultPane(vm: MacroViewModel, onBack: () -> Unit, onEdit: (Uri) -> Unit) {
    val ui by vm.state.collectAsStateWithLifecycle()
    val bitmap = (if (ui.showDepth) ui.depthBitmap else ui.previewBitmap)
    Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { vm.discard(); onBack() }) { Text("‹ Retour", color = Color.White) }
            Spacer(Modifier.weight(1f))
            FilterChip(selected = ui.showDepth, onClick = vm::toggleDepth, label = { Text("Voir la profondeur") })
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            bitmap?.let {
                Image(
                    it.asImageBitmap(),
                    contentDescription = if (ui.showDepth) "Carte de profondeur" else "Image empilée",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ui.message?.let { Text(it, color = Color(0xFFD7E3FF), style = MaterialTheme.typography.bodySmall) }
            Button(
                onClick = { vm.save { onEdit(it) } },
                enabled = !ui.saving,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Flou réglable (éditeur)") }
            OutlinedButton(
                onClick = { vm.save { } },
                enabled = !ui.saving && ui.savedUri == null,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (ui.savedUri == null) "Enregistrer l'empilement (net partout)" else "Empilement enregistré ✓") }
            Spacer(Modifier.height(2.dp))
            TextButton(onClick = vm::discard, modifier = Modifier.fillMaxWidth()) { Text("Nouvelle rafale", color = Color.White) }
        }
    }
}
