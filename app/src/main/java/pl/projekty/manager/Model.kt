package pl.projekty.manager

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class TaskStatus(val label: String) {
    TODO("Do zrobienia"),
    IN_PROGRESS("W toku"),
    DONE("Zrobione");

    fun next(): TaskStatus = entries[(ordinal + 1) % entries.size]
}

enum class Priority(val label: String) {
    LOW("Niski"),
    MEDIUM("Średni"),
    HIGH("Wysoki")
}

enum class ProjectStatus(val label: String) {
    ACTIVE("Aktywny"),
    ON_HOLD("Wstrzymany"),
    FINISHED("Zakończony")
}

data class Task(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val notes: String = "",
    val status: TaskStatus = TaskStatus.TODO,
    val priority: Priority = Priority.MEDIUM,
    val dueDate: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    /** Kamień milowy, do którego należy zadanie (opcjonalnie). */
    val milestoneId: String? = null,
    /** Szacowany czas pracy w dniach roboczych. */
    val durationDays: Int = 1,
    /** ID zadań, które muszą się skończyć wcześniej. */
    val dependsOn: List<String> = emptyList(),
    /** Kiedy faktycznie zakończono (ustawiane automatycznie). */
    val completedAt: Long? = null
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("durationDays", durationDays)
        .put("dependsOn", JSONArray(dependsOn))
        .put("completedAt", completedAt ?: JSONObject.NULL)
        .put("milestoneId", milestoneId ?: JSONObject.NULL)
        .put("title", title)
        .put("notes", notes)
        .put("status", status.name)
        .put("priority", priority.name)
        .put("dueDate", dueDate ?: JSONObject.NULL)
        .put("createdAt", createdAt)

    companion object {
        fun fromJson(o: JSONObject) = Task(
            id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
            title = o.getString("title"),
            notes = o.optString("notes", ""),
            status = runCatching { TaskStatus.valueOf(o.getString("status")) }.getOrDefault(TaskStatus.TODO),
            priority = runCatching { Priority.valueOf(o.getString("priority")) }.getOrDefault(Priority.MEDIUM),
            dueDate = if (o.isNull("dueDate")) null else o.getLong("dueDate"),
            createdAt = o.optLong("createdAt", System.currentTimeMillis()),
            milestoneId = if (o.isNull("milestoneId")) null else o.getString("milestoneId"),
            durationDays = o.optInt("durationDays", 1).coerceAtLeast(1),
            dependsOn = o.optJSONArray("dependsOn")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
            completedAt = if (o.isNull("completedAt")) null else o.getLong("completedAt")
        )
    }
}

data class LogEntry(
    val id: String = UUID.randomUUID().toString(),
    val date: Long = System.currentTimeMillis(),
    val text: String,
    val auto: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("date", date).put("text", text).put("auto", auto)

    companion object {
        fun fromJson(o: JSONObject) = LogEntry(
            id = o.optString("id", UUID.randomUUID().toString()),
            date = o.optLong("date", System.currentTimeMillis()),
            text = o.optString("text", ""),
            auto = o.optBoolean("auto", false)
        )
    }
}

data class Milestone(
    val id: String = "m_" + UUID.randomUUID().toString().take(8),
    val name: String,
    val date: Long? = null,
    val done: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("date", date ?: JSONObject.NULL).put("done", done)

    companion object {
        fun fromJson(o: JSONObject) = Milestone(
            id = o.optString("id").ifBlank { "m_" + UUID.randomUUID().toString().take(8) },
            name = o.optString("name", ""),
            date = if (o.isNull("date")) null else o.getLong("date"),
            done = o.optBoolean("done", false)
        )
    }
}

enum class RiskLevel(val label: String) { LOW("Niskie"), MEDIUM("Średnie"), HIGH("Wysokie") }

data class Risk(
    val id: String = "r_" + UUID.randomUUID().toString().take(8),
    val text: String,
    val level: RiskLevel = RiskLevel.MEDIUM,
    val mitigation: String = ""
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("text", text).put("level", level.name).put("mitigation", mitigation)

    companion object {
        fun fromJson(o: JSONObject) = Risk(
            id = o.optString("id").ifBlank { "r_" + UUID.randomUUID().toString().take(8) },
            text = o.optString("text", ""),
            level = runCatching { RiskLevel.valueOf(o.getString("level")) }.getOrDefault(RiskLevel.MEDIUM),
            mitigation = o.optString("mitigation", "")
        )
    }
}

/** Osoba lub rola zaangażowana w projekt. */
data class Stakeholder(val name: String, val role: String = "") {
    fun toJson(): JSONObject = JSONObject().put("name", name).put("role", role)

    companion object {
        fun fromJson(o: JSONObject) = Stakeholder(o.optString("name", ""), o.optString("role", ""))
    }
}

private fun <T> JSONObject.list(key: String, f: (JSONObject) -> T): List<T> {
    val a = optJSONArray(key) ?: return emptyList()
    return (0 until a.length()).mapNotNull { runCatching { f(a.getJSONObject(it)) }.getOrNull() }
}

private fun <T> jsonArray(items: List<T>, f: (T) -> JSONObject) = JSONArray().apply { items.forEach { put(f(it)) } }

data class Project(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val description: String = "",
    val colorIndex: Int = 0,
    val status: ProjectStatus = ProjectStatus.ACTIVE,
    val deadline: Long? = null,
    val tasks: List<Task> = emptyList(),
    val journal: List<LogEntry> = emptyList(),
    val processes: List<Process> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    // --- plan projektu (kreator) ---
    val goal: String = "",
    val successCriteria: String = "",
    val milestones: List<Milestone> = emptyList(),
    val risks: List<Risk> = emptyList(),
    val stakeholders: List<Stakeholder> = emptyList(),
    /** Automatyczne przesuwanie terminów zadań zależnych. */
    val autoShift: Boolean = true
) {
    val hasPlan get() = goal.isNotBlank() || milestones.isNotEmpty() || risks.isNotEmpty()

    /** Ostatnia aktywność: utworzenie, wpisy dziennika, nowe zadania. */
    val lastActivity: Long
        get() = maxOf(createdAt, journal.maxOfOrNull { it.date } ?: 0L, tasks.maxOfOrNull { it.createdAt } ?: 0L)

    val doneCount get() = tasks.count { it.status == TaskStatus.DONE }
    val progress get() = if (tasks.isEmpty()) 0f else doneCount.toFloat() / tasks.size

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("description", description)
        .put("colorIndex", colorIndex)
        .put("status", status.name)
        .put("deadline", deadline ?: JSONObject.NULL)
        .put("createdAt", createdAt)
        .put("tasks", JSONArray().apply { tasks.forEach { put(it.toJson()) } })
        .put("journal", JSONArray().apply { journal.forEach { put(it.toJson()) } })
        .put("processes", JSONArray().apply { processes.forEach { put(it.toJson()) } })
        .put("goal", goal)
        .put("autoShift", autoShift)
        .put("successCriteria", successCriteria)
        .put("milestones", jsonArray(milestones) { it.toJson() })
        .put("risks", jsonArray(risks) { it.toJson() })
        .put("stakeholders", jsonArray(stakeholders) { it.toJson() })

    companion object {
        fun fromJson(o: JSONObject): Project {
            val arr = o.optJSONArray("tasks") ?: JSONArray()
            val log = o.optJSONArray("journal") ?: JSONArray()
            val procs = o.optJSONArray("processes") ?: JSONArray()
            return Project(
                id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                name = o.getString("name"),
                description = o.optString("description", ""),
                colorIndex = o.optInt("colorIndex", 0),
                status = runCatching { ProjectStatus.valueOf(o.getString("status")) }.getOrDefault(ProjectStatus.ACTIVE),
                deadline = if (o.isNull("deadline")) null else o.getLong("deadline"),
                createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                tasks = (0 until arr.length()).map { Task.fromJson(arr.getJSONObject(it)) },
                journal = (0 until log.length()).map { LogEntry.fromJson(log.getJSONObject(it)) },
                processes = (0 until procs.length()).map { Process.fromJson(procs.getJSONObject(it)) },
                goal = o.optString("goal", ""),
                autoShift = o.optBoolean("autoShift", true),
                successCriteria = o.optString("successCriteria", ""),
                milestones = o.list("milestones") { Milestone.fromJson(it) },
                risks = o.list("risks") { Risk.fromJson(it) },
                stakeholders = o.list("stakeholders") { Stakeholder.fromJson(it) }
            )
        }
    }
}
