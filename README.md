# Projekty – aplikacja Android do zarządzania projektami

Natywna aplikacja (Kotlin + Jetpack Compose), działa offline, dane trzymane lokalnie na telefonie.

## Funkcje
- **Wiele projektów** – kolor, opis, termin, status (aktywny / wstrzymany / zakończony), pasek postępu, podsumowanie (otwarte zadania, po terminie).
- **Zadania** – status (Do zrobienia / W toku / Zrobione), priorytet, termin, notatki, filtrowanie.
- **Procesy w logice BPMN** – w każdym projekcie dowolna liczba procesów:
  - elementy: zdarzenie Start / Koniec, Zadanie (z wykonawcą/rolą – odpowiednik toru), bramka **XOR** (decyzja z warunkami), bramka **AND** (równoległość), pętle;
  - automatycznie rysowany diagram, walidacja (brak wejścia/wyjścia, nieopisane warunki);
  - **symulacja przebiegu** (żetony jak w BPMN, wybór gałęzi na decyzjach);
  - **utwórz zadania z kroków procesu** jednym kliknięciem;
  - **import / eksport plików `.bpmn`** (BPMN 2.0 – otwiera się w Camunda Modeler, bpmn.io, draw.io).
- **Szablony projektów i procesów** – wbudowane (IT, remont, wydarzenie, marketing; akceptacja dokumentu, zakup, reklamacja, wdrożenie pracownika, change request) oraz własne:
  - każdy szablon można edytować (zadania, procesy, diagram), usuwać i dodawać nowe,
  - „Zapisz jako szablon” z dowolnego projektu lub procesu,
  - wybór szablonu przy tworzeniu projektu i procesu, przywracanie wbudowanych.
- **Dziennik projektu** – wpisy z datą + automatyczne wpisy (utworzenie projektu, ukończenie zadania, import).
- **Import / eksport danych**
  - JSON – pełna kopia zapasowa (przeniesienie na inny telefon),
  - CSV – import zadań z Excela / Arkuszy Google (`projekt;zadanie;status;priorytet;termin;notatki`),
  - `.bpmn` z menu głównego tworzy nowy projekt z procesem,
  - **Eksport do Dziennika** (aplikacja kalendarz-nas) – plik `format: "projekty-do-dziennika"` z zadaniami w formacie Dziennika
    (`scope` w/m, `key` = niedziela tygodnia RRRR-MM-DD lub miesiąc RRRR-MM, `day` 0–6 = nd–sob, ID `pm_…`) oraz ręcznymi wpisami dziennika projektu (`notes`).

Przykładowe pliki do importu: [`przyklady/`](przyklady).

## Pobranie APK
Każdy push na `main` buduje APK przez GitHub Actions. Gotowy plik: zakładka **Releases → latest → Projekty.apk**.
Na telefonie trzeba zezwolić na instalację z nieznanych źródeł.

## Budowanie lokalnie
Android Studio → *Open* → katalog projektu → *Build → Build APK(s)*.
