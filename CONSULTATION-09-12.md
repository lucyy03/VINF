# Konzultácia 5: Evaluácia

Termín: **9. 12. 2026**. GitHub: https://github.com/lucyy03/VINF

**Priebežný report. Úplný nový Wikipedia scan ešte beží v automatickej pipeline.**
Po dokončení sa tento súbor obnoví z full výsledkov. Nasledujúce externé porovnanie
je skutočne zaznamenané, ale lokálna strana zatiaľ používa pôvodný pilotný index.

Vyhodnocujeme 12 otázok/13 cieľov cez P@10, Recall@10 a MRR, 5 modelových variantov
a samostatne pôvodnú albumovú aplikáciu. MoreLikeThis má štyri žánrové testovacie
otázky/deväť cieľov. Referencie sú malé a neúplné, wiki otázky prieskumné.

Porovnanie na doméne používa reálny MusicBrainz search bar s rovnakými piatimi
textovými otázkami a release-group typom. Google blokoval automatizovaný prístup
CAPTCHA; na žiadosť používateľky sa teraz odkladá. Konzultácia 5 ho uvádza, preto
sa nebude tvrdiť, že Google porovnanie je dokončené. Samotné doménové porovnanie
môže zodpovedať „resp.“ formulácii druhého odovzdania; treba potvrdenie cvičiaceho,
ak sa Google nedoplní. CAPTCHA neznamená nulovú kvalitu výsledkov.

Rozdiely pokrytia sú podstatné: náš korpus je crawlovaný výber MusicBrainz, doména
prehľadáva väčší vlastný katalóg a Google celý web. Táto vzorka preto nedokazuje
univerzálnu prevahu modelu. Hodnotí konkrétne odpovede pre vopred určené otázky.

Detaily pôvodu, dátumy, URL a spôsob záznamu sú v TSV. Výsledky nižšie sú text,
nie screenshoty. Pri odovzdaní treba publikovať aktuálny commit a hotový softvér.

# Vyhľadávanie: náš systém, Google a MusicBrainz

Lokálny index: `lucene-output\consultation4-final`. Jeho konkrétny pôvod je v `index-statistics.tsv` a SHA-256 v `index-inputs.tsv`.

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
