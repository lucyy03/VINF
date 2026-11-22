# Štruktúra projektu VINF (MusicBrainz + EN Wikipedia)

Jeden projekt, jedna Java/Maven aplikácia (Java 17). Žiadna SQL databáza (iba TSV a Lucene index),
parsovanie a extrakcia všade cez `java.util.regex` / Spark `Column` regexy (bez HTML/XML parserov,
bez pandas/NLTK). Spark aj Lucene sú Java (Lucene 9.12 priamo, nie PyLucene).

| Fáza / konzultácia | Kód | Kontroly (testy) | Spustenie / dokumentácia |
|---|---|---|---|
| K1 – výber projektu a dáta | `crawl-seeds.tsv` | – | wiki podstránka (osobný text) |
| K2a/2b – crawler | `MusicBrainzCrawler.java`, `MusicBrainzUrls.java`, `MusicBrainzCatalogue.java` | `CrawlerChecks`, `CrawlerSafetyChecks`, `BreadthChecks`, `PaginationChecks`, `ExtensionChecks`, `SavedGraphChecks`, `LongRunChecks` | `run-crawler.ps1`, [README.md](README.md), [LONG-RUN.md](LONG-RUN.md) |
| K2b – štatistika dát | `CrawlStatistics.java` | `StatisticsChecks` | `run-analysis.ps1` |
| K2b – REGEX extraktor | `MusicBrainzRegexExtractor.java`, `MusicBrainzDetailsExtractor.java` | `RegexExtractorChecks`, `DetailsChecks`, `FinalCorpusChecks`, `PortableRegexChecks` (20 stránok, fixtures v `test-fixtures/`) | [REGEX-EXAMPLES.md](REGEX-EXAMPLES.md) |
| 1. odovzdanie – vlastný TF/IDF index | `MusicBrainzIndexer.java`, `MusicBrainzAlbumIndexer.java`, `MusicBrainzIndex.java`, `MusicBrainzSearch.java`, `MusicBrainzSimilarity.java` | `IndexChecks`, `AlbumChecks`, `PipelineChecks` | `MusicBrainzSearch --method classic/smooth` |
| K3 – Spark + wiki dump + join | `spark/*.java`, `WikiDumpDownload.java`, `WikiFullDownload.java`, `FullDumpManifest.java` | `spark/WikiRegexChecks`, `spark/WikiInputChecks`, `spark/WikiDumpChecks` (všetko cez `test-spark.ps1`) | `run-spark.ps1`, [SPARK-README.md](SPARK-README.md) |
| K4 – Lucene index | `MusicBrainzLucene*.java` | `LuceneChecks`, `FullProjectChecks` | `run-lucene.ps1`, [LUCENE-README.md](LUCENE-README.md), [LUCENE-SCHEMA.md](LUCENE-SCHEMA.md) |
| K5 – evaluácia | `LuceneEvaluation`, `LuceneSimilarityEvaluation`, `ExternalSearchCapture`, `ExternalComparison`, `LegacySparkComparison`, `SearchEvaluation` | – | `run-full-project.ps1` |
| 2. odovzdanie – report | `FinalProjectReport.java`, [SECOND-SUBMISSION.md](SECOND-SUBMISSION.md), `ODOVZDANIE-2-FINAL.md` | – | `package-project.ps1` (ZIP) |

## Kompletné spustenie testov

```powershell
.\test-project.ps1            # offline kontroly (crawler, regex, index, Lucene, full-project)
.\test-project.ps1 -Corpus    # + kontroly nad uloženým korpusom 10 000 stránok
.\test-spark.ps1              # Spark: smoke join + regex čítačka wiki dumpu (potrebuje Docker)
```