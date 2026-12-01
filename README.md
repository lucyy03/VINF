# MusicBrainz – vyhľadávanie v hudobných dátach

Semestrálny projekt spracúva údaje o interpretoch, albumoch a vydaniach z MusicBrainz a dopĺňa ich informáciami z anglickej Wikipédie. Je napísaný v Jave a spája webový crawler, extrakciu pomocou regulárnych výrazov, vlastný index, spracovanie pomocou Apache Spark a vyhľadávanie pomocou Java Lucene.

## Spracovanie dát

1. Crawler navštevuje stránky MusicBrainz a ukladá HTML dokumenty a metadáta o ich stiahnutí.
2. Extraktor získava zo stránok hudobné entity a ich atribúty. Pôvodný index poskytuje vyhľadávanie nad extrahovanými údajmi a porovnanie spôsobov výpočtu IDF.
3. Spark spracúva stránky MusicBrainz a dump Wikipédie, extrahuje vybrané atribúty a prepája zodpovedajúce záznamy.
4. Z výstupov Sparku vzniká Lucene index. Vyhľadávanie podporuje textové dopyty, filtre, frázy, fuzzy a booleovské dopyty.

## Štruktúra projektu

- V koreňovom priečinku sú Java triedy crawlera, extraktorov, indexov, vyhľadávania, vyhodnotenia a testov. Závislosti sú definované v `pom.xml`.
- `spark/` obsahuje Spark triedy, konfiguráciu a Docker súbory.
- `crawler-output/` obsahuje stiahnuté HTML stránky a metadáta jednotlivých behov. Posledný úplný crawl je v `crawler-output/2026-10-22_17-15-40_1520030084247990884/`.
- `wiki-input/full/` obsahuje stiahnuté diely dumpu anglickej Wikipédie zo snapshotu 2026-11-01 a ich manifest.
- `analysis-output/`, `spark-output/`, `index-output/` a `lucene-output/` obsahujú výstupy jednotlivých spracovaní a indexy.
- `full-results/`, `lucene-results/`, `lucene-similarity-results/` a `evaluation-results/` obsahujú výsledné štatistiky a vyhodnotenia v tabuľkách TSV.
- `test-fixtures/` obsahuje vstupy a očakávané výsledky testov.

Veľké vstupné dáta, vytvorené indexy a lokálne závislosti sú v `.gitignore`. Pri získaní projektu cez Git preto nemusia byť k dispozícii; treba ich zabezpečiť samostatne. Pri práci s menšou vzorkou sa počty výsledkov aj kvalita prepojenia môžu líšiť od úplného spracovania.

## Požiadavky

Na zostavenie je potrebná Java 17 a Maven. Crawler používa Playwright s prehliadačom Chromium. Spark spracovanie v uvedenom postupe používa Docker. Maven pri prvom zostavení sťahuje závislosti z internetu. Nasledujúce príkazy sa spúšťajú v PowerShelli z koreňového priečinka projektu.

## Zostavenie a testy

```powershell
mvn compile
.\test-project.ps1
```

Príkazy skompilujú projekt a spustia základné testy s pripravenými testovacími dátami.

## Crawler a extrakcia

Pred prvým spustením crawlera treba nainštalovať Chromium:

```powershell
$env:PLAYWRIGHT_BROWSERS_PATH = "$PWD/.playwright-browsers"
mvn '-Dmaven.repo.local=.maven-repository' compile exec:java '-Dexec.mainClass=com.microsoft.playwright.CLI' '-Dexec.args=install chromium'
.\run-crawler.ps1
```

Uložené stránky možno spracovať bez opätovného sťahovania:

```powershell
.\run-analysis.ps1 -Run crawler-output/2026-10-22_17-15-40_1520030084247990884
```

Štatistiky a extrahované tabuľky sa uložia do `analysis-output` a vytvorí sa aj pôvodný index.

## Spark a Lucene

Nasledujúci príklad spracuje existujúci crawl a jeden diel dumpu Wikipédie. Parameter `JavaHome` musí ukazovať na lokálnu inštaláciu JDK 17. Docker musí byť spustený; spracovanie môže vyžadovať viac času a pamäte.

```powershell
.\run-spark.ps1 -CrawlDirectory crawler-output/2026-10-22_17-15-40_1520030084247990884 -WikiInput wiki-input/full/enwiki-20261101-pages-articles-multistream10.xml-p4045403p5399366.bz2 -JavaHome 'C:\cesta\k\jdk-17' -OutputName sample
.\run-lucene.ps1 build --spark spark-output/sample --index lucene-output/sample
.\run-lucene.ps1 search --index lucene-output/sample --type artist --query Radiohead
```

Výstupy Sparku sa uložia do `spark-output/sample` a Lucene index do `lucene-output/sample`. Pre úplné spracovanie možno použiť všetky diely dumpu. Konfigurácia Sparku vrátane paralelizmu je v `spark/MusicBrainzSparkSettings.java`.
