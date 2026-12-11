# Projekty – aplikacja Android do zarządzania projektami

Natywna aplikacja (Kotlin + Jetpack Compose), działa offline, dane trzymane lokalnie na telefonie.

## Funkcje
- **Asystent kierownika projektu** (zakładka startowa): lista „Na dziś”, podpowiedzi (zaległości, zagrożone terminy, braki w planie, brak aktywności, przegląd tygodnia), prognozy końca projektów.
- **Kreator planowania krok po kroku**: cel i kryteria sukcesu → etapy (kamienie milowe) → zadania z czasem trwania → ryzyka (działania zapobiegawcze jako zadania) → ludzie → harmonogram (po kolei / rozłożony) → podsumowanie z listą kontrolną.
- **Harmonogram i prognoza końca**: zależności między zadaniami, czas trwania w dniach roboczych, automatyczne przeliczanie terminów przy opóźnieniu lub przyspieszeniu, ścieżka krytyczna, prognoza wg tempa pracy.
- **Przypomnienia**: codzienne podsumowanie o wybranej godzinie (zadania na dziś, zaległości, kamienie milowe) oraz **nawyki** (np. nauka języka) z własną godziną, serią 🔥 i informacją, o ile dni przesunie się cel, jeśli dziś odpuścisz.
- **Morale**: pochwała po każdym zadaniu („Do »Realizacja« zostało już tylko 1 zadanie!”), automatyczne zaliczenie kamienia milowego po ostatnim zadaniu etapu z oknem gratulacji („🎉 Wow! Udało się osiągnąć…, zostało już tylko…”), gratulacje na koniec projektu; powiadomienia o kamieniach milowych 3 dni przed, dzień przed, w dniu i przy spóźnieniu.
- **Przegląd zaległości**: zadanie po zadaniu – zrobione / dziś / jutro / za tydzień / inna data / usuń.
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
