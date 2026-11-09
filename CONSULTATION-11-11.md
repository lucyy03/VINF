# Konzultácia 3: Spracovanie veľkých dát

Termín: **11. 11. 2026**. Projekt: MusicBrainz + anglická Wikipédia.

## Rozsah a výsledok

**Reálny EN dump – prvé dva neprekrývajúce sa shardy.** Výstup: `spark-output/consultation-3-real`.
Pipeline má značku `COMPLETE`; nižšie sú namerané hodnoty z jej `statistics.tsv`.
Nie je to spracovanie celej EN Wikipédie. Konfigurácia `local[2]` je lokálny
Spark beh na jednom počítači, nie viacuzlový cluster.
Existujúci crawl obsahuje 10 000 HTML stránok; 187 katalógových stránok paginácie
nie je ďalšou samostatnou entitou. Jeho existujúca štatistika uvádza 1 360 438 443
bajtov HTML. Wiki vstup má ďalších 707 783 156 bajtov komprimovaných dát.

| Metrika | Namerané |
|---|---:|
| MusicBrainz entity po vynechaní katalógovej paginácie | 9813 |
| Wiki stránky hlavného menného priestoru vrátane redirectov | 110173 |
| Wiki vstup – bajty komprimovaných súborov | 707783156 |
| Vstupné wiki partície (shardy) | 2 |
| Partície následného spracovania/joinu | 4 |
| Podporované EN odkazy prítomné pri entitách | 568 |
| MusicBrainz entity s aspoň jednou wiki zhodou | 17 |
| **Unikátne pripojené wiki stránky (cieľové page ID)** | **17** |
| Unikátne dvojice MusicBrainz URL – wiki ID | 17 |
| Záznamy zhôd vrátane dôkazových odkazov | 17 |
| Nepripojené podporované EN odkazy | 551 |
| Čas jadra pipeline v ms, bez sťahovania/zostavenia | 1910409 |

Počet unikátnych wiki stránok je Spark `distinct().count()` nad cieľovými page ID,
nie počet URL, vydaní ani riadkov. Niekoľko vydaní albumu môže patriť k jednému
článku a zvyšuje počet párov, ale nie počet unikátnych wiki stránok.

## Prechod z prvého odovzdania na Spark

Crawler pôvodne stiahol HTML a metadáta `pages.tsv`. Nová Java Spark aplikácia
rozdelí tieto metadáta medzi úlohy, každá otvorí príslušné HTML a použije pôvodný
`MusicBrainzRegexExtractor.extract`. Extrakcia MusicBrainz teda skutočne beží
vo Sparku, nespolieha sa iba na načítanie hotového sekvenčného exportu.

Použitý je Apache Spark 3.5.8, Java 17, Java RDD API a Hadoop
FileSystem. Nevyužíva sa SQL databáza, Spark SQL, pandas ani obsahové XML/wiki
parsery. Výstupy sú TSV. Maven profil `spark` obsahuje Spark ako `provided` závislosť.

```mermaid
flowchart LR
    A[MusicBrainz HTML + pages.tsv] --> B[Spark REGEX extrakcia]
    C[EN wiki XML bz2 shardy] --> D[Streamovanie page záznamov]
    D --> E[Spark wiki REGEX extrakcia]
    B --> F[EN URL titul]
    E --> G[Články a presmerovania]
    F --> H[Spark join]
    G --> H
    H --> I[Obohatené entity, dôkazy, nepripojené odkazy a počty]
```

## Wiki dump: extrakcia a čistenie

`WikiPageInputFormat` streamuje `<page>…</page>` vrátane po sebe idúcich bz2 streamov;
v pamäti drží jednu stránku s horným limitom. Jeden shard je jedna vstupná úloha,
viac shardov umožňuje súbežné čítanie. Následné joiny sa rozdelia podľa počtu partícií.
Celý XML dump sa nenačítava na driver a hlavné dáta sa nesťahujú cez `collect()`.

`WikiRegex` vyberá cez Java regex ID stránky pred revíziou, titul, namespace, redirect
a text. Ponechá `ns=0`. Dekóduje XML entity, získa kategórie a hudobné infobox polia,
odstráni referencie a formátovanie. Úvod článku skráti na 2 000 znakov.
Napríklad kategórie rozpoznáva regexom `\[\[Category:([^]\n|]+)...`;
skutočné úplné vzory sú v `spark/WikiRegex.java`, nie iba v tomto opise.

Ide o účelovú extrakciu, nie plný interpret vnorených šablón MediaWiki.
Neprítomné polia zostávajú prázdne. Dátumy zostávajú textom, bez domýšľania.
V niektorých hodnotách zostali formátovacie zvyšky šablón, napríklad
`class=nowraplinks` alebo odrážky; pred finálnym indexovaním treba tieto varianty
dočistiť. Číselné metriky joinu nezávisia od čistenia týchto atribútov.
`wiki_inputs.tsv` zachováva názvy a veľkosti shardov; `wiki-input/download-manifest.tsv`
obsahuje overené oficiálne SHA1 a doplnkové SHA256 stiahnutých súborov.

## Odôvodnenie a logika joinu

Spojenie vychádza z explicitného wiki odkazu na MusicBrainz stránke.
Pre EN URL `/wiki/Titul` normalizujeme percent encoding, podčiarkovníky, Unicode NFC
a prvé písmeno. Zachováme diakritiku, plus aj rozlíšenie zvyšku názvu; fragment zahodíme.
Spark spojí takýto kľúč s titulom v EN dumpe. Presmerovania sleduje najviac osem hrán.
Odkazy na iný jazyk sa nevydávajú za EN odkazy; Wikidata QID sa automaticky neprekladá.

Rovnosť názvu interpreta/albumu sama nestačí, preto neexistuje fuzzy fallback.
Záverečný ľavý join zachová aj MusicBrainz entity bez wiki zhody.
Pôvodný odkaz, vyžiadaný titul a cieľové wiki ID ostávajú v `joined_evidence`.
`unresolved_links` odlišuje titul mimo použitej podmnožiny od limitu/cyklu redirectov.

Poznámka ku kvalite: pôvodný HTML extraktor zbiera wiki odkazy z anchorov stránky.
Technická zhoda URL nie je dôkaz totožnosti hudobnej entity. Ukážky nižšie sú
skutočné výstupné páry určené aj na ručnú kontrolu významu odkazu; nemerali sme
ručnú presnosť všetkých párov. Chýbajúci titul nemusí znamenať neexistujúci článok,
pretože sme spracovali iba časť dumpu.
Pri kontrole všetkých 17 dvojíc názvov je zaujímavý príklad MusicBrainz
„Calvin Broadus“ → wiki „Snoop Dogg“: názvy sa líšia, ale explicitný odkaz
umožní prepojenie. Pri albumoch zase „Led Zeppelin“ smeruje na „Led Zeppelin (album)“.

## Ukážky z dokončeného joinu

Každá ukážka má iné cieľové wiki ID. Kompletný výstup je v `joined_evidence/part-*`.

| MusicBrainz URL | Wiki page ID | Wiki titul | Žánre | Pôvod |
|---|---|---|---|---|
| https://musicbrainz.org/artist/197450cd-0124-4164-b723-3c22dd16494d | 11181 | Frank Sinatra | class=nowraplinks/ * Traditional pop * easy listening * jazz * swing * big band | Hoboken, New Jersey, US |
| https://musicbrainz.org/artist/f0602f55-1770-483d-89bd-4bae0d0ac086 | 16175 | Jennifer Lopez | Pop/R&B/Latin/hip hop/dance | The Bronx, New York City, U.S. |
| https://musicbrainz.org/artist/57961a97-3796-4bf7-9f02-a985a8979ae9 | 20907 | Motörhead | * Heavy metal * hard rock * speed metal | London, England |
| https://musicbrainz.org/artist/4967c0a1-b9f3-465e-8440-4598fd9fc33c | 9482 | Enya | * New-age (disavowed by artist) * Celtic * world * ambient * Celtic fusion | Dore, Gweedore, County Donegal, Ireland |
| https://musicbrainz.org/artist/5441c29d-3602-4898-b1a1-b77fa23b8e50 | 8786 | David Bowie | * Art rock * glam rock * pop * electronic | London, England |
| https://musicbrainz.org/artist/ab908caa-39fd-4cf3-b104-af68811b5af5 | 140929 | Jack Webb |  | Santa Monica, California, U.S. |
| https://musicbrainz.org/artist/a74b1b7f-71a5-4011-9441-d0b5e4122711 | 38252 | Radiohead | * Art rock * alternative rock * electronica * experimental rock * post-Britpop * Britpop (early) | Abingdon, Oxfordshire, England |
| https://musicbrainz.org/artist/7c6ef060-fe44-4c66-ae6d-a86791abaf09 | 16316 | John Dowland |  |  |
| https://musicbrainz.org/release-group/2e61da88-39e9-3473-81d2-c964cb394952 | 50242 | Led Zeppelin IV | *Hard rock *folk *blues rock |  |
| https://musicbrainz.org/release-group/0f18ec88-aa87-38a9-8a65-f03d81763560 | 44640 | Led Zeppelin (album) | *Hard rock *heavy metal * |  |

## Zaujímavé wiki atribúty

| Atribút | Použitie |
|---|---|
| ID a titul | Deduplikácia, zobrazenie zdroja a audit spojenia |
| Žánre | Rozšírenie hudobného vyhľadávania a porovnávania |
| Origin / birth_place | Geografický pôvod interpreta |
| Years_active | Obdobie pôsobenia |
| Label | Vydavateľstvá |
| Artist / associated_acts | Kontext albumu alebo súvisiace hudobné projekty |
| Released | Textové údaje o vydaní |
| Categories | Tematické zaradenie |
| Summary | Stručný opis pre budúce fulltextové vyhľadávanie |

Atribúty sú pripravené v obohatenom TSV; nový Lucene index patrí do ďalšej konzultácie
a v tomto kroku sa nepredstiera jeho implementácia.

## Overenie a reprodukcia

* `WikiRegexChecks`: 24 pevných očakávaní vrátane Unicode, URL, namespace, page ID,
  infoboxu, kategórií, čistenia a redirectu.
* `WikiInputChecks`: hranice záznamov, dva po sebe idúce bz2 streamy, poškodená
  stránka a pamäťový limit.
* Smoke: 20 priložených reálnych HTML a syntetická wiki; očakávané 2 pripojené wiki ID,
  funkčný redirect a zachovanie všetkých entít. Toto nie sú vyššie uvedené reálne čísla.
* Pôvodné regresie: 996 očakávaných hodnôt na 20 HTML a kontroly TF/DF/IDF a indexu.
* Porovnanie Spark extrakcie so sekvenčným exportom toho istého crawlu:
  9 813 rôznych riadkov entít a 3 513 rôznych riadkov krajina/dátum sú identické.

### Overený test na dvoch workeroch

Okrem veľkého lokálneho behu prešiel aj smoke na samostatnom Spark masteri a dvoch
worker kontajneroch: master `spark://master:7077`, 20 MusicBrainz
entít, 2 pripojené syntetické wiki ID,
čas 109245 ms. Výstup je v `spark-output/smoke-cluster`.
Ide o oddelené exekútory na jednom fyzickom počítači; tento malý test sa nesmie
zameniť s vyššie uvedenými výsledkami veľkého reálneho dumpu.

Potvrdené exekútory z logu: `app-20261031103751-0000/0`, `app-20261031103751-0000/1`.


Podrobné príkazy, architektúra a význam všetkých výstupov sú
v [SPARK-README.md](SPARK-README.md). Reálne výsledky vytvorí `run-spark.ps1`,
aktuálny report sa formátuje Java triedou `SparkReport` až po značke `COMPLETE`.
Aktualizácia pre konzultáciu 4 používa spark-xml a konfiguráciu priamo v Jave;
nový beh je `local[2]`. Vyššie uvedený starší cluster test sa zaň nevydáva.
Zdrojový ZIP vytvorí `package-project.ps1`; wiki dump, celý crawl a závislosti
sa do zdrojového ZIP-u nevkladajú.

## Čo ešte treba spraviť pri odovzdaní

Vlož tento report, ukážky regexov, štatistiku a ZIP kódu na školskú wiki do
podstránky „3. Konzultácia“. Wiki prístup nie je v tomto prostredí pripojený.
Ručne skontroluj ukážky prepojení a vysvetli použitú podmnožinu EN dumpu.
Ak sa vyžaduje beh na viacerých uzloch, použi školský Spark cluster a zdieľané
vstupy podľa návodu; lokálny `local[2]` za viacuzlový beh neoznačuj.

Zdroje: [Spark 3.5.8](https://spark.apache.org/docs/3.5.8/),
[RDD programovanie](https://spark.apache.org/docs/3.5.8/rdd-programming-guide.html),
[oficiálne EN Wikimedia dumpy](https://dumps.wikimedia.org/enwiki/latest/).
