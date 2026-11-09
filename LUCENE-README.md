# Java Lucene – konzultácia 4

Indexovanie, vyhľadávanie, podobní interpreti, evaluácia aj reporty sú v **Jave**.
Používame Apache Lucene 9.12.0, Java 17+ a Maven. Python ani PyLucene nie sú potrebné.
Spark prípravu opisuje [SPARK-README.md](SPARK-README.md), wiki podklad je
[CONSULTATION-25-11.md](CONSULTATION-25-11.md).

**Plný cieľový index `lucene-output/full-20261101` vytvorí aktuálne rozbehnutá
pipeline až po dokončení celého downloadu a Spark scanu.** Dovtedy je hotový
predchádzajúci pilot v `lucene-output/consultation4-final`. Stav celého behu
a automatické reporty opisuje [FULL-PROJECT.md](FULL-PROJECT.md).

## Zostavenie a index

```powershell
mvn '-Dmaven.repo.local=.maven-repository' compile
.\run-lucene.ps1 build --spark spark-output/full-20261101 --index lucene-output/full-20261101
```

Vstupom je dokončený Spark export (`COMPLETE`, `entities`, `enriched_entities`,
`release_events`). Jeden Lucene dokument predstavuje jednu MusicBrainz entitu,
nie zoskupený album. Viaceré wiki dôkazy sa deduplikujú do viacnásobných polí.
Výstupný adresár musí byť nový. Index sa publikuje značkou `COMPLETE` až po
commite a overení, že SHA-256 vstupných TSV sa počas zostavenia nezmenili.
`inputs.tsv` a `statistics.tsv` uchovávajú pôvod a parametre indexu.

## Použitie v aplikácii

```powershell
mvn '-Dmaven.repo.local=.maven-repository' exec:java '-Dexec.mainClass=MusicBrainzSearch' '-Dexec.args=--backend lucene --index lucene-output/full-20261101 --query Radiohead OK Computer'
.\run-lucene.ps1 search --index lucene-output/full-20261101 --type artist --query Radiohead
.\run-lucene.ps1 search --index lucene-output/full-20261101 --match any --query 'Radiohead Metallica'
.\run-lucene.ps1 search --index lucene-output/full-20261101 --field name --phrase --query 'OK Computer'
.\run-lucene.ps1 search --index lucene-output/full-20261101 --syntax --query 'artist_credit:Radiohead AND name:Computer'
.\run-lucene.ps1 search --index lucene-output/full-20261101 --syntax --query 'name:Computre~2'
.\run-lucene.ps1 search --index lucene-output/full-20261101 --year-from 1990 --year-to 1999 --query Radiohead
.\run-lucene.ps1 search --index lucene-output/full-20261101 --field wiki_current_members --query 'Thom Yorke'
.\run-lucene.ps1 search --index lucene-output/full-20261101 --similar artist --top 10 --query Radiohead
```

`--backend lucene` patrí na začiatok argumentov existujúcej aplikácie; backend
sa volá priamo v rovnakom JVM. Helper `run-lucene.ps1` používa rovnaké Java triedy.
Voľby uvádzajte pred `--query`, všetko za ňou je text dopytu.
Pri blokovaných PowerShell skriptoch použite `powershell -ExecutionPolicy Bypass -File run-lucene.ps1 ...`
alebo priamy Maven `exec:java` s triedou `MusicBrainzLucene`.

Predvolený režim `music` používa AND nad váženými poliami: name 4, artist_credit 3,
genres/wiki_title/wiki_genres 2, členovia 1, wiki_summary 0.35, wiki_categories 0.2.
`music` je režim parsera, nie uložené pole. Operátory sa bežne escapujú;
`--syntax` povolí Lucene AND/OR/NOT, field syntax a fuzzy zápis.
`--phrase` sa nekombinuje so `--syntax`. Presné StringField polia zachovávajú
veľkosť písmen. Rok release eventu filtruje `IntPoint` cez `--year-from/--year-to`,
nie textový zápis `year:[...]`; entita bez roka tomuto filtru nevyhovuje.
`--type` filtruje artist, release alebo release-group.
`--save FILE` uloží TSV mimo adresára indexu.

## Podobní interpreti

`--similar artist --query ...` prijíma presné normalizované meno alebo MusicBrainz URL. Nejednoznačné
meno treba nahradiť URL. MoreLikeThis používa term vectors žánrového profilu,
minTermFreq=1, minDocFreq=2, najviac 30 výrazov a BM25. Celý normalizovaný žáner má
frekvenciu 3, jednotlivé významové slová 1. Znaky sú zakódované ako jeden token.
Výsledkom sú iba interpreti, bez východiskového interpreta; ak je známy Group/Person,
zachová sa tento typ. Výstup vysvetľuje skutočne spoločné žánrové znaky.
Bez profilu alebo spoločných znakov môže byť výsledkov menej alebo žiadne.
Ide o žánrovú podobnosť, nie podobnosť zvuku či personalizované odporúčanie.
`--similar artist` sa kombinuje s `--query`, `--top` a `--save`, nie s textovými/rokovými filtrami.

## Testy a reprodukovateľná evaluácia

```powershell
mvn '-Dmaven.repo.local=.maven-repository' compile exec:java '-Dexec.mainClass=LuceneChecks'
mvn '-Dmaven.repo.local=.maven-repository' exec:java '-Dexec.mainClass=LuceneEvaluation' '-Dexec.args=--spark spark-output/full-20261101 --index lucene-output/full-20261101 --output lucene-results --legacy-index index-output/2026-10-22_17-15-40_1520030084247990884_8318327257569521283'
mvn '-Dmaven.repo.local=.maven-repository' exec:java '-Dexec.mainClass=LuceneSimilarityEvaluation' '-Dexec.args=--index lucene-output/full-20261101 --output lucene-similarity-results'
mvn '-Dmaven.repo.local=.maven-repository' exec:java '-Dexec.mainClass=LuceneReport' '-Dexec.args=--results lucene-results --report CONSULTATION-25-11.md'
```

Každá evaluácia potrebuje nový výstupný adresár; pri opakovaní zmeňte `--output`.
`LuceneChecks` vytvára vlastné dáta a index, overuje skutočné Boolean/Phrase/Fuzzy/Range
dopyty, profily a chyby vstupu. `test-project.ps1` zahŕňa aj staršie offline testy.

Päť variantov nad rovnakými entitami: starý classic/smooth TF-IDF, BM25 base_text,
BM25 all_text s wiki a nový vážený režim music. Voliteľný `--legacy-index` pridá
samostatné výsledky pôvodnej albumovej aplikácie, ktorej dokumenty sú odlišné.
12 dopytov a qrels sú v `test-fixtures/lucene-*.tsv`; päť wiki otázok tvorí
prieskumnú vzorku. Malá ručná vzorka nie je nezávislý úplný zlatý štandard.

`comparison.tsv` obsahuje P@10, Recall@10, reciprocal rank a medián piatich meraní
po zahriatí. `summary.tsv` priemery a MRR, `results.tsv` skutočné poradia a URL.
Čas meria samotné vyhľadanie, nie spustenie JVM, parsovanie ani celý CLI príkaz.
Surové skóre rôznych modelov sa neporovnáva. `baseline.tsv` je obnoviteľný
medzivýstup v gitignore. Samostatná podobnostná evaluácia má 4 otázky a 9 ručne
označených cieľov; neoznačený výsledok automaticky neznamená zlú hudobnú podobnosť.
