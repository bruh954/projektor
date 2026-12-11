package pl.projekty.manager

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import java.io.File

/** Przechowuje projekty w pliku JSON w pamięci wewnętrznej aplikacji. */
class ProjectViewModel(app: Application) : AndroidViewModel(app) {

    /** Lista projektów zapisywana w pliku JSON. */
    private class Store(private val file: File, initial: () -> List<Project>) {
        val state = MutableStateFlow(load() ?: initial().also { write(it) })

        private fun load(): List<Project>? = runCatching {
            if (!file.exists()) return null
            val arr = JSONArray(file.readText())
            (0 until arr.length()).map { Project.fromJson(arr.getJSONObject(it)) }
        }.getOrNull()

        private fun write(list: List<Project>) {
            val json = JSONArray().apply { list.forEach { put(it.toJson()) } }
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json.toString())
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }

        fun update(transform: (List<Project>) -> List<Project>) {
            val newList = transform(state.value)
            state.value = newList
            write(newList)
        }

        fun contains(id: String) = state.value.any { it.id == id }
    }

    private val projectStore = Store(File(app.filesDir, "projects.json")) { emptyList() }
    private val templateStore = Store(File(app.filesDir, "templates.json")) { Templates.builtIn() }

    val projects: StateFlow<List<Project>> = projectStore.state.asStateFlow()

    /** Szablony projektów + specjalny „projekt” przechowujący bibliotekę szablonów procesów. */
    val templates: StateFlow<List<Project>> = templateStore.state.asStateFlow()

    private fun update(transform: (List<Project>) -> List<Project>) = projectStore.update(transform)

    // --- Projekty ---
    fun saveProject(project: Project) = update { list ->
        if (list.any { it.id == project.id }) list.map { if (it.id == project.id) project else it }
        else list + project.copy(journal = project.journal + LogEntry(text = "Utworzono projekt", auto = true))
    }

    fun deleteProject(id: String) {
        if (templateStore.contains(id)) templateStore.update { list -> list.filterNot { it.id == id } }
        else update { list -> list.filterNot { it.id == id } }
    }

    /** Zmienia projekt lub szablon (zależnie od tego, gdzie jest zapisany). */
    private fun updateProject(projectId: String, transform: (Project) -> Project) {
        val store = if (templateStore.contains(projectId)) templateStore else projectStore
        store.update { list -> list.map { if (it.id == projectId) transform(it) else it } }
    }

    // --- Asystent ---
    val prefs = AssistantPrefs(app)
    private val _lastReview = MutableStateFlow(prefs.lastReview)
    val lastReview: StateFlow<Long> = _lastReview.asStateFlow()
    private val _reminders = MutableStateFlow(prefs.remindersEnabled to prefs.reminderHour)
    /** (włączone, godzina) */
    val reminders: StateFlow<Pair<Boolean, Int>> = _reminders.asStateFlow()
    private val _snoozeTick = MutableStateFlow(0)
    val snoozeTick: StateFlow<Int> = _snoozeTick.asStateFlow()

    fun setReminders(enabled: Boolean, hour: Int) {
        prefs.remindersEnabled = enabled; prefs.reminderHour = hour
        _reminders.value = enabled to hour
        Reminders.schedule(getApplication())
    }

    fun finishReview() { prefs.lastReview = System.currentTimeMillis(); _lastReview.value = prefs.lastReview }

    fun snoozeInsight(key: String, days: Int = 3) { prefs.snooze(key, days); _snoozeTick.value++ }

    /** Zmiana terminu zadania (null = bez terminu) z wpisem do dziennika. */
    fun rescheduleTask(projectId: String, taskId: String, newDate: Long?) = updateProject(projectId) { p ->
        val t = p.tasks.find { it.id == taskId } ?: return@updateProject p
        p.copy(
            tasks = p.tasks.map { if (it.id == taskId) it.copy(dueDate = newDate) else it },
            journal = p.journal + LogEntry(text = "Przesunięto „${t.title}” " + (newDate?.let { "na ${formatDate(it)}" } ?: "– bez terminu"), auto = true)
        )
    }

    /** Automatyczne rozplanowanie terminów zadań bez daty. Zwraca liczbę zaplanowanych zadań. */
    fun autoScheduleProject(projectId: String): Int {
        var n = 0
        updateProject(projectId) { p ->
            val newTasks = Assistant.autoSchedule(p.tasks, p.milestones, p.deadline, overwrite = false)
            n = newTasks.zip(p.tasks).count { (a, b) -> a.dueDate != b.dueDate }
            p.copy(tasks = newTasks, journal = if (n > 0) p.journal + LogEntry(text = "Asystent rozplanował terminy: ${zadan(n)}", auto = true) else p.journal)
        }
        return n
    }

    fun setMilestoneDone(projectId: String, milestoneId: String, done: Boolean) {
        var result: Project? = null
        updateProject(projectId) { p ->
            val m = p.milestones.find { it.id == milestoneId } ?: return@updateProject p
            p.copy(
                milestones = p.milestones.map { if (it.id == milestoneId) it.copy(done = done) else it },
                journal = if (done) p.journal + LogEntry(text = "🎉 Osiągnięto kamień milowy: ${m.name}", auto = true) else p.journal
            ).also { result = it }
        }
        if (done) result?.let { p -> p.milestones.find { it.id == milestoneId }?.let { _celebration.value = Morale.milestoneReached(p, it) } }
    }

    /** Zapis wyniku kreatora planowania – nowy projekt albo aktualizacja istniejącego (lub szablonu). */
    fun savePlan(project: Project, isNew: Boolean) {
        val entry = LogEntry(text = if (isNew) "Projekt zaplanowany w kreatorze" else "Zaktualizowano plan projektu (kreator)", auto = true)
        when {
            isNew -> update { it + Scheduler.reflow(project.copy(journal = project.journal + entry)).first }
            templateStore.contains(project.id) -> saveTemplate(project)
            else -> updateProject(project.id) { old -> withReflow(old, project.copy(journal = project.journal + entry)) }
        }
    }

    // --- Nawyki i przypomnienia ---
    private val _habits = MutableStateFlow(HabitStore.load(app))
    val habits: StateFlow<List<Habit>> = _habits.asStateFlow()

    private fun updateHabits(transform: (List<Habit>) -> List<Habit>) {
        val list = transform(_habits.value)
        _habits.value = list
        HabitStore.save(getApplication(), list)
        HabitStore.scheduleAll(getApplication(), list)
    }

    fun saveHabit(h: Habit) = updateHabits { list ->
        if (list.any { it.id == h.id }) list.map { if (it.id == h.id) h else it } else list + h
    }

    fun deleteHabit(id: String) {
        HabitStore.cancel(getApplication(), id)
        updateHabits { list -> list.filterNot { it.id == id } }
    }

    /** Odhacza (lub cofa) dzisiejszą sesję; przy osiągnięciu celu – wpis w dzienniku projektu. */
    fun toggleHabitToday(id: String) {
        val today = startOfDay(System.currentTimeMillis())
        var reached: Habit? = null
        updateHabits { list ->
            list.map { h ->
                if (h.id != id) h
                else if (today in h.done) h.copy(done = h.done - today)
                else h.copy(done = h.done + today).also { if (it.target > 0 && it.done.size == it.target) reached = it }
            }
        }
        reached?.let { h ->
            h.projectId?.let { pid -> saveLogEntry(pid, LogEntry(auto = true, text = "🎉 Osiągnięto cel nawyku „${h.name}”: ${h.goalName.ifBlank { "${h.target} sesji" }}")) }
        }
    }

    // --- Szablony ---
    fun saveTemplate(template: Project) = templateStore.update { list ->
        if (list.any { it.id == template.id }) list.map { if (it.id == template.id) template else it }
        else list + template
    }

    /** Nowy projekt na podstawie szablonu (świeże ID, zadania „do zrobienia”, bez dat i dziennika). */
    fun createProjectFromTemplate(templateId: String, fields: Project): Project {
        val t = templates.value.find { it.id == templateId }
        val p = if (t == null) fields else t.instantiate().copy(
            name = fields.name, description = fields.description.ifBlank { t.description },
            colorIndex = fields.colorIndex, status = fields.status, deadline = fields.deadline
        )
        update { it + p.copy(journal = listOf(LogEntry(text = if (t != null) "Utworzono z szablonu „${t.name}”" else "Utworzono projekt", auto = true))) }
        return p
    }

    /** Zapisuje kopię istniejącego projektu jako nowy szablon. */
    fun saveProjectAsTemplate(projectId: String, name: String) {
        val p = projects.value.find { it.id == projectId } ?: return
        saveTemplate(p.instantiate().copy(name = name, status = ProjectStatus.ACTIVE, deadline = null))
    }

    /** Biblioteka szablonów procesów (tworzona w razie potrzeby). */
    private fun processLibrary(): Project =
        templates.value.find { it.id == Templates.PROCESS_LIBRARY_ID }
            ?: Project(id = Templates.PROCESS_LIBRARY_ID, name = "Szablony procesów").also { saveTemplate(it) }

    val processLibraryId get() = processLibrary().id

    fun saveProcessAsTemplate(process: Process, name: String) {
        processLibrary()
        saveProcess(Templates.PROCESS_LIBRARY_ID, process.copyWithNewIds().copy(name = name))
    }

    /** Wstawia proces z szablonu do projektu i zwraca jego ID. */
    fun addProcessFromTemplate(projectId: String, templateProcessId: String?, name: String): String {
        val tpl = templateProcessId?.let { id -> processLibrary().processes.find { it.id == id } }
        val p = (tpl?.copyWithNewIds() ?: Process.template(name)).copy(name = name)
        saveProcess(projectId, p)
        return p.id
    }

    /** Przywraca wbudowane szablony (nie usuwa własnych). */
    fun restoreBuiltInTemplates() {
        val builtIn = Templates.builtIn()
        templateStore.update { list ->
            val lib = list.find { it.id == Templates.PROCESS_LIBRARY_ID }
            val builtLib = builtIn.first { it.id == Templates.PROCESS_LIBRARY_ID }
            val mergedLib = (lib ?: builtLib).let { l ->
                l.copy(processes = l.processes.filterNot { p -> builtLib.processes.any { it.id == p.id } } + builtLib.processes)
            }
            val projectsT = list.filterNot { t -> t.id == Templates.PROCESS_LIBRARY_ID || builtIn.any { it.id == t.id } } +
                builtIn.filter { it.id != Templates.PROCESS_LIBRARY_ID }
            projectsT + mergedLib
        }
    }

    /**
     * Zmienia zadania: zapisuje datę ukończenia, dopisuje do dziennika,
     * przelicza terminy zadań zależnych i odnotowuje zmianę prognozy końca projektu.
     */
    private fun updateTasks(projectId: String, transform: (List<Task>) -> List<Task>) {
        var events: Triple<Project, List<Task>, Set<String>>? = null
        updateProject(projectId) { p ->
            val now = System.currentTimeMillis()
            val before = p.tasks.associateBy { it.id }
            val newTasks = transform(p.tasks).map { t ->
                val wasDone = before[t.id]?.status == TaskStatus.DONE
                when {
                    t.status == TaskStatus.DONE && !wasDone -> t.copy(completedAt = now)
                    t.status != TaskStatus.DONE && t.completedAt != null -> t.copy(completedAt = null)
                    else -> t
                }
            }
            val newlyDone = newTasks.filter { t -> t.status == TaskStatus.DONE && before[t.id]?.status != TaskStatus.DONE }
            val doneLog = newlyDone.map { t ->
                val late = t.dueDate?.let { daysBetween(it, now) } ?: 0
                LogEntry(text = "Ukończono zadanie: ${t.title}" + when {
                    late > 0 -> " (${dni(late)} po terminie)"
                    late < 0 -> " (${dni(-late)} przed terminem)"
                    else -> ""
                }, auto = true)
            }
            // etapy, których wszystkie zadania są teraz zrobione → kamień milowy osiągnięty
            val reached = p.milestones.filter { m ->
                !m.done && newTasks.any { it.milestoneId == m.id } &&
                    newTasks.filter { it.milestoneId == m.id }.all { it.status == TaskStatus.DONE } &&
                    p.tasks.filter { it.milestoneId == m.id }.any { it.status != TaskStatus.DONE }
            }.map { it.id }.toSet()
            val msLog = p.milestones.filter { it.id in reached }.map { LogEntry(text = "🎉 Osiągnięto kamień milowy: ${it.name}", auto = true) }
            val updated = withReflow(p, p.copy(
                tasks = newTasks,
                milestones = p.milestones.map { if (it.id in reached) it.copy(done = true) else it },
                journal = p.journal + doneLog + msLog
            ))
            events = Triple(updated, newlyDone, reached)
            updated
        }
        events?.let { (p, done, reached) -> celebrate(p, done, reached) }
    }

    // --- Morale ---
    private val _celebration = MutableStateFlow<Celebration?>(null)
    /** Okno gratulacji do pokazania (kamień milowy, koniec projektu). */
    val celebration: StateFlow<Celebration?> = _celebration.asStateFlow()
    private val _cheer = MutableStateFlow<String?>(null)
    /** Krótka pochwała po zakończeniu zadania. */
    val cheer: StateFlow<String?> = _cheer.asStateFlow()

    fun dismissCelebration() { _celebration.value = null }
    fun cheerShown() { _cheer.value = null }

    private fun celebrate(p: Project, newlyDone: List<Task>, reached: Set<String>) {
        if (newlyDone.isEmpty() || templateStore.contains(p.id)) return
        val big = when {
            p.tasks.isNotEmpty() && p.tasks.all { it.status == TaskStatus.DONE } -> Morale.projectDone(p)
            else -> p.milestones.firstOrNull { it.id in reached }?.let { Morale.milestoneReached(p, it) }
        }
        if (big != null) _celebration.value = big else _cheer.value = Morale.cheerTask(p, newlyDone.last())
    }

    /** Przelicza harmonogram i dopisuje do dziennika, jeśli zmieniła się prognoza końca. */
    private fun withReflow(old: Project, updated: Project): Project {
        val (re, changed) = Scheduler.reflow(updated)
        val oldEnd = Scheduler.forecast(old).end
        val newEnd = Scheduler.forecast(re).end
        return if (changed > 0 && oldEnd != null && newEnd != null && oldEnd != newEnd) {
            val diff = daysBetween(oldEnd, newEnd)
            re.copy(journal = re.journal + LogEntry(auto = true, text =
                "Przeliczono harmonogram (${zadan(changed)}): koniec projektu ${formatDate(oldEnd)} → ${formatDate(newEnd)} " +
                    if (diff > 0) "(opóźnienie ${dni(diff)})" else "(przyspieszenie ${dni(-diff)})"))
        } else re
    }

    /** Codzienne przeliczenie: zaległe zadania przesuwają zadania od nich zależne. */
    private fun reflowAll() {
        projectStore.update { list ->
            list.map { p -> if (p.status == ProjectStatus.ACTIVE) withReflow(p, p) else p }
        }
    }

    init { reflowAll() }

    /** Prognozy wszystkich projektów (przeliczane przy każdej zmianie). */
    fun forecast(p: Project): Forecast = Scheduler.forecast(p)

    fun setAutoShift(projectId: String, on: Boolean) = updateProject(projectId) { p ->
        val n = p.copy(autoShift = on)
        if (on) withReflow(p, n) else n
    }

    fun saveTask(projectId: String, task: Task) = updateTasks(projectId) { tasks ->
        if (tasks.any { it.id == task.id }) tasks.map { if (it.id == task.id) task else it }
        else tasks + task
    }

    fun deleteTask(projectId: String, taskId: String) =
        updateTasks(projectId) { tasks -> tasks.filterNot { it.id == taskId } }

    fun cycleTaskStatus(projectId: String, taskId: String) = updateTasks(projectId) { tasks ->
        tasks.map { if (it.id == taskId) it.copy(status = it.status.next()) else it }
    }

    fun setTaskDone(projectId: String, taskId: String, done: Boolean) = updateTasks(projectId) { tasks ->
        tasks.map {
            if (it.id == taskId) it.copy(status = if (done) TaskStatus.DONE else TaskStatus.TODO) else it
        }
    }

    // --- Dziennik ---
    fun saveLogEntry(projectId: String, entry: LogEntry) = updateProject(projectId) { p ->
        val list = if (p.journal.any { it.id == entry.id }) p.journal.map { if (it.id == entry.id) entry else it }
        else p.journal + entry
        p.copy(journal = list)
    }

    fun deleteLogEntry(projectId: String, entryId: String) = updateProject(projectId) { p ->
        p.copy(journal = p.journal.filterNot { it.id == entryId })
    }

    // --- Import / eksport ---
    private val resolver get() = getApplication<Application>().contentResolver

    fun exportTo(uri: Uri, csv: Boolean): Result<Int> = runCatching {
        val list = projects.value
        val text = if (csv) DataTransfer.toCsv(list) else DataTransfer.toJson(list)
        resolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray(Charsets.UTF_8)) }
        if (csv) list.sumOf { it.tasks.size } else list.size
    }

    /** Eksport zadań wybranych projektów do formatu aplikacji Dziennik. Zwraca liczbę zadań. */
    fun exportToDziennik(uri: Uri, projectIds: Set<String>, includeDone: Boolean): Result<Int> = runCatching {
        val chosen = projects.value.filter { it.id in projectIds }
        val text = DataTransfer.toDziennik(chosen, includeDone)
        resolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray(Charsets.UTF_8)) }
        chosen.sumOf { p -> p.tasks.count { includeDone || it.status != TaskStatus.DONE } }
    }

    /**
     * Importuje plik. Rozpoznaje JSON (kopia zapasowa) lub CSV (lista zadań).
     * Zwraca opis wyniku do pokazania użytkownikowi.
     */
    fun importFrom(uri: Uri): Result<String> = runCatching {
        val text = resolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) }
        val t = text.trim().removePrefix("﻿")
        when {
            t.startsWith("{") || t.startsWith("[") -> importJson(t)
            t.startsWith("<") -> importBpmnAsProject(t)
            else -> importCsv(t)
        }
    }

    // --- Procesy (BPMN) ---
    fun saveProcess(projectId: String, process: Process) = updateProject(projectId) { p ->
        val list = if (p.processes.any { it.id == process.id }) p.processes.map { if (it.id == process.id) process else it }
        else p.processes + process
        p.copy(processes = list)
    }

    fun deleteProcess(projectId: String, processId: String) = updateProject(projectId) { p ->
        p.copy(processes = p.processes.filterNot { it.id == processId })
    }

    /** Tworzy zadania projektu z kroków procesu (pomija już istniejące o tej samej nazwie). */
    fun createTasksFromProcess(projectId: String, processId: String): Int {
        var added = 0
        updateProject(projectId) { p ->
            val proc = p.processes.find { it.id == processId } ?: return@updateProject p
            val existing = p.tasks.map { it.title.lowercase() }.toSet()
            val newTasks = proc.tasksInOrder()
                .filter { it.name.isNotBlank() && it.name.lowercase() !in existing }
                .map { n ->
                    Task(title = n.name, notes = buildString {
                        append("Proces: ${proc.name}")
                        if (n.lane.isNotBlank()) append("\nWykonawca: ${n.lane}")
                    })
                }
            added = newTasks.size
            p.copy(
                tasks = p.tasks + newTasks,
                journal = if (added > 0) p.journal + LogEntry(text = "Utworzono $added zadań z procesu „${proc.name}”", auto = true) else p.journal
            )
        }
        return added
    }

    fun exportBpmn(uri: Uri, process: Process): Result<Unit> = runCatching {
        resolver.openOutputStream(uri, "wt")!!.use { it.write(Bpmn.export(process).toByteArray(Charsets.UTF_8)) }
    }

    /** Import pliku .bpmn do istniejącego projektu. */
    fun importBpmn(uri: Uri, projectId: String): Result<String> = runCatching {
        val text = resolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) }
        val procs = Bpmn.import(text)
        require(procs.isNotEmpty()) { "Plik nie zawiera procesu BPMN" }
        procs.forEach { saveProcess(projectId, it) }
        "Zaimportowano procesy: ${procs.joinToString { it.name }}"
    }

    private fun importBpmnAsProject(xml: String): String {
        val procs = Bpmn.import(xml)
        require(procs.isNotEmpty()) { "Plik nie zawiera procesu BPMN" }
        val name = procs.first().name
        update { it + Project(name = name, colorIndex = it.size % 8, processes = procs,
            journal = listOf(LogEntry(text = "Utworzono z pliku BPMN", auto = true))) }
        return "Utworzono projekt „$name” z ${procs.size} procesem/ami BPMN"
    }

    private fun importJson(text: String): String {
        val imported = DataTransfer.fromJson(text)
        require(imported.isNotEmpty()) { "Plik nie zawiera projektów" }
        var added = 0
        var replaced = 0
        update { list ->
            val byId = list.associateBy { it.id }.toMutableMap()
            for (p in imported) { if (byId.containsKey(p.id)) replaced++ else added++; byId[p.id] = p }
            // zachowaj kolejność: istniejące, potem nowe
            list.map { byId.getValue(it.id) } + imported.filter { n -> list.none { it.id == n.id } }
        }
        return "Zaimportowano projekty: nowe $added, zaktualizowane $replaced"
    }

    private fun importCsv(text: String): String {
        val groups = DataTransfer.fromCsv(text)
        require(groups.isNotEmpty()) { "Nie znaleziono zadań w pliku CSV" }
        var tasksCount = 0
        var newProjects = 0
        update { list ->
            val result = list.toMutableList()
            for ((name, tasks) in groups) {
                tasksCount += tasks.size
                val idx = result.indexOfFirst { it.name.equals(name, ignoreCase = true) }
                val log = LogEntry(text = "Zaimportowano ${tasks.size} zadań z CSV", auto = true)
                if (idx >= 0) {
                    val p = result[idx]
                    result[idx] = p.copy(tasks = p.tasks + tasks, journal = p.journal + log)
                } else {
                    newProjects++
                    result += Project(name = name, colorIndex = result.size % 8, tasks = tasks, journal = listOf(log))
                }
            }
            result
        }
        return "Zaimportowano $tasksCount zadań (nowe projekty: $newProjects)"
    }
}
