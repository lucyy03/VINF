# Podklad na prezentovanie projektu (9. 12. 2026)

Toto je osnova obhajoby, nie náhrada meraní. Aktuálne full počty sa čítajú
z finálneho SECOND-SUBMISSION.md po úspešnom dokončení automatického behu.

1. **Problém a dáta.** MusicBrainz má štruktúrované hudobné entity, Wikipédia
   kontext, členov a žánre. Cieľ: názov/interpret aj kontextové a podobnostné hľadanie.
2. **Architektúra.** Ukázať diagram v odovzdaní. Pôvodný crawler a extraktor sa
   opätovne používajú; Spark pridáva paralelné úlohy, full XML scan a join.
3. **Spark a regexy.** Otvoriť MusicBrainzSparkSettings, XML schému a WikiColumns.
   Ukázať regexp_extract, regexp_replace, regexp_extract_all, rlike a reduceByKey.
   Rozlíšiť lokálny paralelný režim od viacuzlového klastra.
4. **Join.** Explicitná URL, normalizovaný titul, redirect, kanonické ID a left join.
   Ukázať konkrétny joined_evidence a skutočný počet unikátnych wiki stránok.
5. **Lucene.** TextField/StringField/IntPoint a term vectors. BM25 a váhy polí.
   Vysvetliť jednotku dokumentu a prečo starý albumový index má samostatnú evaluáciu.
6. **Živá ukážka.** Radiohead OK Computer; fráza OK Computer; preklep Computre~2;
   rok 1990–1999; člen Thom Yorke; podobní Radiohead so spoločnými žánrami.
7. **Výsledky.** Skutočná tabuľka piatich variantov, P@10/Recall/MRR a časy.
   Päť textových porovnaní s MusicBrainz; Google podľa reálneho dostupného stavu.
8. **Limity a reprodukcia.** Doménové heuristiky, neznáme šablóny, neúplné qrels,
   rozdielne korpusy, žánrová vs. zvuková podobnosť. Full manifest, COMPLETE,
   zmrazený build, zdrojový ZIP a aktuálny GitHub commit.

Pred ukážkou overiť full DATA-PIPELINE-COMPLETE. Hotový Lucene index nepotrebuje
Docker; nový Spark scan potrebuje Linux Docker engine. Nevydávať pilotné počty
za full výsledky, CAPTCHA za nulu relevantných výsledkov ani link na repo za push.
