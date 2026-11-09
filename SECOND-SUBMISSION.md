# Odovzdanie druhej časti projektu – priebežný stav úplného behu

Termín: **9. 12. 2026**. GitHub: https://github.com/lucyy03/VINF

**Úplný veľký dátový beh je rozbehnutý, zatiaľ nie dokončený.** Tento dokument
sa po úspešnom full behu automaticky nahradí reportom so skutočnými počtami,
metrikami a textovými poradiami. Nepoužíva pilotné čísla ako výsledok celého dumpu.
Stav: `full-results/full-20261101/run-status.tsv`.

## Architektúra a rozšírenie prvého odovzdania

Pôvodný Java crawler, HTML regex extraktor a vlastný TF-IDF index zostávajú
zachované. Spark teraz paralelne extrahuje HTML, číta celý oficiálny articles XML
snapshot, stĺpcovými regexmi spracúva wiki obsah a vytvára join TSV pre Java Lucene.
Konfigurácia local[4], parallelism/shuffle 16 je priamo v MusicBrainzSparkSettings.
Je to lokálny paralelný režim, nie tvrdenie o viacuzlovom klastri.

```mermaid
flowchart LR
  A[MusicBrainz HTML] --> B[Spark RDD extrakcia]
  C[Všetky XML shardy pevného snapshotu] --> D[spark-xml a explicitná schéma]
  D --> E[Spark Column regexy]
  B --> F[Join podľa wiki URL a redirectov]
  E --> F
  E --> G[Relevantné wiki TSV]
  F --> H[Obohatené entity TSV]
  H --> I[Java Lucene]
  I --> J[CLI: text, filtre a podobní interpreti]
```

## Wikipedia dump a extrakcia

Zdroj: https://dumps.wikimedia.org/enwiki/latest/ . RSS určil snapshot 20261101;
úplný plán má 71 neprekrývajúcich sa shardov, 27 019 462 663 komprimovaných bajtov.
Download je oddelený od starého pilotu a priebežne ukladá manifest. Relevantnosť
definujú hudobné infoboxy, kategórie a kombinácia žánru s hudobnými atribútmi.
Celý dump sa musí prečítať; na disk idú vybrané hudobné články a dôkazy joinu.
Nie je to sémantická záruka rozpoznania každej neznámej wiki šablóny.

`spark/WikiColumns.java`: regexp_extract pre polia, regexp_replace pre čistenie,
regexp_extract_all pre kategórie a rlike pre doménový výber. Všetko sú skutočné
Spark Column výrazy bez UDF a bez Pythonu. XML štruktúru číta spark-xml s explicitnou
schémou a _corrupt_record; poškodené záznamy sa odmietajú.

## Join a indexované wiki atribúty

Normalizovaná explicitná EN URL z MusicBrainz identifikuje titul, najviac 8 redirectov
vedie ku kanonickému ID. Left outer join zachová aj entity bez wiki. Nejde o fuzzy
spojenie mien. Unikátny počet wiki je distinct nad kanonickým ID, nie počet URL.
Konkrétna full štatistika vznikne až po dokončení scanu; dovtedy sa nedeklaruje.

Indexujú sa žánre, pôvod, roky činnosti, vydavateľstvá, interpreti, wiki vydanie,
kategórie, úvod, súčasní/bývalí členovia, nástroje a web. Pomáhajú hľadať podľa
hudobného kontextu a členov, nie iba podľa názvu. Wiki dátum zostáva textový;
číselný rok sa odvodzuje z MusicBrainz release events.

## Java Lucene schéma a queries

Používame priamy Java Lucene 9.12.0, čo je dovolený Java variant požiadavky PyLucene.
Jeden dokument = jedna MusicBrainz entita; neprepojené wiki články zostávajú
spracovaným wiki korpusom a nevydávajú sa za MusicBrainz entity.
Úplný zoznam polí a ich odôvodnenie: [LUCENE-SCHEMA.md](LUCENE-SCHEMA.md).

TextField so StandardAnalyzer pre názvy a text, StringField pre identity/presné
hodnoty, IntPoint + StoredField pre rok, term vectors pre žánrový MoreLikeThis profil.
BM25 k1=1.2, b=0.75; názov/interpret majú väčšiu váhu než dlhý wiki text.
Podporované sú Boolean AND/OR/NOT, Phrase, Fuzzy, Term, Numeric Range, filter typu
a podobní interpreti s reálnymi spoločnými znakmi. CLI: [LUCENE-README.md](LUCENE-README.md).

## Vyhodnotenie a porovnanie

Automaticky sa prepočíta classic/smooth TF-IDF, BM25 base, BM25 wiki a vážené music
nad rovnakými entitami a 12 otázkami. Pôvodná albumová aplikácia má samostatný
experiment. Uvádzajú sa P@10, Recall@10, MRR@10 a mediány 5 zahriatych search behov.
Malé ručné qrels nie sú úplný zlatý štandard; nesmie sa porovnávať surové skóre
ani lokálny search čas s celou webovou požiadavkou.

Päť skutočných MusicBrainz vyhľadávaní je zachytených textovo v
`evaluation-results/external-20261109`. Priebežné porovnanie s pilotným indexom je
v `evaluation-results/pilot-domain-comparison/comparison.md`; full runner ho
prepočíta s novým indexom. Google vracal CAPTCHA a na žiadosť používateľky sa
zatiaľ odkladá. Výsledky sa nevymýšľajú. Konzultácia 5 ho výslovne požaduje;
pred odovzdaním treba doplnenie alebo potvrdenie cvičiaceho o doménovom variante.

## GitHub a ZIP

Repozitár: https://github.com/lucyy03/VINF . Aktuálny lokálny stav nie je automatický
push na GitHub. Po dokončení full behu sa vytvorí zdrojový ZIP v target, bez veľkých
dát a súkromných poznámok. Na vlastnú wiki podstránku patria finálny report,
skutočné tabuľky, aktuálny commit a ZIP.

Kompletné spustenie, priebeh, obnova a limity: [FULL-PROJECT.md](FULL-PROJECT.md).
