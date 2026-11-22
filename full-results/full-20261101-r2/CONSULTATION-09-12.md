# Konzultácia 5: Evaluácia

Termín: 9. 12. 2026.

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
