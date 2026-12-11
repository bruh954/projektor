# Import zadań z aplikacji Projekty do Dziennika

Specyfikacja dla repozytorium `kalendarz-nas` (aplikacja Dziennik, `nas-app`).
Źródło danych: aplikacja Android **Projekty** (repozytorium `bruh954/projektor`),
menu ⋮ → **Eksport do Dziennika** → plik `projekty-dziennik-RRRR-MM-DD.json`.

## Cel

Dodać w Dzienniku import, który **dokłada** zadania z projektów do prywatnego kalendarza
i **aktualizuje** te zaimportowane wcześniej. Nie może niczego zastępować.

Obecny import **Ustawienia → Przeprowadzka z claude.ai** (`APP.importData`) podmienia cały `state`
i dziennik `J`, więc do tego się nie nadaje. Jest potrzebna osobna funkcja.

## Format pliku

```json
{
  "format": "projekty-do-dziennika",
  "version": 1,
  "exportedAt": 1765459200000,
  "tasks": [
    {
      "id": "pm_3f2a9c1e-…",
      "text": "[Remont biura] Wybrać wykonawcę",
      "done": false,
      "src": "projekty",
      "project": "Remont biura",
      "priority": "high",
      "status": "W toku",
      "note": "Minimum 3 oferty",
      "scope": "w",
      "key": "2026-12-20",
      "day": 0,
      "date": "2026-12-20"
    },
    {
      "id": "pm_77b0…",
      "text": "[Strona WWW] Zatwierdzić projekt graficzny",
      "done": false,
      "src": "projekty",
      "project": "Strona WWW",
      "priority": "low",
      "status": "Do zrobienia",
      "scope": "m",
      "key": "2027-01",
      "day": null
    }
  ],
  "notes": [
    { "id": "pm_a1b2…", "date": "2026-12-11", "project": "Remont biura", "text": "Spotkanie z kierownikiem budowy" }
  ]
}
```

### Pola zadania

| Pole | Typ | Znaczenie | W Dzienniku |
|---|---|---|---|
| `id` | string, zawsze `pm_…` | stałe ID zadania z Projektów | `task.id` (klucz do aktualizacji) |
| `text` | string | `[Projekt] Tytuł` | `task.text` |
| `done` | bool | zadanie zrobione | `task.done` |
| `scope` | `"w"` / `"m"` | tydzień / miesiąc | `task.scope` |
| `key` | string | `w`: data niedzieli tygodnia `RRRR-MM-DD` (= `dkey(sundayOf(d))`); `m`: `RRRR-MM` (= `mkey`) | `task.key` |
| `day` | int / null | `w`: dzień tygodnia 0–6, 0 = niedziela (= `getUTCDay()`); `m`: zawsze `null` | `task.day` |
| `src` | `"projekty"` | pochodzenie | `task.src` |
| `date` | `RRRR-MM-DD` | tylko informacyjnie (tylko przy `w`) | nie zapisywać |
| `project`, `priority`, `status`, `note` | string | informacyjne | opcjonalnie `task.note`; resztę pominąć |

Zadania z terminem w Projektach mają `scope: "w"`, a bez terminu `scope: "m"`. Klucz `m` to miesiąc terminu projektu albo miesiąc eksportu.
Pola `time` i `end` nie występują (zadania z Projektów nie mają godzin).

## Zasady importu (zadania)

1. Sprawdź, że `o.format === 'projekty-do-dziennika'` i `Array.isArray(o.tasks)`. Jeśli nie, pokaż błąd: „To nie jest plik eksportu z aplikacji Projekty”.
2. Odrzuć wpisy bez `id` zaczynającego się od `pm_`, bez `text`, z `scope` innym niż `w`/`m` albo z `key` w złym formacie
   (`w`: `/^\d{4}-\d\d-\d\d$/` i niedziela; `m`: `/^\d{4}-\d\d$/`).
3. Dla każdego zadania szukaj `state.tasks.find(t => t.id === x.id)`:
   - **nie ma** → `state.tasks.push({id, text, scope, key, day, done, src:'projekty', created: Date.now()})`, dodatkowo `note`, jeśli jest;
   - **jest** → zaktualizuj `text`, `done`, `scope`, `key`, `day` (i `note`).
     Nie ruszaj pól, które użytkownik mógł ustawić w Dzienniku: `time`, `end`, `tent`, `stay`, `cal`.
4. Zadań `pm_…`, których nie ma w pliku, **nie usuwaj** (eksport mógł obejmować tylko część projektów).
5. Zaimportowane zadania są prywatne: **nie** ustawiaj `cal`.
6. Na końcu wywołaj `save(); render();` i pokaż podsumowanie: „Dodano X, zaktualizowano Y, pominięto Z zadań”.

Przed zapisem pokaż `confirm()` z liczbą zadań do dodania i do aktualizacji.

## Notatki (`notes`) – opcjonalnie

To ręczne wpisy z dzienników projektów. Propozycja zapisu w dzienniku dnia:

- `const d = jDay(n.date)` (tworzy `{meals:[], act:[]}`, jeśli dnia nie ma);
- `d.proj = d.proj || []`; jeśli nie ma wpisu o tym samym `id`, dodaj `{id, project, text}`, a jeśli jest, zaktualizuj `text`;
- `saveJ(n.date)`;
- w widoku dnia pokaż listę `📁 Projekt: tekst`.

Nazwa pola `proj` jest wolna. Nie używaj `note`, `notes`, `pnote` ani `snote`, bo są już zajęte.
Jeśli notatki to za dużo na pierwszą wersję, pomiń je i pokaż w podsumowaniu „notatki pominięte: N”.

## Interfejs

W **Ustawieniach**, obok „Przeprowadzka z claude.ai”, dodaj sekcję **„Import z aplikacji Projekty”**:

- przycisk `⬆ Importuj zadania z Projektów` z `<input type="file" accept=".json,application/json">`;
- opis: „Dokłada zadania z projektów do Twojego kalendarza. Ponowny import aktualizuje te same zadania, niczego nie usuwa.”

Opcjonalnie dodaj filtr w widoku zadań: zadania z `src === 'projekty'` z ikoną 📁.

## Szkic kodu (`app.js`)

```js
function importProjekty(o){
  if(!o||o.format!=='projekty-do-dziennika'||!Array.isArray(o.tasks)) throw new Error('To nie jest plik eksportu z aplikacji Projekty.');
  const okKey=x=>x.scope==='w'?/^\d{4}-\d\d-\d\d$/.test(x.key)&&parseD(x.key).getUTCDay()===0:x.scope==='m'&&/^\d{4}-\d\d$/.test(x.key);
  let add=0,upd=0,skip=0;
  for(const x of o.tasks){
    if(!x||typeof x.id!=='string'||!x.id.startsWith('pm_')||!x.text||!okKey(x)){skip++;continue;}
    const day=x.scope==='w'&&Number.isInteger(x.day)&&x.day>=0&&x.day<=6?x.day:null;
    const t=state.tasks.find(t=>t.id===x.id);
    if(t){ Object.assign(t,{text:x.text,done:!!x.done,scope:x.scope,key:x.key,day}); if(x.note) t.note=x.note; upd++; }
    else { state.tasks.push({id:x.id,text:x.text,scope:x.scope,key:x.key,day,done:!!x.done,src:'projekty',created:Date.now(),...(x.note?{note:x.note}:{})}); add++; }
  }
  // notatki – opcjonalnie
  let nn=0;
  for(const n of (Array.isArray(o.notes)?o.notes:[])){
    if(!n||!/^\d{4}-\d\d-\d\d$/.test(n.date)||!n.text) continue;
    const d=jDay(n.date); d.proj=d.proj||[];
    const e=d.proj.find(e=>e.id===n.id);
    if(e) e.text=n.text; else d.proj.push({id:n.id,project:n.project||'',text:n.text});
    saveJ(n.date); nn++;
  }
  save(); render();
  return {add,upd,skip,notes:nn};
}
```

Funkcję trzeba wystawić w `APP` (jak `importData`) i wywołać z sekcji Ustawień w `nas.js`.
Przed `confirm` policz dodawane i aktualizowane zadania.
Sprawdź, czy `sanitize()` nie usuwa pola `src` ani `note` z zadań. Jeśli usuwa, dodaj je do listy dozwolonych pól.

## Testy akceptacyjne

1. Import pliku z 2 zadaniami (`w` i `m`): oba pojawiają się we właściwym tygodniu i dniu oraz we właściwym miesiącu.
2. Ponowny import tego samego pliku: 0 dodanych, 2 zaktualizowane, brak duplikatów.
3. W Projektach zmień termin zadania i oznacz je jako zrobione, wyeksportuj i zaimportuj: zadanie przenosi się na nowy dzień i jest odhaczone.
4. Godzina dopisana do zadania w Dzienniku (`time`) zostaje po ponownym imporcie.
5. Plik eksportu „Przeprowadzka” (`format: 'kalendarz-eksport'`) jest odrzucany przez nowy import i na odwrót.
6. Zadania wspólnych kalendarzy (`cal`) i pozostałe dane są nietknięte.
7. Zadanie z `scope: "w"` i `key`, który nie jest niedzielą, jest pominięte (licznik „pominięto”).
