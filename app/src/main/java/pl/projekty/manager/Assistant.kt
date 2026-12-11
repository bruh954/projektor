package pl.projekty.manager

import java.util.Calendar
import kotlin.math.roundToInt

/* ============================================================
 *  Asystent kierownika projektu – reguły działające offline
 * ============================================================ */

enum class InsightLevel { ALERT, WARN, INFO }

enum class InsightAction(val label: String) {
    OPEN_PROJECT("Otwórz"),
    PLAN_PROJECT("Uzupełnij plan"),
    SCHEDULE("Rozplanuj"),
    REVIEW("Przejrzyj"),
    NONE("")
}

data class Insight(
    val level: InsightLevel,
    val title: String,
    val detail: String = "",
    val action: InsightAction = InsightAction.NONE,
    val projectId: String? = null,
    /** Klucz do ukrywania podpowiedzi („Nie teraz”). */
    val key: String = title
)

/** Zadanie z kontekstem projektu – do listy „Na dziś”. */
data class FocusItem(val project: Project, val task: Task, val reason: String)

const val DAY_MS = 24L * 60 * 60 * 1000

fun startOfDay(ms: Long): Long = Calendar.getInstance().apply {
    timeInMillis = ms; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis

fun addDaysLocal(ms: Long, days: Int): Long = Calendar.getInstance().apply { timeInMillis = ms; add(Calendar.DAY_OF_MONTH, days) }.timeInMillis

fun daysBetween(from: Long, to: Long): Int = ((startOfDay(to) - startOfDay(from)).toDouble() / DAY_MS).roundToInt()

private fun plural(n: Int, one: String, few: String, many: String): String {
    val n10 = n % 10; val n100 = n % 100
    return when {
        n == 1 -> one
        n10 in 2..4 && n100 !in 12..14 -> few
        else -> many
    }
}

fun zadan(n: Int) = "$n " + plural(n, "zadanie", "zadania", "zadań")
fun dni(n: Int) = "$n " + plural(n, "dzień", "dni", "dni")

object Assistant {

    private fun open(t: Task) = t.status != TaskStatus.DONE

    /** Zadania na dziś: zaległe, z terminem dziś, pilne na najbliższe 2 dni, zadania w toku. */
    fun focus(projects: List<Project>, now: Long = System.currentTimeMillis()): List<FocusItem> {
        val today = startOfDay(now)
        val out = mutableListOf<FocusItem>()
        for (p in projects.filter { it.status == ProjectStatus.ACTIVE }) for (t in p.tasks.filter(::open)) {
            val due = t.dueDate?.let { startOfDay(it) }
            val reason = when {
                due != null && due < today -> "po terminie ${dni(daysBetween(due, today))}"
                due != null && due == today -> "termin dziś"
                due != null && due <= addDaysLocal(today, 2) && t.priority == Priority.HIGH -> "pilne – termin ${formatDate(due)}"
                t.status == TaskStatus.IN_PROGRESS -> "w toku"
                else -> null
            }
            if (reason != null) out += FocusItem(p, t, reason)
        }
        return out.sortedWith(compareBy<FocusItem>(
            { it.task.dueDate ?: Long.MAX_VALUE },
            { -it.task.priority.ordinal }
        ))
    }

    fun overdue(projects: List<Project>, now: Long = System.currentTimeMillis()): List<Pair<Project, Task>> {
        val today = startOfDay(now)
        return projects.filter { it.status == ProjectStatus.ACTIVE }.flatMap { p ->
            p.tasks.filter { open(it) && it.dueDate != null && startOfDay(it.dueDate) < today }.map { p to it }
        }.sortedBy { it.second.dueDate }
    }

    fun insights(projects: List<Project>, lastReview: Long, now: Long = System.currentTimeMillis()): List<Insight> {
        val today = startOfDay(now)
        val out = mutableListOf<Insight>()
        val active = projects.filter { it.status == ProjectStatus.ACTIVE }

        val overdueAll = overdue(projects, now)
        if (overdueAll.isNotEmpty()) out += Insight(
            InsightLevel.ALERT, "${zadan(overdueAll.size)} po terminie",
            overdueAll.take(3).joinToString("\n") { (p, t) -> "• ${t.title} (${p.name})" } +
                if (overdueAll.size > 3) "\n…" else "",
            InsightAction.REVIEW, key = "overdue"
        )

        for (p in active) {
            val openTasks = p.tasks.filter(::open)

            // termin projektu
            p.deadline?.let { dl ->
                val left = daysBetween(today, dl)
                when {
                    left < 0 -> out += Insight(InsightLevel.ALERT, "„${p.name}” – termin minął ${dni(-left)} temu",
                        "Zostało ${zadan(openTasks.size)}. Ustal nowy termin albo zamknij projekt.", InsightAction.OPEN_PROJECT, p.id)
                    left <= 7 && openTasks.isNotEmpty() -> out += Insight(InsightLevel.WARN, "„${p.name}” – do terminu ${dni(left)}",
                        "Otwarte: ${zadan(openTasks.size)}. Skup się na najważniejszych.", InsightAction.OPEN_PROJECT, p.id)
                }
                // prognoza z harmonogramu (zależności, czasy trwania, zaległości)
                val fc = Scheduler.forecast(p, now)
                val delay = fc.delayDays
                if (left >= 0 && delay != null && delay > 0 && openTasks.isNotEmpty()) out += Insight(InsightLevel.WARN,
                    "„${p.name}” skończy się ${dni(delay)} po terminie",
                    "Prognoza końca: ${fc.end?.let { formatDate(it) }}. Skróć zadania z ścieżki krytycznej, usuń mniej ważne albo przesuń termin.",
                    InsightAction.OPEN_PROJECT, p.id, "delay_${p.id}")
                // zagrożenie: postęp mniejszy niż upływ czasu
                else if (left > 0 && p.tasks.size >= 3 && dl > p.createdAt) {
                    val elapsed = ((now - p.createdAt).toFloat() / (dl - p.createdAt)).coerceIn(0f, 1f)
                    if (elapsed - p.progress > 0.25f) out += Insight(InsightLevel.WARN, "„${p.name}” może się nie zmieścić w terminie",
                        "Postęp ${(p.progress * 100).toInt()}% przy ${(elapsed * 100).toInt()}% czasu. Przejrzyj zakres albo przesuń termin.",
                        InsightAction.OPEN_PROJECT, p.id)
                }
            }

            // kamienie milowe
            for (m in p.milestones.filter { !it.done && it.date != null }) {
                val left = daysBetween(today, m.date!!)
                val mOpen = openTasks.count { it.milestoneId == m.id }
                when {
                    left < 0 -> out += Insight(InsightLevel.ALERT, "Kamień milowy „${m.name}” przeterminowany",
                        "Projekt „${p.name}”, termin ${formatDate(m.date)}" + if (mOpen > 0) ", otwarte: ${zadan(mOpen)}" else "",
                        InsightAction.OPEN_PROJECT, p.id, "ms_${m.id}")
                    left <= 3 -> out += Insight(InsightLevel.WARN, "Kamień milowy „${m.name}” za ${dni(left)}",
                        "Projekt „${p.name}”" + if (mOpen > 0) ", otwarte: ${zadan(mOpen)}" else " – wszystko gotowe?",
                        InsightAction.OPEN_PROJECT, p.id, "ms_${m.id}")
                }
            }

            // braki w planie
            when {
                p.tasks.isEmpty() -> out += Insight(InsightLevel.INFO, "„${p.name}” nie ma zadań",
                    "Przejdź kreator planowania – pomogę rozpisać projekt na kroki.", InsightAction.PLAN_PROJECT, p.id)
                p.goal.isBlank() -> out += Insight(InsightLevel.INFO, "„${p.name}” – brak celu projektu",
                    "Jasny cel i kryteria sukcesu ułatwiają decyzje. Zajmie to 2 minuty.", InsightAction.PLAN_PROJECT, p.id)
                p.deadline == null -> out += Insight(InsightLevel.INFO, "„${p.name}” nie ma terminu",
                    "Ustal termin końcowy i kamienie milowe.", InsightAction.PLAN_PROJECT, p.id)
            }
            val undated = openTasks.count { it.dueDate == null }
            if (undated >= 3) out += Insight(InsightLevel.INFO, "„${p.name}”: ${zadan(undated)} bez terminu",
                "Rozłożę je równomiernie do kamieni milowych i terminu projektu.", InsightAction.SCHEDULE, p.id, "undated_${p.id}")

            p.risks.filter { it.level == RiskLevel.HIGH && it.mitigation.isBlank() }.forEach { r ->
                out += Insight(InsightLevel.INFO, "Wysokie ryzyko bez planu działania", "„${r.text}” w projekcie „${p.name}”",
                    InsightAction.PLAN_PROJECT, p.id, "risk_${r.id}")
            }

            val idle = daysBetween(p.lastActivity, now)
            if (idle >= 10 && openTasks.isNotEmpty()) out += Insight(InsightLevel.INFO, "„${p.name}” – brak aktywności od ${dni(idle)}",
                "Czy projekt jest nadal aktywny? Możesz go wstrzymać albo zaplanować następny krok.", InsightAction.OPEN_PROJECT, p.id, "idle_${p.id}")
        }

        if (active.isNotEmpty() && daysBetween(lastReview, now) >= 7) out += Insight(
            InsightLevel.INFO, "Czas na przegląd tygodnia",
            "Przejdziemy razem przez zaległe i nierozplanowane zadania – kilka minut.", InsightAction.REVIEW, key = "weekly"
        )

        return out.sortedBy { it.level.ordinal }
    }

    /** Krótki tekst do powiadomienia; null = nie ma o czym przypominać. */
    fun digest(projects: List<Project>, now: Long = System.currentTimeMillis()): Pair<String, String>? {
        val today = startOfDay(now)
        val active = projects.filter { it.status == ProjectStatus.ACTIVE }
        val dueToday = active.flatMap { p -> p.tasks.filter { open(it) && it.dueDate != null && startOfDay(it.dueDate) == today }.map { p to it } }
        val overdue = overdue(projects, now)
        val tomorrow = addDaysLocal(today, 1)
        val dueTomorrow = active.flatMap { p -> p.tasks.filter { open(it) && it.dueDate != null && startOfDay(it.dueDate) == tomorrow }.map { p to it } }
        val milestones = active.flatMap { p -> p.milestones.filter { !it.done && it.date != null && daysBetween(today, it.date) in 0..2 }.map { p to it } }
        if (dueToday.isEmpty() && overdue.isEmpty() && dueTomorrow.isEmpty() && milestones.isEmpty()) return null

        val title = buildList {
            if (dueToday.isNotEmpty()) add("Dziś: ${zadan(dueToday.size)}")
            if (overdue.isNotEmpty()) add("po terminie: ${overdue.size}")
            if (isEmpty() && dueTomorrow.isNotEmpty()) add("Jutro: ${zadan(dueTomorrow.size)}")
            if (isEmpty()) add("Zbliżają się kamienie milowe")
        }.joinToString(", ")
        val lines = buildList {
            dueToday.take(4).forEach { (p, t) -> add("• ${t.title} – ${p.name}") }
            overdue.take(3).forEach { (p, t) -> add("⚠ ${t.title} – ${p.name} (od ${formatDate(t.dueDate!!)})") }
            milestones.forEach { (p, m) -> add("◆ ${m.name} – ${p.name}, ${formatDate(m.date!!)}") }
            if (dueToday.isEmpty() && dueTomorrow.isNotEmpty()) dueTomorrow.take(3).forEach { (p, t) -> add("• jutro: ${t.title} – ${p.name}") }
        }
        return title to lines.joinToString("\n")
    }

    /**
     * Rozkłada terminy zadań bez daty równomiernie:
     * zadania kamienia milowego – między poprzednim kamieniem (lub dziś) a datą kamienia,
     * pozostałe – między dziś a terminem projektu (albo przez 4 tygodnie, gdy terminu nie ma).
     * Ważniejsze zadania dostają wcześniejsze terminy. Weekendy są pomijane.
     */
    fun autoSchedule(tasks: List<Task>, milestones: List<Milestone>, deadline: Long?, overwrite: Boolean, now: Long = System.currentTimeMillis()): List<Task> {
        val today = startOfDay(now)
        val result = tasks.associateBy { it.id }.toMutableMap()
        fun spread(group: List<Task>, from: Long, to: Long) {
            val todo = group.filter { it.status != TaskStatus.DONE && (overwrite || it.dueDate == null) }
                .sortedBy { -it.priority.ordinal }
            if (todo.isEmpty()) return
            val start = maxOf(from, today)
            val end = maxOf(to, start)
            val span = daysBetween(start, end).coerceAtLeast(0)
            todo.forEachIndexed { i, t ->
                val offset = if (todo.size == 1) span else (span.toDouble() * (i + 1) / todo.size).roundToInt()
                result[t.id] = t.copy(dueDate = workday(addDaysLocal(start, offset), start))
            }
        }
        var prev = today
        val dated = milestones.filter { it.date != null }.sortedBy { it.date }
        for (m in dated) {
            spread(tasks.filter { it.milestoneId == m.id }, prev, m.date!!)
            prev = startOfDay(m.date)
        }
        val rest = tasks.filter { t -> t.milestoneId == null || dated.none { it.id == t.milestoneId } }
        val restEnd = deadline ?: dated.lastOrNull()?.date ?: addDaysLocal(today, 28)
        spread(rest, today, restEnd)
        return tasks.map { result.getValue(it.id) }
    }

    /** Przesuwa sobotę/niedzielę na piątek (nie wcześniej niż `min`) albo na poniedziałek. */
    private fun workday(ms: Long, min: Long): Long {
        val c = Calendar.getInstance().apply { timeInMillis = ms }
        val back = when (c.get(Calendar.DAY_OF_WEEK)) { Calendar.SATURDAY -> -1; Calendar.SUNDAY -> -2; else -> 0 }
        if (back == 0) return startOfDay(ms)
        val friday = addDaysLocal(ms, back)
        return startOfDay(if (friday >= min) friday else addDaysLocal(ms, if (back == -1) 2 else 1))
    }
}
