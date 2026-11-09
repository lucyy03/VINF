# Schéma Java Lucene indexu

Technické zdroje: [Lucene 9.12](https://lucene.apache.org/core/9_12_0/),
[Spark Column regex API](https://spark.apache.org/docs/3.5.8/api/java/org/apache/spark/sql/functions.html),
[spark-xml](https://github.com/databricks/spark-xml),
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

