package app.postfocus

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import app.postfocus.ui.HomeScreen
import app.postfocus.ui.NavState
import app.postfocus.ui.Screen
import app.postfocus.ui.capture.CaptureScreen
import app.postfocus.ui.diag.DiagnosticScreen
import app.postfocus.ui.editor.EditorScreen
import app.postfocus.ui.library.LibraryScreen
import app.postfocus.ui.macro.MacroScreen
import app.postfocus.ui.theme.PostFocusTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PostFocusTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    PostFocusRoot()
                }
            }
        }
    }
}

@Composable
private fun PostFocusRoot() {
    val nav = rememberSaveable(saver = NavState.Saver) { NavState(listOf(Screen.Home)) }
    BackHandler(enabled = nav.stack.size > 1) { nav.pop() }

    when (val screen = nav.current) {
        Screen.Home -> HomeScreen(onOpen = nav::push)
        Screen.Diagnostic -> DiagnosticScreen(onBack = { nav.pop() })
        Screen.Capture -> CaptureScreen(
            onBack = { nav.pop() },
            onOpenMacro = { nav.push(Screen.Macro) },
            onEdit = { nav.push(Screen.Editor(it.toString())) },
        )
        Screen.Macro -> MacroScreen(
            onBack = { nav.pop() },
            onEdit = { nav.push(Screen.Editor(it.toString())) },
        )
        Screen.Library -> LibraryScreen(
            onBack = { nav.pop() },
            onOpen = { nav.push(Screen.Editor(it.toString())) },
        )
        is Screen.Editor -> EditorScreen(uri = Uri.parse(screen.uri), onBack = { nav.pop() })
    }
}
