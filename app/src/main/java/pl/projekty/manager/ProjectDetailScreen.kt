package pl.projekty.manager

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

private enum class DetailTab(val label: String) { TASKS("Zadania"), PLAN("Plan"), PROCESSES("Procesy"), JOURNAL("Dziennik") }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectDetailScreen(project: Project, vm: ProjectViewModel, onBack: () -> Unit, onOpenProcess: (String) -> Unit, isTemplate: Boolean = false, onPlan: () -> Unit = {}) {
    val templates by vm.templates.collectAsState()
    val processTemplates = templates.find { it.id == Templates.PROCESS_LIBRARY_ID }?.processes.orEmpty()
    val tabs = if (isTemplate) listOf(DetailTab.TASKS, DetailTab.PLAN, DetailTab.PROCESSES) else DetailTab.entries
    var saveAsTemplate by remember { mutableStateOf(false) }
    var tab by rememberSaveable { mutableStateOf(DetailTab.TASKS) }
    var editProject by remember { mutableStateOf(false) }
    var taskDialog by remember { mutableStateOf<Task?>(null) }
    var newTask by remember { mutableStateOf(false) }
    var logDialog by remember { mutableStateOf<LogEntry?>(null) }
    var newLog by remember { mutableStateOf(false) }
    var newProcess by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val color = projectColor(project.colorIndex)

    val importBpmn = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        val r = vm.importBpmn(uri, project.id)
        scope.launch { snackbar.showSnackbar(r.getOrElse { "Błąd importu: ${it.message}" }) }
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text((if (isTemplate) "Szablon: " else "") + project.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Wstecz") } },
                    actions = {
                        if (tab == DetailTab.PROCESSES) IconButton(onClick = { importBpmn.launch(arrayOf("*/*")) }) {
                            Icon(Icons.Default.FileDownload, "Importuj .bpmn")
                        }
                        if (!isTemplate) IconButton(onClick = { saveAsTemplate = true }) { Icon(Icons.Default.BookmarkAdd, "Zapisz jako szablon") }
                        IconButton(onClick = { editProject = true }) { Icon(Icons.Default.Edit, "Edytuj projekt") }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = color, titleContentColor = Color.White,
                        navigationIconContentColor = Color.White, actionIconContentColor = Color.White)
                )
                TabRow(selectedTabIndex = tabs.indexOf(tab).coerceAtLeast(0)) {
                    tabs.forEach { t ->
                        Tab(selected = tab == t, onClick = { tab = t }, text = {
                            Text(when (t) {
                                DetailTab.TASKS -> "${t.label} (${project.tasks.size})"
                                DetailTab.PROCESSES -> "${t.label} (${project.processes.size})"
                                DetailTab.JOURNAL, DetailTab.PLAN -> t.label
                            })
                        })
                    }
                }
            }
        },
        floatingActionButton = {
            if (tab == DetailTab.PLAN) ExtendedFloatingActionButton(onClick = onPlan, icon = { Icon(Icons.Default.AutoAwesome, null) },
                text = { Text(if (project.hasPlan) "Kreator planu" else "Zaplanuj z kreatorem") })
            else FloatingActionButton(onClick = {
                when (tab) { DetailTab.TASKS -> newTask = true; DetailTab.PROCESSES -> newProcess = true; DetailTab.JOURNAL -> newLog = true; DetailTab.PLAN -> onPlan() }
            }) { Icon(Icons.Default.Add, "Dodaj") }
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (tab) {
                DetailTab.TASKS -> TasksTab(project, vm) { taskDialog = it }
                DetailTab.PLAN -> PlanTab(project, vm, onPlan) { msg -> scope.launch { snackbar.showSnackbar(msg) } }
                DetailTab.PROCESSES -> ProcessesTab(project, onOpenProcess)
                DetailTab.JOURNAL -> JournalTab(project) { logDialog = it }
            }
        }
    }

    if (saveAsTemplate) {
        var name by remember { mutableStateOf(project.name) }
        FormDialog("Zapisz jako szablon", name.isNotBlank(), onConfirm = {
            vm.saveProjectAsTemplate(project.id, name.trim()); saveAsTemplate = false
            scope.launch { snackbar.showSnackbar("Zapisano szablon „${name.trim()}”") }
        }, onDismiss = { saveAsTemplate = false }) {
            OutlinedTextField(name, { name = it }, label = { Text("Nazwa szablonu") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Text("Szablon zachowa zadania (jako „do zrobienia”, bez terminów) i procesy. Dziennik nie jest kopiowany.",
                style = MaterialTheme.typography.bodySmall)
        }
    }
    if (editProject) ProjectDialog(project, onSave = { if (isTemplate) vm.saveTemplate(it) else vm.saveProject(it); editProject = false },
        onDismiss = { editProject = false }, title = if (isTemplate) "Edytuj szablon" else null,
        onDelete = { vm.deleteProject(project.id); editProject = false; onBack() })
    if (newTask) TaskDialog(null, { vm.saveTask(project.id, it); newTask = false }, { newTask = false },
        others = project.tasks, milestones = project.milestones)
    taskDialog?.let { t ->
        TaskDialog(t, { vm.saveTask(project.id, it); taskDialog = null }, { taskDialog = null },
            others = project.tasks, milestones = project.milestones,
            onDelete = { vm.deleteTask(project.id, t.id); taskDialog = null })
    }
    if (newLog) LogDialog(null, { vm.saveLogEntry(project.id, it); newLog = false }, { newLog = false })
    logDialog?.let { e ->
        LogDialog(e, { vm.saveLogEntry(project.id, it); logDialog = null }, { logDialog = null },
            onDelete = { vm.deleteLogEntry(project.id, e.id); logDialog = null })
    }
    if (newProcess) {
        var name by remember { mutableStateOf("") }
        var tplId by remember { mutableStateOf<String?>(null) }
        FormDialog("Nowy proces", name.isNotBlank(), onConfirm = {
            val id = vm.addProcessFromTemplate(project.id, tplId, name.trim())
            newProcess = false; onOpenProcess(id)
        }, onDismiss = { newProcess = false }) {
            if (processTemplates.isNotEmpty()) {
                Text("Szablon procesu", style = MaterialTheme.typography.labelLarge)
                TemplatePicker(processTemplates.map { it.id to it.name }, tplId, emptyLabel = "Pusty (Start → krok → Koniec)") { id ->
                    tplId = id
                    processTemplates.find { it.id == id }?.let { if (name.isBlank()) name = it.name }
                }
                processTemplates.find { it.id == tplId }?.description?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            OutlinedTextField(name, { name = it }, label = { Text("Nazwa procesu") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Text("Możesz też zaimportować plik .bpmn ikoną na pasku.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

/* ---------------- Zadania ---------------- */

@Composable
private fun TasksTab(project: Project, vm: ProjectViewModel, onEdit: (Task) -> Unit) {
    var filter by rememberSaveable { mutableStateOf<TaskStatus?>(null) }
    Column {
        if (project.description.isNotBlank()) {
            Text(project.description, Modifier.padding(16.dp, 12.dp, 16.dp, 0.dp), style = MaterialTheme.typography.bodyMedium)
        }
        Row(Modifier.padding(16.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
            LinearProgressIndicator(progress = { project.progress }, Modifier.weight(1f).height(8.dp).clip(CircleShape),
                color = projectColor(project.colorIndex))
            Spacer(Modifier.width(12.dp))
            Text("${(project.progress * 100).toInt()}%", fontWeight = FontWeight.Bold)
        }
        val fc = remember(project) { Scheduler.forecast(project) }
        Scheduler.describe(fc)?.let {
            Text(it, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.labelMedium,
                color = if ((fc.delayDays ?: 0) > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(filter == null, { filter = null }, { Text("Wszystkie") })
            TaskStatus.entries.forEach { s ->
                FilterChip(filter == s, { filter = s }, { Text("${s.label} ${project.tasks.count { it.status == s }}") })
            }
        }
        val shown = project.tasks.filter { filter == null || it.status == filter }
            .sortedWith(compareBy<Task>({ it.status == TaskStatus.DONE }, { -it.priority.ordinal }, { it.dueDate ?: Long.MAX_VALUE }))
        if (shown.isEmpty()) EmptyInfo("Brak zadań. Dodaj je przyciskiem + albo utwórz z procesu.")
        else LazyColumn(contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(shown, key = { it.id }) { t ->
                TaskRow(t,
                    onToggle = { vm.setTaskDone(project.id, t.id, it) },
                    onCycle = { vm.cycleTaskStatus(project.id, t.id) },
                    onClick = { onEdit(t) })
            }
        }
    }
}

@Composable
private fun TaskRow(t: Task, onToggle: (Boolean) -> Unit, onCycle: () -> Unit, onClick: () -> Unit) {
    val done = t.status == TaskStatus.DONE
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(start = 4.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = done, onCheckedChange = onToggle)
            Column(Modifier.weight(1f)) {
                Text(t.title, style = MaterialTheme.typography.bodyLarge,
                    textDecoration = if (done) TextDecoration.LineThrough else null,
                    color = if (done) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(priorityColor(t.priority)))
                    Spacer(Modifier.width(4.dp))
                    Text(t.priority.label, style = MaterialTheme.typography.labelSmall)
                    if (t.durationDays > 1) Text("  ·  ${t.durationDays} d", style = MaterialTheme.typography.labelSmall)
                    if (t.dependsOn.isNotEmpty()) Text("  ·  ⛓", style = MaterialTheme.typography.labelSmall)
                    t.dueDate?.let {
                        val late = !done && isOverdue(it)
                        Text("  ·  ${formatDate(it)}", style = MaterialTheme.typography.labelSmall,
                            color = if (late) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            AssistChip(onClick = onCycle, label = { Text(t.status.label, style = MaterialTheme.typography.labelSmall) },
                colors = AssistChipDefaults.assistChipColors(labelColor = statusColor(t.status)))
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
fun TaskDialog(
    initial: Task?, onSave: (Task) -> Unit, onDismiss: () -> Unit, onDelete: (() -> Unit)? = null,
    others: List<Task> = emptyList(), milestones: List<Milestone> = emptyList()
) {
    var duration by remember { mutableIntStateOf(initial?.durationDays ?: 1) }
    var deps by remember { mutableStateOf(initial?.dependsOn?.toSet() ?: emptySet()) }
    var milestone by remember { mutableStateOf(initial?.milestoneId) }
    var showDeps by remember { mutableStateOf(initial?.dependsOn?.isNotEmpty() == true) }
    var title by remember { mutableStateOf(initial?.title ?: "") }
    var notes by remember { mutableStateOf(initial?.notes ?: "") }
    var status by remember { mutableStateOf(initial?.status ?: TaskStatus.TODO) }
    var prio by remember { mutableStateOf(initial?.priority ?: Priority.MEDIUM) }
    var due by remember { mutableStateOf(initial?.dueDate) }
    FormDialog(
        if (initial == null) "Nowe zadanie" else "Edytuj zadanie", title.isNotBlank(),
        onConfirm = {
            onSave((initial ?: Task(title = title)).copy(title = title.trim(), notes = notes.trim(), status = status, priority = prio, dueDate = due,
                durationDays = duration, dependsOn = deps.toList(), milestoneId = milestone))
        },
        onDismiss = onDismiss, onDelete = onDelete
    ) {
        OutlinedTextField(title, { title = it }, label = { Text("Tytuł") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(notes, { notes = it }, label = { Text("Notatki") }, minLines = 2, modifier = Modifier.fillMaxWidth())
        DateField("Termin", due) { due = it }
        Text("Status", style = MaterialTheme.typography.labelLarge)
        ChoiceChips(TaskStatus.entries, status, { it.label }) { status = it }
        Text("Priorytet", style = MaterialTheme.typography.labelLarge)
        ChoiceChips(Priority.entries, prio, { it.label }) { prio = it }
        Text("Czas pracy (dni robocze)", style = MaterialTheme.typography.labelLarge)
        NumberPicker(duration, 1..60) { duration = it }
        if (milestones.isNotEmpty()) {
            Text("Etap", style = MaterialTheme.typography.labelLarge)
            TemplatePicker(milestones.map { it.id to it.name }, milestone, emptyLabel = "— bez etapu —") { milestone = it }
        }
        val candidates = others.filter { it.id != initial?.id }
        if (candidates.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { showDeps = !showDeps }) {
                Text("Zależy od (${deps.size})", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                Icon(if (showDeps) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
            }
            if (showDeps) {
                Text("Zadanie zacznie się po zakończeniu zaznaczonych. Gdy one się opóźnią lub przyspieszą, termin przeliczy się sam.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    candidates.forEach { o ->
                        FilterChip(o.id in deps, { deps = if (o.id in deps) deps - o.id else deps + o.id },
                            { Text(o.title, maxLines = 1, overflow = TextOverflow.Ellipsis) })
                    }
                }
            }
        }
    }
}

/* ---------------- Plan ---------------- */

@Composable
private fun PlanTab(project: Project, vm: ProjectViewModel, onPlan: () -> Unit, toast: (String) -> Unit) {
    val f = remember(project) { Scheduler.forecast(project) }
    LazyColumn(contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Kiedy skończę?", style = MaterialTheme.typography.titleMedium)
                    val d = f.delayDays
                    Text(f.end?.let { formatDate(it) } ?: "— (brak zadań)", style = MaterialTheme.typography.headlineSmall,
                        color = when { d == null -> MaterialTheme.colorScheme.onSurface; d > 0 -> MaterialTheme.colorScheme.error; else -> Color(0xFF2E7D32) })
                    project.deadline?.let { dl ->
                        Text("Termin: ${formatDate(dl)}" + when {
                            d == null -> ""
                            d > 0 -> " – opóźnienie ${dni(d)}"
                            d < 0 -> " – zapas ${dni(-d)}"
                            else -> " – dokładnie w terminie"
                        }, style = MaterialTheme.typography.bodyMedium)
                    }
                    f.velocityEnd?.let { Text("Wg dotychczasowego tempa pracy: ${formatDate(it)}", style = MaterialTheme.typography.bodySmall) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Przeliczaj terminy automatycznie", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Switch(project.autoShift, { vm.setAutoShift(project.id, it) })
                    }
                    Text("Zadania z zależnościami (⛓) przesuwają się same, gdy poprzednie się opóźnią lub skończą wcześniej.",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (project.tasks.any { it.status != TaskStatus.DONE && it.dueDate == null }) TextButton(onClick = {
                        val n = vm.autoScheduleProject(project.id); toast(if (n > 0) "Zaplanowano terminy: ${zadan(n)}" else "Nie było czego planować")
                    }) { Text("Rozplanuj zadania bez terminu") }
                }
            }
        }
        val critical = project.tasks.filter { it.id in f.critical }.sortedBy { f.finish[it.id] }
        if (critical.isNotEmpty()) item {
            Column {
                Text("Ścieżka krytyczna", style = MaterialTheme.typography.titleSmall)
                Text("Te zadania wyznaczają koniec projektu – ich opóźnienie przesuwa wszystko.", style = MaterialTheme.typography.labelSmall)
                critical.forEach { t -> Text("• ${t.title} – ${f.finish[t.id]?.let { formatDate(it) } ?: "—"}", style = MaterialTheme.typography.bodySmall) }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Cel", style = MaterialTheme.typography.titleSmall)
                Text(project.goal.ifBlank { "Nie określono – uzupełnij w kreatorze." }, style = MaterialTheme.typography.bodyMedium)
                if (project.successCriteria.isNotBlank()) {
                    Text("Kryteria sukcesu", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                    Text(project.successCriteria, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        if (project.milestones.isNotEmpty()) {
            item { Text("Kamienie milowe", style = MaterialTheme.typography.titleSmall) }
            items(project.milestones, key = { "m" + it.id }) { m ->
                val fe = f.milestoneEnd[m.id]
                val open = project.tasks.count { it.milestoneId == m.id && it.status != TaskStatus.DONE }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(m.done, { vm.setMilestoneDone(project.id, m.id, it) })
                    Column(Modifier.weight(1f)) {
                        Text(m.name, textDecoration = if (m.done) TextDecoration.LineThrough else null)
                        Text(buildString {
                            m.date?.let { append("plan ${formatDate(it)}") }
                            if (!m.done && fe != null) { if (isNotEmpty()) append(" · "); append("prognoza ${formatDate(fe)}") }
                            if (open > 0) { if (isNotEmpty()) append(" · "); append("otwarte: $open") }
                        }, style = MaterialTheme.typography.labelSmall,
                            color = if (!m.done && fe != null && m.date != null && fe > m.date) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (project.risks.isNotEmpty()) {
            item { Text("Ryzyka", style = MaterialTheme.typography.titleSmall) }
            items(project.risks, key = { "r" + it.id }) { r ->
                Column {
                    Text("${when (r.level) { RiskLevel.HIGH -> "🔴"; RiskLevel.MEDIUM -> "🟠"; RiskLevel.LOW -> "🟢" }} ${r.text}")
                    if (r.mitigation.isNotBlank()) Text("→ ${r.mitigation}", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (project.stakeholders.isNotEmpty()) {
            item { Text("Ludzie", style = MaterialTheme.typography.titleSmall) }
            items(project.stakeholders) { s -> Text("👤 ${s.name}" + if (s.role.isNotBlank()) " – ${s.role}" else "", style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

/* ---------------- Procesy ---------------- */

@Composable
private fun ProcessesTab(project: Project, onOpen: (String) -> Unit) {
    if (project.processes.isEmpty()) {
        EmptyInfo("Brak procesów.\nDodaj proces (+) i rozpisz go w logice BPMN:\nzdarzenia, zadania, decyzje XOR i równoległość AND.\nMożesz też zaimportować plik .bpmn.")
        return
    }
    LazyColumn(contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(project.processes, key = { it.id }) { p ->
            val warnings = p.validate()
            ElevatedCard(Modifier.fillMaxWidth().clickable { onOpen(p.id) }) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.AccountTree, null, tint = projectColor(project.colorIndex))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.name, style = MaterialTheme.typography.titleMedium)
                        val tasks = p.nodes.count { it.type == NodeType.TASK }
                        val gw = p.nodes.count { it.type.isGateway }
                        val lanes = p.nodes.map { it.lane }.filter { it.isNotBlank() }.distinct().size
                        Text("$tasks kroków · $gw bramek · $lanes ról", style = MaterialTheme.typography.labelMedium)
                        if (warnings.isNotEmpty()) Text("⚠ ${warnings.size} uwag", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error)
                    }
                    Icon(Icons.Default.ChevronRight, null)
                }
            }
        }
    }
}

/* ---------------- Dziennik ---------------- */

@Composable
private fun JournalTab(project: Project, onEdit: (LogEntry) -> Unit) {
    var showAuto by rememberSaveable { mutableStateOf(true) }
    Column {
        Row(Modifier.padding(16.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Dziennik projektu", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            FilterChip(showAuto, { showAuto = !showAuto }, { Text("Wpisy automatyczne") })
        }
        val entries = project.journal.filter { showAuto || !it.auto }.sortedByDescending { it.date }
        if (entries.isEmpty()) EmptyInfo("Dziennik jest pusty.\nDodaj wpis przyciskiem +")
        else LazyColumn(contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 96.dp)) {
            items(entries, key = { it.id }) { e ->
                Row(Modifier.fillMaxWidth().clickable { onEdit(e) }.padding(vertical = 6.dp)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(12.dp).clip(CircleShape).background(
                            if (e.auto) MaterialTheme.colorScheme.outline else projectColor(project.colorIndex)))
                        Box(Modifier.width(2.dp).height(40.dp).background(MaterialTheme.colorScheme.outlineVariant))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(formatDateTime(e.date), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                        Text(e.text, style = if (e.auto) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyLarge,
                            color = if (e.auto) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
    }
}

@Composable
private fun LogDialog(initial: LogEntry?, onSave: (LogEntry) -> Unit, onDismiss: () -> Unit, onDelete: (() -> Unit)? = null) {
    var text by remember { mutableStateOf(initial?.text ?: "") }
    var date by remember { mutableStateOf(initial?.date ?: System.currentTimeMillis()) }
    FormDialog(if (initial == null) "Nowy wpis w dzienniku" else "Edytuj wpis", text.isNotBlank(),
        onConfirm = { onSave((initial ?: LogEntry(text = text)).copy(text = text.trim(), date = date, auto = false)) },
        onDismiss = onDismiss, onDelete = onDelete) {
        DateField("Data", date) { date = it ?: System.currentTimeMillis() }
        OutlinedTextField(text, { text = it }, label = { Text("Treść wpisu") }, minLines = 4, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
fun EmptyInfo(text: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, color = MaterialTheme.colorScheme.outline, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}
