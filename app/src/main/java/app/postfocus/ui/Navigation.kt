package app.postfocus.ui

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.listSaver

/** Écrans de l'application. La navigation est une simple pile : pas de bibliothèque supplémentaire. */
sealed interface Screen {
    data object Home : Screen
    data object Diagnostic : Screen
    data object Capture : Screen
    data object Library : Screen
    data object Macro : Screen
    data class Editor(val uri: String) : Screen

    fun route(): String = when (this) {
        Home -> "home"
        Diagnostic -> "diag"
        Capture -> "capture"
        Library -> "library"
        Macro -> "macro"
        is Editor -> "editor|$uri"
    }

    companion object {
        fun parse(route: String): Screen = when {
            route == "diag" -> Diagnostic
            route == "capture" -> Capture
            route == "library" -> Library
            route == "macro" -> Macro
            route.startsWith("editor|") -> Editor(route.removePrefix("editor|"))
            else -> Home
        }
    }
}

class NavState(initial: List<Screen>) {
    val stack = mutableStateListOf<Screen>().apply { addAll(initial) }
    val current: Screen get() = stack.last()

    fun push(screen: Screen) { stack.add(screen) }

    /** Retire l'écran courant ; renvoie false si on est déjà à la racine. */
    fun pop(): Boolean {
        if (stack.size <= 1) return false
        stack.removeAt(stack.lastIndex)
        return true
    }

    companion object {
        /** Sauvegarde de la pile (survit à la mort du processus en arrière-plan). */
        val Saver = listSaver<NavState, String>(
            save = { nav -> nav.stack.map { it.route() } },
            restore = { routes -> NavState(routes.map { Screen.parse(it) }.ifEmpty { listOf(Screen.Home) }) },
        )
    }
}
