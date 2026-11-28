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

### Samostatné hudobné články Wikipédie (voliteľné)

Existujúci Spark výstup `wiki_pages` možno indexovať aj ako samostatné dokumenty, bez opätovného spracovania dumpu:

```powershell
.\run-lucene.ps1 build --spark spark-output/full-20261101-r2 --index lucene-output/wiki-expanded --include-wiki
.\run-lucene.ps1 search --index lucene-output/wiki-expanded --type wiki --query "theremin"
```

Výsledky typu `wiki` odkazujú na stabilné Wikipedia `curid` a sú nezávislé články, nie automaticky prepojené MusicBrainz entity. Presmerovania sa vynechávajú. Index zahŕňa len články už uložené v `wiki_pages`, ktorých výber má obmedzenia extrakcie. Ak má článok aj MusicBrainz náprotivok, môže sa zobraziť dvakrát. Číselné filtre rokov sa na tieto samostatné články nevzťahujú. Vo výstupe `statistics.tsv` sa počítajú samostatne MusicBrainz a wiki dokumenty. Táto možnosť sama o sebe nezvyšuje počet skutočných prepojení a existujúce metriky evaluácie nemožno preniesť na nový index bez opätovného merania.

### Rozšírené prepájanie názvov a detail výsledkov

Po úplnom Spark exporte sa dá spustiť ďalšia distribuovaná úloha bez opätovného čítania dumpu:

```powershell
.\run-name-join.ps1 -SparkOutput spark-output/full-20261101-r2 -OutputName name-join-novy
.\run-lucene.ps1 build --spark spark-output/full-20261101-r2 --inferred spark-output/name-join-novy --include-wiki --index lucene-output/novy-index
.\run-lucene.ps1 search --index lucene-output/novy-index --details --top 5 --query "Thundercat"
.\run-lucene.ps1 search --index lucene-output/novy-index --type wiki --details --query "theremin"
```

`--details` doplní do výstupu a prípadného TSV wiki atribúty a `evidence_url`. Hodnota začínajúca `inferred:` znamená odhad, skutočná URL znamená priamy odkaz. Pri samostatnom wiki dokumente je dôkaz prázdny. Úloha používa iba entity bez priameho prepojenia. Pri interpretoch vyžaduje presnú normalizovanú zhodu názvu, hudobnú kategóriu a zhodu osoba/skupina; vylučuje rovnaké mená interpretov v korpuse. Pri vydaniach a release groups vyžaduje presný názov (bez záverečného wiki rozlišovača), hudobnú kategóriu a presnú zhodu interpreta z infoboxu. Tituly s viacerými kandidátnymi článkami sú v `ambiguous_candidates` a automaticky sa nepreberajú. Sú to heuristiky, nie overená identita; treba preveriť vzorku a nejednoznačné prípady. Článok o diele môže opisovať viac konkrétnych vydaní, preto viac vydaní môže ukazovať na rovnaký článok. Nový výstup používajte len s tým istým zdrojovým Spark exportom.

Pre pôvodný export snapshotu 20261101 vzniklo 2 749 odvodených párov pre 2 749 predtým neprepojených entít. Obsahujú 1 864 rozdielnych wiki ID, z toho 1 852 nebolo medzi pôvodnými priamymi odkazmi. S pôvodnými 560 entitami a 341 wiki ID to predstavuje 3 309 entít a 2 193 rôznych stránok. Toto sú počty automatických spojení, nie ručne potvrdené počty. Ďalších 218 entít má viac kandidátov. Výberová kontrolná vzorka je v `spark-output/name-join-20261128-v2/review-sample.tsv`, so zatiaľ nevyplneným verdiktom.

`--scope all` (predvolené), `--scope musicbrainz` a `--scope wiki` obmedzujú zdroj výsledkov. Vyhľadávanie podobných interpretov má vlastný filter typu a `--scope` neprijíma. Podrobné aktuálne výsledky, obmedzenia a porovnanie oboch rozsahov sú v `ROZSIRENIE-FINAL.md`.


### Aktualny index a reprodukcia

Aktualny join je `spark-output/name-join-20261128-v4`, aktualny index `lucene-output/final-submission-20261128`. V2 hodnoty v predchadzajucej sekcii su historicke. Na vybudovanie novej verzie nad hotovym Spark exportom sluzi `./run-expanded.ps1 -SparkOutput spark-output/full-20261101-r2 -RunName novy-beh`. Podozrive datove konflikty su v `birth_year_conflicts`; kandidatov s viacerymi moznostami najdete v `ambiguous_candidates`. Join uklada SHA-256 vstupnych tabuliek a index odmietne nespravny alebo zmeneny zdroj. Stary `run-full-project.ps1` vykonava povodny join; rozsireny postup spusta `run-expanded.ps1`.
