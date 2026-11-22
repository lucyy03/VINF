# Konzultácia 4: Lucene index v Jave

> Rozšírenie na celý snapshot práve prebieha cez `run-full-project.ps1`.
> Číselné výsledky nižšie zatiaľ patria pôvodnému dvojshardovému pilotu.
> Po dokončení úplného scanu tento súbor automaticky nahradí full-data report.
> Nová implementácia Spark extrakcie je v `spark/WikiColumns.java` (Column regexy).

**Termín: do 25. 11. 2026. Projekt: MusicBrainz + anglická Wikipédia.**

**GitHub:** https://github.com/lucyy03/VINF

Report opisuje aktuálny pracovný kód. Pred konzultáciou treba aktuálny commit
publikovať na GitHub a tento obsah vložiť na wiki.

## Cieľ a splnenie požiadaviek

Vyhľadávam hudobné entity z MusicBrainz a dopĺňam ich kontextom z Wikipédie.
Celá dátová pipeline a nový index sú v **Jave**. Apache Lucene 9.12.0 používam
priamo cez Java API, čo zodpovedá všeobecnému pravidlu predmetu odporúčajúcemu
Lucene pre Java projekty. PyLucene je Python binding; pre tento projekt ho netreba.
Spark 3.5.8 používa spark-xml 0.18.0/Scala 2.12 a Java 17.

| Požiadavka | Implementácia / dôkaz |
|---|---|
| Hotový Spark: wiki, extrakcia, join | MusicBrainzSpark, WikiXmlReader, WikiRegex, dokončené TSV |
| Konfigurácia priamo v kóde | MusicBrainzSparkSettings, efektívny spark-config.tsv |
| Návrh a implementácia Lucene | MusicBrainzLucene, MusicBrainzLuceneData, Maven závislosti |
| Odôvodnenie polí | tabuľka schémy nižšie |
| Zapojenie do aplikácie | MusicBrainzSearch --backend lucene, rovnaký JVM proces |
| Starý vs. nový index | LuceneEvaluation, 12 dopytov, 5 variantov, uložené URL a metriky |
| Bohatšie queries | Boolean, Phrase, Fuzzy, Term, Numeric Range, MoreLikeThis |
| Podobní interpreti | MusicBrainzLuceneDiscovery, žánrové profily a vysvetlenia |
| Testy | LuceneChecks, XML/regex/InputFormat checks, Spark smoke test |
| GitHub | https://github.com/lucyy03/VINF |

Nepoužívam SQL databázu. Tabuľkové dáta sa ukladajú do TSV; Spark DataFrame/Spark
SQL API je spôsob spracovania, nie databázové úložisko. Lucene index je binárny
vyhľadávací artefakt. HTML a hudobný wikitext sa extrahujú regexmi.

## Spark: oficiálny dump, relevantné články a join

```mermaid
flowchart LR
  A[MusicBrainz HTML] --> B[Spark: regex extrakcia]
  C[Oficiálny wiki XML dump] --> D[spark-xml: explicitná schéma]
  D --> E[Regex: hudobné atribúty]
  E --> F[Výber relevantných článkov]
  B --> G[Join podľa wiki URL a redirectov]
  E --> G
  F --> H[TSV export]
  G --> H
  H --> I[Java Lucene index]
  I --> J[CLI dopyty a podobní interpreti]
```

Zdroj wiki je [oficiálny EN dump](https://dumps.wikimedia.org/enwiki/latest/),
nie API export vopred vybraných kapiel. Použité sú dva neprekrývajúce sa súbory
`enwiki-latest-pages-articles-multistream1.xml-p1p41242.bz2` a
`enwiki-latest-pages-articles-multistream2.xml-p41243p151573.bz2`.
Spolu majú 707 783 156 komprimovaných bajtov. Ide o čiastočný snapshot, **nie celú
EN Wikipédiu**. `wiki-input/download-manifest.tsv` zaznamenáva URL, veľkosť,
publikovaný SHA-1 a lokálny SHA-256. Java downloader existujúce súbory overil.
Pre väčšie pokrytie možno doplniť ďalšie shardy toho istého snapshotu.

`WikiXmlReader` implementuje Java ekvivalent
[odporúčaného spark-xml príkladu](https://github.com/databricks/spark-xml):
explicitný StructType s title, ns, id, redirect._title, revision.text._VALUE
a `_corrupt_record`; `rowTag=page`, režim PERMISSIVE. Chybné záznamy sa následne
explicitne odmietnu, aby nevznikol zdanlivo úspešný neúplný export.
XML reader rieši štruktúru dokumentu, regexy extrahujú obsah infoboxov a textu.
Legacy regex Hadoop InputFormat ostáva voliteľný; aktuálny reader je XML.

Pipeline spracuje namespace 0, vyberie hudobné články podľa kategórií alebo
kombinácie žánru s hudobnými atribútmi a zachová aj skutočne pripojené články.
Samotné pole genre nestačí, lebo ho majú aj filmy. Do `wiki_pages` sa neukladá
celý načítaný dump. Extrahujem žánre, pôvod, obdobie aktivity, vydavateľstvá,
interpretov, dátum vydania, kategórie, úvod, členov, bývalých členov, nástroje a web.
Výber aj extrakcia sú konečné heuristiky, nie úplné pokrytie všetkých wiki šablón.

Join používa explicitnú EN wiki URL z MusicBrainz, normalizáciu titulov a najviac
osem presmerovaní. Nepoužíva približnú zhodu mena, ktorá by mohla zameniť entity.
`leftOuterJoin` zachová MusicBrainz entity aj bez wiki. `joined_evidence` ukladá
dôkaz URL a kanonické wiki ID, `joined_pairs` deduplikuje páry; nevyriešené odkazy
sa auditujú. Odkaz je kandidát identity, jeho vecná správnosť si vyžaduje kontrolu.

`MusicBrainzSparkSettings` nastavuje v Jave local[2], paralelizmus/shuffle 4,
UTC, JavaSerializer, vypnuté UI, adaptive execution a limity pamäte/výsledku.
Local[2] je lokálny paralelný beh, nie viacuzlový klaster. Efektívne nastavenia
ostávajú v `spark-config.tsv`. PowerShell zabezpečuje build a spustenie kontajnera.

### MapReduce a prednáška o veľkých dátach

`wiki_genre_counts` demonštruje map (žáner, 1), shuffle a `reduceByKey(sum)`.
Join a distinct tiež prerozdeľujú dáta medzi oddiely; transformácie sú lazy,
count/save spúšťajú výpočet. Opakovane používané wiki stránky sú persistované na disk.
Princípy nadväzujú na [MapReduce článok](https://research.google/pubs/mapreduce-simplified-data-processing-on-large-clusters/)
a prezentáciu „Problém spracovania veľkého množstva dát“: MapReduce (slajdy 13–14),
Spark Core/SQL/RDD a transformácie/actions (86–91). Časy z prezentácie nie sú naše merania.

### Dokončený reálny beh (9. 11. 2026)

Zdroj: `spark-output/consultation4-xml-real`, značka COMPLETE.

| Metrika | Hodnota |
|---|---:|
| MusicBrainz entity | 9 813 |
| Načítané wiki stránky namespace 0 | 110 173 |
| Relevantné wiki stránky uložené na disk | 2 109 |
| Ostatné wiki stránky neuložené do wiki_pages | 108 064 |
| XML vstupné oddiely / shuffle oddiely | 22 / 4 |
| Kandidátne EN wiki odkazy | 568 |
| Pripojené MusicBrainz entity | 17 |
| Unikátne pripojené kanonické wiki ID | 17 |
| Nevyriešené EN odkazy | 551 |
| Čas Spark pipeline | 926,356 s (15,44 min) |

Čas zahŕňa jadro pipeline, nie predchádzajúce sťahovanie, prípravu kontajnera
ani rozbalenie staging archívu. Malý počet pripojení súvisí s obmedzeným
pokrytím dvoch shardov; 2 109 vybraných stránok nie je 2 109 pripojených entít.
Príklady: Radiohead → wiki ID 38252, OK Computer → 84636, The Rolling Stones → 31056.
Pre Radiohead sa získali aj členovia vrátane Thom Yorke a web https://radiohead.com.
Úplné počty a konfigurácia: `lucene-results/spark-statistics.tsv`, `spark-config.tsv`.

## Návrh Lucene indexu a odôvodnenie polí

Jeden dokument = jedna MusicBrainz entita identifikovaná source_url.
Release, release-group a artist zostávajú rozlíšené. Wiki sa pridáva k príslušnej
entite; chýbajúce hodnoty sa nedopĺňajú vymysleným textom. Viac hodnôt sa deduplikuje.

| Pole/polia | Lucene typ | Dôvod a využitie |
|---|---|---|
| page_id | StringField, stored | lokálne spojenie s crawl záznamom |
| source_url | StringField, stored | jednoznačná identita, otvorenie originálu, vylúčenie seedu |
| mbid | StringField, stored | presný MusicBrainz identifikátor |
| entity_type | StringField, stored | presný filter artist/release/release-group |
| barcode | StringField, stored | presný kód so zachovaním úvodných núl |
| country, date | opakované StringField, stored | krajina a ISO dátum konkrétnych release events |
| wiki_id | opakované StringField, stored | kanonická wiki identita a audit joinu |
| wiki_website | StringField, stored | presná oficiálna URL; neovplyvňuje hudobnú relevanciu |
| name | TextField, stored | hlavný názov; najvyššia váha pri textovom hľadaní |
| artist_credit | TextField, stored | interpret vydania a spolupráce |
| musicbrainz_type, format, status | TextField, stored | typ interpreta/vydania, nosič a stav |
| language, script, area | TextField, stored | kontext jazyka, písma a oblasti |
| genres | TextField, stored | MusicBrainz hudobné žánre/tagy |
| wiki_title, wiki_genres | TextField, stored | názov článku a doplnkové žánre |
| wiki_origin, wiki_years_active | TextField, stored | miesto pôvodu a obdobie aktivity ako text |
| wiki_labels, wiki_artists, wiki_released | TextField, stored | vydavateľstvá, interpreti a wiki dátum ako kontext |
| wiki_current_members, wiki_past_members | TextField, stored | nájdenie kapely podľa súčasného/bývalého člena |
| wiki_instruments | TextField, stored | nástroje z hudobného infoboxu |
| wiki_categories, wiki_summary | TextField, stored | širší kontext; nižšia váha proti šumu |
| year | opakovaný IntPoint + StoredField | skutočný numerický interval rokov release events |
| base_text | TextField, bez stored | kontrolný BM25 experiment bez wiki |
| all_text | TextField, bez stored | kontrolný BM25 experiment s wiki |
| name_key | StringField, bez stored | presná normalizovaná identifikácia seedu podobnosti |
| similarity_profile | TextField, stored, term vectors | MoreLikeThis nad žánrovými znakmi interpreta |
| similarity_feature | opakovaný StringField, stored | čitateľné vysvetlenie spoločných znakov |

StringField sa netokenizuje a používa presnú hodnotu vrátane veľkosti písmen.
TextField používa StandardAnalyzer (tokenizácia, lowercase; bez vlastného stemmera
a bez externých jazykových knižníc). BM25 má k1=1.2, b=0.75. Numerický rok nie je
prvý rok albumu ani rok vzniku interpreta. Entita môže mať viac rokov release events;
range vyhovie aspoň jednému z nich. Bez známeho roka sa do výsledku range nedostane.
Artist_begin_date a artist_mbids zostávajú v zdrojových TSV; nie sú samostatné
vyhľadávacie filtre. URL dôkazy zostávajú v Spark exporte a manifestoch.

Predvolený virtuálny režim **music** používa MultiFieldQueryParser a váhy:
name 4, artist_credit 3, genres/wiki_genres/wiki_title 2, súčasní/bývalí členovia 1,
wiki_summary 0.35, wiki_categories 0.2. Meno je dôležitejšie než náhodná zmienka
v dlhom texte. Váhy sú transparentná ručná voľba, nie naučené optimum.
Špecializované atribúty možno dopytovať cez --field alebo field syntax.

## Dopyty a zapojenie do aplikácie

`MusicBrainzSearch --backend lucene` volá Java backend v rovnakom JVM.
Bez tohto prepínača zostáva pôvodný index. CLI postačuje požiadavkám predmetu.
Príkazy spúšťam z koreňa projektu; voľby uvádzam pred --query.

```powershell
.\run-lucene.ps1 build --spark spark-output/consultation4-xml-real --index lucene-output/consultation4-final
.\run-lucene.ps1 search --index lucene-output/consultation4-final --query 'Radiohead OK Computer'
.\run-lucene.ps1 search --index lucene-output/consultation4-final --match any --query 'Radiohead Metallica'
.\run-lucene.ps1 search --index lucene-output/consultation4-final --syntax --query 'artist_credit:Radiohead AND name:Computer'
.\run-lucene.ps1 search --index lucene-output/consultation4-final --field name --phrase --query 'OK Computer'
.\run-lucene.ps1 search --index lucene-output/consultation4-final --syntax --query 'name:Computre~2'
.\run-lucene.ps1 search --index lucene-output/consultation4-final --year-from 1990 --year-to 1999 --query Radiohead
.\run-lucene.ps1 search --index lucene-output/consultation4-final --type artist --field wiki_current_members --query 'Thom Yorke'
.\run-lucene.ps1 search --index lucene-output/consultation4-final --similar artist --top 10 --query Radiohead
```

Boolean AND je predvolené, OR cez --match any, NOT a zátvorky cez --syntax.
Phrase zachováva poradie a susednosť tokenov. Fuzzy toleruje preklep, nie hudobnú
podobnosť. Term filtruje presný typ/identifikátor. Range používa IntPoint FILTER
cez --year-from/--year-to a nemení textové skóre. Člena možno nájsť v samostatnom poli.
`--save FILE` uloží výsledky do TSV mimo indexu. Bežný text escapuje Lucene operátory;
--syntax ich zámerne povolí. `--phrase` a --syntax sa nekombinujú.

### MoreLikeThis: podobní interpreti

Žánre z MusicBrainz aj wiki tvoria profil: celý normalizovaný žáner s frekvenciou 3,
významové slová s frekvenciou 1. Viacslovný žáner sa kóduje do jedného tokenu,
term vectors uchovávajú jeho frekvenciu. Lucene MoreLikeThis vyberie najviac 30
výrazov, minTermFreq=1, minDocFreq=2, zapnutý boost; výsledky skóruje BM25.
Boolean filter povoľuje iba artist, vylučuje source_url seedu a pri známom type
Group/Person zachováva rovnaký typ. Spoločné znaky sú priamo v TSV výsledku.
Meno seedu musí byť presné normalizované a jednoznačné; pri zhode viacerých mien
sa vyžaduje konkrétna URL. Bez žánrov/profilu nevymýšľam odporúčanie.
Ide o žánrovú podobnosť, nie podobnosť zvuku ani model osobného vkusu.

## Evaluácia starého a nového indexu

Na rovnakých entitách a rovnakej AND politike porovnávam classic/smooth TF-IDF
pôvodnej implementácie s BM25 bez wiki, BM25 s wiki a váženým music režimom.
Sedem otázok vychádza z pôvodného hudobného vyhľadávania, päť skúša wiki kontext.
Ručné qrels určujú cieľové URL. Wiki otázky sú prieskumné, vybrané podľa dostupného
kontextu; nejde o nezávislý veľký zlatý štandard. Výsledky sa nedajú zovšeobecniť
na celé vyhľadávanie. Rozdiel môže pochádzať z modelu, tokenizácie aj nových polí.

P@10 = relevantné v top 10 / 10, Recall@10 = nájdené relevantné / označené relevantné,
MRR@10 = priemer prevrátených poradí prvého relevantného výsledku (0 pri nenájdení).
Čas je medián piatich samotných vyhľadaní po zahriatí; nezahŕňa JVM, parsovanie
ani načítanie indexu. Nezrovnávam surové skóre rôznych modelov.

Pôvodná albumová aplikácia je vyhodnotená **samostatne**, pretože zoskupuje edície
a indexuje aj skladby. Nie je metodicky rovnaká ako nový entitový index.
Indexy aj evaluácia kontrolujú SHA-256 Spark vstupov a neprijmú nedokončený export.

<!-- LUCENE-MEASURED-START -->
## Namerané výsledky Java Lucene

Reálny index: **9813 entít**, **17 entít s wiki**, **17 unikátnych wiki ID**, Java Lucene 9.12.0. Čas jadra výstavby: 9.2910 s (bez úvodného načítania TSV). Meranie: 2026-11-09.

| Rovnaké entity, variant | Priemerná P@10 | Recall@10 | MRR@10 | Priemerný medián search (ms) |
|---|---:|---:|---:|---:|
| classic | 0.0583 | 0.5417 | 0.3889 | 0.3800 |
| smooth | 0.0583 | 0.5417 | 0.3889 | 0.4174 |
| bm25_base | 0.0667 | 0.5833 | 0.4444 | 1.0651 |
| bm25_wiki | 0.1083 | 1.0000 | 0.7917 | 0.9412 |
| bm25_music | 0.1083 | 1.0000 | 1.0000 | 4.6181 |

Poradie prvého označeného relevantného výsledku (— = nie je v top 10). Pôvodná albumová aplikácia je samostatný experiment s inou jednotkou dokumentu.

| Dopyt | TF-IDF classic | TF-IDF smooth | BM25 bez wiki | BM25 + wiki | BM25 vážené polia | Pôvodná albumová aplikácia |
|---|---:|---:|---:|---:|---:|---:|
| Daft Punk Homework | 3 | 3 | 2 | 2 | 1 | 1 |
| Daft Punk Discovery | 2 | 2 | 2 | 2 | 1 | 1 |
| Nina Simone Little Girl Blue | 2 | 2 | 1 | 1 | 1 | 1 |
| Metallica Master of Puppets | 1 | 1 | 1 | 1 | 1 | 1 |
| Radiohead OK Computer | 1 | 1 | 1 | 6 | 1 | 1 |
| Beyoncé Lemonade | 1 | 1 | 1 | 1 | 1 | 1 |
| Kendrick Lamar DAMN | 3 | 3 | 3 | 3 | 1 | 1 |
| Sinatra conductor | — | — | — | 1 | 1 | — |
| John Dowland lutenist | — | — | — | 1 | 1 | — |
| Radiohead Abingdon | — | — | — | 1 | 1 | — |
| Weezer Rivers | — | — | — | 1 | 1 | — |
| Calvin Broadus Snoop Dogg | — | — | — | 1 | 1 | — |

| Vzorka | Variant | Počet dopytov | MRR@10 |
|---|---|---:|---:|
| Pôvodné hudobné dopyty | classic | 7 | 0.6667 |
| Pôvodné hudobné dopyty | smooth | 7 | 0.6667 |
| Pôvodné hudobné dopyty | bm25_base | 7 | 0.7619 |
| Pôvodné hudobné dopyty | bm25_wiki | 7 | 0.6429 |
| Pôvodné hudobné dopyty | bm25_music | 7 | 1.0000 |
| Wiki kontext, prieskumná vzorka | classic | 5 | 0.0000 |
| Wiki kontext, prieskumná vzorka | smooth | 5 | 0.0000 |
| Wiki kontext, prieskumná vzorka | bm25_base | 5 | 0.0000 |
| Wiki kontext, prieskumná vzorka | bm25_wiki | 5 | 1.0000 |
| Wiki kontext, prieskumná vzorka | bm25_music | 5 | 1.0000 |

Zoradené URL a skóre: [`results.tsv`](lucene-results/results.tsv). Metriky po dopytoch: [`comparison.tsv`](lucene-results/comparison.tsv). Pôvodná aplikácia: [`original-application.tsv`](lucene-results/original-application.tsv).

<!-- LUCENE-MEASURED-END -->

Samostatná evaluácia podobných interpretov má štyri seedy (Radiohead, Daft Punk,
Metallica, Nina Simone) a deväť ručne označených žánrovo príbuzných cieľov.
`lucene-similarity-results/results.tsv` uvádza poradie, skóre a spoločné znaky;
`comparison.tsv` metriky. Je to malá neúplná ilustračná referencia. Neoznačený
interpret nemusí byť nesprávne odporúčanie a výsledok môže závisieť od pokrytia tagov.
Referenčné ciele nemením podľa výsledného poradia. Napríklad David Bowie je ručne
označený cieľ pre Radiohead, ale filter Group/Person ho pri skupine vylúči;
v metrike ostáva nenájdeným cieľom. Je to viditeľný dôsledok zvolenej politiky.
Čas podobnosti je čas jedného vyhľadania, nie päťbehový benchmark textovej evaluácie.

| Seed | Ručné ciele | Nájdené v top 10 | Recall@10 | Poradie prvého cieľa |
|---|---:|---:|---:|---:|
| Radiohead | 4 | 2 | 0,5 | 1 |
| Daft Punk | 1 | 1 | 1,0 | 3 |
| Metallica | 2 | 2 | 1,0 | 1 |
| Nina Simone | 2 | 1 | 0,5 | 4 |

Príklad finálneho výsledku: Radiohead → Coldplay; spoločné znaky zahŕňajú
alternative rock, post britpop a rock. Preukázaná CLI ukážka člena kapely
`wiki_current_members:Thom Yorke` vrátila Radiohead. Konkrétne výstupy sú
v `lucene-results/example-*.tsv` a `lucene-similarity-results/results.tsv`.

## Reprodukcia, testy a odovzdanie

Postup: [SPARK-README.md](SPARK-README.md), [LUCENE-README.md](LUCENE-README.md).
Príkazy evaluácie a obnovy tabuliek:

```powershell
mvn '-Dmaven.repo.local=.maven-repository' exec:java '-Dexec.mainClass=LuceneEvaluation' '-Dexec.args=--spark spark-output/consultation4-xml-real --index lucene-output/consultation4-final --output lucene-results --legacy-index index-output/2026-10-22_17-15-40_1520030084247990884_8318327257569521283'
mvn '-Dmaven.repo.local=.maven-repository' exec:java '-Dexec.mainClass=LuceneSimilarityEvaluation' '-Dexec.args=--index lucene-output/consultation4-final --output lucene-similarity-results'
mvn '-Dmaven.repo.local=.maven-repository' exec:java '-Dexec.mainClass=LuceneReport' '-Dexec.args=--results lucene-results --report CONSULTATION-25-11.md'
.\test-project.ps1
.\test-spark.ps1
```

Každý build/evaluácia potrebuje nový adresár. Uvedené cesty sú výsledky aktuálneho
experimentu; pri opakovaní treba zmeniť názov. Testy overujú reálny Lucene index,
typy queries, range hranice, neplatné vstupy, metriky, similarity filtre a term
vectors. Spark smoke test má redirect, nehudobný článok aj entity bez pripojenia;
XML test overuje schému, escaped text a odmietnutie chybného záznamu.

Na wiki patria namerané tabuľky, vysvetlenia a link na aktuálny GitHub commit.
Veľký crawl, wiki dumpy, Maven cache a binárne indexy ostávajú mimo Gitu.
Osobný detailný prehľad `SPARK-LUCENE-OSOBNE.md` je v gitignore a mimo zdrojového ZIP.
