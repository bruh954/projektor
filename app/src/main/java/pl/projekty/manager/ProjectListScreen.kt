package pl.projekty.manager

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectListScreen(projects: List<Project>, vm: ProjectViewModel, onOpen: (String) -> Unit, onOpenTemplates: () -> Unit, onPlanNew: () -> Unit = {}) {
    val templates by vm.templates.collectAsState()
    var editing by remember { mutableStateOf<Project?>(null) }
    var creating by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf<ProjectStatus?>(ProjectStatus.ACTIVE) }
    var menuOpen by remember { mutableStateOf(false) }
    var showHelp by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    fun toast(msg: String) = scope.launch { snackbar.showSnackbar(msg) }

    val stamp = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        vm.importFrom(uri).fold({ toast(it) }, { toast("Błąd importu: ${it.message}") })
    }
    val exportJson = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        vm.exportTo(uri, csv = false).fold({ toast("Wyeksportowano $it projektów") }, { toast("Błąd eksportu: ${it.message}") })
    }
    var dziennikDialog by remember { mutableStateOf(false) }
    var dziennikSel by remember { mutableStateOf(setOf<String>()) }
    var dziennikDone by remember { mutableStateOf(false) }
    val exportDziennik = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        vm.exportToDziennik(uri, dziennikSel, dziennikDone)
            .fold({ toast("Wyeksportowano $it zadań do pliku dla Dziennika") }, { toast("Błąd eksportu: ${it.message}") })
    }
    val exportCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        vm.exportTo(uri, csv = true).fold({ toast("Wyeksportowano $it zadań") }, { toast("Błąd eksportu: ${it.message}") })
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Moje projekty") },
                actions = {
                    IconButton(onClick = onPlanNew) { Icon(Icons.Default.AutoAwesome, "Zaplanuj projekt z kreatorem") }
                    IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, "Menu") }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Importuj (JSON / CSV)") },
                            leadingIcon = { Icon(Icons.Default.FileDownload, null) },
                            onClick = {
                                menuOpen = false
                                importLauncher.launch(arrayOf("application/json", "text/*", "application/octet-stream", "*/*"))
                            })
                        DropdownMenuItem(
                            text = { Text("Eksportuj kopię (JSON)") },
                            leadingIcon = { Icon(Icons.Default.Backup, null) },
                            onClick = { menuOpen = false; exportJson.launch("projekty-$stamp.json") })
                        DropdownMenuItem(
                            text = { Text("Eksportuj zadania (CSV)") },
                            leadingIcon = { Icon(Icons.Default.TableChart, null) },
                            onClick = { menuOpen = false; exportCsv.launch("zadania-$stamp.csv") })
                        DropdownMenuItem(
                            text = { Text("Eksport do Dziennika") },
                            leadingIcon = { Icon(Icons.Default.EventNote, null) },
                            onClick = {
                                menuOpen = false
                                dziennikSel = projects.filter { it.status == ProjectStatus.ACTIVE }.map { it.id }.toSet()
                                dziennikDialog = true
                            })
                        DropdownMenuItem(
                            text = { Text("Szablony projektów i procesów") },
                            leadingIcon = { Icon(Icons.Default.Dashboard, null) },
                            onClick = { menuOpen = false; onOpenTemplates() })
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("Format pliku CSV – pomoc") },
                            leadingIcon = { Icon(Icons.Default.HelpOutline, null) },
                            onClick = { menuOpen = false; showHelp = true })
                    }
                }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { creating = true },
                icon = { Icon(Icons.Default.Add, null) },
                text = { Text("Nowy projekt") })
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            SummaryRow(projects)
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(filter == null, { filter = null }, { Text("Wszystkie") })
                ProjectStatus.entries.forEach { s ->
                    FilterChip(filter == s, { filter = s }, { Text(s.label) })
                }
            }
            val shown = projects.filter { filter == null || it.status == filter }
                .sortedWith(compareBy<Project> { it.deadline ?: Long.MAX_VALUE }.thenBy { it.name.lowercase() })
            if (shown.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.FolderOpen, null, Modifier.size(64.dp), tint = MaterialTheme.colorScheme.outline)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            if (projects.isEmpty()) "Brak projektów.\nDodaj pierwszy lub zaimportuj plik z menu ⋮"
                            else "Brak projektów w tym filtrze",
                            color = MaterialTheme.colorScheme.outline,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(shown, key = { it.id }) { p ->
                        ProjectCard(p, onClick = { onOpen(p.id) }, onEdit = { editing = p })
                    }
                }
            }
        }
    }

    if (creating) ProjectDialog(
        null,
        onSave = { vm.saveProject(it); creating = false; onOpen(it.id) },
        onDismiss = { creating = false },
        templates = templates.filter { it.id != Templates.PROCESS_LIBRARY_ID },
        onCreateFromTemplate = { tplId, fields -> val p = vm.createProjectFromTemplate(tplId, fields); creating = false; onOpen(p.id) }
    )
    editing?.let { p ->
        ProjectDialog(
            p,
            onSave = { vm.saveProject(it); editing = null },
            onDismiss = { editing = null },
            onDelete = { vm.deleteProject(p.id); editing = null }
        )
    }
    if (showHelp) CsvHelpDialog { showHelp = false }
    if (dziennikDialog) AlertDialog(
        onDismissRequest = { dziennikDialog = false },
        title = { Text("Eksport do Dziennika") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Zadania trafią do pliku, który wczytasz w aplikacji Dziennik. Zadania z terminem – na właściwy dzień tygodnia, " +
                    "bez terminu – do miesiąca (terminu projektu lub bieżącego). Ręczne wpisy z dzienników projektów też są w pliku.",
                    style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                if (projects.isEmpty()) Text("Brak projektów.")
                projects.forEach { p ->
                    Row(Modifier.fillMaxWidth().clickable {
                        dziennikSel = if (p.id in dziennikSel) dziennikSel - p.id else dziennikSel + p.id
                    }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(p.id in dziennikSel, null)
                        Text("${p.name} (${p.tasks.count { dziennikDone || it.status != TaskStatus.DONE }})", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Row(Modifier.fillMaxWidth().clickable { dziennikDone = !dziennikDone }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(dziennikDone, null)
                    Text("Uwzględnij zadania zrobione")
                }
            }
        },
        confirmButton = {
            TextButton(enabled = dziennikSel.isNotEmpty(), onClick = {
                dziennikDialog = false
                exportDziennik.launch("projekty-dziennik-$stamp.json")
            }) { Text("Eksportuj") }
        },
        dismissButton = { TextButton(onClick = { dziennikDialog = false }) { Text("Anuluj") } }
    )
}

@Composable
private fun SummaryRow(projects: List<Project>) {
    val allTasks = projects.flatMap { it.tasks }
    val open = allTasks.count { it.status != TaskStatus.DONE }
    val overdue = allTasks.count { it.status != TaskStatus.DONE && isOverdue(it.dueDate) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        StatCard("Aktywne", projects.count { it.status == ProjectStatus.ACTIVE }.toString(), Modifier.weight(1f))
        StatCard("Otwarte zadania", open.toString(), Modifier.weight(1f))
        StatCard("Po terminie", overdue.toString(), Modifier.weight(1f), alert = overdue > 0)
    }
}

@Composable
private fun StatCard(label: String, value: String, modifier: Modifier, alert: Boolean = false) {
    Card(
        modifier,
        colors = CardDefaults.cardColors(
            containerColor = if (alert) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer
        )
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun ProjectCard(p: Project, onClick: () -> Unit, onEdit: () -> Unit) {
    val color = projectColor(p.colorIndex)
    ElevatedCard(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.height(IntrinsicSize.Min)) {
            Box(Modifier.width(6.dp).fillMaxHeight().background(color))
            Column(Modifier.padding(16.dp).weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(p.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    IconButton(onClick = onEdit, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Edit, "Edytuj", Modifier.size(18.dp))
                    }
                }
                if (p.description.isNotBlank()) {
                    Text(p.description, style = MaterialTheme.typography.bodyMedium, maxLines = 2,
                        overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { p.progress },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                    color = color
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${p.doneCount}/${p.tasks.size} zadań · ${(p.progress * 100).toInt()}%",
                        style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                    p.deadline?.let {
                        val late = isOverdue(it) && p.status != ProjectStatus.FINISHED
                        Icon(Icons.Default.Event, null, Modifier.size(14.dp),
                            tint = if (late) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(4.dp))
                        Text(formatDate(it), style = MaterialTheme.typography.labelMedium,
                            color = if (late) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (p.status == ProjectStatus.ACTIVE && p.tasks.any { it.status != TaskStatus.DONE }) {
                    val fc = remember(p) { Scheduler.forecast(p) }
                    Scheduler.describe(fc)?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall,
                            color = if ((fc.delayDays ?: 0) > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProjectDialog(
    initial: Project?,
    onSave: (Project) -> Unit,
    onDismiss: () -> Unit,
    onDelete: (() -> Unit)? = null,
    templates: List<Project> = emptyList(),
    initialTemplateId: String? = null,
    onCreateFromTemplate: ((String, Project) -> Unit)? = null,
    title: String? = null
) {
    var templateId by remember { mutableStateOf(initialTemplateId) }
    val tpl = templates.find { it.id == templateId }
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var desc by remember { mutableStateOf(initial?.description ?: "") }
    var color by remember { mutableIntStateOf(initial?.colorIndex ?: 0) }
    var status by remember { mutableStateOf(initial?.status ?: ProjectStatus.ACTIVE) }
    var deadline by remember { mutableStateOf(initial?.deadline) }
    var confirmDelete by remember { mutableStateOf(false) }

    FormDialog(
        title = title ?: if (initial == null) "Nowy projekt" else "Edytuj projekt",
        confirmEnabled = name.isNotBlank(),
        onConfirm = {
            val base = initial ?: Project(name = name.trim())
            val result = base.copy(name = name.trim(), description = desc.trim(), colorIndex = color, status = status, deadline = deadline)
            if (templateId != null && onCreateFromTemplate != null) onCreateFromTemplate(templateId!!, result) else onSave(result)
        },
        onDismiss = onDismiss,
        onDelete = onDelete?.let { { confirmDelete = true } }
    ) {
        if (initial == null && templates.isNotEmpty() && onCreateFromTemplate != null) {
            Text("Szablon", style = MaterialTheme.typography.labelLarge)
            TemplatePicker(
                options = templates.map { it.id to it.name },
                value = templateId,
                onPick = { id ->
                    templateId = id
                    templates.find { it.id == id }?.let { t ->
                        if (name.isBlank()) name = t.name
                        color = t.colorIndex
                    }
                }
            )
            tpl?.let {
                Text("${it.tasks.size} zadań · ${it.processes.size} procesów" + if (it.description.isNotBlank()) "\n${it.description}" else "",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        OutlinedTextField(name, { name = it }, label = { Text("Nazwa") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(desc, { desc = it }, label = { Text("Opis") }, minLines = 2, modifier = Modifier.fillMaxWidth())
        DateField("Termin", deadline) { deadline = it }
        Text("Status", style = MaterialTheme.typography.labelLarge)
        ChoiceChips(ProjectStatus.entries, status, { it.label }) { status = it }
        Text("Kolor", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ProjectColors.forEachIndexed { i, c ->
                Box(
                    Modifier.size(36.dp).clip(CircleShape).background(c).clickable { color = i },
                    contentAlignment = Alignment.Center
                ) {
                    if (i == color) Icon(Icons.Default.Check, null, tint = androidx.compose.ui.graphics.Color.White)
                }
            }
        }
    }
    if (confirmDelete && onDelete != null) {
        ConfirmDialog("Usunąć projekt „${initial?.name}” wraz ze wszystkimi zadaniami i dziennikiem?", onDelete) { confirmDelete = false }
    }
}

@Composable
private fun CsvHelpDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Import z CSV") },
        text = {
            Text(
                "Zapisz arkusz (Excel, Arkusze Google) jako CSV z kolumnami:\n\n" +
                    "projekt;zadanie;status;priorytet;termin;notatki\n\n" +
                    "• status: Do zrobienia / W toku / Zrobione\n" +
                    "• priorytet: Niski / Średni / Wysoki\n" +
                    "• termin: 2026-12-31 lub 31.12.2026\n\n" +
                    "Separator ; lub , jest wykrywany automatycznie. Wymagana jest tylko kolumna „zadanie”. " +
                    "Zadania trafiają do projektu o tej samej nazwie (lub tworzony jest nowy).\n\n" +
                    "Plik JSON to pełna kopia zapasowa – import aktualizuje projekty o tym samym ID i dodaje nowe."
            )
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } }
    )
}
