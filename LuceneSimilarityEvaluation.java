import java.nio.file.*;
import java.util.*;

/** Small, explicitly curated genre-similarity target set, not a taste benchmark. */
public class LuceneSimilarityEvaluation {
    public static void main(String[] args)throws Exception {
        var opts=MusicBrainzLucene.options(args,0);Path indexPath=Path.of(MusicBrainzLucene.required(opts,"--index"));
        Path out=Path.of(opts.getOrDefault("--output","lucene-similarity-results"));
        Files.createDirectories(out.toAbsolutePath().getParent());Files.createDirectory(out);
        var queries=MusicBrainzIndex.readTsv(Path.of(opts.getOrDefault("--queries","test-fixtures/lucene-similarity-queries.tsv")),"query_id","query");
        Map<String,Set<String>> gold=new HashMap<>();
        for(var row:MusicBrainzIndex.readTsv(Path.of(opts.getOrDefault("--qrels","test-fixtures/lucene-similarity-qrels.tsv")),"query_id","source_url"))gold.computeIfAbsent(row.get("query_id"),k->new HashSet<>()).add(row.get("source_url"));
        List<List<?>> results=new ArrayList<>(),metrics=new ArrayList<>();Set<String> ids=new HashSet<>();
        try(var index=new MusicBrainzLucene(indexPath)) {
            for(var request:queries) {
                String id=request.get("query_id"),query=request.get("query");
                if(!ids.add(id)||!gold.containsKey(id))throw new IllegalArgumentException("Unique query and positive qrels required");
                for(String url:gold.get(id))MusicBrainzLuceneDiscovery.seed(index,url);
                var found=MusicBrainzLuceneDiscovery.similar(index,query,10);
                String source=index.searcher.storedFields().document(MusicBrainzLuceneDiscovery.seed(index,query)).get("source_url");
                for(var hit:found.hits()) {
                    if(hit.url().equals(source)||!hit.type().equals("artist"))throw new AssertionError("Seed/other entity leaked into recommendations");
                    results.add(List.of(id,query,hit.rank(),hit.score(),hit.url(),hit.name(),MusicBrainzLuceneDiscovery.shared(index,query,hit.url()),gold.get(id).contains(hit.url())?1:0));
                }
                var m=LuceneEvaluation.measure(id,query,"more_like_this",found.hits().stream().map(MusicBrainzLucene.Hit::url).toList(),gold.get(id),found.searchMs());
                metrics.add(m.cells());
            }
        }
        MusicBrainzLuceneData.tsv(out.resolve("results.tsv"),List.of("query_id","seed","rank","score","source_url","name","shared_features","judged_relevant"),results);
        MusicBrainzLuceneData.tsv(out.resolve("comparison.tsv"),LuceneEvaluation.METRICS,metrics);
        Files.copy(indexPath.resolve("inputs.tsv"),out.resolve("index-inputs.tsv"));
        Files.copy(indexPath.resolve("statistics.tsv"),out.resolve("index-statistics.tsv"));
        Files.writeString(out.resolve("COMPLETE"),"Successful genre-similarity evaluation; see fixture qrels and limitations\n");
        System.out.print(Files.readString(out.resolve("comparison.tsv")));
    }
}
