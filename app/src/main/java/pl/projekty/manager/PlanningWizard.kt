package pl.projekty.manager

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

enum class ScheduleMode(val label: String, val hint: String) {
    CHAIN("Po kolei", "Każde zadanie zaczyna się po poprzednim. Gdy coś się opóźni lub przyspieszy – kolejne terminy przeliczą się same."),
    SPREAD("Rozłóż do terminów", "Zadania etapu rozłożę równomiernie do daty kamienia milowego (mogą iść równolegle)."),
    NONE("Bez terminów", "Terminy ustawisz sam później.")
}

/** Stan kreatora – edytowalna kopia planu. */
class WizardState(initial: Project?) {
    val isNew = initial == null
    val base = initial ?: Project(name = "")
    var name by mutableStateOf(base.name)
    var description by mutableStateOf(base.description)
    var colorIndex by mutableIntStateOf(base.colorIndex)
    var goal by mutableStateOf(base.goal)
    var success by mutableStateOf(base.successCriteria)
    var deadline by mutableStateOf(base.deadline)
    val milestones: SnapshotStateList<Milestone> = base.milestones.toMutableStateList()
    val tasks: SnapshotStateList<Task> = base.tasks.toMutableStateList()
    val risks: SnapshotStateList<Risk> = base.risks.toMutableStateList()
    val people: SnapshotStateList<Stakeholder> = base.stakeholders.toMutableStateList()
    var riskTasks by mutableStateOf(true)
    var mode by mutableStateOf(if (base.tasks.any { it.dependsOn.isNotEmpty() } || initial == null) ScheduleMode.CHAIN else ScheduleMode.SPREAD)
    var templateId by mutableStateOf<String?>(null)

    fun applyTemplate(t: Project?) {
        templateId = t?.id
        if (t == null) return
        val inst = t.instantiate()
        if (name.isBlank()) name = t.name
        if (description.isBlank()) description = t.description
        colorIndex = t.colorIndex
        tasks.removeAll { it.id in tplTaskIds }
        tplTaskIds = inst.tasks.map { it.id }.toSet()
        tasks.addAll(inst.tasks.map { it.copy(dependsOn = emptyList()) })
        tplProcesses = inst.processes
    }
    private var tplTaskIds = emptySet<String>()
    var tplProcesses: List<Process> = emptyList()

    /** Kolejność zadań: wg kamieni milowych, potem bez etapu. */
    fun orderedTasks(): List<Task> {
        val order = milestones.map { it.id }
        return tasks.sortedBy { t -> order.indexOf(t.milestoneId).let { if (it < 0) Int.MAX_VALUE else it } }
    }

    /** Buduje projekt z planu (z terminami wg wybranego trybu). */
    fun build(): Project {
        val ms = milestones.toList()
        var list = orderedTasks()
        // działania zapobiegawcze z ryzyk jako zadania (stałe ID – bez duplikatów przy ponownym przejściu kreatora)
        if (riskTasks) for (r in risks.filter { it.mitigation.isNotBlank() }) {
            val id = "risk_${r.id}"
            if (list.none { it.id == id }) list = list + Task(id = id, title = "Zapobieganie: ${r.mitigation}",
                priority = if (r.level == RiskLevel.HIGH) Priority.HIGH else Priority.MEDIUM, notes = "Ryzyko: ${r.text}")
        }
        val ids = list.map { it.id }.toSet()
        list = list.map { t -> t.copy(dependsOn = t.dependsOn.filter { it in ids }) }
        var p = base.copy(
            name = name.trim(), description = description.trim(), colorIndex = colorIndex,
            goal = goal.trim(), successCriteria = success.trim(), deadline = deadline,
            milestones = ms, risks = risks.toList(), stakeholders = people.toList(),
            processes = if (isNew) base.processes + tplProcesses else base.processes
        )
        when (mode) {
            ScheduleMode.CHAIN -> {
                val open = list.filter { it.status != TaskStatus.DONE }.map { it.copy(dependsOn = emptyList()) }
                val chained = Scheduler.chain(open).associateBy { it.id }
                list = list.map { chained[it.id] ?: it }
                p = p.copy(tasks = list, autoShift = true)
                val f = Scheduler.forecast(p)
                p = p.copy(
                    tasks = p.tasks.map { t -> if (t.status != TaskStatus.DONE) t.copy(dueDate = f.finish[t.id] ?: t.dueDate) else t },
                    milestones = p.milestones.map { m -> if (m.date == null) m.copy(date = f.milestoneEnd[m.id]) else m }
                )
            }
            ScheduleMode.SPREAD -> p = p.copy(tasks = Assistant.autoSchedule(list, ms, deadline, overwrite = false))
            ScheduleMode.NONE -> p = p.copy(tasks = list)
        }
        return p
    }
}

private data class Step(val title: String, val hint: String)

private val STEPS = listOf(
    Step("Projekt", "Zacznijmy od nazwy. Jeśli projekt jest podobny do czegoś, co już robiłeś – wybierz szablon, dostaniesz gotową listę zadań."),
    Step("Cel", "Napisz jednym zdaniem, CO ma się zmienić i PO CO. Potem: po czym poznasz, że się udało? Konkretne kryteria (liczby, daty, „klient podpisał odbiór”) chronią przed niekończącym się projektem."),
    Step("Etapy i termin", "Podziel projekt na 3–5 etapów zakończonych czymś namacalnym (kamień milowy). Daty etapów są opcjonalne – w trybie „po kolei” policzę je sam."),
    Step("Zadania", "Rozpisz każdy etap na konkretne czynności – takie, które da się zrobić w 1–5 dni. Zadaj sobie pytanie: „co jest pierwszym fizycznym krokiem?”. Czas trwania ustaw strzałkami."),
    Step("Ryzyka", "Co może pójść nie tak? (dostawca się spóźni, brak budżetu, choroba…). Dla ważnych ryzyk dopisz, co zrobisz zawczasu – dodam to jako zadania."),
    Step("Ludzie", "Kto bierze udział lub musi coś zatwierdzić? Role przydadzą się w procesach BPMN i przy komunikacji."),
    Step("Harmonogram", "Wybierz, jak ułożyć terminy. Pokażę od razu, kiedy projekt się skończy."),
    Step("Podsumowanie", "Sprawdź plan. Możesz wrócić do każdego kroku – i uruchomić kreator ponownie w dowolnym momencie z zakładki „Plan”.")
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlanningWizard(vm: ProjectViewModel, initial: Project?, onClose: (savedProjectId: String?) -> Unit) {
    val state = remember { WizardState(initial) }
    var step by remember { mutableIntStateOf(0) }
    var confirmExit by remember { mutableStateOf(false) }
    val templates by vm.templates.collectAsState()
    BackHandler { if (step > 0) step-- else confirmExit = true }

    val canNext = when (step) { 0 -> state.name.isNotBlank(); else -> true }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Column {
                            Text(if (state.isNew) "Kreator planowania" else "Plan: ${state.base.name}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("Krok ${step + 1} z ${STEPS.size}: ${STEPS[step].title}", style = MaterialTheme.typography.labelMedium)
                        }
                    },
                    navigationIcon = { IconButton(onClick = { confirmExit = true }) { Icon(Icons.Default.Close, "Zamknij") } }
                )
                LinearProgressIndicator(progress = { (step + 1f) / STEPS.size }, Modifier.fillMaxWidth())
            }
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = { step-- }, enabled = step > 0, modifier = Modifier.weight(1f)) { Text("Wstecz") }
                    if (step < STEPS.lastIndex) Button(onClick = { step++ }, enabled = canNext, modifier = Modifier.weight(1f)) { Text("Dalej") }
                    else Button(onClick = {
                        val p = state.build()
                        vm.savePlan(p, state.isNew)
                        onClose(p.id)
                    }, enabled = state.name.isNotBlank(), modifier = Modifier.weight(1f)) { Text(if (state.isNew) "Utwórz projekt" else "Zapisz plan") }
                }
            }
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            HintCard(STEPS[step].hint)
            when (step) {
                0 -> StepStart(state, templates.filter { it.id != Templates.PROCESS_LIBRARY_ID })
                1 -> StepGoal(state)
                2 -> StepMilestones(state)
                3 -> StepTasks(state)
                4 -> StepRisks(state)
                5 -> StepPeople(state)
                6 -> StepSchedule(state)
                7 -> StepSummary(state) { step = it }
            }
        }
    }

    if (confirmExit) AlertDialog(
        onDismissRequest = { confirmExit = false },
        title = { Text("Przerwać planowanie?") },
        text = { Text("Wprowadzone zmiany nie zostaną zapisane.") },
        confirmButton = { TextButton(onClick = { confirmExit = false; onClose(null) }) { Text("Przerwij", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { confirmExit = false }) { Text("Wróć do planu") } }
    )
}

@Composable
private fun HintCard(text: String) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
        Row(Modifier.padding(12.dp)) {
            Icon(Icons.Default.Lightbulb, null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun Label(text: String) = Text(text, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp))

/* ---------- krok 0: projekt ---------- */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StepStart(s: WizardState, templates: List<Project>) {
    OutlinedTextField(s.name, { s.name = it }, label = { Text("Nazwa projektu") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(s.description, { s.description = it }, label = { Text("Krótki opis (opcjonalnie)") }, minLines = 2, modifier = Modifier.fillMaxWidth())
    if (s.isNew && templates.isNotEmpty()) {
        Label("Zacznij od szablonu")
        TemplatePicker(templates.map { it.id to "${it.name} (${zadan(it.tasks.size)})" }, s.templateId) { id ->
            s.applyTemplate(templates.find { it.id == id })
        }
    }
    Label("Kolor")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ProjectColors.forEachIndexed { i, c ->
            Box(Modifier.size(32.dp).clip(CircleShape).background(c).clickable { s.colorIndex = i }, contentAlignment = Alignment.Center) {
                if (i == s.colorIndex) Icon(Icons.Default.Check, null, tint = Color.White)
            }
        }
    }
}

/* ---------- krok 1: cel ---------- */
@Composable
private fun StepGoal(s: WizardState) {
    OutlinedTextField(s.goal, { s.goal = it }, label = { Text("Cel projektu") },
        placeholder = { Text("np. Uruchomić sklep internetowy, żeby sprzedawać także poza miastem") }, minLines = 2, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(s.success, { s.success = it }, label = { Text("Kryteria sukcesu – po czym poznam, że się udało?") },
        placeholder = { Text("• sklep działa\n• 10 zamówień w 1. miesiącu\n• budżet ≤ 8 000 zł") }, minLines = 4, modifier = Modifier.fillMaxWidth())
    if (s.goal.isNotBlank() && s.goal.length < 15) Text("Spróbuj dopisać „po co” – cel z uzasadnieniem łatwiej obronić, gdy trzeba będzie coś wyciąć.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
}

/* ---------- krok 2: etapy ---------- */
@Composable
private fun StepMilestones(s: WizardState) {
    DateField("Termin końcowy projektu (opcjonalnie)", s.deadline) { s.deadline = it }
    Label("Etapy / kamienie milowe")
    s.milestones.forEachIndexed { i, m ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("◆ ${i + 1}.", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(6.dp))
                    OutlinedTextField(m.name, { v -> s.milestones[i] = m.copy(name = v) }, singleLine = true, modifier = Modifier.weight(1f))
                    IconButton(onClick = {
                        for (k in s.tasks.indices) if (s.tasks[k].milestoneId == m.id) s.tasks[k] = s.tasks[k].copy(milestoneId = null)
                        s.milestones.removeAt(i)
                    }) { Icon(Icons.Default.Delete, "Usuń etap") }
                }
                DateField("Data etapu (opcjonalnie)", m.date) { s.milestones[i] = m.copy(date = it) }
            }
        }
    }
    var newName by remember { mutableStateOf("") }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(newName, { newName = it }, label = { Text("Nowy etap") }, singleLine = true, modifier = Modifier.weight(1f))
        IconButton(onClick = { if (newName.isNotBlank()) { s.milestones.add(Milestone(name = newName.trim())); newName = "" } }) { Icon(Icons.Default.AddCircle, "Dodaj") }
    }
    if (s.milestones.isEmpty()) OutlinedButton(onClick = {
        listOf("Przygotowanie i analiza", "Realizacja", "Odbiór i zamknięcie").forEach { s.milestones.add(Milestone(name = it)) }
    }) { Icon(Icons.Default.AutoAwesome, null); Spacer(Modifier.width(6.dp)); Text("Zaproponuj typowe etapy") }
}

/* ---------- krok 3: zadania ---------- */
@Composable
private fun StepTasks(s: WizardState) {
    val sections = s.milestones.map { it.id to "◆ ${it.name}" } + (null to if (s.milestones.isEmpty()) "Zadania" else "Bez etapu")
    for ((msId, title) in sections) {
        val inSection = s.tasks.filter { it.milestoneId == msId }
        if (msId == null && inSection.isEmpty() && s.milestones.isNotEmpty()) continue
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
        inSection.forEach { t -> WizardTaskRow(s, t) }
        var text by remember(msId) { mutableStateOf("") }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(text, { text = it }, placeholder = { Text("Dodaj zadanie…") }, singleLine = true, modifier = Modifier.weight(1f))
            IconButton(onClick = {
                if (text.isNotBlank()) { s.tasks.add(Task(title = text.trim(), milestoneId = msId, durationDays = 1)); text = "" }
            }) { Icon(Icons.Default.AddCircle, "Dodaj") }
        }
    }
    if (s.milestones.isNotEmpty() && s.tasks.none { it.milestoneId == null }) {
        var text by remember { mutableStateOf("") }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(text, { text = it }, placeholder = { Text("Zadanie bez etapu…") }, singleLine = true, modifier = Modifier.weight(1f))
            IconButton(onClick = { if (text.isNotBlank()) { s.tasks.add(Task(title = text.trim())); text = "" } }) { Icon(Icons.Default.AddCircle, "Dodaj") }
        }
    }
    val total = s.tasks.filter { it.status != TaskStatus.DONE }.sumOf { it.durationDays }
    Text("Razem: ${zadan(s.tasks.size)}, ok. ${dni(total)} roboczych pracy (gdyby robić wszystko po kolei).",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun WizardTaskRow(s: WizardState, t: Task) {
    var menu by remember { mutableStateOf(false) }
    fun upd(n: Task) { val i = s.tasks.indexOfFirst { it.id == t.id }; if (i >= 0) s.tasks[i] = n }
    val done = t.status == TaskStatus.DONE
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(14.dp).clip(CircleShape).background(priorityColor(t.priority))
            .clickable { upd(t.copy(priority = Priority.entries[(t.priority.ordinal + 1) % 3])) })
        Spacer(Modifier.width(8.dp))
        Text(t.title, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
            textDecoration = if (done) TextDecoration.LineThrough else null)
        IconButton(onClick = { upd(t.copy(durationDays = (t.durationDays - 1).coerceAtLeast(1))) }, Modifier.size(28.dp)) { Icon(Icons.Default.Remove, "Krócej", Modifier.size(16.dp)) }
        Text("${t.durationDays} d", style = MaterialTheme.typography.labelMedium)
        IconButton(onClick = { upd(t.copy(durationDays = (t.durationDays + 1).coerceAtMost(60))) }, Modifier.size(28.dp)) { Icon(Icons.Default.Add, "Dłużej", Modifier.size(16.dp)) }
        Box {
            IconButton(onClick = { menu = true }, Modifier.size(32.dp)) { Icon(Icons.Default.MoreVert, "Opcje", Modifier.size(18.dp)) }
            DropdownMenu(menu, { menu = false }) {
                s.milestones.filter { it.id != t.milestoneId }.forEach { m ->
                    DropdownMenuItem({ Text("Przenieś do: ${m.name}") }, { upd(t.copy(milestoneId = m.id)); menu = false })
                }
                if (t.milestoneId != null) DropdownMenuItem({ Text("Bez etapu") }, { upd(t.copy(milestoneId = null)); menu = false })
                DropdownMenuItem({ Text("Usuń", color = MaterialTheme.colorScheme.error) }, { s.tasks.removeAll { it.id == t.id }; menu = false })
            }
        }
    }
}

/* ---------- krok 4: ryzyka ---------- */
@Composable
private fun StepRisks(s: WizardState) {
    s.risks.forEachIndexed { i, r ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(r.text, { v -> s.risks[i] = r.copy(text = v) }, label = { Text("Ryzyko") }, singleLine = true, modifier = Modifier.weight(1f))
                    IconButton(onClick = { s.risks.removeAt(i) }) { Icon(Icons.Default.Delete, "Usuń") }
                }
                ChoiceChips(RiskLevel.entries, r.level, { it.label }) { s.risks[i] = r.copy(level = it) }
                OutlinedTextField(r.mitigation, { v -> s.risks[i] = r.copy(mitigation = v) }, label = { Text("Co zrobię zawczasu?") },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        }
    }
    var text by remember { mutableStateOf("") }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(text, { text = it }, placeholder = { Text("Nowe ryzyko…") }, singleLine = true, modifier = Modifier.weight(1f))
        IconButton(onClick = { if (text.isNotBlank()) { s.risks.add(Risk(text = text.trim())); text = "" } }) { Icon(Icons.Default.AddCircle, "Dodaj") }
    }
    if (s.risks.isEmpty()) {
        Text("Typowe ryzyka – dotknij, aby dodać:", style = MaterialTheme.typography.bodySmall)
        listOf("Opóźnienie dostawcy / wykonawcy", "Przekroczenie budżetu", "Niedostępność kluczowej osoby", "Zmiana wymagań w trakcie")
            .forEach { r -> AssistChip(onClick = { s.risks.add(Risk(text = r)) }, label = { Text(r) }) }
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { s.riskTasks = !s.riskTasks }) {
        Checkbox(s.riskTasks, null)
        Text("Dodaj działania zapobiegawcze jako zadania")
    }
}

/* ---------- krok 5: ludzie ---------- */
@Composable
private fun StepPeople(s: WizardState) {
    s.people.forEachIndexed { i, p ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Person, null)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(p.name, fontWeight = FontWeight.Medium)
                if (p.role.isNotBlank()) Text(p.role, style = MaterialTheme.typography.labelSmall)
            }
            IconButton(onClick = { s.people.removeAt(i) }) { Icon(Icons.Default.Delete, "Usuń") }
        }
    }
    var name by remember { mutableStateOf("") }
    var role by remember { mutableStateOf("") }
    OutlinedTextField(name, { name = it }, label = { Text("Osoba") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(role, { role = it }, label = { Text("Rola (np. zatwierdza budżet, wykonawca)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedButton(onClick = { if (name.isNotBlank()) { s.people.add(Stakeholder(name.trim(), role.trim())); name = ""; role = "" } },
        enabled = name.isNotBlank()) { Text("Dodaj osobę") }
    Text("Ten krok możesz pominąć.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/* ---------- krok 6: harmonogram ---------- */
@Composable
private fun StepSchedule(s: WizardState) {
    ScheduleMode.entries.forEach { m ->
        Row(Modifier.fillMaxWidth().selectable(s.mode == m) { s.mode = m }.padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
            RadioButton(s.mode == m, null)
            Spacer(Modifier.width(8.dp))
            Column {
                Text(m.label, fontWeight = FontWeight.SemiBold)
                Text(m.hint, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    val preview = s.build()
    val f = remember(preview) { Scheduler.forecast(preview) }
    HorizontalDivider()
    Text(Scheduler.describe(f) ?: "Dodaj zadania, żeby policzyć termin końca.", style = MaterialTheme.typography.titleSmall,
        color = if ((f.delayDays ?: 0) > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
    if ((f.delayDays ?: 0) > 0) Text("Plan nie mieści się w terminie. Skróć zadania, usuń mniej ważne albo przesuń termin (krok „Etapy i termin”).",
        style = MaterialTheme.typography.bodySmall)
    preview.milestones.forEach { m ->
        Text("◆ ${m.name}: ${(f.milestoneEnd[m.id] ?: m.date)?.let { formatDate(it) } ?: "—"}", style = MaterialTheme.typography.bodyMedium)
    }
    preview.tasks.filter { it.status != TaskStatus.DONE }.sortedBy { it.dueDate ?: Long.MAX_VALUE }.take(40).forEach { t ->
        Row {
            Text(t.dueDate?.let { formatDate(it) } ?: "—", Modifier.width(110.dp), style = MaterialTheme.typography.labelMedium,
                color = if (t.id in f.critical) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            Text(t.title, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    if (f.critical.isNotEmpty() && s.mode != ScheduleMode.NONE) Text("Czerwone daty = ścieżka krytyczna: każde opóźnienie tych zadań przesuwa koniec projektu.",
        style = MaterialTheme.typography.labelSmall)
}

/* ---------- krok 7: podsumowanie ---------- */
@Composable
private fun StepSummary(s: WizardState, goTo: (Int) -> Unit) {
    val p = remember { s.build() }
    val f = remember(p) { Scheduler.forecast(p) }
    val checks = listOf(
        Triple(s.name.isNotBlank(), "Nazwa projektu", 0),
        Triple(s.goal.isNotBlank(), "Cel projektu", 1),
        Triple(s.success.isNotBlank(), "Kryteria sukcesu", 1),
        Triple(s.milestones.isNotEmpty(), "Etapy (kamienie milowe)", 2),
        Triple(s.tasks.isNotEmpty(), "Zadania (${s.tasks.size})", 3),
        Triple(s.risks.isNotEmpty(), "Ryzyka (${s.risks.size})", 4),
        Triple(s.deadline != null || s.mode == ScheduleMode.CHAIN, "Termin lub harmonogram", 6)
    )
    checks.forEach { (ok, label, st) ->
        Row(Modifier.fillMaxWidth().clickable { goTo(st) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (ok) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked, null,
                tint = if (ok) Color(0xFF2E7D32) else MaterialTheme.colorScheme.outline)
            Spacer(Modifier.width(8.dp))
            Text(label, Modifier.weight(1f))
            if (!ok) Text("uzupełnij", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
    }
    HorizontalDivider()
    Scheduler.describe(f)?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
    if (s.goal.isNotBlank()) Text("Cel: ${s.goal}", style = MaterialTheme.typography.bodyMedium)
    Text("Po zapisaniu będę pilnować terminów, przypominać o zadaniach i przeliczać koniec projektu, gdy coś się przesunie.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
