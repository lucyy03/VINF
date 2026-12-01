# MusicBrainz – vyhľadávanie v hudobných dátach

Semestrálny projekt spracúva údaje o interpretoch, albumoch a vydaniach z MusicBrainz a dopĺňa ich informáciami z anglickej Wikipédie. Je napísaný v Jave a spája webový crawler, extrakciu pomocou regulárnych výrazov, vlastný index, spracovanie pomocou Apache Spark a vyhľadávanie pomocou Java Lucene.

## Spracovanie dát

1. Crawler navštevuje stránky MusicBrainz a ukladá HTML dokumenty a metadáta o ich stiahnutí.
2. Extraktor získava zo stránok hudobné entity a ich atribúty. Pôvodný index poskytuje vyhľadávanie nad extrahovanými údajmi a porovnanie spôsobov výpočtu IDF.
3. Spark spracúva stránky MusicBrainz a dump Wikipédie, extrahuje vybrané atribúty a prepája zodpovedajúce záznamy.
4. Z výstupov Sparku vzniká Lucene index. Vyhľadávanie podporuje textové dopyty, filtre, frázy, fuzzy a booleovské dopyty.

## Štruktúra projektu

- V koreňovom priečinku sú Java triedy crawlera, extraktorov, indexov, vyhľadávania, vyhodnotenia a testov. Závislosti sú definované v `pom.xml`.
- `spark/` obsahuje Spark triedy, konfiguráciu a Docker súbory.
- `crawler-output/` obsahuje stiahnuté HTML stránky a metadáta jednotlivých behov. Posledný úplný crawl je v `crawler-output/2026-10-22_17-15-40_1520030084247990884/`.
- `wiki-input/full/` obsahuje stiahnuté diely dumpu anglickej Wikipédie zo snapshotu 2026-11-01 a ich manifest.
- `analysis-output/`, `spark-output/`, `index-output/` a `lucene-output/` obsahujú výstupy jednotlivých spracovaní a indexy.
- `full-results/`, `lucene-results/`, `lucene-similarity-results/` a `evaluation-results/` obsahujú výsledné štatistiky a vyhodnotenia v tabuľkách TSV.
- `test-fixtures/` obsahuje vstupy a očakávané výsledky testov.

Veľké vstupné dáta, vytvorené indexy a lokálne závislosti sú v `.gitignore`. Pri získaní projektu cez Git preto nemusia byť k dispozícii; treba ich zabezpečiť samostatne. Pri práci s menšou vzorkou sa počty výsledkov aj kvalita prepojenia môžu líšiť od úplného spracovania.

## Požiadavky

Na zostavenie je potrebná Java 17 a Maven. Crawler používa Playwright s prehliadačom Chromium. Spark spracovanie v uvedenom postupe používa Docker. Maven pri prvom zostavení sťahuje závislosti z internetu. Nasledujúce príkazy sa spúšťajú v PowerShelli z koreňového priečinka projektu.

## Zostavenie a testy

```powershell
mvn compile
.\test-project.ps1
```

Príkazy skompilujú projekt a spustia základné testy s pripravenými testovacími dátami.

## Crawler a extrakcia

Pred prvým spustením crawlera treba nainštalovať Chromium:

```powershell
$env:PLAYWRIGHT_BROWSERS_PATH = "$PWD/.playwright-browsers"
mvn '-Dmaven.repo.local=.maven-repository' compile exec:java '-Dexec.mainClass=com.microsoft.playwright.CLI' '-Dexec.args=install chromium'
.\run-crawler.ps1
```

Uložené stránky možno spracovať bez opätovného sťahovania:

```powershell
.\run-analysis.ps1 -Run crawler-output/2026-10-22_17-15-40_1520030084247990884
```

Štatistiky a extrahované tabuľky sa uložia do `analysis-output` a vytvorí sa aj pôvodný index.

## Spark a Lucene

Nasledujúci príklad spracuje existujúci crawl a jeden diel dumpu Wikipédie. Parameter `JavaHome` musí ukazovať na lokálnu inštaláciu JDK 17. Docker musí byť spustený; spracovanie môže vyžadovať viac času a pamäte.

```powershell
.\run-spark.ps1 -CrawlDirectory crawler-output/2026-10-22_17-15-40_1520030084247990884 -WikiInput wiki-input/full/enwiki-20261101-pages-articles-multistream10.xml-p4045403p5399366.bz2 -JavaHome 'C:\cesta\k\jdk-17' -OutputName sample
.\run-lucene.ps1 build --spark spark-output/sample --index lucene-output/sample
.\run-lucene.ps1 search --index lucene-output/sample --type artist --query Radiohead
```

Výstupy Sparku sa uložia do `spark-output/sample` a Lucene index do `lucene-output/sample`. Pre úplné spracovanie možno použiť všetky diely dumpu. Konfigurácia Sparku vrátane paralelizmu je v `spark/MusicBrainzSparkSettings.java`.

## Príklady vyhľadávacích príkazov

Príklady používajú existujúci Lucene index; premennú `$index` treba upraviť podľa umiestnenia vlastného indexu. Samostatné články Wikipédie sú dostupné len v indexe vytvorenom s voľbou `--include-wiki`. Príkazy pre pôvodný index vyžadujú samostatne vytvorený TF-IDF index.

```powershell
# Kazdy prikaz mozno spustit samostatne po nastaveni premennej $index
# Vsetky prepinace musia byt PRED --query; text za --query je samotny dopyt

$index = "lucene-output/final-submission-20261128"


# 1. ZAKLADNE VYHLADAVANIE

# Vyhladanie interpreta alebo textu vo viacerych vazenych poliach
.\run-lucene.ps1 search --index $index --query "Radiohead"

# Vyhladanie albumu spolu s interpretom
.\run-lucene.ps1 search --index $index --query "Daft Punk Homework"

# Vyhladanie s maximalne 20 vysledkami
.\run-lucene.ps1 search --index $index --top 20 --query "Metallica"

# Zobrazenie doplnujucich wiki informacii a dokazu prepojenia
.\run-lucene.ps1 search --index $index --details --query "Thundercat"

# Ulozenie vysledkov do TSV suboru mimo priecinka indexu
.\run-lucene.ps1 search --index $index --top 20 --save "moje-vysledky.tsv" --query "Radiohead"

# Ulozenie vysledkov vratane wiki detailov
.\run-lucene.ps1 search --index $index --details --save "moje-vysledky-detail.tsv" --query "Thundercat"


# 2. ZDROJ VYSLEDKOV

# Vyhladavanie v oboch zdrojoch: MusicBrainz aj samostatne wiki clanky
# --scope all je predvolena moznost
.\run-lucene.ps1 search --index $index --scope all --query "Radiohead"

# Iba entity MusicBrainz vratane ich pripojenych wiki udajov
.\run-lucene.ps1 search --index $index --scope musicbrainz --query "Radiohead"

# Iba samostatne clanky Wikipedie
.\run-lucene.ps1 search --index $index --scope wiki --query "theremin"

# Samostatne wiki clanky s podrobnymi udajmi
.\run-lucene.ps1 search --index $index --scope wiki --details --query "jazz"


# 3. TYP ENTITY

# Iba interpreti
.\run-lucene.ps1 search --index $index --type artist --query "Metallica"

# Iba konkretne vydania
.\run-lucene.ps1 search --index $index --type release --query "Radiohead"

# Iba release groups - skupiny vydani, napriklad album ako celok
.\run-lucene.ps1 search --index $index --type release-group --query "Daft Punk Homework"

# Iba samostatne wiki clanky
.\run-lucene.ps1 search --index $index --type wiki --query "theremin"


# 4. AND, OR, NOT A KOMBINACIE PODMIENOK

# AND: vysledok musi obsahovat vsetky zadane slova
# --match all je predvolene
.\run-lucene.ps1 search --index $index --match all --query "Radiohead Computer"

# OR: vysledok moze obsahovat aspon jedno zo zadanych slov
.\run-lucene.ps1 search --index $index --match any --query "Metallica Beyonce"

# Lucene syntax: vysledok musi zodpovedat obom podmienkam
.\run-lucene.ps1 search --index $index --syntax --query "name:Computer AND artist_credit:Radiohead"

# Lucene syntax: vysledok moze zodpovedat ktorejkolvek podmienke
.\run-lucene.ps1 search --index $index --syntax --query "name:Discovery OR name:Homework"

# Lucene syntax: vysledok musi obsahovat prvu podmienku a nesmie obsahovat druhu
.\run-lucene.ps1 search --index $index --syntax --query "artist_credit:Daft AND NOT name:Remixed"

# Kombinacia AND, OR a NOT s roznymi polami
.\run-lucene.ps1 search --index $index --syntax --query "(name:Discovery OR name:Homework) AND artist_credit:Daft AND NOT name:Remixed"


# 5. PRESNA FRAZA, FUZZY A ZASTUPNE ZNAKY

# Fraza v nazve: slova sa hladaju spolu v danom poradi
.\run-lucene.ps1 search --index $index --field name --phrase --query "OK Computer"

# Fraza v uvode clanku Wikipedie
.\run-lucene.ps1 search --index $index --field wiki_summary --phrase --query "English rock band"

# Fraza zapisana priamo v Lucene syntaxi
.\run-lucene.ps1 search --index $index --syntax --query 'name:"OK Computer"'

# Fuzzy: vyhladavanie s toleranciou preklepu, maximalne 2 upravy
.\run-lucene.ps1 search --index $index --syntax --query "name:Computre~2"

# Fuzzy vyhladavanie nazvu interpreta s preklepom
.\run-lucene.ps1 search --index $index --syntax --query "name:Radiohed~1"

# Hviezdicka: lubovolny pocet znakov na konci slova
.\run-lucene.ps1 search --index $index --syntax --query "name:Radio*"

# Otaznik: jeden lubovolny znak
.\run-lucene.ps1 search --index $index --syntax --query "name:Radiohea?"


# 6. VYHLADAVANIE PODLA ROKU VYDANIA

# Vydania v intervale rokov vratane oboch hranic
.\run-lucene.ps1 search --index $index --type release --year-from 1990 --year-to 1999 --query "Radiohead"

# Vydania od roku 2000
.\run-lucene.ps1 search --index $index --type release --year-from 2000 --query "Beyonce"

# Vydania do roku 1989
.\run-lucene.ps1 search --index $index --type release --year-to 1989 --query "Metallica"

# Vydania v konkretnom roku
.\run-lucene.ps1 search --index $index --type release --year-from 1997 --year-to 1997 --query "Radiohead"

# POZNAMKA:
# Rok sa filtruje podla ciselnych datumov z release events MusicBrainz
# Samostatne wiki clanky tento ciselny rok spravidla nemaju
# Pri Lucene syntaxi sa pouziva --year-from a --year-to, nie year:[... TO ...]


# 7. TEXTOVE POLIA MUSICBRAINZ

# Nazov interpreta, albumu alebo vydania
.\run-lucene.ps1 search --index $index --field name --query "Radiohead"

# Interpret uvedeny pri vydani
.\run-lucene.ps1 search --index $index --field artist_credit --query "Daft Punk"

# Zanre a tagy MusicBrainz
.\run-lucene.ps1 search --index $index --field genres --query "art rock"

# Typ entity podla udajov MusicBrainz, napriklad Group alebo Person
.\run-lucene.ps1 search --index $index --field musicbrainz_type --query "Group"

# Format vydania
.\run-lucene.ps1 search --index $index --field format --query "Vinyl"

# Status vydania
.\run-lucene.ps1 search --index $index --field status --query "Official"

# Jazyk vydania
.\run-lucene.ps1 search --index $index --field language --query "English"

# Pismo alebo druh zapisu
.\run-lucene.ps1 search --index $index --field script --query "Latin"

# Oblast uvedena v MusicBrainz
.\run-lucene.ps1 search --index $index --field area --query "United Kingdom"


# 8. TEXTOVE POLIA Z WIKIPEDIE

# Nazov wiki clanku
.\run-lucene.ps1 search --index $index --field wiki_title --query "Radiohead"

# Textovy uvod alebo zhrnutie wiki clanku
.\run-lucene.ps1 search --index $index --field wiki_summary --query "English rock band"

# Konkretna fraza v uvode wiki clanku
.\run-lucene.ps1 search --index $index --field wiki_summary --phrase --query "English rock band"

# Zanre ziskane z Wikipedie
.\run-lucene.ps1 search --index $index --field wiki_genres --query "alternative rock"

# Miesto povodu alebo narodenia ziskane z wiki
.\run-lucene.ps1 search --index $index --field wiki_origin --query "Abingdon"

# Obdobie cinnosti interpreta podla wiki
.\run-lucene.ps1 search --index $index --field wiki_years_active --query "2000"

# Vydavatelstvo podla wiki
.\run-lucene.ps1 search --index $index --field wiki_labels --query "Columbia"

# Interpret uvedeny v hudobnom wiki clanku
.\run-lucene.ps1 search --index $index --field wiki_artists --query "Daft Punk"

# Datum vydania ziskany z wiki ako text
.\run-lucene.ps1 search --index $index --field wiki_released --query "1997"

# Sucasni clenovia skupiny
.\run-lucene.ps1 search --index $index --field wiki_current_members --query "Thom Yorke"

# Byvali clenovia skupiny
.\run-lucene.ps1 search --index $index --field wiki_past_members --query "Jason Newsted"

# Hudobne nastroje
.\run-lucene.ps1 search --index $index --field wiki_instruments --query "guitar"

# Kategorie Wikipedie
.\run-lucene.ps1 search --index $index --field wiki_categories --query "English rock groups"

# Wiki zhrnutie len medzi samostatnymi wiki clankami
.\run-lucene.ps1 search --index $index --scope wiki --field wiki_summary --query "jazz saxophonist"

# Wiki zhrnutie len medzi entitami MusicBrainz s pripojenym kontextom
.\run-lucene.ps1 search --index $index --scope musicbrainz --field wiki_summary --query "English rock band"


# 9. PRESNE IDENTIFIKATORY A HODNOTY

# Tieto polia su netokenizovane: zadava sa cela presna hodnota
# Pri presnych poliach zalezi aj na velkosti pismen

# MusicBrainz identifikator entity - priklad Radiohead
.\run-lucene.ps1 search --index $index --field mbid --query "a74b1b7f-71a5-4011-9441-d0b5e4122711"

# Presna zdrojova URL MusicBrainz
.\run-lucene.ps1 search --index $index --field source_url --query "https://musicbrainz.org/artist/a74b1b7f-71a5-4011-9441-d0b5e4122711"

# Wikipedia page ID - priklad Radiohead
.\run-lucene.ps1 search --index $index --field wiki_id --query "38252"

# ID stranky z MusicBrainz crawlera - priklad; hodnotu nahrad podla vysledkov
.\run-lucene.ps1 search --index $index --field page_id --query "25"

# Ciarovy kod vydania
.\run-lucene.ps1 search --index $index --field barcode --query "724384260927"

# Krajina release eventu
.\run-lucene.ps1 search --index $index --field country --query "United Kingdom"

# Presny datum release eventu
.\run-lucene.ps1 search --index $index --field date --query "1997-06-16"

# Presna adresa oficialnej stranky ziskana z wiki
.\run-lucene.ps1 search --index $index --field wiki_website --query "https://theamazingthundercat.com"

# Spôsob automaticky odvodeneho prepojenia
.\run-lucene.ps1 search --index $index --field evidence_url --query "inferred:exact_artist_title_music_category"

# Druha metoda automaticky odvodeneho prepojenia
.\run-lucene.ps1 search --index $index --field evidence_url --query "inferred:exact_release_title_and_artist"

# Presna hodnota typu entity; pohodlnejsou alternativou je --type
.\run-lucene.ps1 search --index $index --field entity_type --query "artist"


# 10. POROVNANIE ZAKLADNEHO A ROZSIRENEHO TEXTU

# Iba zakladny agregovany text entity MusicBrainz
.\run-lucene.ps1 search --index $index --field base_text --query "Radiohead"

# Agregovany text vratane wiki kontextu
.\run-lucene.ps1 search --index $index --field all_text --query "Radiohead Abingdon"

# Predvolene vazene vyhladavanie vo viacerych hudobnych poliach
.\run-lucene.ps1 search --index $index --field music --query "Radiohead Abingdon"


# 11. PODOBNI INTERPRETI

# Interpreti podobni Radiohead podla zanrovych znakov
.\run-lucene.ps1 search --index $index --similar artist --top 10 --query "Radiohead"

# Podobni interpreti podla presnej MusicBrainz URL
# Uzitocne, ked ma viac interpretov rovnaky nazov
.\run-lucene.ps1 search --index $index --similar artist --top 10 --query "https://musicbrainz.org/artist/a74b1b7f-71a5-4011-9441-d0b5e4122711"

# Podobni interpreti s ulozenim vysledkov
.\run-lucene.ps1 search --index $index --similar artist --top 10 --save "podobni-interpreti.tsv" --query "Metallica"

# Podobni interpreti vratane dostupnych wiki detailov
.\run-lucene.ps1 search --index $index --similar artist --details --top 10 --query "Radiohead"

# POZNAMKA:
# --similar artist sa pouziva s presnym nazvom alebo MusicBrainz URL
# Nekombinovat ho s --scope, --type, --field, --match, --syntax,
# --phrase ani s rokmi. Interpret potrebuje dostupny zanrovy profil.


# 12. KOMBINOVANE PRIKLADY

# Interpreti s wiki povodom Abingdon a zobrazenim detailov
.\run-lucene.ps1 search --index $index --type artist --field wiki_origin --details --query "Abingdon"

# Skupiny alebo interpreti vyhladani podla wiki zanru
.\run-lucene.ps1 search --index $index --type artist --field wiki_genres --details --query "jazz"

# Wiki clanky s informaciami o nastroji theremin
.\run-lucene.ps1 search --index $index --scope wiki --field wiki_summary --details --query "theremin"

# Entity MusicBrainz vyhladane podla clena skupiny
.\run-lucene.ps1 search --index $index --scope musicbrainz --field wiki_current_members --details --query "Thom Yorke"

# Vydania interpreta z urciteho obdobia so zobrazenim detailov
.\run-lucene.ps1 search --index $index --scope musicbrainz --type release --year-from 1990 --year-to 1999 --details --query "Radiohead"


# 13. POVODNA APLIKACIA - VLASTNY TF-IDF INDEX

# Tieto prikazy pouzivaju povodny vlastny index, nie finalny Lucene index
# Bez --index sa pouzije index uvedeny v index-output/latest-index.tsv

# Povodny index s metodou classic
mvn "-Dmaven.repo.local=.maven-repository" exec:java "-Dexec.mainClass=MusicBrainzSearch" "-Dexec.args=--method classic --top 5 --query Radiohead OK Computer"

# Povodny index s metodou smooth a OR vyhladavanim
mvn "-Dmaven.repo.local=.maven-repository" exec:java "-Dexec.mainClass=MusicBrainzSearch" "-Dexec.args=--method smooth --match any --top 5 --query Radiohead cassette"

# Porovnanie oboch metod IDF pre rovnaky dopyt
mvn "-Dmaven.repo.local=.maven-repository" exec:java "-Dexec.mainClass=MusicBrainzSearch" "-Dexec.args=--compare --top 5 --query Radiohead OK Computer"

# Podobne skladby v povodnej aplikacii
mvn "-Dmaven.repo.local=.maven-repository" exec:java "-Dexec.mainClass=MusicBrainzSearch" "-Dexec.args=--similar songs --top 10 --query Paranoid Android Radiohead"

# Podobni interpreti v povodnej aplikacii
mvn "-Dmaven.repo.local=.maven-repository" exec:java "-Dexec.mainClass=MusicBrainzSearch" "-Dexec.args=--similar artist --top 10 --query Radiohead"
```
