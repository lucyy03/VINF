import java.nio.file.*;
import java.util.*;

 
public class LuceneReport {
    static List<Map<String,String>> read(Path path,String... columns) throws Exception {return MusicBrainzIndex.readTsv(path,columns);
    }
    static String number(String value) {return String.format(Locale.ROOT,"%.4f",Double.parseDouble(value));
    }
    static String rank(Map<String,String> row) {if(row==null)return "—";
    double rr=Double.parseDouble(row.get("reciprocal_rank"));
    return rr==0?"—":Long.toString(Math.round(1/rr));
    }
    public static void main(String[] args) throws Exception {
        var options=MusicBrainzLucene.options(args,0);
        Path root=Path.of(options.getOrDefault("--results","lucene-results"));
        Path report=Path.of(options.getOrDefault("--report","CONSULTATION-25-11.md"));
        var metrics=read(root.resolve("comparison.tsv"),"query_id","query","engine","reciprocal_rank");
        var summary=read(root.resolve("summary.tsv"),"engine","mean_precision_at_10","mean_recall_at_10","mrr_at_10","mean_search_ms");
        Map<String,String> stats=new HashMap<>();
        for(var r:read(root.resolve("index-statistics.tsv"),"metric","value"))stats.put(r.get("metric"),r.get("value"));
        Map<String,Map<String,String>> original=new HashMap<>();
        if(Files.exists(root.resolve("original-application-comparison.tsv")))for(var r:read(root.resolve("original-application-comparison.tsv"),"query_id","reciprocal_rank"))original.put(r.get("query_id"),r);
        StringBuilder out=new StringBuilder("## Namerané výsledky Java Lucene\n\n");
        out.append("Reálny index: **").append(stats.get("documents")).append(" entít**, **").append(stats.get("wiki_documents"))
            .append(" entít s wiki**, **").append(stats.get("unique_wiki_ids")).append(" unikátnych wiki ID**, Java Lucene ")
            .append(stats.get("lucene_version")).append(". Čas jadra výstavby: ").append(number(Double.toString(Double.parseDouble(stats.get("index_ms"))/1000)))
            .append(" s (bez úvodného načítania TSV). Meranie: ").append(java.time.LocalDate.now(java.time.ZoneId.of("Europe/Budapest"))).append(".\n\n")
            .append("| Rovnaké entity, variant | Priemerná P@10 | Recall@10 | MRR@10 | Priemerný medián search (ms) |\n|---|---:|---:|---:|---:|\n");
        for(var r:summary){out.append("| ").append(r.get("engine"));
        for(String key:List.of("mean_precision_at_10","mean_recall_at_10","mrr_at_10","mean_search_ms"))out.append(" | ").append(number(r.get(key)));
        out.append(" |\n");
        }
        out.append("\nPoradie prvého označeného relevantného výsledku (— = nie je v top 10). Pôvodná albumová aplikácia je samostatný experiment s inou jednotkou dokumentu.\n\n")
            .append("| Dopyt | TF-IDF classic | TF-IDF smooth | BM25 bez wiki | BM25 + wiki | BM25 vážené polia | Pôvodná albumová aplikácia |\n|---|---:|---:|---:|---:|---:|---:|\n");
        Map<String,Map<String,Map<String,String>>> grouped=new LinkedHashMap<>();
        for(var r:metrics)grouped.computeIfAbsent(r.get("query_id"),k->new HashMap<>()).put(r.get("engine"),r);
        for(var entry:grouped.entrySet()) {
            var rows=entry.getValue();
            out.append("| ").append(rows.get("classic").get("query").replace("|","\\|"));
            for(String engine:LuceneEvaluation.ENGINES)out.append(" | ").append(rank(rows.get(engine)));
            out.append(" | ").append(rank(original.get(entry.getKey()))).append(" |\n");
        }
        out.append("\n| Vzorka | Variant | Počet dopytov | MRR@10 |\n|---|---|---:|---:|\n");
        for(boolean wiki:List.of(false,true))for(String engine:LuceneEvaluation.ENGINES) {
            var selected=metrics.stream().filter(r->r.get("query_id").startsWith("wiki_")==wiki&&r.get("engine").equals(engine)).toList();
            if(!selected.isEmpty())out.append("| ").append(wiki?"Wiki kontext, prieskumná vzorka":"Pôvodné hudobné dopyty").append(" | ")
                .append(engine).append(" | ").append(selected.size()).append(" | ")
                .append(number(Double.toString(selected.stream().mapToDouble(r->Double.parseDouble(r.get("reciprocal_rank"))).average().orElseThrow()))).append(" |\n");
        }
        out.append("\nZoradené URL a skóre: [`results.tsv`](lucene-results/results.tsv). Metriky po dopytoch: [`comparison.tsv`](lucene-results/comparison.tsv). Pôvodná aplikácia: [`original-application.tsv`](lucene-results/original-application.tsv).\n");
        String start="<!-- LUCENE-MEASURED-START -->",end="<!-- LUCENE-MEASURED-END -->",text=Files.readString(report);
        int a=text.indexOf(start),b=text.indexOf(end);
        if(a<0||b<a||text.lastIndexOf(start)!=a||text.lastIndexOf(end)!=b)throw new IllegalArgumentException("Expected exactly one measured-results block");
        Files.writeString(report,text.substring(0,a+start.length())+"\n"+out+"\n"+text.substring(b));
        System.out.println("Updated "+report);
    }
}
