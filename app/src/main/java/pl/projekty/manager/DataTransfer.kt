package pl.projekty.manager

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Import / eksport danych.
 *
 * JSON – pełna kopia zapasowa (projekty, zadania, dziennik).
 * CSV  – prosty import/eksport zadań, np. z Excela / Arkuszy Google.
 *        Kolumny: projekt;zadanie;status;priorytet;termin;notatki
 *        (separator ; lub , – wykrywany automatycznie, termin w formacie RRRR-MM-DD)
 */
object DataTransfer {

    private val dateFmt get() = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }

    // ---------------- JSON ----------------

    fun toJson(projects: List<Project>): String = JSONObject()
        .put("app", "ProjektManager")
        .put("version", 1)
        .put("exportedAt", System.currentTimeMillis())
        .put("projects", JSONArray().apply { projects.forEach { put(it.toJson()) } })
        .toString(2)

    /** Akceptuje zarówno obiekt {"projects":[...]} jak i gołą tablicę projektów. */
    fun fromJson(text: String): List<Project> {
        val trimmed = text.trim().removePrefix("﻿")
        val arr = if (trimmed.startsWith("[")) JSONArray(trimmed)
        else JSONObject(trimmed).getJSONArray("projects")
        return (0 until arr.length()).mapNotNull {
            runCatching { Project.fromJson(arr.getJSONObject(it)) }.getOrNull()
        }
    }

    // ---------------- Dziennik (kalendarz-nas) ----------------

    const val DZIENNIK_FORMAT = "projekty-do-dziennika"

    /**
     * Eksport zadań w formacie zadań aplikacji Dziennik (kalendarz-nas):
     *  - zadanie z terminem  -> scope "w", key = niedziela rozpoczynająca tydzień (RRRR-MM-DD), day = 0..6 (0 = niedziela)
     *  - zadanie bez terminu -> scope "m", key = miesiąc terminu projektu lub bieżący (RRRR-MM), day = null
     * ID mają postać "pm_<id zadania>", więc ponowny import może zaktualizować te same zadania zamiast je dublować.
     * Ręczne wpisy z dziennika projektu trafiają do listy "notes" (data + tekst).
     */
    fun toDziennik(projects: List<Project>, includeDone: Boolean): String {
        val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val monFmt = SimpleDateFormat("yyyy-MM", Locale.US)
        val tasks = JSONArray()
        val notes = JSONArray()
        for (p in projects) {
            for (t in p.tasks) {
                if (!includeDone && t.status == TaskStatus.DONE) continue
                val o = JSONObject()
                    .put("id", "pm_" + t.id)
                    .put("text", "[${p.name}] ${t.title}")
                    .put("done", t.status == TaskStatus.DONE)
                    .put("src", "projekty")
                    .put("project", p.name)
                    .put("priority", t.priority.name.lowercase())
                    .put("status", t.status.label)
                if (t.notes.isNotBlank()) o.put("note", t.notes)
                val due = t.dueDate
                if (due != null) {
                    val c = java.util.Calendar.getInstance().apply { timeInMillis = due }
                    val dow = c.get(java.util.Calendar.DAY_OF_WEEK) - java.util.Calendar.SUNDAY // 0 = niedziela
                    val sunday = (c.clone() as java.util.Calendar).apply { add(java.util.Calendar.DAY_OF_MONTH, -dow) }
                    o.put("scope", "w").put("key", dayFmt.format(sunday.time)).put("day", dow).put("date", dayFmt.format(c.time))
                } else {
                    o.put("scope", "m").put("key", monFmt.format(java.util.Date(p.deadline ?: System.currentTimeMillis())))
                        .put("day", JSONObject.NULL)
                }
                tasks.put(o)
            }
            for (e in p.journal) if (!e.auto) notes.put(
                JSONObject().put("id", "pm_" + e.id).put("date", dayFmt.format(java.util.Date(e.date)))
                    .put("project", p.name).put("text", e.text)
            )
        }
        return JSONObject()
            .put("format", DZIENNIK_FORMAT)
            .put("version", 1)
            .put("exportedAt", System.currentTimeMillis())
            .put("tasks", tasks)
            .put("notes", notes)
            .toString(2)
    }

    // ---------------- CSV ----------------

    const val CSV_HEADER = "projekt;zadanie;status;priorytet;termin;notatki"

    fun toCsv(projects: List<Project>): String = buildString {
        append('﻿') // BOM, żeby Excel poprawnie pokazał polskie znaki
        append(CSV_HEADER).append("\r\n")
        for (p in projects) for (t in p.tasks) {
            listOf(
                p.name, t.title, t.status.label, t.priority.label,
                t.dueDate?.let { dateFmt.format(it) } ?: "", t.notes
            ).joinTo(this, ";") { escape(it) }
            append("\r\n")
        }
    }

    private fun escape(v: String) =
        if (v.any { it == ';' || it == '"' || it == '\n' || it == ',' }) "\"" + v.replace("\"", "\"\"") + "\""
        else v

    /** Zwraca mapę: nazwa projektu -> lista zadań. */
    fun fromCsv(text: String): Map<String, List<Task>> {
        val clean = text.removePrefix("﻿")
        val firstLine = clean.lineSequence().firstOrNull { it.isNotBlank() } ?: return emptyMap()
        val sep = if (firstLine.count { it == ';' } >= firstLine.count { it == ',' }) ';' else ','
        val rows = parseCsv(clean, sep).filter { r -> r.any { it.isNotBlank() } }
        if (rows.isEmpty()) return emptyMap()

        // Nagłówek opcjonalny – jeśli jest, używamy go do mapowania kolumn
        val header = rows.first().map { it.trim().lowercase() }
        val hasHeader = header.any { it in setOf("projekt", "project", "zadanie", "task", "title", "tytuł") }
        fun col(vararg names: String, default: Int): Int =
            if (!hasHeader) default else header.indexOfFirst { it in names }.takeIf { it >= 0 } ?: -1

        val cProject = col("projekt", "project", default = 0)
        val cTitle = col("zadanie", "task", "title", "tytuł", "nazwa", default = 1)
        val cStatus = col("status", "stan", default = 2)
        val cPrio = col("priorytet", "priority", default = 3)
        val cDue = col("termin", "deadline", "due", "data", default = 4)
        val cNotes = col("notatki", "notes", "opis", "uwagi", default = 5)

        val result = linkedMapOf<String, MutableList<Task>>()
        for (r in if (hasHeader) rows.drop(1) else rows) {
            fun get(i: Int) = if (i in r.indices) r[i].trim() else ""
            val title = get(cTitle)
            if (title.isBlank()) continue
            val project = get(cProject).ifBlank { "Import" }
            result.getOrPut(project) { mutableListOf() } += Task(
                title = title,
                notes = get(cNotes),
                status = parseStatus(get(cStatus)),
                priority = parsePriority(get(cPrio)),
                dueDate = parseDate(get(cDue))
            )
        }
        return result
    }

    private fun parseStatus(s: String): TaskStatus = s.lowercase().let {
        when {
            it.isBlank() -> TaskStatus.TODO
            it.startsWith("zrob") || it.startsWith("done") || it.startsWith("gotow") ||
                it.startsWith("zako") || it == "x" || it == "tak" || it == "1" -> TaskStatus.DONE
            it.contains("tok") || it.contains("progress") || it.contains("trak") -> TaskStatus.IN_PROGRESS
            else -> TaskStatus.TODO
        }
    }

    private fun parsePriority(s: String): Priority = s.lowercase().let {
        when {
            it.startsWith("wys") || it.startsWith("high") || it == "3" || it == "!" -> Priority.HIGH
            it.startsWith("nis") || it.startsWith("low") || it == "1" -> Priority.LOW
            else -> Priority.MEDIUM
        }
    }

    private fun parseDate(s: String): Long? {
        if (s.isBlank()) return null
        for (pattern in listOf("yyyy-MM-dd", "dd.MM.yyyy", "dd-MM-yyyy", "dd/MM/yyyy")) {
            runCatching {
                return SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }.parse(s)!!.time
            }
        }
        return null
    }

    /** Parser CSV obsługujący cudzysłowy i znaki nowej linii w polach. */
    private fun parseCsv(text: String, sep: Char): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') { field.append('"'); i++ }
                    else inQuotes = false
                } else field.append(c)
            } else when (c) {
                '"' -> inQuotes = true
                sep -> { row.add(field.toString()); field.clear() }
                '\r' -> {}
                '\n' -> { row.add(field.toString()); field.clear(); rows.add(row); row = mutableListOf() }
                else -> field.append(c)
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) { row.add(field.toString()); rows.add(row) }
        return rows
    }
}
