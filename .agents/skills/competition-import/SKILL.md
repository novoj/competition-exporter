---
name: competition-import
description: Naimportuje výsledky klubu PARDU z PDF závodů (polistime.cz) do klubové Google tabulky, se zálohou, kontrolou jmen a ověřením zápisu. Použij, když uživatel pošle odkaz na PDF s výsledky nebo chce naimportovat či zapsat nové závody.
---

# Import výsledků závodů

Zapisuje se přímo do Google tabulky (ID je v `sync-results.sh`), ne do `data/Competition_results.xlsx`. Chování synchronizace popisuje `README.md`. Klíč `.local-secrets/google-service-account.json` ani přístupový token nevypisuj. Všechny příkazy spouštěj z kořene projektu. Potřebuješ URL PDF; když chybí, zeptej se.

## 1. Sestavení

Vždy sestav znovu (`sync-results.sh` sestaví JAR jen tehdy, když chybí, takže by mohl použít starý kód):

```bash
mvn -q package
tool="$(mktemp -d)"
javac -encoding UTF-8 -cp target/competition-exporter.jar -d "$tool" .agents/skills/competition-import/scripts/SheetTool.java
run() { LC_ALL=C.UTF-8 java -Dstdout.encoding=UTF-8 -cp "$tool:target/competition-exporter.jar" net.novoj.competition.SheetTool "$@"; }
```

Proměnná `tool` a funkce `run` platí jen v rámci jednoho volání shellu; v dalším je definuj znovu. `LC_ALL=C.UTF-8` neodstraňuj, jinak se české znaky v argumentech poškodí.

## 2. Náhled a kontrola (nic nezapisuje)

```bash
run pdf "PDF_URL"
run plan "PDF_URL"
./sync-results.sh "PDF_URL" --dry-run
```

Zkontroluj:

- **Parser proti PDF.** Projdi každý start z `run pdf` a porovnej s řádky `RESULT`. Starty se statusem (`DSQ`, `CHS`, `DNF`, `DNS`) nesmějí mít výsledek. Rozplavby a finále téže disciplíny dávají jeden, nejlepší čas. Štafety se neimportují. Při chybě nejdřív oprav parser a přidej test.
- **Název závodu, město a datum** v řádku `TITLE`. Nesmí to být `Unknown Competition`.
- **Neznámá jména** (`proposedNewNames`) a **přeskočené výsledky**.
- **Řádky `ADD` / `DELETE`.** Dvojice přidat a smazat téhož člověka znamená rozdílný zápis jména. Smazáním by přišel o časy.

Když se jméno v PDF a v tabulce liší, nebo se má něco mazat či přidat, **zeptej se, který zápis je správný**. Nepředpokládej, že chyba je v PDF. Špatné jméno se opravuje v tabulce (Docházka i všechny disciplíny), ne jednorázovým přemapováním. Úplně nového člena přidej až po schválení přes `--approve-new "Jméno"` (viz `README.md`; `sync-results.sh` tento přepínač nepředá, volej `LC_ALL=C.UTF-8 java -jar`, jinak se české jméno poškodí).

## 3. Potvrzení

Ukaž uživateli závod, počet výsledků, nesrovnalosti a navržené změny. Bez výslovného potvrzení do tabulky nezapisuj.

## 4. Záloha, zápis, ověření

Spouštěj po blocích. Každý začíná `set -euo pipefail`; když cokoli selže, nepokračuj. Na začátku každého bloku znovu definuj `run` (viz krok 1).

Záloha, schválené opravy jmen a kontrolní náhled:

```bash
set -euo pipefail
day="$(TZ=Europe/Prague date +%F-%H%M%S)"; echo "$day"
run backup ".local-secrets/sheet-backup-$day-before-import.json"
run rename "Staré jméno" "Nové jméno"     # jen schválené opravy
./sync-results.sh "PDF_URL" --dry-run
```

**Zastav se** a ověř, že náhled odpovídá schváleným změnám. Teprve potom zapiš (`day` doplň z prvního bloku):

```bash
set -euo pipefail
day="..."
./sync-results.sh "PDF_URL"
run backup ".local-secrets/sheet-backup-$day-after-import.json"
python3 -I .agents/skills/competition-import/scripts/verify.py \
  ".local-secrets/sheet-backup-$day-before-import.json" \
  ".local-secrets/sheet-backup-$day-after-import.json" \
  "28.11.2026" --rename "Staré jméno=Nové jméno"
```

Datum zadej přesně tak, jak je v řádku `TITLE`. `--rename` uveď pro každý starý zápis, který vypsal `run rename` (`replaced spellings`). Počet `New values` se musí rovnat počtu zapsaných výsledků (při opakovaném importu stejného PDF je 0) a skript nesmí hlásit problémy. Očekávané výjimky, které je potřeba ověřit ručně:

- nový list disciplíny: hlásí `sheets differ` a jeho hodnoty do `New values` nezapočítá,
- schválený nový nebo odebraný neaktivní člen: hlásí `names differ`.

Řádky `ATTENDANCE` jsou jen výpis; zkontroluj, že v Docházce nejsou nečekané změny.

## 5. Zpráva

Napiš česky: co se zapsalo, jaká jména se změnila, co se přeskočilo, kde jsou zálohy a případné opravy kódu. Existující hodnoty v tabulce nemaž ani neopravuj bez souhlasu. Nabídni debrief (`competition-debrief`).
