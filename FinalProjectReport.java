import java.nio.file.*;
import java.util.*;

/** Generates submission reports only from a completed FULL snapshot run. */
public class FinalProjectReport {
    static Map<String,String> metrics(Path file)throws Exception {
        Map<String,String> result=new LinkedHashMap<>();for(var row:MusicBrainzIndex.readTsv(file,"metric","value"))result.put(row.get("metric"),row.get("value"));return result;
    }
    static String table(Path file,List<String> fields)throws Exception {
        var rows=MusicBrainzIndex.readTsv(file,fields.toArray(String[]::new));StringBuilder s=new StringBuilder("| "+String.join(" | ",fields)+" |\n|"+"---|".repeat(fields.size())+"\n");
        for(var row:rows){s.append("| ");for(String field:fields)s.append(ExternalComparison.md(row.get(field))).append(" | ");s.append('\n');}return s.toString();
    }
    public static void main(String[] args)throws Exception {
        var opts=MusicBrainzLucene.options(args,0);Path spark=Path.of(MusicBrainzLucene.required(opts,"--spark")),index=Path.of(MusicBrainzLucene.required(opts,"--index"));
        Path results=Path.of(MusicBrainzLucene.required(opts,"--results")),report=Path.of(MusicBrainzLucene.required(opts,"--report"));
        if(!Files.exists(spark.resolve("COMPLETE"))||!Files.exists(index.resolve("COMPLETE"))||!Files.exists(results.resolve("paired/COMPLETE"))||!Files.exists(results.resolve("similarity/COMPLETE")))throw new IllegalArgumentException("Completed Spark, index and evaluations required");
        var stats=metrics(spark.resolve("statistics.tsv"));
        if(!stats.getOrDefault("wiki_coverage","").equals("full-snapshot"))throw new IllegalArgumentException("Refusing to publish pilot data as a full-snapshot submission");
        var indexStats=metrics(index.resolve("statistics.tsv"));
        String schema=Files.readString(Path.of("LUCENE-SCHEMA.md"));
        StringBuilder architecture=new StringBuilder("## Architektúra a prechod na Spark\n\n");
        architecture.append("Pôvodný Java crawler a vlastný TF-IDF index zostávajú zachované. Extraktor HTML sa vykonáva paralelne cez Spark RDD, Wikipedia dump sa člení na záznamy page a jeho obálka (id, title, ns, redirect, text) sa číta čisto regexami, bez XML parsera a bez spark-xml. Wiki atribúty a čistenie sa vykonávajú vstavanými Spark Column funkciami regexp_extract, regexp_replace, regexp_extract_all a rlike v `spark/WikiColumns.java`; nejde o Python ani UDF.\n\n")
            .append("```mermaid\nflowchart LR\n A[MusicBrainz HTML] --> B[Spark RDD extrakcia]\n C[Úplný oficiálny XML snapshot] --> D[regex obálka stránky]\n D --> E[Spark Column regexy]\n B --> F[Join podľa EN URL a redirectov]\n E --> F\n E --> G[Relevantné wiki TSV]\n F --> H[Obohatené entity TSV]\n H --> I[Java Lucene BM25]\n I --> J[CLI a MoreLikeThis]\n```\n\n")
            .append("Konfigurácia je priamo v MusicBrainzSparkSettings: master `").append(stats.get("master")).append("`, shuffle oddiely ").append(stats.get("shuffle_partitions"))
            .append(". Lokálny paralelný beh nie je viacuzlový klaster. Transformácie sú lazy, count/save sú actions; join/distinct/reduceByKey vyžadujú shuffle. wiki_genre_counts realizuje map (žáner,1) a reduceByKey(sum). Spark DataFrame/Spark SQL API nie je SQL databáza; úložiskom sú TSV a Lucene.\n\n")
            .append("## Celý Wikipedia snapshot a regex extrakcia\n\n")
            .append("Zdroj: https://dumps.wikimedia.org/enwiki/latest/, pripnutý cez oficiálny RSS na nemenný dátum v download manifeste. Stiahli a prečítali sa všetky neprekrývajúce sa XML shardy z oficiálneho dumpstatus.json, nie iba dva pilotné súbory. Celý snapshot znamená úplné prečítanie zvoleného articles dumpu, nie históriu všetkých revízií ani obrázky.\n\n")
            .append("Full vstup je kontrolovaný proti úplnému manifestu názvov a veľkostí. Zachované sú oficiálne metadáta, lokálne SHA-1/SHA-256 a stav dostupnosti oficiálneho SHA-1. Ak vydavateľ nezverejnil XML hash v uloženom manifeste, lokálny hash sa nevydáva za overený oficiálny checksum.\n\n")
            .append("Obálka stránky (id, title, ns, redirect, text) sa extrahuje regexami v spark/WikiDumpReader.java; záznam bez id/title/ns sa odmietne a beh skončí chybou. Relevantnosť: hudobné infoboxy, hudobné kategórie alebo žáner spoločne s hudobnými atribútmi; navyše explicitne pripojené stránky. Je to reprodukovateľné doménové pravidlo, nie záruka dokonalej sémantickej klasifikácie Wikipédie.\n\n")
            .append("Regexy čistia wiki odkazy, refs, komentáre, bežné zoznamové šablóny, HTML značky a whitespace. Úvod je obmedzený na 2000 znakov; neznáme vnorené šablóny nemusia byť interpretované dokonale. Nesmie sa dvakrát dekódovať XML. Náročné čistenie sa vynechá pri nepodstatnom nehudobnom texte; identity a redirecty sa ponechajú pre join.\n\n")
            .append("## Integrácia a štatistika joinu\n\n")
            .append("Spájam explicitné EN Wikipedia URL získané z MusicBrainz podľa normalizovaného titulu, najviac cez osem presmerovaní. Nejde o fuzzy spojenie mien. Left outer join zachová všetky MusicBrainz entity. Unikátne wiki stránky sa počítajú distinct nad kanonickým page ID. joined_evidence zachová dôkaz, unresolved_links a excluded_links audit. Správnosť externého odkazu nie je matematickou zárukou identity.\n\n")
            .append(table(spark.resolve("statistics.tsv"),List.of("metric","value"))).append('\n')
            .append("Zdroj: `").append(spark).append("`. Úplná efektívna konfigurácia je v spark-config.tsv, schémy v schemas.tsv. Čas pipeline nezahŕňa download ani staging kontajnera.\n\n")
            .append("## Indexovanie v Java Lucene\n\nJeden dokument je jedna MusicBrainz entita (source_url), nie zoskupený album ani každá samostatná skladba. Z relevantnej wiki množiny sa do entít pripájajú iba preukázané páry; neprepojené wiki články sú uložené a spracované, ale nemenia sa na vymyslené MusicBrainz entity.\n\n")
            .append("Java 17+, Apache Lucene 9.12.0, BM25 k1=1.2, b=0.75; index má ").append(indexStats.get("documents")).append(" dokumentov, ").append(indexStats.get("wiki_documents"))
            .append(" dokumentov s wiki, ").append(indexStats.get("unique_wiki_ids")).append(" unikátnych wiki ID. PyLucene nie je potrebný: všeobecné pravidlá predmetu povoľujú priamy Java Lucene.\n\n").append(schema).append('\n')
            .append("Predvolený režim music používa váhy name=4, artist_credit=3, genres/wiki_title/wiki_genres=2, členovia=1, summary=0.35, categories=0.2. Sú to ručné heuristiky. Boolean AND/OR/NOT, Phrase, Fuzzy, exact Term a Numeric Range dopĺňa MoreLikeThis nad žánrovým profilom s term vectors. Podobnosť vylučuje seed, povoľuje iba artist a pri známom type zachová Group/Person. Spoločné znaky sú uložené a vysvetliteľné.\n\n")
            .append("Príklady CLI pre tento index:\n\n```powershell\n.\\run-lucene.ps1 search --index ").append(index).append(" --query 'Radiohead OK Computer'\n.\\run-lucene.ps1 search --index ").append(index)
            .append(" --field name --phrase --query 'OK Computer'\n.\\run-lucene.ps1 search --index ").append(index).append(" --syntax --query 'name:Computre~2'\n.\\run-lucene.ps1 search --index ").append(index)
            .append(" --year-from 1990 --year-to 1999 --query Radiohead\n.\\run-lucene.ps1 search --index ").append(index).append(" --similar artist --query Radiohead\n```\n\n");
        StringBuilder evaluation=new StringBuilder("## Vyhodnotenie: starý vs. nový index\n\n");
        evaluation.append("Rovnaké entity, otázky, AND politika a top 10: classic/smooth TF-IDF, BM25 bez wiki, BM25 s wiki a vážené music polia. Pôvodná albumová aplikácia je samostatný experiment, pretože zoskupuje edície a má skladby. Surové skóre sa naprieč modelmi neporovnáva.\n\n")
            .append(table(results.resolve("paired/summary.tsv"),List.of("engine","queries","mean_precision_at_10","mean_recall_at_10","mrr_at_10","mean_search_ms"))).append('\n')
            .append("P@10 má menovateľ 10; Recall@10 počet ručne označených cieľov; MRR je priemer recipročného poradia prvého cieľa. Search čas je medián 5 opakovaní po zahriatí, bez JVM a načítania indexu. Na malom indexe nemusí byť Lucene rýchlejší. 12 otázok/13 cieľov je malá neúplná referencia; wiki otázky sú prieskumné, nie nezávislý zlatý štandard.\n\n")
            .append("Konkrétne poradia a URL: `").append(results.resolve("paired/results.tsv")).append("`; pôvodná albumová aplikácia: original-application.tsv a original-application-comparison.tsv.\n\n")
            .append("### Podobní interpreti\n\n").append(table(results.resolve("similarity/comparison.tsv"),List.of("query_id","query","hits_at_10","precision_at_10","recall_at_10","reciprocal_rank")))
            .append("\nŠtyri seedy/deväť ručne označených cieľov sú ilustračnou žánrovou referenciou, nie testom hudobného vkusu. Neoznačené výsledky nemusia byť zlé. Group/Person filter môže vylúčiť aj ručný cieľ (David Bowie pre Radiohead); qrels sa podľa výsledkov nemenia. Spoločné znaky a celé poradie sú v similarity/results.tsv.\n\n")
            .append(Files.readString(results.resolve("external/comparison.md"))).append('\n');
        String ending="## Reprodukcia, testy a odovzdanie\n\n`run-full-project.ps1` vykoná download → full Spark → Lucene → párovú a podobnostnú evaluáciu → externé porovnanie → tieto reporty → ZIP. Súborový priebeh je v run-status.tsv. Index a dátové výstupy musia mať COMPLETE. Nedokončený beh sa nevydáva za úspešný. Reprodukčné príkazy sú v FULL-PROJECT.md.\n\nOverenia: test-project.ps1 (offline), test-spark.ps1 (XML, Column regexy, redirect, left join, nerelevantné stránky, chybný XML záznam). SHA-256 TSV chráni zhodu indexu a evaluácie.\n\nGitHub: https://github.com/lucyy03/VINF . Zdrojový ZIP vytvára package-project.ps1 bez veľkého korpusu, dumpu, cache a súkromných poznámok. Stav publikovania na GitHub/wiki treba overiť osobitne; lokálna existencia reportu nie je dôkaz publikovania.\n";
        String body=architecture.toString()+evaluation+ending;
        Files.writeString(report,"# Odovzdanie druhej časti projektu\n\nTermín: 9. 12. 2026. MusicBrainz + EN Wikipedia, Java Spark a Java Lucene.\n\n"+body);
        Path parent=report.toAbsolutePath().getParent();
        Files.writeString(parent.resolve("CONSULTATION-25-11.md"),"# Konzultácia 4: Java Lucene index\n\nTermín: 25. 11. 2026. Nasledujúce výsledky pochádzajú z dokončeného úplného snapshotu.\n\n"+body);
        Files.writeString(parent.resolve("CONSULTATION-09-12.md"),"# Konzultácia 5: Evaluácia\n\nTermín: 9. 12. 2026.\n\n"+evaluation+ending);
        System.out.println("Generated full-data submission reports: "+report);
    }
}
