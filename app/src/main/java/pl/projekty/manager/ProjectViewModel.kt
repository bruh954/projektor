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

    /** Zmienia zadania i automatycznie dopisuje do dziennika ukończenie zadania. */
    private fun updateTasks(projectId: String, transform: (List<Task>) -> List<Task>) =
        updateProject(projectId) { p ->
            val newTasks = transform(p.tasks)
            val newlyDone = newTasks.filter { t ->
                t.status == TaskStatus.DONE && p.tasks.find { it.id == t.id }?.status != TaskStatus.DONE
            }
            p.copy(
                tasks = newTasks,
                journal = p.journal + newlyDone.map { LogEntry(text = "Ukończono zadanie: ${it.title}", auto = true) }
            )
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
