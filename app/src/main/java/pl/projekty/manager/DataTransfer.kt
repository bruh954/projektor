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
