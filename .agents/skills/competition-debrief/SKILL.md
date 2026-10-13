---
name: competition-debrief
description: Připraví debrief posledních závodů klubu PARDU z jeho Google tabulky a vypíše osobní zlepšení každého dítěte po disciplínách. Použij při žádosti o soutěžní debrief nebo osobní rekordy ze závodů.
---

# Soutěžní debrief

Pracuj pouze čtením tabulky; kvůli debriefu do ní nic nezapisuj. Cílový spreadsheet má ID `1GsZV_E4kWO1Ila3yKu54H2_FXfOp5k94U9zHhZZXpwM`; lokální klíč je v `.local-secrets/google-service-account.json`. Klíč ani přístupový token nevypisuj. Pokud čteš z dřívějšího lokálního snímku, ověř, že je aktuální, nebo načti tabulku znovu přes existující `GoogleSheets` klient.

1. Urči požadované závody podle jejich přesných záhlaví v řádku 2 listů `⏲ …`. Když uživatel řekne „poslední“, vyber poslední skutečné závody podle dat v záhlaví; samostatná datová záhlaví mohou být tréninková měření. V každém listu najdi sloupce vybraných závodů, i když daný závod v některé disciplíně chybí.
2. Pro každé dítě a disciplínu spočti původní osobní rekord jako nejmenší platný čas v jeho řádku od sloupce C dál **bez sloupců vybraných závodů**. Stejný princip používá vzorec ve sloupci B, ale B samotné už obsahuje i nové závody, a proto není původní rekord.
3. Přidávej výsledky vybraných závodů chronologicky. Výsledek vypiš jen tehdy, pokud už existuje starší osobní rekord a nový čas je menší. Rozdíl `nový čas − dosavadní rekord` vyjádři jako záporný počet sekund na dvě desetinná místa. Po každém výsledku aktualizuj dosavadní rekord pro další závod. První zaznamenaný čas není zlepšení; použij ho pouze jako výchozí čas pro případný další závod.
4. Časy počítej v celých setinách sekundy; ignoruj prázdné buňky a hodnoty jako DNS, DNF nebo DQ. Nikdy neporovnávej děti navzájem. Jména ber z aktivních řádků listu `☑️ Docházka` a disciplíny ze jmen listů. Zkontroluj počet načtených výsledků a několik přepočtů proti tabulce.
5. Odpověz česky ve tvaru `Jméno Příjmení` → `Název závodu` → `- disciplína: zlepšení -0,00 s`. Uváděj pouze děti, u nichž je aspoň jedno zlepšení. První zaznamenané časy vynech úplně, včetně souhrnných zmínek a počtů. Krátce uveď, které závody a jaký výchozí rekord byly použity.
