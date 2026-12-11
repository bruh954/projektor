package pl.projekty.manager

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {
    /** Zwiększane, gdy aplikację otwarto z powiadomienia – przełącza na zakładkę Asystent. */
    private val openAssistant = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Reminders.ensureChannel(this)
        Reminders.schedule(this)
        HabitStore.scheduleAll(this)
        if (intent?.getBooleanExtra(Reminders.EXTRA_OPEN_ASSISTANT, false) == true) openAssistant.intValue++
        setContent {
            val dark = isSystemInDarkTheme()
            MaterialTheme(
                colorScheme = if (dark) darkColorScheme(primary = Color(0xFF9FA8DA))
                else lightColorScheme(primary = Color(0xFF3F51B5))
            ) {
                App(openAssistant = openAssistant.intValue)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(Reminders.EXTRA_OPEN_ASSISTANT, false)) openAssistant.intValue++
    }
}

private const val TAB_ASSISTANT = 0
private const val TAB_PROJECTS = 1
private const val TAB_TEMPLATES = 2
private const val NEW_PLAN = "__new__"

@Composable
fun App(vm: ProjectViewModel = viewModel(), openAssistant: Int = 0) {
    val projects by vm.projects.collectAsState()
    val templates by vm.templates.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(TAB_ASSISTANT) }
    var openProjectId by rememberSaveable { mutableStateOf<String?>(null) }
    var openProcessId by rememberSaveable { mutableStateOf<String?>(null) }
    /** Kreator planowania: null = zamknięty, NEW_PLAN = nowy projekt, inaczej ID projektu. */
    var wizardFor by rememberSaveable { mutableStateOf<String?>(null) }
    var review by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(openAssistant) {
        if (openAssistant > 0) { tab = TAB_ASSISTANT; openProjectId = null; openProcessId = null; wizardFor = null; review = false }
    }

    // Otwarty „projekt” może być zwykłym projektem albo szablonem (w tym biblioteką szablonów procesów)
    val openTemplate = templates.find { it.id == openProjectId }
    val openProject = projects.find { it.id == openProjectId } ?: openTemplate
    val openProcess = openProject?.processes?.find { it.id == openProcessId }

    fun closeProject() {
        openProjectId = null; openProcessId = null
    }

    // --- morale: pochwały po zadaniach i gratulacje po kamieniach milowych ---
    val celebration by vm.celebration.collectAsState()
    val cheer by vm.cheer.collectAsState()
    val ctx = LocalContext.current
    LaunchedEffect(cheer) {
        cheer?.let { Toast.makeText(ctx, it, Toast.LENGTH_LONG).show(); vm.cheerShown() }
    }
    celebration?.let { c ->
        val proj = projects.find { it.id == c.projectId }
        AlertDialog(
            onDismissRequest = { vm.dismissCelebration() },
            icon = { Text(c.emoji, fontSize = 48.sp) },
            title = { Text(c.title, textAlign = TextAlign.Center) },
            text = { Text(c.text, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) },
            confirmButton = { TextButton(onClick = { vm.dismissCelebration() }) { Text("Dalej! 💪") } },
            dismissButton = {
                if (proj != null && proj.tasks.isNotEmpty() && proj.tasks.all { it.status == TaskStatus.DONE } && proj.status != ProjectStatus.FINISHED)
                    TextButton(onClick = { vm.saveProject(proj.copy(status = ProjectStatus.FINISHED)); vm.dismissCelebration() }) { Text("Zamknij projekt") }
            }
        )
    }

    when {
        wizardFor != null -> {
            val initial = if (wizardFor == NEW_PLAN) null else (projects.find { it.id == wizardFor } ?: templates.find { it.id == wizardFor })
            PlanningWizard(vm, initial) { savedId ->
                val wasNew = wizardFor == NEW_PLAN
                wizardFor = null
                if (savedId != null && wasNew) { openProjectId = savedId; openProcessId = null }
            }
        }
        review -> {
            BackHandler { review = false }
            ReviewScreen(vm) { review = false }
        }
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
                isTemplate = openTemplate != null,
                onPlan = { wizardFor = openProject.id }
            )
        }
        else -> MainTabs(tab, onSelect = { tab = it }) {
            if (tab != TAB_ASSISTANT) BackHandler { tab = TAB_ASSISTANT }
            when (tab) {
                TAB_ASSISTANT -> AssistantScreen(
                    vm = vm,
                    onOpenProject = { openProjectId = it; openProcessId = null },
                    onPlan = { wizardFor = it ?: NEW_PLAN },
                    onReview = { review = true }
                )
                TAB_TEMPLATES -> TemplatesScreen(
                    vm = vm,
                    onBack = null,
                    onEditProjectTemplate = { openProjectId = it; openProcessId = null },
                    onEditProcessTemplate = { openProjectId = Templates.PROCESS_LIBRARY_ID; openProcessId = it },
                    onOpenProject = { tab = TAB_PROJECTS; openProjectId = it; openProcessId = null },
                    onOpenProcess = { pid, id -> tab = TAB_PROJECTS; openProjectId = pid; openProcessId = id }
                )
                else -> ProjectListScreen(
                    projects = projects, vm = vm,
                    onOpen = { openProjectId = it; openProcessId = null },
                    onOpenTemplates = { tab = TAB_TEMPLATES },
                    onPlanNew = { wizardFor = NEW_PLAN }
                )
            }
        }
    }
}

/** Ekran główny z dolnym paskiem: Asystent | Projekty | Szablony. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MainTabs(selected: Int, onSelect: (Int) -> Unit, content: @Composable () -> Unit) {
    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(selected = selected == TAB_ASSISTANT, onClick = { onSelect(TAB_ASSISTANT) },
                    icon = { Icon(Icons.Default.AutoAwesome, null) }, label = { Text("Asystent") })
                NavigationBarItem(selected = selected == TAB_PROJECTS, onClick = { onSelect(TAB_PROJECTS) },
                    icon = { Icon(Icons.Default.Folder, null) }, label = { Text("Projekty") })
                NavigationBarItem(selected = selected == TAB_TEMPLATES, onClick = { onSelect(TAB_TEMPLATES) },
                    icon = { Icon(Icons.Default.Dashboard, null) }, label = { Text("Szablony") })
            }
        }
    ) { padding ->
        Box(Modifier.padding(padding).consumeWindowInsets(padding)) { content() }
    }
}
