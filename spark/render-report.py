"""Format completed Spark results for the consultation; no primary data extraction."""
import argparse
import csv
import re
from pathlib import Path


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--results", required=True)
    parser.add_argument("--out", default="CONSULTATION-11-11.md")
    parser.add_argument("--synthetic", action="store_true")
    parser.add_argument("--cluster-results")
    parser.add_argument("--cluster-log")
    parser.add_argument("--wiki-out", help="Optional DokuWiki-ready text export")
    args = parser.parse_args()
    result = Path(args.results)
    if not (result / "COMPLETE").is_file():
        raise RuntimeError("Only completed Spark results may be reported")
    with (result / "statistics.tsv").open(encoding="utf-8", newline="") as stream:
        stats = {r["metric"]: r["value"] for r in csv.DictReader(stream, delimiter="\t", quoting=csv.QUOTE_NONE)}
    sample, seen = [], set()
    for file in sorted((result / "joined_evidence").glob("part-*")):
        with file.open(encoding="utf-8", newline="") as stream:
            for row in csv.reader(stream, delimiter="\t", quoting=csv.QUOTE_NONE):
                if row[3] not in seen and len(sample) < 10:
                    seen.add(row[3])
                    sample.append(row)
        if len(sample) >= 10:
            break

    def cell(s):
        return s.replace("|", "/").replace("\n", " ")[:180]

    sample_text = "\n".join(
        "| " + " | ".join(cell(row[i]) for i in [0, 3, 4, 6, 7]) + " |" for row in sample)
    label = "SYNTHETICKÝ TEST – nie výsledky Wikipédie" if args.synthetic else "Reálny EN dump – prvé dva neprekrývajúce sa shardy"
    cluster_text = ""
    if args.cluster_results:
        cluster = Path(args.cluster_results)
        if not (cluster / "COMPLETE").is_file():
            raise RuntimeError("Cluster test did not complete")
        with (cluster / "statistics.tsv").open(encoding="utf-8", newline="") as stream:
            cs = {r["metric"]: r["value"] for r in csv.DictReader(stream, delimiter="\t", quoting=csv.QUOTE_NONE)}
        if cs["master"] != "spark://master:7077":
            raise RuntimeError("Expected standalone cluster evidence")
        cluster_text = f"""
### Overený test na dvoch workeroch

Okrem veľkého lokálneho behu prešiel aj smoke na samostatnom Spark masteri a dvoch
worker kontajneroch: master `{cs['master']}`, {cs['musicbrainz_entities']} MusicBrainz
entít, {cs['unique_joined_wiki_pages']} pripojené syntetické wiki ID,
čas {cs['elapsed_ms']} ms. Výstup je v `{cluster.as_posix()}`.
Ide o oddelené exekútory na jednom fyzickom počítači; tento malý test sa nesmie
zameniť s vyššie uvedenými výsledkami veľkého reálneho dumpu.
"""
        if args.cluster_log:
            log_bytes = Path(args.cluster_log).read_bytes()
            log = log_bytes.decode("utf-16") if log_bytes.startswith(b"\xff\xfe") else log_bytes.decode("utf-8", errors="replace")
            executors = sorted(set(re.findall(r"Executor added: (app-\d+-\d+/\d+)", log)))
            if len(executors) != 2:
                raise RuntimeError("Expected two distinct executor IDs in cluster log")
            cluster_text += "\nPotvrdené exekútory z logu: " + ", ".join(f"`{e}`" for e in executors) + ".\n"
    markdown = f'''# Konzultácia 3: Spracovanie veľkých dát

Termín: **11. 11. 2026**. Projekt: MusicBrainz + anglická Wikipédia.

## Rozsah a výsledok

**{label}.** Výstup: `{result.as_posix()}`.
Pipeline má značku `COMPLETE`; nižšie sú namerané hodnoty z jej `statistics.tsv`.
Nie je to spracovanie celej EN Wikipédie. Konfigurácia `{stats['master']}` je lokálny
Spark beh na jednom počítači, nie viacuzlový cluster.
Existujúci crawl obsahuje 10 000 HTML stránok; 187 katalógových stránok paginácie
nie je ďalšou samostatnou entitou. Jeho existujúca štatistika uvádza 1 360 438 443
bajtov HTML. Wiki vstup má ďalších 707 783 156 bajtov komprimovaných dát.

| Metrika | Namerané |
|---|---:|
| MusicBrainz entity po vynechaní katalógovej paginácie | {stats['musicbrainz_entities']} |
| Wiki stránky hlavného menného priestoru vrátane redirectov | {stats['wiki_main_namespace_pages']} |
| Wiki vstup – bajty komprimovaných súborov | {stats['wiki_input_bytes_compressed_or_plain']} |
| Vstupné wiki partície (shardy) | {stats['wiki_input_partitions']} |
| Partície následného spracovania/joinu | {stats['shuffle_partitions']} |
| Podporované EN odkazy prítomné pri entitách | {stats['english_link_candidates']} |
| MusicBrainz entity s aspoň jednou wiki zhodou | {stats['matched_musicbrainz_entities']} |
| **Unikátne pripojené wiki stránky (cieľové page ID)** | **{stats['unique_joined_wiki_pages']}** |
| Unikátne dvojice MusicBrainz URL – wiki ID | {stats['unique_entity_wiki_pairs']} |
| Záznamy zhôd vrátane dôkazových odkazov | {stats['joined_evidence_rows']} |
| Nepripojené podporované EN odkazy | {stats['unresolved_english_links']} |
| Čas jadra pipeline v ms, bez sťahovania/zostavenia | {stats['elapsed_ms']} |

Počet unikátnych wiki stránok je Spark `distinct().count()` nad cieľovými page ID,
nie počet URL, vydaní ani riadkov. Niekoľko vydaní albumu môže patriť k jednému
článku a zvyšuje počet párov, ale nie počet unikátnych wiki stránok.

## Prechod z prvého odovzdania na Spark

Crawler pôvodne stiahol HTML a metadáta `pages.tsv`. Nová Java Spark aplikácia
rozdelí tieto metadáta medzi úlohy, každá otvorí príslušné HTML a použije pôvodný
`MusicBrainzRegexExtractor.extract`. Extrakcia MusicBrainz teda skutočne beží
vo Sparku, nespolieha sa iba na načítanie hotového sekvenčného exportu.

Použitý je Apache Spark {stats['spark_version']}, Java 17, Java RDD API a Hadoop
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
Napríklad kategórie rozpoznáva regexom `\\[\\[Category:([^]\\n|]+)...`;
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
{sample_text}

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
{cluster_text}

Podrobné príkazy, architektúra, význam všetkých výstupov a cluster postup sú
v [SPARK-README.md](SPARK-README.md). Reálne výsledky vytvorí `run-spark.ps1`,
report sa formátuje pomocou `spark/render-report.py` až po značke `COMPLETE`.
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
'''
    Path(args.out).write_text(markdown, encoding="utf-8")
    print("Report:", args.out)
    if args.wiki_out:
        wiki = []
        in_mermaid = False
        for line in markdown.splitlines():
            if line == "```mermaid":
                in_mermaid = True
                wiki.extend(["<code>", "MusicBrainz HTML + pages.tsv -> Spark REGEX --+",
                             "                                            +-> Spark JOIN -> TSV + statistiky",
                             "EN wiki XML bz2 -> Spark REGEX + redirecty --+", "</code>"])
                continue
            if in_mermaid:
                if line == "```":
                    in_mermaid = False
                continue
            if re.fullmatch(r"\|[\s|:-]+\|", line):
                if wiki and wiki[-1].startswith("|"):
                    wiki[-1] = wiki[-1].replace("|", "^")
                continue
            heading = re.match(r"^(#{1,6}) (.*)$", line)
            if heading:
                eq = "=" * (7 - len(heading[1]))
                line = f"{eq} {heading[2]} {eq}"
            line = re.sub(r"`([^`]+)`", r"''\1''", line)
            line = re.sub(r"\[([^]]+)\]\((https?://[^)]+)\)", r"[[\2|\1]]", line)
            line = re.sub(r"\[([^]]+)\]\(([^)]+)\)", r"\1 (príloha: \2)", line)
            if line.startswith("* "):
                line = "  " + line
            wiki.append(line)
        Path(args.wiki_out).write_text("\n".join(wiki) + "\n", encoding="utf-8")
        print("DokuWiki export:", args.wiki_out)


if __name__ == "__main__":
    main()
