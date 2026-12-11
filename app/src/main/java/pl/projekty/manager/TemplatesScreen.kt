package pl.projekty.manager

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TemplatesScreen(
    vm: ProjectViewModel,
    onBack: (() -> Unit)?,
    onEditProjectTemplate: (String) -> Unit,
    onEditProcessTemplate: (String) -> Unit,
    onOpenProject: (String) -> Unit,
    onOpenProcess: (projectId: String, processId: String) -> Unit
) {
    val templates by vm.templates.collectAsState()
    val projects by vm.projects.collectAsState()
    val projectTemplates = templates.filter { it.id != Templates.PROCESS_LIBRARY_ID }
    val processTemplates = templates.find { it.id == Templates.PROCESS_LIBRARY_ID }?.processes.orEmpty()

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    var newProjectTpl by remember { mutableStateOf(false) }
    var newProcessTpl by remember { mutableStateOf(false) }
    var useProjectTpl by remember { mutableStateOf<Project?>(null) }
    var useProcessTpl by remember { mutableStateOf<Process?>(null) }
    var deleteProjectTpl by remember { mutableStateOf<Project?>(null) }
    var deleteProcessTpl by remember { mutableStateOf<Process?>(null) }
    var confirmRestore by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("Szablony") },
                    navigationIcon = { if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Wstecz") } },
                    actions = {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Menu") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text("Przywróć wbudowane szablony") }, { menu = false; confirmRestore = true },
                                leadingIcon = { Icon(Icons.Default.Restore, null) })
                        }
                    }
                )
                TabRow(selectedTabIndex = tab) {
                    Tab(tab == 0, { tab = 0 }, text = { Text("Projekty (${projectTemplates.size})") })
                    Tab(tab == 1, { tab = 1 }, text = { Text("Procesy (${processTemplates.size})") })
                }
            }
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { if (tab == 0) newProjectTpl = true else newProcessTpl = true },
                icon = { Icon(Icons.Default.Add, null) },
                text = { Text(if (tab == 0) "Nowy szablon projektu" else "Nowy szablon procesu") })
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            if (tab == 0) {
                if (projectTemplates.isEmpty()) EmptyInfo("Brak szablonów projektów.\nDodaj własny (+) lub zapisz istniejący projekt jako szablon (ikona zakładki w projekcie).")
                else LazyColumn(contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(projectTemplates, key = { it.id }) { t ->
                        TemplateCard(
                            title = t.name,
                            subtitle = "${t.tasks.size} zadań · ${t.processes.size} procesów",
                            description = t.description,
                            dotColor = projectColor(t.colorIndex),
                            onEdit = { onEditProjectTemplate(t.id) },
                            onUse = { useProjectTpl = t },
                            onDelete = { deleteProjectTpl = t }
                        )
                    }
                }
            } else {
                if (processTemplates.isEmpty()) EmptyInfo("Brak szablonów procesów.\nDodaj własny (+) lub zapisz proces z projektu jako szablon (menu ⋮ w procesie).")
                else LazyColumn(contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(processTemplates, key = { it.id }) { p ->
                        TemplateCard(
                            title = p.name,
                            subtitle = "${p.nodes.count { it.type == NodeType.TASK }} kroków · ${p.nodes.count { it.type.isGateway }} bramek",
                            description = p.description,
                            dotColor = MaterialTheme.colorScheme.primary,
                            onEdit = { onEditProcessTemplate(p.id) },
                            onUse = { useProcessTpl = p },
                            onDelete = { deleteProcessTpl = p }
                        )
                    }
                }
            }
        }
    }

    // --- nowy szablon projektu (pusty) ---
    if (newProjectTpl) ProjectDialog(
        null, title = "Nowy szablon projektu",
        onSave = { vm.saveTemplate(it); newProjectTpl = false; onEditProjectTemplate(it.id) },
        onDismiss = { newProjectTpl = false }
    )
    // --- nowy szablon procesu ---
    if (newProcessTpl) {
        var name by remember { mutableStateOf("") }
        FormDialog("Nowy szablon procesu", name.isNotBlank(), onConfirm = {
            val id = vm.addProcessFromTemplate(vm.processLibraryId, null, name.trim())
            newProcessTpl = false; onEditProcessTemplate(id)
        }, onDismiss = { newProcessTpl = false }) {
            OutlinedTextField(name, { name = it }, label = { Text("Nazwa") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
    }
    // --- użycie szablonu projektu ---
    useProjectTpl?.let { t ->
        ProjectDialog(
            null, title = "Nowy projekt z szablonu",
            onSave = {}, onDismiss = { useProjectTpl = null },
            templates = projectTemplates, initialTemplateId = t.id,
            onCreateFromTemplate = { id, fields ->
                val p = vm.createProjectFromTemplate(id, fields); useProjectTpl = null; onOpenProject(p.id)
            }
        )
    }
    // --- użycie szablonu procesu: wybór projektu ---
    useProcessTpl?.let { tpl ->
        var target by remember { mutableStateOf(projects.firstOrNull()?.id) }
        var name by remember { mutableStateOf(tpl.name) }
        FormDialog("Dodaj proces do projektu", name.isNotBlank() && target != null, onConfirm = {
            val pid = target!!
            val id = vm.addProcessFromTemplate(pid, tpl.id, name.trim())
            useProcessTpl = null; onOpenProcess(pid, id)
        }, onDismiss = { useProcessTpl = null }) {
            if (projects.isEmpty()) Text("Najpierw utwórz projekt.")
            else {
                Text("Projekt", style = MaterialTheme.typography.labelLarge)
                TemplatePicker(projects.map { it.id to it.name }, target, emptyLabel = "— wybierz —") { target = it }
                OutlinedTextField(name, { name = it }, label = { Text("Nazwa procesu") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        }
    }
    deleteProjectTpl?.let { t ->
        ConfirmDialog("Usunąć szablon „${t.name}”? Projekty utworzone z niego zostaną bez zmian.", { vm.deleteProject(t.id) }) { deleteProjectTpl = null }
    }
    deleteProcessTpl?.let { p ->
        ConfirmDialog("Usunąć szablon procesu „${p.name}”?", { vm.deleteProcess(Templates.PROCESS_LIBRARY_ID, p.id) }) { deleteProcessTpl = null }
    }
    if (confirmRestore) AlertDialog(
        onDismissRequest = { confirmRestore = false },
        title = { Text("Przywrócić wbudowane szablony?") },
        text = { Text("Wbudowane szablony wrócą do oryginalnej postaci (Twoje zmiany w nich zostaną nadpisane). Twoje własne szablony pozostaną.") },
        confirmButton = { TextButton(onClick = {
            vm.restoreBuiltInTemplates(); confirmRestore = false
            scope.launch { snackbar.showSnackbar("Przywrócono wbudowane szablony") }
        }) { Text("Przywróć") } },
        dismissButton = { TextButton(onClick = { confirmRestore = false }) { Text("Anuluj") } }
    )
}

@Composable
private fun TemplateCard(
    title: String, subtitle: String, description: String, dotColor: androidx.compose.ui.graphics.Color,
    onEdit: () -> Unit, onUse: () -> Unit, onDelete: () -> Unit
) {
    ElevatedCard(Modifier.fillMaxWidth().clickable(onClick = onEdit)) {
        Column(Modifier.padding(start = 16.dp, top = 12.dp, end = 8.dp, bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).clip(CircleShape).background(dotColor))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(subtitle, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (description.isNotBlank()) Text(description, style = MaterialTheme.typography.bodySmall, maxLines = 2,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDelete) { Text("Usuń", color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onEdit) { Text("Edytuj") }
                FilledTonalButton(onClick = onUse) { Text("Użyj") }
            }
        }
    }
}
