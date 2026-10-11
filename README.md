# Synchronizace výsledků do Google Sheets

Program čte výsledky klubu z PDF a zapisuje je přímo do jedné Google tabulky. Aktuální verze předpokládá list `Seznam Závodníků` se jmény v prvním sloupci a samostatné listy disciplín. **Před spuštěním na existující tabulce je nutné ověřit její skutečné rozložení a případně upravit synchronizaci.** Existující XLS není při běhu potřeba.

## Jednorázové nastavení

1. Vyberte cílovou Google tabulku. Pokud její struktura neodpovídá výše popsanému rozložení, nejdřív ji společně zkontrolujeme a upravíme synchronizaci.
2. V Google Cloud projektu zapněte **Google Sheets API** a vytvořte vyhrazený **service account** s JSON klíčem. Nezapínejte domain-wide delegation.
3. Nasdílejte **jen cílovou tabulku** e-mailové adrese servisního účtu jako **Editor**. Účet potřebuje přístup k tomuto jednomu souboru; aplikace nepoužívá Drive API. Scope `spreadsheets` se vztahuje na všechny tabulky, ke kterým *tento servisní účet* získá přístup, proto s ním nesdílejte další soubory.
4. JSON klíč pro společnou kontrolu uložte do `.local-secrets/` (adresář je ignorován Gitem) a nastavte mu práva pouze pro svého uživatele (`chmod 600`). Klíč neposílejte do chatu. ID tabulky je část adresy mezi `/d/` a `/edit`. Pro dlouhodobý provoz uložte klíč mimo repozitář do svého úložiště tajemství.

## Spuštění

```bash
mvn package
./process-competitions.sh SPREADSHEET_ID /bezpecna/cesta/service-account.json urls.txt PARDU
```

Pro jeden PDF soubor:

```bash
java -jar target/competition-exporter.jar PDF_URL PARDU SPREADSHEET_ID /bezpecna/cesta/service-account.json
```

Seznam PDF URL je v `urls.txt`, jeden odkaz na řádek. Prázdné řádky a komentáře začínající `#` se přeskočí.

## Chování synchronizace

- Nový závodník se doplní do seznamu a na listy disciplín. Jméno z PDF se uloží včetně ročníku narození.
- Jména se porovnávají bez ohledu na pořadí slov a velikost písmen. Přibližné porovnávání se nepoužívá, aby se výsledky nepřiřadily jinému člověku.
- Pokud už disciplína a záhlaví závodu existují, výsledek se aktualizuje ve stejném sloupci. Opakované spuštění tedy nepřidá duplicitní sloupec.
- Pokud PDF nemá rozpoznaný název závodu, identifikátorem sloupce je jeho URL.
- Program nemaže starší výsledky, které v pozdější verzi PDF chybí. Dva závodníci se stejným jménem a různým ročníkem v jednom PDF vyžadují ruční kontrolu; běh skončí chybou bez zápisu.

Bez nasdílené cílové tabulky a platného JSON klíče program nedokáže provést živou synchronizaci.
