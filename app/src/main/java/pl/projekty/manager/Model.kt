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
    val createdAt: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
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
            createdAt = o.optLong("createdAt", System.currentTimeMillis())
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
    val createdAt: Long = System.currentTimeMillis()
) {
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
                processes = (0 until procs.length()).map { Process.fromJson(procs.getJSONObject(it)) }
            )
        }
    }
}
