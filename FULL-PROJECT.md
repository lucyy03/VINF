# Celý projekt: úplný EN wiki snapshot, Spark Column regexy a Java Lucene

Tento postup spracúva **všetkých 71 XML shardov snapshotu 20261101**, spolu
27 019 462 663 komprimovaných bajtov. Snapshot je pripnutý z oficiálneho RSS
na https://dumps.wikimedia.org/enwiki/latest/ . Dva staré pilotné shardy sa
nemiešajú s novým snapshotom; celý nový vstup je v `wiki-input/full`.

**Hotový kód nie je to isté ako dokončený veľký beh.** Rozhodujú značky COMPLETE
a skutočné štatistiky, nie existencia tohto návodu. Kým celý beh neskončí,
počty 110 173 stránok / 2 109 relevantných / 17 joinov sú len pôvodný pilot.

## Spustenie a priebeh

Java 17, Maven, bežiaci Docker Desktop Linux engine, stabilné pripojenie.
Pred spustením bolo na disku približne 185 GB voľných. Samotný download má 27 GB;
potrebné je aj miesto pre Spark shuffle/cache a výsledky. Neuspávať počítač počas behu.
Rýchlosť závisí od servera a počítača; download a úplný scan môžu trvať hodiny.

```powershell
# Bežný štart alebo obnovenie po prerušení:
powershell -NoProfile -ExecutionPolicy Bypass -File run-full-project.ps1

# Ak downloader už samostatne beží (aktuálne rozbehnutá úloha):
powershell -NoProfile -ExecutionPolicy Bypass -File run-full-project.ps1 -WaitForDownload

# Priebežný stav, tieto príkazy nemenia dáta:
Get-Content full-results/full-20261101/run-status.tsv -Tail 12
Get-Content target/full-project-background.log -Tail 20
Get-Content target/full-wiki-download.log -Tail 8
Get-Process -Id ([int](Get-Content target/full-project-runner.pid))
Get-ChildItem wiki-input/full -Filter '*.bz2' | Measure-Object
Get-ChildItem wiki-input/full -Filter '*.partial' | Select-Object Name,Length
```

Nespúšťať druhý runner počas bežiaceho prvého. Vždy skontrolovať stav.
Downloader má procesový lock; pri prerušení zachová dokončené shardy, nehotový
shard stiahne znovu. Runner uchová pre daný RunName zmrazený Java balík a triedy,
aby následná úprava zdrojov nemiešala implementácie uprostred dlhého behu.
Pri chybe Sparku s neúplným adresárom použiť nový `-RunName full-20261101-retry1`;
dokončený download sa zachová. Pri zmene kódu tiež použiť nový RunName.

## Čo sa vykoná automaticky

1. Zostavenie Java17 Spark aplikácie a zmrazenie aplikácie v target/frozen-RUN.
2. Kompletný download podľa nemenného oficiálneho dumpstatus.json a súvislých
   page-ID rozsahov. Manifest sa priebežne ukladá, zaznamenajú sa lokálne SHA-1/SHA-256.
3. Spark prečíta všetky súbory a porovná vstupné názvy/veľkosti s úplným manifestom.
4. XML schéma, Spark Column regex extrakcia a relevantné hudobné články.
5. Join s MusicBrainz podľa EN URL a redirectov, audit aj left join bez straty entít.
6. Nová generácia Java Lucene indexu, textová a podobnostná evaluácia.
7. Textové porovnanie piatich otázok s reálnymi výsledkami MusicBrainz; stav Google
   sa uvádza pravdivo a jeho nedostupnosť nezastavuje lokálnu pipeline.
8. Generovanie CONSULTATION-25-11.md, CONSULTATION-09-12.md a SECOND-SUBMISSION.md
   zo skutočných úplných výsledkov, aktualizácia súkromných poznámok a zdrojový ZIP.

## Kde sú stĺpcové regexy

`spark/WikiColumns.java` je hlavná extrakcia, volá sa z `WikiXmlReader.read`:

- `regexp_extract`: hudobné infobox atribúty a web;
- `regexp_replace`: odkazy, references, markup, šablóny a whitespace;
- `regexp_extract_all`: všetky kategórie, potom array_distinct/array_sort/concat_ws;
- `rlike`: hudobné infoboxy a kategórie, výber hudobnej domény.

Nie je tu UDF ani Python. Pravidlá sú čitateľné Java Column výrazy, vykonávané
Spark SQL/Catalyst. Spark SQL API nie je SQL databáza. Pôvodný HTML regex extraktor
z prvého odovzdania sa opätovne používa v paralelných RDD úlohách.
Bežné Start date/Birth date/End date šablóny sa zachovajú ako text dátumu;
neodstránia sa spolu s generickým markupom. Číselný release-year filter naďalej
vychádza z MusicBrainz release events, nie z takto vyčisteného wiki textu.
`WikiRegex` ostáva pre normalizáciu URL, legacy reader a regresné testy;
nový hlavný XML reader nevolá jeho extrakciu wiki atribútov.

## Relevantnosť a úplnosť

Úplnosť znamená prečítanie všetkých častí jedného articles XML snapshotu.
Relevantnosť je definovaná pravidlom: hudobný infobox (interpret, kapela, album,
song/single, record label), hudobné kategórie alebo žáner spolu s ďalšími
hudobnými atribútmi. Pripojené stránky sa zachovajú aj mimo tejto heuristiky.
Samotný genre nerobí z filmu hudobný článok.

Nejde o záruku dokonalej sémantickej klasifikácie všetkých článkov. Neznáme wiki
šablóny môžu vyžadovať rozšírenie regexov. Nerelevantné stránky sa po scane neukladajú
do wiki_pages; ich identita/redirecty môžu počas joinu zostať v internom RDD.
Všetky vybrané články sa uložia, ale do MusicBrainz indexu sa pridávajú iba
skutočne prepojené články. Nepripojená wiki stránka nie je nová MusicBrainz entita.

Aktuálny oficiálny SHA-1 manifest snapshotu pri overení neobsahoval XML položky.
Downloader preto poctivo odlišuje overenie publikovaných veľkostí a lokálne hashe
od overenia oficiálneho checksumu. Stav je po súboroch v `official_sha1_status`;
uložené oficiálne metadáta umožňujú neskoršiu kontrolu. Lokálny hash nechráni
pred chybou už na strane vydavateľa, chráni pred neskoršou zmenou našej kópie.

## Výstupy úplného behu

| Umiestnenie | Význam |
|---|---|
| wiki-input/full/download-plan.tsv | úplný oficiálny zoznam a page-ID rozsahy |
| wiki-input/full/download-manifest.tsv | dokončené súbory, veľkosti, hashe a pôvod |
| wiki-input/full/FULL-DUMP-COMPLETE | všetky očakávané súbory sú stiahnuté |
| spark-output/full-20261101 | celý scan, relevantné wiki dáta, join a štatistiky |
| lucene-output/full-20261101 | nový Java Lucene index |
| full-results/full-20261101/paired | 5 variantov vyhľadávania, starý vs. nový |
| full-results/full-20261101/similarity | MoreLikeThis výsledky a metriky |
| full-results/full-20261101/external | porovnanie s MusicBrainz a stav Google |
| full-results/full-20261101/DATA-PIPELINE-COMPLETE | dokončené veľké dáta a lokálna evaluácia |
| target/musicbrainz-project-code-*.zip | kód, návody, malé fixtures a textové výsledky |

`DATA-PIPELINE-COMPLETE` neznamená publikovanie na wiki/GitHub ani doplnenie Google.
V Spark statistics musí byť wiki_coverage=full-snapshot. Generátor odmietne
vytvoriť finálne full reporty z pilotného vstupu.
FullDumpManifest porovná aj snapshot, počet shardov a súčet bajtov z certifikátu
s konkrétnymi vstupmi; nestačí iba skrátený manifest s niekoľkými súbormi.

## Evaluácia a Google

Počíta sa 12 textových otázok, 13 cieľov a päť variantov nad rovnakým entitovým
korpusom; pôvodný albumový index má samostatné tabuľky. Štyri otázky podobnosti
majú deväť ručných cieľov. Ide o malé, neúplné qrels; nie veľký nezávislý benchmark.

`evaluation-results/external-20261109/results.tsv` obsahuje reálne zachytené top 5
MusicBrainz výsledky piatich otázok. HTML dôkazy sú lokálne v raw/ a v gitignore.
Google pri automatickom prehliadaní vracal CAPTCHA. Na žiadosť používateľky sa
Google zatiaľ odkladá; nepoužíva sa ako podmienka dokončenia lokálneho spracovania.
Konzultácia 5 ho výslovne uvádza; pri konečnom odovzdaní treba doplniť Google
alebo si s cvičiacim potvrdiť prijateľnosť samotného doménového porovnania.

Ak sa Google doplní, do `evaluation-results/google-manual.tsv` patria skutočné
query_id, rank, URL, title, dátum, Google search URL a capture_method=manual-browser.
Comparator ich načíta; existujúci report sa obnoví do nového výstupného adresára.
Neoznačuje CAPTCHA za nulovú relevantnosť a nepodstrčí výsledky iného vyhľadávača.

## Obhajoba a publikovanie

Schéma polí: LUCENE-SCHEMA.md. CLI: LUCENE-README.md. Súkromné vysvetlenia:
SPARK-LUCENE-OSOBNE.md (gitignore, mimo ZIP). Konkrétne ukážky: vážené texty,
phrase, fuzzy, numeric year range, členovia kapely a MoreLikeThis s prienikom žánrov.

GitHub: https://github.com/lucyy03/VINF . Až po overení full výsledkov publikovať
aktuálny commit a na vlastnú wiki podstránku vložiť SECOND-SUBMISSION.md + ZIP.
Samotný link na repo nedokazuje, že sú lokálne zmeny už pushnuté.
