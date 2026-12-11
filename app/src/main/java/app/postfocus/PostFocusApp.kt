package app.postfocus

import android.app.Application
import android.content.Context
import app.postfocus.camera.LensCatalog
import app.postfocus.data.PhotoRepository
import app.postfocus.diag.CameraDiagnosticsRepository

/** Conteneur d'objets partagés (repositories) : une « injection de dépendances » volontairement simple. */
class AppContainer(context: Context) {
    val diagnostics = CameraDiagnosticsRepository(context)
    val photos = PhotoRepository(context)
    val lensCatalog = LensCatalog(context)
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
