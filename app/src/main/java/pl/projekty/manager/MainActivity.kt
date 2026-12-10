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
    var openProjectId by rememberSaveable { mutableStateOf<String?>(null) }
    var openProcessId by rememberSaveable { mutableStateOf<String?>(null) }
    val openProject = projects.find { it.id == openProjectId }
    val openProcess = openProject?.processes?.find { it.id == openProcessId }

    when {
        openProject != null && openProcess != null -> {
            BackHandler { openProcessId = null }
            ProcessScreen(openProject, openProcess, vm, onBack = { openProcessId = null })
        }
        openProject != null -> {
            BackHandler { openProjectId = null }
            ProjectDetailScreen(
                project = openProject,
                vm = vm,
                onBack = { openProjectId = null },
                onOpenProcess = { openProcessId = it }
            )
        }
        else -> ProjectListScreen(projects = projects, vm = vm, onOpen = { openProjectId = it; openProcessId = null })
    }
}
