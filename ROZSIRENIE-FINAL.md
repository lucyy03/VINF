> **Historicky vysledok:** Text nizsie opisuje predchadzajuci join v2 a index `final-expanded-20261128`. Aktualna verzia pouziva `spark-output/name-join-20261128-v4` a `lucene-output/final-submission-20261128`. Aktualne hodnoty a testy su v `evaluation-results/technical-final-20261128.tsv`; povodny text nizsie nepouzivajte ako aktualny stav.

# Rozšírenie vyhľadávania: MusicBrainz a Wikipédia

## Použité dáta a rozsah

Vychádza sa z dokončeného Spark exportu `spark-output/full-20261101-r2`, obsahujúceho 9 813 entít MusicBrainz a 477 134 uložených relevantných alebo priamo prepojených wiki stránok vrátane presmerovaní. Nový index `lucene-output/final-expanded-20261128` obsahuje 9 813 dokumentov MusicBrainz a 464 923 samostatných wiki článkov (presmerovania sa neindexujú), spolu 474 736 dokumentov. Nejde o 474 736 prepojení: wiki články sú samostatné výsledky a môžu popri zodpovedajúcej MusicBrainz entite vytvoriť duplicitu výsledku.

## Dva druhy prepojenia

Pôvodný Spark join rieši odkazy MusicBrainz na anglickú Wikipédiu a presmerovania. Obsahuje 560 entít a 341 rôznych kanonických wiki ID. Nová Spark úloha `WikiNameJoin` číta už spracované TSV a vykonáva distribuovaný join podľa normalizovaného názvu. Pri interpretoch kontroluje hudobnú kategóriu, typ osoba/skupina a unikátnosť mena v MusicBrainz korpuse. Pri vydaniach a release groups vyžaduje aj presnú zhodu interpreta z wiki infoboxu. Záverečný rozlišovač v názve článku, napr. `(album)`, sa na tento účel odstráni. Entita s viac ako jedným kandidátom sa automaticky neobohatí. Dlhšie reťazce, viacero interpretov a iné nejednoznačné prípady môžu zostať nespárované.

Nový beh obsahuje **2 749 automaticky odvodených párov** pre predtým neprepojené entity, spolu 1 864 rôznych wiki ID. Z nich 1 852 nie je medzi pôvodnými 341. Po spojení teda vzniklo **3 309 MusicBrainz entít s wiki kontextom (33,7 %)** a **2 193 rôznych wiki stránok**. Ďalších 218 entít malo viac kandidátov, ktoré sú uložené v `ambiguous_candidates`. Počet odvodených párov nie je počet ručne overených spojení: presná zhoda názvu, kategórie a interpreta nepreukazuje identitu vo všetkých prípadoch. Wiki článok o albume môže zodpovedať viacerým vydaniam. Vzorka na ručnú kontrolu je `spark-output/name-join-20261128-v2/review-sample.tsv`; verdikty ešte neboli vyplnené a nie je z nej vypočítaná presnosť.

Výstup `joined_evidence` zaznamenáva pri odvodených pároch metódu s prefixom `inferred:`. Pôvodné priame odkazy zostávajú oddelené a majú prednosť. Vo vyhľadávaní sa pôvod zobrazuje cez `--details` v poli `evidence_url`. Súčasťou nových polí predvoleného vyhľadávania sú aj wiki interpret, pôvod, vydavateľstvo, nástroje a obdobie.

## Vyhľadávanie

```powershell
# Výsledky z oboch zdrojov
.\run-lucene.ps1 search --index lucene-output/final-expanded-20261128 --details --top 5 --query "Thundercat"
# Iba entity MusicBrainz
.\run-lucene.ps1 search --index lucene-output/final-expanded-20261128 --scope musicbrainz --query "Radiohead OK Computer"
# Iba samostatné wiki články
.\run-lucene.ps1 search --index lucene-output/final-expanded-20261128 --scope wiki --details --query "theremin"
# Podobní interpreti, pôvodná funkcia
.\run-lucene.ps1 search --index lucene-output/final-expanded-20261128 --similar artist --top 10 --query "Radiohead"
```

Všetky prepínače sa uvádzajú pred `--query`. `--scope all` je predvolený; `musicbrainz` a `wiki` filtrujú výstup, nemenia štatistiky BM25 celého indexu. Pri `--similar artist` sa filter scope nepoužíva. `--details` vypíše TSV polia vrátane žánrov, členov, nástrojov a úvodu. Wiki výsledky nemajú číselný rok pre range filter, pokiaľ nepochádzajú z MusicBrainz release eventu. Rozsah wiki dát je obmedzený existujúcim výberom a regex extrakciou; nejde o úplný štruktúrovaný prepis každej stránky Wikipédie.

## Vyhodnotenie

Použitá bola existujúca sada 12 dopytov a 13 ručne určených relevantných URL MusicBrainz; údaje v tabuľke sú priemer po dopytoch pre vážený režim `bm25_music`. Táto sada obsahuje iba hodnotenia MusicBrainz URL, preto nehodnotené samostatné wiki výsledky v spoločnom indexe môžu byť relevantné, ale pre túto evaluáciu sa počítajú ako nerelevantné. Ide o malú sadu a nie o overenie presnosti joinu.

| Index a rozsah | P@10 | Recall@10 | MRR@10 |
|---|---:|---:|---:|
| Pôvodný index, 9 813 MusicBrainz dokumentov, pôvodné wiki prepojenia | 0,108 | 1,000 | 0,917 |
| Nový spoločný index, všetky zdroje | 0,092 | 0,833 | 0,694 |
| Nový spoločný index, `--scope musicbrainz` | 0,100 | 0,917 | 0,875 |

Väčší korpus a zmenené váhy nie sú z hľadiska tejto sady bezstratové: poradie aj recall poklesli. Filtrácia MusicBrainz znížila časť poklesu. Reporty so všetkými modelmi, jednotlivými dopytmi a výsledkami sú v `lucene-results/final-expanded-20261128` a `lucene-results/final-expanded-musicbrainz-20261128`. Časy zo samostatných behov nie sú prísne kontrolovaný benchmark. Staršie Google/MusicBrainz porovnanie patrí pôvodnej verzii; pre nový index sa nesmie prezentovať ako nové meranie.

## Reprodukcia a overenie

```powershell
.\run-name-join.ps1 -SparkOutput spark-output/full-20261101-r2 -OutputName name-join-novy
.\run-lucene.ps1 build --spark spark-output/full-20261101-r2 --inferred spark-output/name-join-novy --include-wiki --index lucene-output/novy-index
.\test-name-join.ps1
.\test-project.ps1
```

Vytvárané adresáre musia byť nové. Spark používa existujúci obraz Dockeru `musicbrainz-spark:3.5.8-java17`; pre prvé vytvorenie obrazu sa používa projektový Spark postup. Test projektu prešiel; `LuceneChecks` po úprave obsahuje 49 kontrol. Spark test novej úlohy kontroluje prijatie jednoznačného albumu, odloženie dvoch kandidátov a vylúčenie konfliktu osoba/skupina, duplicitného mena a už priamo prepojenej entity.
