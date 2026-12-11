package pl.projekty.manager

/* ============================================================
 *  Morale: pochwały, gratulacje i motywujące przypomnienia
 * ============================================================ */

/** Duże wydarzenie do pokazania w oknie gratulacji. */
data class Celebration(
    val emoji: String,
    val title: String,
    val text: String,
    val projectId: String
)

object Morale {

    private val praise = listOf(
        "Brawo!", "Świetna robota!", "Kolejne z głowy ✔", "Tak trzymać!", "Idzie Ci świetnie!",
        "Jeden krok bliżej!", "Super, odhaczone!", "Mocny ruch!", "Do przodu! 💪"
    )
    private val wow = listOf("Wow!", "Brawo!", "Gratulacje!", "Udało się!", "Ekstra!")

    private fun pick(list: List<String>, seed: String) = list[Math.floorMod(seed.hashCode(), list.size)]

    /** Krótka pochwała po zakończeniu zadania – z tym, co jeszcze zostało. */
    fun cheerTask(p: Project, t: Task): String {
        val open = p.tasks.count { it.status != TaskStatus.DONE }
        val ms = t.milestoneId?.let { id -> p.milestones.find { it.id == id } }
        val msOpen = ms?.let { m -> p.tasks.count { it.milestoneId == m.id && it.status != TaskStatus.DONE } } ?: 0
        val tail = when {
            open == 0 -> "To było ostatnie zadanie projektu!"
            ms != null && !ms.done && msOpen in 1..3 -> "Do „${ms.name}” " + (if (msOpen == 1) "zostało już tylko 1 zadanie!" else "zostały tylko ${zadan(msOpen)}.")
            open <= 3 -> "Do końca projektu " + (if (open == 1) "zostało już tylko 1 zadanie!" else "zostały tylko ${zadan(open)}!")
            else -> "„${p.name}”: ${(p.progress * 100).toInt()}% gotowe."
        }
        return "${pick(praise, t.id)} $tail"
    }

    /** Gratulacje po osiągnięciu kamienia milowego. */
    fun milestoneReached(p: Project, m: Milestone, now: Long = System.currentTimeMillis()): Celebration {
        val next = p.milestones.filter { !it.done && it.id != m.id }
        val nextM = next.minByOrNull { it.date ?: Long.MAX_VALUE }
        val open = p.tasks.count { it.status != TaskStatus.DONE }
        val onTime = m.date?.let { daysBetween(it, now) }
        val lines = buildList {
            when {
                onTime == null -> {}
                onTime < 0 -> add("I to ${dni(-onTime)} przed planem! 🚀")
                onTime == 0 -> add("Dokładnie w terminie! 🎯")
                else -> add("Z małym poślizgiem – ale jest! Liczy się, że dowiezione.")
            }
            add("Projekt „${p.name}”: ${(p.progress * 100).toInt()}% gotowe.")
            when {
                nextM != null -> {
                    val nOpen = p.tasks.count { it.milestoneId == nextM.id && it.status != TaskStatus.DONE }
                    add("Zostało już " + (if (next.size == 1) "tylko: " else "${next.size} " + (if (next.size in 2..4) "etapy" else "etapów") + ", najbliższy: ") +
                        "◆ ${nextM.name}" + (if (nOpen > 0) " (${zadan(nOpen)})" else "") +
                        (nextM.date?.let { " – do ${formatDate(it)}" } ?: "") + ".")
                }
                open > 0 -> add("To był ostatni etap! Zostały jeszcze ${zadan(open)} i koniec.")
                else -> add("To był ostatni etap – projekt gotowy!")
            }
        }
        return Celebration("🎉", "${pick(wow, m.id)} Udało się osiągnąć „${m.name}”!", lines.joinToString("\n"), p.id)
    }

    /** Gratulacje po ukończeniu wszystkich zadań projektu. */
    fun projectDone(p: Project, now: Long = System.currentTimeMillis()): Celebration {
        val d = p.deadline?.let { daysBetween(it, now) }
        val days = daysBetween(p.createdAt, now).coerceAtLeast(1)
        val text = buildList {
            add("Wszystkie ${zadan(p.tasks.size)} zrobione w ${dni(days)}.")
            when {
                d == null -> {}
                d < 0 -> add("${dni(-d)} przed terminem – mistrzostwo! 🏆")
                d == 0 -> add("Dokładnie w terminie! 🎯")
                else -> add("Termin minął ${dni(d)} temu, ale projekt dowieziony – to się liczy.")
            }
            if (p.successCriteria.isNotBlank()) add("Sprawdź kryteria sukcesu w zakładce Plan i zamknij projekt.")
            else add("Możesz oznaczyć projekt jako zakończony.")
        }
        return Celebration("🏆", "Projekt „${p.name}” ukończony!", text.joinToString("\n"), p.id)
    }

    /** Przypomnienie o kamieniu milowym (dni do terminu: 3, 1, 0 lub ujemne = spóźniony). */
    fun milestoneReminder(p: Project, m: Milestone, daysLeft: Int): Pair<String, String> {
        val open = p.tasks.filter { it.milestoneId == m.id && it.status != TaskStatus.DONE }
        val done = p.tasks.count { it.milestoneId == m.id && it.status == TaskStatus.DONE }
        val title = when {
            daysLeft < 0 -> "◆ „${m.name}” się spóźnia (${dni(-daysLeft)})"
            daysLeft == 0 -> "◆ Dziś kamień milowy: „${m.name}”"
            daysLeft == 1 -> "◆ Jutro: „${m.name}”"
            else -> "◆ Za ${dni(daysLeft)}: „${m.name}”"
        }
        val text = buildList {
            add("Projekt „${p.name}”.")
            when {
                open.isEmpty() -> add("Wszystkie zadania etapu zrobione – odhacz kamień i świętuj! 🎉")
                open.size == 1 -> add("Zostało już tylko jedno: ${open.first().title}. Dasz radę!")
                daysLeft < 0 -> add("Zostały ${zadan(open.size)}. Jeden mały krok dziś – i znów jesteś na torze.")
                else -> add("Zostały ${zadan(open.size)}" + (if (done > 0) ", zrobione już $done 💪" else "") + ". Najpierw: ${open.minByOrNull { it.dueDate ?: Long.MAX_VALUE }?.title}.")
            }
        }
        return title to text.joinToString("\n")
    }
}
