package pl.projekty.manager

import java.util.Calendar
import kotlin.math.ceil

/* ============================================================
 *  Harmonogram: dni robocze, zależności, prognoza końca projektu
 * ============================================================ */

data class Forecast(
    /** Prognozowany dzień zakończenia każdego zadania. */
    val finish: Map<String, Long>,
    /** Prognozowany koniec projektu (null = brak zadań). */
    val end: Long?,
    /** Różnica w dniach względem terminu projektu: >0 opóźnienie, <0 zapas, null = brak terminu. */
    val delayDays: Int?,
    /** Prognoza końca każdego kamienia milowego. */
    val milestoneEnd: Map<String, Long>,
    /** Prognoza wg tempa pracy z ostatnich 4 tygodni (null = za mało danych). */
    val velocityEnd: Long?,
    /** Zadania, które wyznaczają koniec projektu (ścieżka krytyczna). */
    val critical: Set<String>
)

object Scheduler {

    private fun isWeekend(ms: Long): Boolean {
        val d = Calendar.getInstance().apply { timeInMillis = ms }.get(Calendar.DAY_OF_WEEK)
        return d == Calendar.SATURDAY || d == Calendar.SUNDAY
    }

    /** Ten sam dzień, jeśli roboczy; w przeciwnym razie najbliższy poniedziałek. */
    fun workdayOnOrAfter(ms: Long): Long {
        var d = startOfDay(ms)
        while (isWeekend(d)) d = addDaysLocal(d, 1)
        return d
    }

    /** Dodaje n dni roboczych (n >= 0) do dnia roboczego. */
    fun addWorkdays(start: Long, n: Int): Long {
        var d = workdayOnOrAfter(start)
        var left = n
        while (left > 0) { d = addDaysLocal(d, 1); if (!isWeekend(d)) left-- }
        return d
    }

    fun nextWorkday(ms: Long) = workdayOnOrAfter(addDaysLocal(startOfDay(ms), 1))

    /**
     * Prognoza zakończenia zadań.
     * - zadanie zrobione: dzień zakończenia (albo termin),
     * - otwarte: start = najpóźniej dziś lub dzień roboczy po zakończeniu poprzedników,
     *   koniec = start + czas trwania (w toku: połowa),
     * - bez zależności i z terminem w przyszłości: zostaje termin, chyba że nie da się zdążyć,
     * - z zależnościami i włączonym przeliczaniem: termin wynika tylko z poprzedników (przyspieszenia też się liczą).
     */
    fun forecast(p: Project, now: Long = System.currentTimeMillis()): Forecast {
        val today = workdayOnOrAfter(now)
        val byId = p.tasks.associateBy { it.id }
        val memo = HashMap<String, Long>()
        val visiting = HashSet<String>()
        val driver = HashMap<String, String?>() // poprzednik decydujący o starcie

        fun fin(t: Task): Long {
            memo[t.id]?.let { return it }
            if (!visiting.add(t.id)) return t.dueDate?.let { startOfDay(it) } ?: today // pętla zależności
            val result: Long
            if (t.status == TaskStatus.DONE) {
                result = startOfDay(t.completedAt ?: t.dueDate ?: now)
                driver[t.id] = null
            } else {
                val preds = t.dependsOn.mapNotNull { byId[it] }
                var predFin: Long? = null; var predId: String? = null
                for (q in preds) { val f = fin(q); if (predFin == null || f > predFin) { predFin = f; predId = q.id } }
                val start = if (predFin != null) maxOf(today, nextWorkday(predFin)) else today
                val dur = t.durationDays.coerceAtLeast(1)
                val remaining = if (t.status == TaskStatus.IN_PROGRESS) ceil(dur / 2.0).toInt() else dur
                val computed = addWorkdays(start, remaining - 1)
                val planned = t.dueDate?.let { startOfDay(it) }
                result = when {
                    planned == null -> computed
                    preds.isNotEmpty() && p.autoShift -> computed
                    else -> maxOf(planned, computed)
                }
                driver[t.id] = if (preds.isNotEmpty() && result == computed) predId else null
            }
            visiting.remove(t.id)
            memo[t.id] = result
            return result
        }
        p.tasks.forEach { fin(it) }

        val end = memo.values.maxOrNull()
        val delay = if (end != null && p.deadline != null) daysBetween(p.deadline, end) else null
        val msEnd = p.milestones.associate { m ->
            m.id to (p.tasks.filter { it.milestoneId == m.id }.mapNotNull { memo[it.id] }.maxOrNull() ?: (m.date ?: 0L))
        }.filterValues { it > 0 }

        // ścieżka krytyczna: od zadania kończącego projekt wstecz po poprzednikach decydujących o starcie
        val critical = HashSet<String>()
        var cur = p.tasks.filter { it.status != TaskStatus.DONE }.maxByOrNull { memo[it.id] ?: 0L }?.id
        while (cur != null && critical.add(cur)) cur = driver[cur]

        return Forecast(memo, end, delay, msEnd, velocityEnd(p, now), critical)
    }

    /** Prognoza wg tempa: zadania zakończone w ostatnich 28 dniach. */
    fun velocityEnd(p: Project, now: Long = System.currentTimeMillis()): Long? {
        val open = p.tasks.count { it.status != TaskStatus.DONE }
        if (open == 0) return null
        val since = now - 28 * DAY_MS
        val done = p.tasks.count { it.status == TaskStatus.DONE && (it.completedAt ?: 0L) >= since }
        if (done < 2) return null
        val perDay = done / 28.0
        return startOfDay(now + (open / perDay * DAY_MS).toLong())
    }

    /**
     * Przelicza terminy zadań zależnych (gdy autoShift włączone).
     * Zwraca projekt z nowymi terminami i liczbę zmienionych zadań.
     */
    fun reflow(p: Project, now: Long = System.currentTimeMillis()): Pair<Project, Int> {
        if (!p.autoShift || p.tasks.none { it.dependsOn.isNotEmpty() }) return p to 0
        val f = forecast(p, now)
        var changed = 0
        val tasks = p.tasks.map { t ->
            if (t.status == TaskStatus.DONE || t.dependsOn.none { d -> p.tasks.any { it.id == d } }) t
            else {
                val nf = f.finish[t.id]
                if (nf != null && (t.dueDate == null || startOfDay(t.dueDate) != nf)) { changed++; t.copy(dueDate = nf) } else t
            }
        }
        return p.copy(tasks = tasks) to changed
    }

    /** Krótki opis prognozy, np. „koniec 12 sty 2027 · 3 dni po terminie”. */
    fun describe(f: Forecast): String? {
        val end = f.end ?: return null
        val d = f.delayDays
        return "Prognoza końca: ${formatDate(end)}" + when {
            d == null -> ""
            d > 0 -> " · ${dni(d)} po terminie"
            d < 0 -> " · ${dni(-d)} zapasu"
            else -> " · dokładnie w terminie"
        }
    }

    /** Ustawia zadania w łańcuch (każde po poprzednim) w podanej kolejności. */
    fun chain(tasks: List<Task>): List<Task> = tasks.mapIndexed { i, t ->
        if (i == 0) t else t.copy(dependsOn = (t.dependsOn + tasks[i - 1].id).distinct())
    }
}
