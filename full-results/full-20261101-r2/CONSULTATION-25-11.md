# Konzultácia 4: Java Lucene index

Termín: 25. 11. 2026. Nasledujúce výsledky pochádzajú z dokončeného úplného snapshotu.

## Architektúra a prechod na Spark

Pôvodný Java crawler a vlastný TF-IDF index zostávajú zachované. Extraktor HTML sa vykonáva paralelne cez Spark RDD, Wikipedia dump sa člení na záznamy page a jeho obálka (id, title, ns, redirect, text) sa číta čisto regexami, bez XML parsera a bez spark-xml. Wiki atribúty a čistenie sa vykonávajú vstavanými Spark Column funkciami regexp_extract, regexp_replace, regexp_extract_all a rlike v `spark/WikiColumns.java`; nejde o Python ani UDF.

```mermaid
flowchart LR
 A[MusicBrainz HTML] --> B[Spark RDD extrakcia]
 C[Úplný oficiálny XML snapshot] --> D[regex obálka stránky]
 D --> E[Spark Column regexy]
 B --> F[Join podľa EN URL a redirectov]
 E --> F
 E --> G[Relevantné wiki TSV]
 F --> H[Obohatené entity TSV]
 H --> I[Java Lucene BM25]
 I --> J[CLI a MoreLikeThis]
```

Konfigurácia je priamo v MusicBrainzSparkSettings: master `local[6]`, shuffle oddiely 32. Lokálny paralelný beh nie je viacuzlový klaster. Transformácie sú lazy, count/save sú actions; join/distinct/reduceByKey vyžadujú shuffle. wiki_genre_counts realizuje map (žáner,1) a reduceByKey(sum). Spark DataFrame/Spark SQL API nie je SQL databáza; úložiskom sú TSV a Lucene.

## Celý Wikipedia snapshot a regex extrakcia

Zdroj: https://dumps.wikimedia.org/enwiki/latest/, pripnutý cez oficiálny RSS na nemenný dátum v download manifeste. Stiahli a prečítali sa všetky neprekrývajúce sa XML shardy z oficiálneho dumpstatus.json, nie iba dva pilotné súbory. Celý snapshot znamená úplné prečítanie zvoleného articles dumpu, nie históriu všetkých revízií ani obrázky.

Full vstup je kontrolovaný proti úplnému manifestu názvov a veľkostí. Zachované sú oficiálne metadáta, lokálne SHA-1/SHA-256 a stav dostupnosti oficiálneho SHA-1. Ak vydavateľ nezverejnil XML hash v uloženom manifeste, lokálny hash sa nevydáva za overený oficiálny checksum.

Obálka stránky (id, title, ns, redirect, text) sa extrahuje regexami v spark/WikiDumpReader.java; záznam bez id/title/ns sa odmietne a beh skončí chybou. Relevantnosť: hudobné infoboxy, hudobné kategórie alebo žáner spoločne s hudobnými atribútmi; navyše explicitne pripojené stránky. Je to reprodukovateľné doménové pravidlo, nie záruka dokonalej sémantickej klasifikácie Wikipédie.

Regexy čistia wiki odkazy, refs, komentáre, bežné zoznamové šablóny, HTML značky a whitespace. Úvod je obmedzený na 2000 znakov; neznáme vnorené šablóny nemusia byť interpretované dokonale. Nesmie sa dvakrát dekódovať XML. Náročné čistenie sa vynechá pri nepodstatnom nehudobnom texte; identity a redirecty sa ponechajú pre join.

## Integrácia a štatistika joinu

Spájam explicitné EN Wikipedia URL získané z MusicBrainz podľa normalizovaného titulu, najviac cez osem presmerovaní. Nejde o fuzzy spojenie mien. Left outer join zachová všetky MusicBrainz entity. Unikátne wiki stránky sa počítajú distinct nad kanonickým page ID. joined_evidence zachová dôkaz, unresolved_links a excluded_links audit. Správnosť externého odkazu nie je matematickou zárukou identity.

| metric | value |
|---|---|
| musicbrainz_entities | 9813 | 
| wiki_main_namespace_pages | 19357214 | 
| wiki_duplicate_title_keys | 81 | 
| wiki_input_bytes_compressed_or_plain | 27019462663 | 
| wiki_input_partitions | 71 | 
| shuffle_partitions | 32 | 
| wiki_reader | columns | 
| relevant_wiki_pages | 477134 | 
| wiki_coverage | full-snapshot | 
| wiki_extractor | Spark Column regexp_extract/regexp_replace/regexp_extract_all/rlike over regex-split page records (no XML parser) | 
| wiki_snapshot | 20261101 | 
| wiki_input_files | 71 | 
| excluded_wiki_pages | 18880080 | 
| english_link_candidates | 568 | 
| matched_musicbrainz_entities | 560 | 
| unique_joined_wiki_pages | 341 | 
| unique_entity_wiki_pairs | 564 | 
| joined_evidence_rows | 568 | 
| unresolved_english_links | 0 | 
| master | local[6] | 
| spark_version | 3.5.8 | 
| elapsed_ms | 8508939 | 

Zdroj: `spark-output\full-20261101-r2`. Úplná efektívna konfigurácia je v spark-config.tsv, schémy v schemas.tsv. Čas pipeline nezahŕňa download ani staging kontajnera.

## Indexovanie v Java Lucene

Jeden dokument je jedna MusicBrainz entita (source_url), nie zoskupený album ani každá samostatná skladba. Z relevantnej wiki množiny sa do entít pripájajú iba preukázané páry; neprepojené wiki články sú uložené a spracované, ale nemenia sa na vymyslené MusicBrainz entity.

Java 17+, Apache Lucene 9.12.0, BM25 k1=1.2, b=0.75; index má 9813 dokumentov, 560 dokumentov s wiki, 341 unikátnych wiki ID. PyLucene nie je potrebný: všeobecné pravidlá predmetu povoľujú priamy Java Lucene.

# Schéma Java Lucene indexu

Technické zdroje: [Lucene 9.12](https://lucene.apache.org/core/9_12_0/),
[Spark Column regex API](https://spark.apache.org/docs/3.5.8/api/java/org/apache/spark/sql/functions.html),

[MapReduce paper](https://research.google/pubs/mapreduce-simplified-data-processing-on-large-clusters/).
Prednáška „Problém spracovania veľkého množstva dát“: MapReduce (slajdy 13–14),
Spark Core/SQL/RDD a transformácie/actions (86–91). Princípy sú aplikované v pipeline;
historické benchmarky z prednášky sa nevydávajú za naše merania.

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


Predvolený režim music používa váhy name=4, artist_credit=3, genres/wiki_title/wiki_genres=2, členovia=1, summary=0.35, categories=0.2. Sú to ručné heuristiky. Boolean AND/OR/NOT, Phrase, Fuzzy, exact Term a Numeric Range dopĺňa MoreLikeThis nad žánrovým profilom s term vectors. Podobnosť vylučuje seed, povoľuje iba artist a pri známom type zachová Group/Person. Spoločné znaky sú uložené a vysvetliteľné.

Príklady CLI pre tento index:

```powershell
.\run-lucene.ps1 search --index lucene-output\full-20261101-r2 --query 'Radiohead OK Computer'
.\run-lucene.ps1 search --index lucene-output\full-20261101-r2 --field name --phrase --query 'OK Computer'
.\run-lucene.ps1 search --index lucene-output\full-20261101-r2 --syntax --query 'name:Computre~2'
.\run-lucene.ps1 search --index lucene-output\full-20261101-r2 --year-from 1990 --year-to 1999 --query Radiohead
.\run-lucene.ps1 search --index lucene-output\full-20261101-r2 --similar artist --query Radiohead
```

## Vyhodnotenie: starý vs. nový index

Rovnaké entity, otázky, AND politika a top 10: classic/smooth TF-IDF, BM25 bez wiki, BM25 s wiki a vážené music polia. Pôvodná albumová aplikácia je samostatný experiment, pretože zoskupuje edície a má skladby. Surové skóre sa naprieč modelmi neporovnáva.

| engine | queries | mean_precision_at_10 | mean_recall_at_10 | mrr_at_10 | mean_search_ms |
|---|---|---|---|---|---|
| classic | 12 | 0.05833333333333334 | 0.5416666666666666 | 0.3888888888888889 | 0.31825000000000003 | 
| smooth | 12 | 0.05833333333333334 | 0.5416666666666666 | 0.3888888888888889 | 0.299175 | 
| bm25_base | 12 | 0.06666666666666667 | 0.5833333333333334 | 0.4444444444444444 | 0.59575 | 
| bm25_wiki | 12 | 0.10833333333333334 | 1.0 | 0.7916666666666666 | 0.6460083333333334 | 
| bm25_music | 12 | 0.10833333333333334 | 1.0 | 0.9166666666666666 | 2.5785416666666667 | 

P@10 má menovateľ 10; Recall@10 počet ručne označených cieľov; MRR je priemer recipročného poradia prvého cieľa. Search čas je medián 5 opakovaní po zahriatí, bez JVM a načítania indexu. Na malom indexe nemusí byť Lucene rýchlejší. 12 otázok/13 cieľov je malá neúplná referencia; wiki otázky sú prieskumné, nie nezávislý zlatý štandard.

Konkrétne poradia a URL: `C:\Users\T480s\Desktop\ING\VINF\full-results\full-20261101-r2\paired\results.tsv`; pôvodná albumová aplikácia: original-application.tsv a original-application-comparison.tsv.

### Podobní interpreti

| query_id | query | hits_at_10 | precision_at_10 | recall_at_10 | reciprocal_rank |
|---|---|---|---|---|---|
| radiohead | Radiohead | 10 | 0.1 | 0.25 | 0.14285714285714285 | 
| daft | Daft Punk | 10 | 0.1 | 1.0 | 0.3333333333333333 | 
| metallica | Metallica | 10 | 0.2 | 1.0 | 1.0 | 
| nina | Nina Simone | 10 | 0.1 | 0.5 | 0.25 | 

Štyri seedy/deväť ručne označených cieľov sú ilustračnou žánrovou referenciou, nie testom hudobného vkusu. Neoznačené výsledky nemusia byť zlé. Group/Person filter môže vylúčiť aj ručný cieľ (David Bowie pre Radiohead); qrels sa podľa výsledkov nemenia. Spoločné znaky a celé poradie sú v similarity/results.tsv.

# Vyhľadávanie: náš systém, Google a MusicBrainz

Lokálny index: `lucene-output\full-20261101-r2`. Jeho konkrétny pôvod je v `index-statistics.tsv` a SHA-256 v `index-inputs.tsv`.

Päť rovnakých textových dopytov. Lokálne a MusicBrainz vyhľadávanie je obmedzené na release-group, Google je všeobecné webové vyhľadávanie. Google môže vrátiť aj Wikipédiu alebo iné domény; preto sa jeho kvalita neposudzuje iba zhodou jedného MusicBrainz URL.

| Dopyt | Náš Lucene (top 3) | Google (top 3) | MusicBrainz (top 3) |
|---|---|---|---|
| Daft Punk Homework | 1. Homework — Daft Punk — https://musicbrainz.org/release-group/00054665-89fa-33d5-a8f0-1728ea8c32c3<br>2. Homework / Discovery — Daft Punk — https://musicbrainz.org/release-group/1ed45c8c-9abd-4ec3-9ff6-43d264f0e6b7<br>3. Homework (Remixes) — Daft Punk — https://musicbrainz.org/release-group/b7a7b524-e29a-4d8e-a7f5-ffbcea5a38e4 | CAPTCHA – vyžaduje ručný textový záznam | 1. Homework — https://musicbrainz.org/release-group/00054665-89fa-33d5-a8f0-1728ea8c32c3<br>2. Homework (Remixes) — https://musicbrainz.org/release-group/b7a7b524-e29a-4d8e-a7f5-ffbcea5a38e4<br>3. Homework / Discovery — https://musicbrainz.org/release-group/1ed45c8c-9abd-4ec3-9ff6-43d264f0e6b7 |
| Daft Punk Discovery | 1. Discovery — Daft Punk — https://musicbrainz.org/release-group/48117b90-a16e-34ca-a514-19c702df1158<br>2. Homework / Discovery — Daft Punk — https://musicbrainz.org/release-group/1ed45c8c-9abd-4ec3-9ff6-43d264f0e6b7<br>3. Discovery Remixed — Daft Punk — https://musicbrainz.org/release-group/2292c05e-299a-4c03-8688-3bf3d0a01277 | CAPTCHA – vyžaduje ručný textový záznam | 1. Daft Punk’s Discovery but it’s in the SM64 Soundfont — https://musicbrainz.org/release-group/5dc6c3e9-ee5b-4043-945a-ab8b87d57a88<br>2. Daft Punk’s Discovery, but with the SM64 soundfont [PROOF OF CONCEPT] — https://musicbrainz.org/release-group/3091fd05-f1c1-4f3f-bc9c-42763d14b3b1<br>3. Discovery — https://musicbrainz.org/release-group/48117b90-a16e-34ca-a514-19c702df1158 |
| Nina Simone Little Girl Blue | 1. Little Girl Blue — Nina Simone — https://musicbrainz.org/release-group/19ca48c1-af98-3000-bc9a-97ef5fa3e3be | CAPTCHA – vyžaduje ručný textový záznam | 1. Little Girl Blue — https://musicbrainz.org/release-group/eb5f5415-fcd1-4ca0-b0be-4080cb315a98<br>2. Little Girl Blue — https://musicbrainz.org/release-group/19ca48c1-af98-3000-bc9a-97ef5fa3e3be<br>3. Little Girl Blue, from Nina Simone — https://musicbrainz.org/release-group/ea438d76-3806-44b5-881d-4dacab360a55 |
| Metallica Master of Puppets | 1. Master of Puppets — Metallica — https://musicbrainz.org/release-group/3d00fb45-f8ab-3436-a8e1-b4bfc4d66913<br>2. Master of Puppets — Metallica — https://musicbrainz.org/release-group/cd526fb3-27a6-465e-810b-ab9653cbe84e<br>3. Metallica: A Tribute to Master of Puppets — Various Artists — https://musicbrainz.org/release-group/cdf87fd2-1b02-4b35-9b79-f53720169181 | CAPTCHA – vyžaduje ručný textový záznam | 1. Plays Metallica's Master of Puppets — https://musicbrainz.org/release-group/c5f42534-8318-30c4-a988-1471a9fb20cb<br>2. Remastered: Metallica's Master Of Puppets Revisited — https://musicbrainz.org/release-group/fda1a942-9fbd-4a18-a279-a29c4cf3bc8f<br>3. Metallica’s Master of Puppets but in the Crash Bandicoot Soundfont — https://musicbrainz.org/release-group/641fb895-4bb6-408a-8539-88a77d585861 |
| Radiohead OK Computer | 1. OK Computer — Radiohead — https://musicbrainz.org/release-group/b1392450-e666-3926-a536-22c65f834433<br>2. Strung Out on OK Computer: The String Quartet Tribute to Radiohead — Vitamin String Quartet feat. The Section — https://musicbrainz.org/release-group/f2be2b07-bc65-3210-8c61-56533162cbeb | CAPTCHA – vyžaduje ručný textový záznam | 1. OK Computer — https://musicbrainz.org/release-group/b1392450-e666-3926-a536-22c65f834433<br>2. Ok Computer — https://musicbrainz.org/release-group/a5e4bd1a-63c9-4dfc-9e63-ed0c3dc049be<br>3. Strung Out on OK Computer: The String Quartet Tribute to Radiohead — https://musicbrainz.org/release-group/f2be2b07-bc65-3210-8c61-56533162cbeb |

Stav: **porovnanie NIE JE úplné; chýbajúce Google výsledky treba doplniť manuálne**.

Pôvodné externé výsledky, dátumy, search URL a spôsob záznamu sú v `results.tsv`. CAPTCHA nie je nula relevantných výsledkov a nenahrádza sa výsledkami iného vyhľadávača. Poradie Google môže závisieť od času, lokality a personalizácie. Nezrovnávame čas lokálneho searcher.search s časom celej webovej požiadavky.

Interpretácia: náš systém vracia štruktúrované hudobné entity a má presné filtre, wiki kontext a podobných interpretov. Google má širšie pokrytie webu; MusicBrainz používa vlastné indexovanie, skórovanie a korpus. Konkrétne poradia v tabuľke sú pozorovania, nie všeobecné tvrdenie o lepšom vyhľadávači.

## Reprodukcia, testy a odovzdanie

`run-full-project.ps1` vykoná download → full Spark → Lucene → párovú a podobnostnú evaluáciu → externé porovnanie → tieto reporty → ZIP. Súborový priebeh je v run-status.tsv. Index a dátové výstupy musia mať COMPLETE. Nedokončený beh sa nevydáva za úspešný. Reprodukčné príkazy sú v FULL-PROJECT.md.

Overenia: test-project.ps1 (offline), test-spark.ps1 (XML, Column regexy, redirect, left join, nerelevantné stránky, chybný XML záznam). SHA-256 TSV chráni zhodu indexu a evaluácie.

GitHub: https://github.com/lucyy03/VINF . Zdrojový ZIP vytvára package-project.ps1 bez veľkého korpusu, dumpu, cache a súkromných poznámok. Stav publikovania na GitHub/wiki treba overiť osobitne; lokálna existencia reportu nie je dôkaz publikovania.
