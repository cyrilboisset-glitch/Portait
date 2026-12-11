package app.postfocus

import android.app.Application
import android.content.Context
import app.postfocus.camera.LensCatalog
import app.postfocus.data.PhotoRepository
import app.postfocus.data.DepthStore
import app.postfocus.data.ImageLoader
import app.postfocus.depth.DepthEstimator
import app.postfocus.depth.DepthRepository
import app.postfocus.diag.CameraDiagnosticsRepository
import app.postfocus.macro.MacroProcessor
import app.postfocus.render.GlBlurRenderer
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Conteneur d'objets partagés (repositories) : une « injection de dépendances » volontairement simple. */
class AppContainer(private val context: Context) {
    val diagnostics = CameraDiagnosticsRepository(context)
    val photos = PhotoRepository(context)
    val lensCatalog = LensCatalog(context)
    val images = ImageLoader(context)
    val depthStore = DepthStore(context)
    val depthEstimator = DepthEstimator(context)

    /** Portée « application » : les calculs de profondeur survivent à la fermeture d'un écran. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val depth = DepthRepository(depthStore, depthEstimator, images, photos, appScope)

    /** Traitement des rafales macro (OpenCV) et dossier temporaire de leurs images (cache : purgé par le système). */
    val macroProcessor = MacroProcessor(images)
    val macroCacheDir = File(context.cacheDir, "macro")

    /** Un moteur de rendu GPU par écran (chaque instance a son propre contexte EGL). */
    fun newRenderer() = GlBlurRenderer(context)
}

class PostFocusApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

val Context.appContainer: AppContainer
    get() = (applicationContext as PostFocusApp).container
