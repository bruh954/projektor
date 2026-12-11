package pl.projekty.manager

import java.util.UUID

/* ============================================================
 *  Kopiowanie (nowe ID) – używane przy tworzeniu z szablonu
 * ============================================================ */

fun Process.copyWithNewIds(): Process {
    val map = nodes.associate { it.id to "n_" + UUID.randomUUID().toString().take(8) }
    return copy(
        id = UUID.randomUUID().toString(),
        nodes = nodes.map { it.copy(id = map.getValue(it.id)) },
        flows = flows.filter { it.from in map && it.to in map }
            .map { it.copy(id = "f_" + UUID.randomUUID().toString().take(8), from = map.getValue(it.from), to = map.getValue(it.to)) }
    )
}

/** Świeża kopia projektu: nowe ID, zadania „do zrobienia”, bez terminów i dziennika. */
fun Project.instantiate(): Project {
    val ids = tasks.associate { it.id to UUID.randomUUID().toString() }
    return instantiateWith(ids)
}

private fun Project.instantiateWith(ids: Map<String, String>): Project = copy(
    id = UUID.randomUUID().toString(),
    tasks = tasks.map {
        it.copy(id = ids.getValue(it.id), status = TaskStatus.TODO, dueDate = null, completedAt = null,
            dependsOn = it.dependsOn.mapNotNull { d -> ids[d] }, createdAt = System.currentTimeMillis())
    },
    milestones = milestones.map { it.copy(done = false, date = null) },
    processes = processes.map { it.copyWithNewIds() },
    journal = emptyList(),
    deadline = null,
    createdAt = System.currentTimeMillis()
)

/* ============================================================
 *  Wbudowane szablony (można je edytować, usuwać i przywracać)
 * ============================================================ */

object Templates {
    const val PROCESS_LIBRARY_ID = "tpl_process_library"

    private class ProcBuilder(private val pid: String) {
        val nodes = mutableListOf<ProcNode>()
        val flows = mutableListOf<ProcFlow>()
        fun start(k: String, name: String = "Start") = add(k, NodeType.START, name)
        fun end(k: String, name: String = "Koniec") = add(k, NodeType.END, name)
        fun task(k: String, name: String, lane: String = "") = add(k, NodeType.TASK, name, lane)
        fun xor(k: String, name: String) = add(k, NodeType.XOR, name)
        fun and(k: String) = add(k, NodeType.AND, "")
        private fun add(k: String, t: NodeType, name: String, lane: String = ""): String {
            nodes += ProcNode(id = "${pid}_$k", type = t, name = name, lane = lane); return k
        }
        /** Łańcuch przepływów: a → b → c … */
        fun chain(vararg keys: String) = keys.toList().zipWithNext().forEach { (a, b) -> flow(a, b) }
        fun flow(a: String, b: String, label: String = "") {
            flows += ProcFlow(id = "${pid}_f${flows.size}", from = "${pid}_$a", to = "${pid}_$b", label = label)
        }
    }

    private fun proc(id: String, name: String, description: String, build: ProcBuilder.() -> Unit): Process {
        val b = ProcBuilder(id).apply(build)
        return Process(id = id, name = name, description = description, nodes = b.nodes, flows = b.flows)
    }

    /** Zadania szablonu wykonywane po kolei (każde zależy od poprzedniego), z szacowanym czasem pracy. */
    private fun tasks(vararg items: Pair<String, Priority>): List<Task> {
        val ids = items.mapIndexed { i, (t, _) -> "tt_$i" + "_" + t.hashCode() }
        return items.mapIndexed { i, (t, p) ->
            Task(id = ids[i], title = t, priority = p,
                durationDays = when (p) { Priority.HIGH -> 3; Priority.MEDIUM -> 2; Priority.LOW -> 1 },
                dependsOn = if (i == 0) emptyList() else listOf(ids[i - 1]))
        }
    }

    // ---------- Procesy ----------

    private fun approvalProcess(id: String) = proc(id, "Akceptacja dokumentu", "Przygotowanie, weryfikacja i zatwierdzenie dokumentu z poprawkami w pętli.") {
        start("s", "Potrzebny dokument")
        task("t1", "Przygotuj dokument", "Autor")
        task("t2", "Zweryfikuj dokument", "Kierownik")
        xor("g", "Zatwierdzony?")
        task("t3", "Nanieś poprawki", "Autor")
        task("t4", "Opublikuj / wyślij", "Autor")
        end("e", "Dokument zatwierdzony")
        chain("s", "t1", "t2", "g"); flow("g", "t4", "tak"); flow("g", "t3", "nie"); flow("t3", "t2"); chain("t4", "e")
    }

    private fun purchaseProcess(id: String) = proc(id, "Zakup / zamówienie", "Od zapotrzebowania do odbioru towaru i płatności.") {
        start("s", "Zapotrzebowanie")
        task("t1", "Opisz potrzebę i budżet", "Wnioskodawca")
        xor("g1", "Kwota > limit?")
        task("t2", "Akceptacja przełożonego", "Kierownik")
        xor("g2", "Zaakceptowano?")
        task("t3", "Zbierz oferty", "Zakupy")
        task("t4", "Złóż zamówienie", "Zakupy")
        task("t5", "Odbierz i sprawdź towar", "Wnioskodawca")
        task("t6", "Zapłać fakturę", "Księgowość")
        end("e1", "Zakupiono")
        end("e2", "Odrzucono")
        chain("s", "t1", "g1"); flow("g1", "t2", "tak"); flow("g1", "t3", "nie")
        chain("t2", "g2"); flow("g2", "t3", "tak"); flow("g2", "e2", "nie")
        chain("t3", "t4", "t5", "t6", "e1")
    }

    private fun complaintProcess(id: String) = proc(id, "Obsługa reklamacji", "Przyjęcie, analiza i rozpatrzenie reklamacji klienta.") {
        start("s", "Wpłynęła reklamacja")
        task("t1", "Zarejestruj reklamację", "Obsługa klienta")
        task("t2", "Przeanalizuj zasadność", "Dział jakości")
        xor("g", "Zasadna?")
        task("t3", "Wymień / napraw / zwróć środki", "Dział jakości")
        task("t4", "Uzasadnij odmowę", "Obsługa klienta")
        task("t5", "Poinformuj klienta", "Obsługa klienta")
        end("e", "Zamknięta")
        chain("s", "t1", "t2", "g"); flow("g", "t3", "tak"); flow("g", "t4", "nie")
        flow("t3", "t5"); flow("t4", "t5"); chain("t5", "e")
    }

    private fun onboardingProcess(id: String) = proc(id, "Wdrożenie pracownika", "Równoległe przygotowanie sprzętu, dostępów i szkoleń.") {
        start("s", "Podpisana umowa")
        and("a1")
        task("t1", "Przygotuj sprzęt", "IT")
        task("t2", "Nadaj dostępy i konta", "IT")
        task("t3", "Badania i BHP", "HR")
        and("a2")
        task("t4", "Dzień wdrożeniowy", "Przełożony")
        task("t5", "Ocena po okresie próbnym", "Przełożony")
        end("e", "Pracownik wdrożony")
        chain("s", "a1"); flow("a1", "t1"); flow("a1", "t2"); flow("a1", "t3")
        flow("t1", "a2"); flow("t2", "a2"); flow("t3", "a2"); chain("a2", "t4", "t5", "e")
    }

    private fun changeProcess(id: String) = proc(id, "Zmiana w projekcie (change request)", "Zgłoszenie, ocena wpływu i decyzja o zmianie zakresu.") {
        start("s", "Zgłoszenie zmiany")
        task("t1", "Opisz zmianę", "Zgłaszający")
        task("t2", "Oceń wpływ (czas, koszt, ryzyko)", "Kierownik projektu")
        xor("g", "Decyzja")
        task("t3", "Zaktualizuj plan i budżet", "Kierownik projektu")
        task("t4", "Wdroż zmianę", "Zespół")
        end("e1", "Zmiana wdrożona")
        end("e2", "Zmiana odrzucona")
        chain("s", "t1", "t2", "g"); flow("g", "t3", "akceptacja"); flow("g", "e2", "odrzucenie"); chain("t3", "t4", "e1")
    }

    // ---------- Projekty ----------

    fun builtIn(): List<Project> = listOf(
        Project(
            id = "tpl_it", name = "Wdrożenie systemu / projekt IT", colorIndex = 0,
            description = "Analiza, projekt, realizacja, testy i uruchomienie.",
            tasks = tasks(
                "Spotkanie startowe (kick-off)" to Priority.HIGH,
                "Zebranie wymagań" to Priority.HIGH,
                "Projekt rozwiązania" to Priority.MEDIUM,
                "Realizacja / konfiguracja" to Priority.HIGH,
                "Testy i odbiór" to Priority.HIGH,
                "Szkolenie użytkowników" to Priority.MEDIUM,
                "Uruchomienie produkcyjne" to Priority.HIGH,
                "Podsumowanie projektu" to Priority.LOW
            ),
            processes = listOf(changeProcess("tpl_it_p1"), approvalProcess("tpl_it_p2"))
        ),
        Project(
            id = "tpl_reno", name = "Remont / budowa", colorIndex = 3,
            description = "Od projektu i pozwoleń po odbiór końcowy.",
            tasks = tasks(
                "Inwentaryzacja i pomiary" to Priority.MEDIUM,
                "Projekt i kosztorys" to Priority.HIGH,
                "Zgłoszenie / pozwolenie" to Priority.HIGH,
                "Wybór wykonawcy" to Priority.HIGH,
                "Zamówienie materiałów" to Priority.MEDIUM,
                "Prace rozbiórkowe" to Priority.MEDIUM,
                "Instalacje" to Priority.HIGH,
                "Prace wykończeniowe" to Priority.MEDIUM,
                "Odbiór końcowy" to Priority.HIGH
            ),
            processes = listOf(purchaseProcess("tpl_reno_p1"))
        ),
        Project(
            id = "tpl_event", name = "Wydarzenie / konferencja", colorIndex = 2,
            description = "Planowanie, promocja, organizacja i podsumowanie wydarzenia.",
            tasks = tasks(
                "Cel, budżet i termin" to Priority.HIGH,
                "Rezerwacja miejsca" to Priority.HIGH,
                "Prelegenci / program" to Priority.MEDIUM,
                "Catering" to Priority.MEDIUM,
                "Promocja i zaproszenia" to Priority.MEDIUM,
                "Rejestracja uczestników" to Priority.MEDIUM,
                "Próba techniczna" to Priority.LOW,
                "Ankieta i podsumowanie" to Priority.LOW
            ),
            processes = listOf(purchaseProcess("tpl_event_p1"))
        ),
        Project(
            id = "tpl_mkt", name = "Kampania marketingowa", colorIndex = 4,
            description = "Strategia, kreacja, akceptacje, publikacja i analiza wyników.",
            tasks = tasks(
                "Cel i grupa docelowa" to Priority.HIGH,
                "Budżet i kanały" to Priority.HIGH,
                "Przygotowanie kreacji" to Priority.MEDIUM,
                "Harmonogram publikacji" to Priority.MEDIUM,
                "Start kampanii" to Priority.HIGH,
                "Raport wyników" to Priority.MEDIUM
            ),
            processes = listOf(approvalProcess("tpl_mkt_p1"))
        ),
        Project(
            id = PROCESS_LIBRARY_ID, name = "Szablony procesów",
            processes = listOf(
                approvalProcess("tpl_proc_approval"),
                purchaseProcess("tpl_proc_purchase"),
                complaintProcess("tpl_proc_complaint"),
                onboardingProcess("tpl_proc_onboarding"),
                changeProcess("tpl_proc_change")
            )
        )
    )
}
