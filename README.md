# Synchronizace výsledků do Google Sheets

Program čte výsledky klubu z PDF a zapisuje je přímo do jedné Google tabulky. List `☑️ Docházka` je zdroj aktuálních jmen (od řádku 4). Listy disciplín `⏲ …` mají jména od řádku 3, vzorec nejlepšího času ve sloupci B a závody od sloupce C. Existující XLS není při běhu potřeba.

## Jednorázové nastavení

1. Vyberte cílovou Google tabulku s výše popsaným rozložením.
2. V Google Cloud projektu zapněte **Google Sheets API** a vytvořte vyhrazený **service account** s JSON klíčem. Nezapínejte domain-wide delegation.
3. Nasdílejte **jen cílovou tabulku** e-mailové adrese servisního účtu jako **Editor**. Účet potřebuje přístup k tomuto jednomu souboru; aplikace nepoužívá Drive API. Scope `spreadsheets` se vztahuje na všechny tabulky, ke kterým *tento servisní účet* získá přístup, proto s ním nesdílejte další soubory.
4. JSON klíč pro společnou kontrolu uložte do `.local-secrets/` (adresář je ignorován Gitem) a nastavte mu práva pouze pro svého uživatele (`chmod 600`). Klíč neposílejte do chatu. ID tabulky je část adresy mezi `/d/` a `/edit`. Pro dlouhodobý provoz uložte klíč mimo repozitář do svého úložiště tajemství.

## Seznam neaktivních závodníků

Soubor `inactive-competitors.txt` v kořeni projektu obsahuje jména dětí, proto není v Gitu. Na novém počítači ho vytvořte ručně (jedno jméno na řádek, komentáře začínají `#`). Bez něj synchronizace skončí chybou; prázdný soubor by vrátil neaktivní členy z Docházky zpět mezi aktivní.

## Spuštění

Pro jeden nový závod v této tabulce stačí zadat URL (volitelně nejprve spustit náhled):

```bash
./sync-results.sh "PDF_URL" --dry-run
./sync-results.sh "PDF_URL"
```

Skript používá klíč z `.local-secrets/google-service-account.json` a při chybějícím JARu program sestaví. Pokud náhled vypíše neznámá jména nebo řádky k odstranění, zkontrolujte je před ostrým během.

```bash
mvn package
./process-competitions.sh SPREADSHEET_ID /bezpecna/cesta/service-account.json urls.txt PARDU
```

Pro jeden PDF soubor:

```bash
java -jar target/competition-exporter.jar PDF_URL PARDU SPREADSHEET_ID /bezpecna/cesta/service-account.json --dry-run
java -jar target/competition-exporter.jar PDF_URL PARDU SPREADSHEET_ID /bezpecna/cesta/service-account.json
```

Seznam PDF URL je v `urls.txt`, jeden odkaz na řádek. Prázdné řádky a komentáře začínající `#` se přeskočí.

## Chování synchronizace

- Docházka určuje aktivní členy. Každý aktivní člen je na všech listech disciplín, i když se závodů neúčastní. Řádky lidí uvedených v `inactive-competitors.txt` se z aktivních listů odstraní. Před prvním takovým během udělejte zálohu tabulky.
- Úplně neznámé jméno se vypíše k posouzení a jeho výsledky se zatím přeskočí. Po schválení lze přidání provést přepínačem `--approve-new "Jméno Příjmení"`; program pak jméno založí v Docházce i disciplínách.
- `--dry-run` pouze vypíše počet plánovaných změn; do tabulky nezapisuje.
- Jména se porovnávají bez ohledu na pořadí slov, velikost písmen a diakritiku (`Koľářová` = `Kolářová`). Přibližné porovnávání se nepoužívá, aby se výsledky nepřiřadily jinému člověku.
- Pokud už disciplína a záhlaví závodu existují, výsledek se aktualizuje ve stejném sloupci. Opakované spuštění tedy nepřidá duplicitní sloupec. Vzorce nejlepších časů a statistik se zachovávají.
- Pokud PDF nemá rozpoznaný název závodu, identifikátorem sloupce je jeho URL.
- Program nemaže výsledky aktivních členů, které v pozdější verzi PDF chybí. Výsledky bývalých členů se odstraní společně s jejich řádky. Před jejich odstraněním je potřeba záloha původního souboru. Dva závodníci se stejným jménem a různým ročníkem vyžadují ruční kontrolu.

Bez nasdílené cílové tabulky a platného JSON klíče program nedokáže provést živou synchronizaci.
