package pl.projekty.manager

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark = isSystemInDarkTheme()
            MaterialTheme(
                colorScheme = if (dark) darkColorScheme(primary = Color(0xFF9FA8DA))
                else lightColorScheme(primary = Color(0xFF3F51B5))
            ) {
                App()
            }
        }
    }
}

@Composable
fun App(vm: ProjectViewModel = viewModel()) {
    val projects by vm.projects.collectAsState()
    val templates by vm.templates.collectAsState()
    var showTemplates by rememberSaveable { mutableStateOf(false) }
    var openProjectId by rememberSaveable { mutableStateOf<String?>(null) }
    var openProcessId by rememberSaveable { mutableStateOf<String?>(null) }

    // Otwarty „projekt” może być zwykłym projektem albo szablonem (w tym biblioteką szablonów procesów)
    val openTemplate = templates.find { it.id == openProjectId }
    val openProject = projects.find { it.id == openProjectId } ?: openTemplate
    val openProcess = openProject?.processes?.find { it.id == openProcessId }

    fun closeProject() {
        openProjectId = null; openProcessId = null
    }

    when {
        openProject != null && openProcess != null -> {
            val back: () -> Unit = {
                openProcessId = null
                // szablon procesu otwieramy bezpośrednio z listy szablonów – wracamy do niej
                if (openProject.id == Templates.PROCESS_LIBRARY_ID) { openProjectId = null }
            }
            BackHandler(onBack = back)
            ProcessScreen(openProject, openProcess, vm, onBack = back)
        }
        openProject != null -> {
            BackHandler { closeProject() }
            ProjectDetailScreen(
                project = openProject,
                vm = vm,
                onBack = { closeProject() },
                onOpenProcess = { openProcessId = it },
                isTemplate = openTemplate != null
            )
        }
        showTemplates -> {
            BackHandler { showTemplates = false }
            TemplatesScreen(
                vm = vm,
                onBack = { showTemplates = false },
                onEditProjectTemplate = { openProjectId = it; openProcessId = null },
                onEditProcessTemplate = { openProjectId = Templates.PROCESS_LIBRARY_ID; openProcessId = it },
                onOpenProject = { showTemplates = false; openProjectId = it; openProcessId = null },
                onOpenProcess = { pid, id -> showTemplates = false; openProjectId = pid; openProcessId = id }
            )
        }
        else -> ProjectListScreen(
            projects = projects, vm = vm,
            onOpen = { openProjectId = it; openProcessId = null },
            onOpenTemplates = { showTemplates = true }
        )
    }
}
