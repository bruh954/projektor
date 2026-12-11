package pl.projekty.manager

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssistantScreen(
    vm: ProjectViewModel,
    onOpenProject: (String) -> Unit,
    onPlan: (String?) -> Unit,
    onReview: () -> Unit
) {
    val projects by vm.projects.collectAsState()
    val habits by vm.habits.collectAsState()
    val lastReview by vm.lastReview.collectAsState()
    val reminders by vm.reminders.collectAsState()
    val snoozeTick by vm.snoozeTick.collectAsState()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var habitDialog by remember { mutableStateOf<Habit?>(null) }
    var newHabit by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(false) }
    var hasPerm by remember { mutableStateOf(Reminders.hasPermission(context)) }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasPerm = granted
        vm.prefs.permissionAsked = true
        if (granted) Reminders.schedule(context)
    }

    val focus = remember(projects) { Assistant.focus(projects) }
    val insights = remember(projects, lastReview, snoozeTick) {
        val now = System.currentTimeMillis()
        Assistant.insights(projects, lastReview).filter { vm.prefs.snoozedUntil(it.key) < now }
    }
    val active = projects.filter { it.status == ProjectStatus.ACTIVE }
    val forecasts = remember(projects) { active.associate { it.id to Scheduler.forecast(it) } }
    val todayHabits = habits.filter { it.active }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(greeting())
                        Text(SimpleDateFormat("EEEE, d MMMM", Locale("pl")).format(Date()).replaceFirstChar { it.uppercase() },
                            style = MaterialTheme.typography.labelMedium)
                    }
                },
                actions = { IconButton(onClick = { settings = true }) { Icon(Icons.Default.NotificationsActive, "Przypomnienia") } }
            )
        },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (!hasPerm && reminders.first) item {
                TipCard(Icons.Default.NotificationsOff, "Włącz powiadomienia",
                    "Bez nich nie przypomnę Ci o zadaniach, kamieniach milowych i nawykach.", "Włącz") {
                    if (Build.VERSION.SDK_INT >= 33) permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }

            // --- szybkie akcje ---
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onPlan(null) }, Modifier.weight(1f)) {
                        Icon(Icons.Default.AutoAwesome, null); Spacer(Modifier.width(6.dp)); Text("Zaplanuj projekt")
                    }
                    OutlinedButton(onClick = onReview, Modifier.weight(1f)) {
                        Icon(Icons.Default.FactCheck, null); Spacer(Modifier.width(6.dp)); Text("Przegląd")
                    }
                }
            }

            // --- na dziś ---
            item { SectionTitle("Na dziś", if (focus.isEmpty()) null else "${focus.size}") }
            if (focus.isEmpty()) item {
                Text(if (projects.isEmpty()) "Nie masz jeszcze projektów. Zacznij od „Zaplanuj projekt” – przeprowadzę Cię krok po kroku."
                    else "Nic pilnego na dziś. 👍 Dobry moment, żeby popchnąć coś do przodu albo zaplanować kolejne kroki.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(focus.take(10), key = { "f_" + it.task.id }) { f ->
                Card(Modifier.fillMaxWidth().clickable { onOpenProject(f.project.id) }) {
                    Row(Modifier.padding(start = 4.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(false, onCheckedChange = {
                            vm.setTaskDone(f.project.id, f.task.id, true)
                            scope.launch { snackbar.showSnackbar("Zrobione: ${f.task.title}") }
                        })
                        Column(Modifier.weight(1f)) {
                            Text(f.task.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(8.dp).clip(CircleShape).background(projectColor(f.project.colorIndex)))
                                Spacer(Modifier.width(4.dp))
                                Text("${f.project.name} · ${f.reason}", style = MaterialTheme.typography.labelSmall,
                                    color = if (f.reason.startsWith("po terminie")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }

            // --- nawyki ---
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { SectionTitle("Nawyki i przypomnienia", null) }
                    TextButton(onClick = { newHabit = true }) { Icon(Icons.Default.Add, null); Text("Dodaj") }
                }
            }
            if (todayHabits.isEmpty()) item {
                Text("Np. „Nauka włoskiego – codziennie o 19:00, 120 lekcji do poziomu B1”. Przypomnę i pokażę, ile kosztuje opuszczenie dnia.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(todayHabits, key = { "h_" + it.id }) { h ->
                HabitCard(h, onToggle = { vm.toggleHabitToday(h.id) }, onEdit = { habitDialog = h })
            }

            // --- podpowiedzi asystenta ---
            if (insights.isNotEmpty()) item { SectionTitle("Asystent podpowiada", "${insights.size}") }
            items(insights, key = { "i_" + it.key + it.projectId }) { ins ->
                InsightCard(ins,
                    onAction = {
                        when (ins.action) {
                            InsightAction.REVIEW -> onReview()
                            InsightAction.PLAN_PROJECT -> onPlan(ins.projectId)
                            InsightAction.OPEN_PROJECT -> ins.projectId?.let(onOpenProject)
                            InsightAction.SCHEDULE -> ins.projectId?.let { pid ->
                                val n = vm.autoScheduleProject(pid)
                                scope.launch { snackbar.showSnackbar(if (n > 0) "Zaplanowano terminy: ${zadan(n)}" else "Nie było czego planować") }
                            }
                            InsightAction.NONE -> {}
                        }
                    },
                    onSnooze = { vm.snoozeInsight(ins.key) })
            }

            // --- prognozy ---
            if (active.isNotEmpty()) item { SectionTitle("Kiedy skończą się projekty", null) }
            items(active, key = { "p_" + it.id }) { p ->
                val f = forecasts[p.id]
                ForecastRow(p, f) { onOpenProject(p.id) }
            }
        }
    }

    if (newHabit) HabitDialog(null, projects, onSave = { vm.saveHabit(it); newHabit = false; askPermIfNeeded(hasPerm, vm, permLauncher) },
        onDismiss = { newHabit = false })
    habitDialog?.let { h ->
        HabitDialog(h, projects, onSave = { vm.saveHabit(it); habitDialog = null }, onDismiss = { habitDialog = null },
            onDelete = { vm.deleteHabit(h.id); habitDialog = null })
    }
    if (settings) ReminderSettingsDialog(
        enabled = reminders.first, hour = reminders.second,
        onSave = { en, hr -> vm.setReminders(en, hr); settings = false; if (en) askPermIfNeeded(hasPerm, vm, permLauncher) },
        onTest = {
            val shown = Reminders.showDigest(context, force = true)
            if (!shown) scope.launch { snackbar.showSnackbar("Brak zgody na powiadomienia") }
        },
        onDismiss = { settings = false }
    )
}

private fun askPermIfNeeded(hasPerm: Boolean, vm: ProjectViewModel, launcher: androidx.activity.result.ActivityResultLauncher<String>) {
    if (!hasPerm && Build.VERSION.SDK_INT >= 33) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
}

private fun greeting(): String = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
    in 5..11 -> "Dzień dobry ☀️"
    in 12..17 -> "Cześć 👋"
    in 18..22 -> "Dobry wieczór 🌙"
    else -> "Późno już 🌌"
}

@Composable
private fun SectionTitle(text: String, badge: String?) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
        Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (badge != null) { Spacer(Modifier.width(8.dp)); Badge { Text(badge) } }
    }
}

@Composable
private fun TipCard(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, text: String, button: String, onClick: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold)
                Text(text, style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = onClick) { Text(button) }
        }
    }
}

@Composable
private fun InsightCard(ins: Insight, onAction: () -> Unit, onSnooze: () -> Unit) {
    val (bg, icon) = when (ins.level) {
        InsightLevel.ALERT -> MaterialTheme.colorScheme.errorContainer to Icons.Default.Error
        InsightLevel.WARN -> Color(0xFFFFF3E0) to Icons.Default.Warning
        InsightLevel.INFO -> MaterialTheme.colorScheme.secondaryContainer to Icons.Default.Lightbulb
    }
    val fg = if (ins.level == InsightLevel.WARN) Color(0xFF5D4037) else MaterialTheme.colorScheme.onSurface
    Card(colors = CardDefaults.cardColors(containerColor = bg, contentColor = fg)) {
        Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 12.dp)) {
            Row {
                Icon(icon, null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(ins.title, fontWeight = FontWeight.SemiBold)
                    if (ins.detail.isNotBlank()) Text(ins.detail, style = MaterialTheme.typography.bodySmall)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (ins.level != InsightLevel.ALERT) TextButton(onClick = onSnooze) { Text("Nie teraz", color = fg) }
                if (ins.action != InsightAction.NONE) TextButton(onClick = onAction) { Text(ins.action.label, fontWeight = FontWeight.Bold, color = fg) }
            }
        }
    }
}

@Composable
private fun ForecastRow(p: Project, f: Forecast?, onClick: () -> Unit) {
    val delay = f?.delayDays
    val color = when {
        delay == null -> MaterialTheme.colorScheme.onSurfaceVariant
        delay > 0 -> MaterialTheme.colorScheme.error
        delay > -3 -> Color(0xFFE65100)
        else -> Color(0xFF2E7D32)
    }
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(projectColor(p.colorIndex)))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                Text(f?.let { Scheduler.describe(it) } ?: "Brak zadań – nie da się policzyć",
                    style = MaterialTheme.typography.bodySmall, color = color)
                f?.velocityEnd?.let { Text("Wg tempa pracy: ${formatDate(it)}", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            Text("${(p.progress * 100).toInt()}%", fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun HabitCard(h: Habit, onToggle: () -> Unit, onEdit: () -> Unit) {
    val now = System.currentTimeMillis()
    val doneToday = h.isDone(now)
    val scheduled = h.isScheduled(startOfDay(now))
    val streak = HabitMath.streak(h, now)
    val fin = HabitMath.finish(h, false, now)
    val delay = HabitMath.delayIfSkipped(h, now)
    ElevatedCard(Modifier.fillMaxWidth().clickable(onClick = onEdit)) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(h.name, fontWeight = FontWeight.SemiBold)
                    Text(
                        Habit.DAY_LABELS.filter { it.first in h.days }.joinToString(" ") { it.second } +
                            " · %02d:%02d".format(h.hour, h.minute) + if (streak > 0) " · 🔥 $streak" else "",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (doneToday) FilledTonalButton(onClick = onToggle) { Icon(Icons.Default.Check, null); Text(" Zrobione") }
                else Button(onClick = onToggle) { Text(if (scheduled) "✓ Zrobione dziś" else "✓ Dodatkowa sesja") }
            }
            if (h.target > 0) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(progress = { h.progress }, Modifier.fillMaxWidth().height(6.dp).clip(CircleShape))
                Spacer(Modifier.height(4.dp))
                Text("${h.done.size}/${h.target}" + (fin?.let { " · ${h.goalName.ifBlank { "cel" }}: ${formatDate(it)}" } ?: " · cel osiągnięty 🎉"),
                    style = MaterialTheme.typography.labelSmall)
            }
            if (!doneToday && scheduled && delay != null && delay > 0) {
                Text("Jeśli odpuścisz dziś, cel przesunie się o ${dni(delay)}.",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HabitDialog(initial: Habit?, projects: List<Project>, onSave: (Habit) -> Unit, onDismiss: () -> Unit, onDelete: (() -> Unit)? = null) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var goal by remember { mutableStateOf(initial?.goalName ?: "") }
    var target by remember { mutableStateOf(initial?.target?.takeIf { it > 0 }?.toString() ?: "") }
    var days by remember { mutableStateOf(initial?.days ?: (1..7).toSet()) }
    var hour by remember { mutableIntStateOf(initial?.hour ?: 19) }
    var minute by remember { mutableIntStateOf(initial?.minute ?: 0) }
    var projectId by remember { mutableStateOf(initial?.projectId) }
    var confirmDelete by remember { mutableStateOf(false) }

    FormDialog(if (initial == null) "Nowy nawyk / przypomnienie" else "Edytuj nawyk", name.isNotBlank() && days.isNotEmpty(),
        onConfirm = {
            onSave((initial ?: Habit(name = name)).copy(
                name = name.trim(), goalName = goal.trim(), target = target.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                days = days, hour = hour, minute = minute, projectId = projectId))
        }, onDismiss = onDismiss, onDelete = onDelete?.let { { confirmDelete = true } }) {
        OutlinedTextField(name, { name = it }, label = { Text("Co? (np. Nauka włoskiego)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Text("Dni", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Habit.DAY_LABELS.forEach { (d, l) ->
                FilterChip(d in days, { days = if (d in days) days - d else days + d }, { Text(l) })
            }
        }
        Text("Godzina przypomnienia", style = MaterialTheme.typography.labelLarge)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberPicker(hour, 0..23) { hour = it }
            Text(":")
            NumberPicker(minute, 0..55, step = 5) { minute = it }
        }
        Text("Cel (opcjonalnie)", style = MaterialTheme.typography.labelLarge)
        OutlinedTextField(target, { target = it.filter(Char::isDigit).take(4) }, label = { Text("Ile sesji do celu (np. 120)") },
            singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(goal, { goal = it }, label = { Text("Nazwa celu (np. poziom B1)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        if (projects.isNotEmpty()) {
            Text("Projekt (opcjonalnie)", style = MaterialTheme.typography.labelLarge)
            TemplatePicker(projects.map { it.id to it.name }, projectId, emptyLabel = "— bez projektu —") { projectId = it }
        }
        Text("Przypomnienie przyjdzie tylko w dni, w które jeszcze nie odhaczysz sesji. Pokażę w nim, o ile dni przesunie się cel, jeśli odpuścisz.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (confirmDelete && onDelete != null) ConfirmDialog("Usunąć nawyk „${initial?.name}” razem z historią?", onDelete) { confirmDelete = false }
}

@Composable
fun NumberPicker(value: Int, range: IntRange, step: Int = 1, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onChange(if (value - step < range.first) range.last - (range.last % step) else value - step) }) {
            Icon(Icons.Default.Remove, "Mniej")
        }
        Text("%02d".format(value), style = MaterialTheme.typography.titleLarge)
        IconButton(onClick = { onChange(if (value + step > range.last) range.first else value + step) }) {
            Icon(Icons.Default.Add, "Więcej")
        }
    }
}

@Composable
private fun ReminderSettingsDialog(enabled: Boolean, hour: Int, onSave: (Boolean, Int) -> Unit, onTest: () -> Unit, onDismiss: () -> Unit) {
    var en by remember { mutableStateOf(enabled) }
    var hr by remember { mutableIntStateOf(hour) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Codzienne podsumowanie") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Przypominaj codziennie", Modifier.weight(1f))
                    Switch(en, { en = it })
                }
                if (en) {
                    Text("O godzinie", style = MaterialTheme.typography.labelLarge)
                    NumberPicker(hr, 0..23) { hr = it }
                }
                Text("Powiadomienie pokaże zadania na dziś, zaległości i zbliżające się kamienie milowe. Gdy nie ma nic pilnego – nie przeszkadzam. " +
                    "Nawyki mają własne godziny przypomnień.", style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = onTest) { Text("Pokaż przykładowe powiadomienie teraz") }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(en, hr) }) { Text("Zapisz") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Anuluj") } }
    )
}

/* ============================================================
 *  Przegląd zaległości – po kolei, zadanie po zadaniu
 * ============================================================ */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReviewScreen(vm: ProjectViewModel, onDone: () -> Unit) {
    val projects by vm.projects.collectAsState()
    // kolejka liczona raz na start przeglądu: zaległe + bez terminu w aktywnych projektach
    val queue = remember {
        val p0 = vm.projects.value
        Assistant.overdue(p0).map { it.first.id to it.second.id } +
            p0.filter { it.status == ProjectStatus.ACTIVE }.flatMap { p ->
                p.tasks.filter { it.status != TaskStatus.DONE && it.dueDate == null }.map { p.id to it.id }
            }
    }
    var index by remember { mutableIntStateOf(0) }
    var handled by remember { mutableIntStateOf(0) }
    var pickDate by remember { mutableStateOf(false) }
    val current = queue.getOrNull(index)?.let { (pid, tid) ->
        projects.find { it.id == pid }?.let { p -> p.tasks.find { it.id == tid }?.let { p to it } }
    }
    fun next() { index++; handled++ }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Przegląd zadań") },
            navigationIcon = { IconButton(onClick = onDone) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zakończ") } }
        )
    }) { padding ->
        Column(Modifier.padding(padding).padding(16.dp).fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (queue.isNotEmpty()) LinearProgressIndicator(progress = { (index.toFloat() / queue.size).coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
            if (index >= queue.size) {
                Spacer(Modifier.height(32.dp))
                Text(if (queue.isEmpty()) "Wszystko jest aktualne – brak zaległości i zadań bez terminu. 🎉"
                    else "Gotowe! Przejrzane: ${zadan(handled)}.\nHarmonogram przeliczyłem na nowo.",
                    style = MaterialTheme.typography.titleMedium)
                Button(onClick = { vm.finishReview(); onDone() }, Modifier.fillMaxWidth()) { Text("Zakończ przegląd") }
                return@Column
            }
            if (current == null) { LaunchedEffect(index) { index++ }; return@Column }
            val (p, t) = current
            Text("${index + 1} z ${queue.size}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.outline)
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(projectColor(p.colorIndex)))
                        Spacer(Modifier.width(6.dp))
                        Text(p.name, style = MaterialTheme.typography.labelLarge)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(t.title, style = MaterialTheme.typography.headlineSmall)
                    Spacer(Modifier.height(8.dp))
                    Text(t.dueDate?.let { "Termin: ${formatDate(it)} – ${dni(daysBetween(it, System.currentTimeMillis()))} temu" } ?: "Bez terminu",
                        color = if (t.dueDate != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    val successors = p.tasks.count { t.id in it.dependsOn && it.status != TaskStatus.DONE }
                    if (successors > 0) Text("Czeka na nie: ${zadan(successors)} – każdy dzień zwłoki przesuwa koniec projektu.",
                        style = MaterialTheme.typography.bodySmall)
                    if (t.notes.isNotBlank()) Text(t.notes, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                }
            }
            Text("Co z tym zadaniem?", style = MaterialTheme.typography.titleSmall)
            Button(onClick = { vm.setTaskDone(p.id, t.id, true); next() }, Modifier.fillMaxWidth()) { Text("✓ Już zrobione") }
            val today = startOfDay(System.currentTimeMillis())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.rescheduleTask(p.id, t.id, today); next() }, Modifier.weight(1f)) { Text("Dziś") }
                OutlinedButton(onClick = { vm.rescheduleTask(p.id, t.id, Scheduler.nextWorkday(today)); next() }, Modifier.weight(1f)) { Text("Jutro") }
                OutlinedButton(onClick = { vm.rescheduleTask(p.id, t.id, addDaysLocal(today, 7)); next() }, Modifier.weight(1f)) { Text("Za tydzień") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { pickDate = true }, Modifier.weight(1f)) { Text("Inna data…") }
                TextButton(onClick = { vm.deleteTask(p.id, t.id); next() }, Modifier.weight(1f)) {
                    Text("Nieaktualne – usuń", color = MaterialTheme.colorScheme.error)
                }
            }
            TextButton(onClick = { next() }, Modifier.align(Alignment.CenterHorizontally)) { Text("Pomiń") }

            if (pickDate) {
                var d by remember(index) { mutableStateOf<Long?>(today) }
                AlertDialog(onDismissRequest = { pickDate = false }, title = { Text("Nowy termin") },
                    text = { DateField("Termin", d) { d = it } },
                    confirmButton = { TextButton(onClick = { vm.rescheduleTask(p.id, t.id, d); pickDate = false; next() }) { Text("OK") } },
                    dismissButton = { TextButton(onClick = { pickDate = false }) { Text("Anuluj") } })
            }
        }
    }
}
