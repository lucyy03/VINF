import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.apache.lucene.search.Query;

 
public final class LuceneEvaluation {
    static final List<String> ENGINES=List.of("classic","smooth","bm25_base","bm25_wiki","bm25_music");
    record Metric(String id,String query,String engine,int hits,double precision,double recall,double rr,double ms) {
        List<?> cells() { return List.of(id,query,engine,hits,precision,recall,rr,ms);
        }
    }
    static final List<String> METRICS = List.of("query_id","query","engine","hits_at_10","precision_at_10","recall_at_10","reciprocal_rank","search_ms");
    static double median(double[] times) { Arrays.sort(times);
    return times[times.length/2];
    }
    static Metric measure(String id,String text,String engine,List<String> found,Set<String> gold,double ms) {
        int relevant=0, first=0;
        for(int i=0;i<found.size();i++) if(gold.contains(found.get(i))) {relevant++;
        if(first==0)first=i+1;
        }
        return new Metric(id,text,engine,found.size(),relevant/10.0,(double)relevant/gold.size(),first==0?0:1.0/first,ms);
    }
    public static void main(String[] args) throws Exception {
        var options=MusicBrainzLucene.options(args,0);
        Path source=Path.of(MusicBrainzLucene.required(options,"--spark"));
        Path indexPath=Path.of(MusicBrainzLucene.required(options,"--index"));
        Path out=Path.of(options.getOrDefault("--output","lucene-results"));
        Path inferred=options.containsKey("--inferred") ? Path.of(options.get("--inferred")) : null;
        var docs=MusicBrainzLuceneData.documents(source,inferred);
        var expected=new ArrayList<>(MusicBrainzLuceneData.fingerprint(source));
        if (MusicBrainzIndex.readTsv(indexPath.resolve("statistics.tsv"),"metric","value").stream().anyMatch(r->r.get("metric").equals("include_wiki") && r.get("value").equals("true"))) expected.addAll(MusicBrainzLuceneData.fingerprintWiki(source));
        if (inferred != null) expected.addAll(MusicBrainzLuceneData.fingerprintJoin(inferred));
        var recorded=MusicBrainzIndex.readTsv(indexPath.resolve("inputs.tsv"),"path","sha256").stream()
            .map(r->List.of(r.get("path"),r.get("sha256"))).toList();
        if(!expected.equals(recorded))throw new IOException("Lucene index was built from different Spark input");
        var queries=MusicBrainzIndex.readTsv(Path.of(options.getOrDefault("--queries","test-fixtures/lucene-queries.tsv")),"query_id","query");
        Map<String,Set<String>> qrels=new HashMap<>();
        for(var r:MusicBrainzIndex.readTsv(Path.of(options.getOrDefault("--qrels","test-fixtures/lucene-qrels.tsv")),"query_id","source_url"))
            qrels.computeIfAbsent(r.get("query_id"),k->new HashSet<>()).add(r.get("source_url"));
        Set<String> urls=new HashSet<>();
        for(var d:docs)urls.add(d.first("source_url"));
        try(var validation=new MusicBrainzLucene(indexPath)) {
            for(var gold:qrels.values()) for(String url:gold) if(!urls.contains(url)) {
                var query=new org.apache.lucene.search.TermQuery(new org.apache.lucene.index.Term("source_url",url));
                if(validation.searcher.count(query)==0)throw new IllegalArgumentException("Qrel not in index: "+url);
                urls.add(url);
            }
        }
        Set<String> queryIds=new HashSet<>();
        for(var q:queries)if(q.get("query_id").isBlank()||!queryIds.add(q.get("query_id"))||q.get("query").isBlank()
            ||!qrels.containsKey(q.get("query_id"))||!urls.containsAll(qrels.get(q.get("query_id"))))
            throw new IllegalArgumentException("Distinct nonempty queries and qrels present in corpus required");
        if(queries.isEmpty())throw new IllegalArgumentException("No queries");
        Files.createDirectories(out.toAbsolutePath().getParent());
        Files.createDirectory(out);
        MusicBrainzIndex old=new MusicBrainzIndex();
        List<List<?>> base=new ArrayList<>();
        for(var d:docs) {
            old.add(d.first("page_id"),d.first("source_url"),d.first("entity_type"),d.first("name"),d.first("artist_credit"),d.first("format"),d.aggregate(false));
            base.add(List.of(d.first("page_id"),d.first("source_url"),d.first("entity_type"),d.first("name"),d.first("artist_credit"),d.first("format"),d.aggregate(false)));
        }
        MusicBrainzLuceneData.tsv(out.resolve("baseline.tsv"),List.of("page_id","source_url","entity_type","name","artist_credit","format","text"),base);
        List<Metric> metrics=new ArrayList<>();
        List<List<?>> results=new ArrayList<>();
        List<List<?>> legacy=new ArrayList<>();
        try(var index=new MusicBrainzLucene(indexPath)) {
            for(var q:queries)for(String engine:ENGINES) {
                String id=q.get("query_id"),text=q.get("query");
                List<String> found;
                List<Double> scores;
                double[] times=new double[5];
                if(engine.startsWith("bm25")) {
                    Query parsed=index.parse(text,engine.equals("bm25_base")?"base_text":engine.equals("bm25_music")?"music":"all_text",false,false,false,null,null);
                    parsed=MusicBrainzLucene.scope(parsed,options.getOrDefault("--scope","all"));
                    index.search(parsed,10);
                    MusicBrainzLucene.Result measured=null;
                    for(int i=0;i<times.length;i++){measured=index.search(parsed,10);
                    times[i]=measured.searchMs();
                    }
                    found=measured.hits().stream().map(MusicBrainzLucene.Hit::url).toList();
                    scores=measured.hits().stream().map(h->(double)h.score()).toList();
                } else {
                    var method=MusicBrainzIndex.Method.valueOf(engine.toUpperCase(Locale.ROOT));
                    old.search(text,method,true,10,MusicBrainzIndex.Ranking.COSINE);
                    List<MusicBrainzIndex.Hit> hits=List.of();
                    for(int i=0;i<times.length;i++){long started=System.nanoTime();
                    hits=old.search(text,method,true,10,MusicBrainzIndex.Ranking.COSINE);
                    times[i]=(System.nanoTime()-started)/1e6;
                    }
                    found=hits.stream().map(h->h.document().url()).toList();
                    scores=hits.stream().map(MusicBrainzIndex.Hit::score).toList();
                }
                double ms=median(times);
                Set<String> gold=qrels.get(id);
                metrics.add(measure(id,text,engine,found,gold,ms));
                for(int i=0;i<found.size();i++) {
                    results.add(List.of(id,engine,i+1,scores.get(i),found.get(i),gold.contains(found.get(i))?1:0));
                    if(!engine.startsWith("bm25"))legacy.add(List.of(id,engine,i+1,scores.get(i),found.get(i),ms));
                }
                if(found.isEmpty()&&!engine.startsWith("bm25"))legacy.add(List.of(id,engine,0,0,"",ms));
            }
        }
        MusicBrainzLuceneData.tsv(out.resolve("comparison.tsv"),METRICS,metrics.stream().map(Metric::cells).toList());
        MusicBrainzLuceneData.tsv(out.resolve("results.tsv"),List.of("query_id","engine","rank","score","source_url","judged_relevant"),results);
        MusicBrainzLuceneData.tsv(out.resolve("legacy.tsv"),List.of("query_id","method","rank","score","source_url","search_ms"),legacy);
        List<List<?>> summaries=new ArrayList<>();
        for(String engine:ENGINES) {
            var rows=metrics.stream().filter(m->m.engine().equals(engine)).toList();
            summaries.add(List.of(engine,rows.size(),rows.stream().mapToDouble(Metric::precision).average().orElseThrow(),
                rows.stream().mapToDouble(Metric::recall).average().orElseThrow(),rows.stream().mapToDouble(Metric::rr).average().orElseThrow(),
                rows.stream().mapToDouble(Metric::ms).average().orElseThrow()));
        }
        MusicBrainzLuceneData.tsv(out.resolve("summary.tsv"),List.of("engine","queries","mean_precision_at_10","mean_recall_at_10","mrr_at_10","mean_search_ms"),summaries);
        if(options.containsKey("--legacy-index")) {
            Path path=Path.of(options.get("--legacy-index"));
            var album=MusicBrainzIndex.load(path);
            List<List<?>> original=new ArrayList<>(),originalMetrics=new ArrayList<>();
            for(var q:queries) {
                var hits=album.search(q.get("query"),MusicBrainzIndex.Method.CLASSIC,true,10,MusicBrainzIndex.Ranking.ALBUM_FIELDS);
                int rank=0;
                for(var hit:hits)original.add(List.of(q.get("query_id"),++rank,hit.score(),hit.document().url(),hit.document().name()));
                var m=measure(q.get("query_id"),q.get("query"),"original_album",hits.stream().map(h->h.document().url()).toList(),qrels.get(q.get("query_id")),0);
                originalMetrics.add(List.of(m.id(),m.query(),m.hits(),m.precision(),m.recall(),m.rr()));
            }
            MusicBrainzLuceneData.tsv(out.resolve("original-application.tsv"),List.of("query_id","rank","score","source_url","name"),original);
            MusicBrainzLuceneData.tsv(out.resolve("original-application-comparison.tsv"),List.of("query_id","query","hits_at_10","precision_at_10","recall_at_10","reciprocal_rank"),originalMetrics);
            MusicBrainzLuceneData.tsv(out.resolve("original-application-source.tsv"),List.of("key","value"),List.of(List.of("index",path),List.of("ranking","album_fields"),List.of("method","classic")));
        }
        Files.copy(indexPath.resolve("inputs.tsv"),out.resolve("index-inputs.tsv"));
        Files.copy(indexPath.resolve("statistics.tsv"),out.resolve("index-statistics.tsv"));
        Files.writeString(out.resolve("COMPLETE"),"Successful Java-only Lucene evaluation\n");
        System.out.print(Files.readString(out.resolve("summary.tsv")));
    }
}
