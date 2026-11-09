import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.apache.lucene.analysis.*;
import org.apache.lucene.analysis.core.KeywordAnalyzer;
import org.apache.lucene.analysis.miscellaneous.PerFieldAnalyzerWrapper;
import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.document.*;
import org.apache.lucene.index.*;
import org.apache.lucene.queryparser.classic.QueryParser;
import org.apache.lucene.search.*;
import org.apache.lucene.search.similarities.BM25Similarity;
import org.apache.lucene.store.*;
import org.apache.lucene.util.Version;

/** Direct Java Lucene backend. No Python, subprocess or Docker required. */
public final class MusicBrainzLucene implements AutoCloseable {
    final Directory directory;
    final DirectoryReader reader;
    final IndexSearcher searcher;
    final Analyzer analyzer;
    record Hit(int rank, float score, String url, String name, String artist, String type, String wikiIds) {}
    record Result(List<Hit> hits, double searchMs, String parsed) {}
    public MusicBrainzLucene(Path path) throws IOException {
        if (!Files.isRegularFile(path.resolve("COMPLETE"))) throw new IOException("Lucene index is not COMPLETE");
        directory = FSDirectory.open(path);
        try { reader = DirectoryReader.open(directory); } catch (IOException | RuntimeException e) { directory.close(); throw e; }
        searcher = new IndexSearcher(reader); searcher.setSimilarity(new BM25Similarity(1.2f, .75f));
        Map<String,Analyzer> exact = new HashMap<>();
        for (String key : MusicBrainzLuceneData.EXACT) exact.put(key, new KeywordAnalyzer());
        analyzer = new PerFieldAnalyzerWrapper(new StandardAnalyzer(), exact);
    }
    static void build(Path source, Path target) throws IOException {
        var before = MusicBrainzLuceneData.fingerprint(source);
        var docs = MusicBrainzLuceneData.documents(source);
        Files.createDirectories(target.toAbsolutePath().getParent());
        Files.createDirectory(target);
        Files.writeString(target.resolve("BUILDING"), "Unpublished until COMPLETE\n");
        long start = System.nanoTime();
        try (Analyzer analyzer = new StandardAnalyzer(); Directory directory = FSDirectory.open(target)) {
            var config = new IndexWriterConfig(analyzer).setOpenMode(IndexWriterConfig.OpenMode.CREATE)
                .setSimilarity(new BM25Similarity(1.2f, .75f)).setCommitOnClose(false);
            try (IndexWriter writer = new IndexWriter(directory, config)) {
                for (var entity : docs) {
                    Document doc = new Document();
                    for (String key : MusicBrainzLuceneData.EXACT) for (String value : entity.values(key))
                        doc.add(new StringField(key, value, Field.Store.YES));
                    for (String key : MusicBrainzLuceneData.TEXT) if (!entity.values(key).isEmpty())
                        doc.add(new TextField(key, String.join(" ; ", entity.values(key)), Field.Store.YES));
                    for (String value : entity.values("year")) {
                        int year = Integer.parseInt(value); doc.add(new IntPoint("year", year)); doc.add(new StoredField("year", year));
                    }
                    String base = entity.aggregate(false);
                    doc.add(new TextField("base_text", base, Field.Store.NO));
                    doc.add(new TextField("all_text", base + " " + entity.aggregate(true), Field.Store.NO));
                    MusicBrainzLuceneDiscovery.add(doc,entity);
                    writer.addDocument(doc);
                }
                if (!before.equals(MusicBrainzLuceneData.fingerprint(source))) throw new IOException("Spark inputs changed during indexing");
                writer.commit();
            }
        }
        MusicBrainzLuceneData.tsv(target.resolve("inputs.tsv"), List.of("path","sha256"), before);
        Set<String> wikiIds = new HashSet<>(); for (var e : docs) wikiIds.addAll(e.values("wiki_id"));
        MusicBrainzLuceneData.tsv(target.resolve("statistics.tsv"), List.of("metric","value"), List.of(
            List.of("documents",docs.size()), List.of("lucene_version",Version.LATEST.toString()), List.of("backend","java-lucene"),
            List.of("schema_version","2"),List.of("artist_similarity","MoreLikeThis genre features; BM25; artist-only; seed excluded"),
            List.of("wiki_documents", docs.stream().filter(e -> !e.values("wiki_id").isEmpty()).count()),
            List.of("unique_wiki_ids",wikiIds.size()), List.of("index_ms",(System.nanoTime()-start)/1e6),
            List.of("spark_source",source), List.of("analyzer","StandardAnalyzer"), List.of("similarity","BM25 k1=1.2 b=0.75")));
        Files.writeString(target.resolve("COMPLETE"), "Java Lucene index successfully committed\n");
        System.out.println("Indexed " + docs.size() + " entities into " + target);
    }
    Query parse(String text, String field, boolean any, boolean syntax, boolean phrase, Integer lower, Integer upper) throws Exception {
        if (text.isBlank() || (syntax && phrase)) throw new IllegalArgumentException("Nonempty query; syntax and phrase are mutually exclusive");
        if (!MusicBrainzLuceneData.TEXT.contains(field) && !MusicBrainzLuceneData.EXACT.contains(field)
                && !List.of("base_text","all_text","music").contains(field)) throw new IllegalArgumentException("Unknown field: " + field);
        if (syntax && java.util.regex.Pattern.compile("\\byear\\s*:").matcher(text).find())
            throw new IllegalArgumentException("Use --year-from/--year-to for numeric ranges");
        QueryParser parser = field.equals("music")?MusicBrainzLuceneDiscovery.musicParser(analyzer):new QueryParser(field, analyzer);
        parser.setDefaultOperator(any ? QueryParser.Operator.OR : QueryParser.Operator.AND);
        String escaped = QueryParser.escape(text);
        Query query = parser.parse(syntax ? text : phrase ? "\"" + escaped + "\"" : escaped);
        if (lower != null || upper != null) {
            int lo = lower == null ? 0 : lower, hi = upper == null ? 9999 : upper;
            if (lo < 0 || lo > hi || hi > 9999) throw new IllegalArgumentException("Require 0 <= year-from <= year-to <= 9999");
            query = new BooleanQuery.Builder().add(query, BooleanClause.Occur.MUST)
                .add(IntPoint.newRangeQuery("year",lo,hi), BooleanClause.Occur.FILTER).build();
        }
        return query;
    }
    Result search(Query query, int top) throws IOException {
        if (top < 1) throw new IllegalArgumentException("top must be positive");
        long start = System.nanoTime(); TopDocs found = searcher.search(query, top);
        double ms = (System.nanoTime() - start)/1e6;
        List<Hit> hits = new ArrayList<>(); var stored = searcher.storedFields();
        for (var hit : found.scoreDocs) {
            Document d = stored.document(hit.doc);
            hits.add(new Hit(hits.size()+1,hit.score,d.get("source_url"),value(d,"name"),value(d,"artist_credit"),
                value(d,"entity_type"),String.join(";",d.getValues("wiki_id"))));
        }
        return new Result(hits,ms,query.toString());
    }
    static String value(Document doc, String key) { return Objects.toString(doc.get(key), ""); }
    @Override public void close() throws IOException { try { reader.close(); } finally { try { directory.close(); } finally { analyzer.close(); } } }
    static Map<String,String> options(String[] args, int offset) {
        Map<String,String> result = new LinkedHashMap<>();
        Set<String> flags = Set.of("--syntax","--phrase");
        for (int i = offset; i < args.length; i++) {
            String key = args[i];
            if (flags.contains(key)) { result.put(key,"true"); continue; }
            if (key.equals("--query")) { result.put(key,String.join(" ",Arrays.copyOfRange(args,i+1,args.length))); break; }
            if (!Set.of("--spark","--index","--top","--match","--field","--year-from","--year-to","--save",
                "--queries","--qrels","--output","--legacy-index","--report","--results","--similar","--type").contains(key) || ++i >= args.length)
                throw new IllegalArgumentException("Unknown option or missing value: " + key);
            if (result.put(key,args[i]) != null) throw new IllegalArgumentException("Duplicate option: " + key);
        }
        return result;
    }
    static String required(Map<String,String> options, String key) {
        if (!options.containsKey(key) || options.get(key).isBlank()) throw new IllegalArgumentException("Required " + key);
        return options.get(key);
    }
    public static void main(String[] args) throws Exception {
        if (args.length == 0) throw new IllegalArgumentException("build --spark DIR --index NEW_DIR | search --index DIR [options] --query text");
        var opts = options(args,1); Path path = Path.of(required(opts,"--index"));
        if (args[0].equals("build")) {
            if (!Set.of("--spark","--index").containsAll(opts.keySet())) throw new IllegalArgumentException("Build accepts only --spark and --index");
            build(Path.of(required(opts,"--spark")), path); return;
        }
        if (!args[0].equals("search")) throw new IllegalArgumentException("Unknown command: " + args[0]);
        if (!Set.of("--index","--query","--top","--match","--field","--syntax","--phrase","--year-from","--year-to","--save","--similar","--type").containsAll(opts.keySet()))
            throw new IllegalArgumentException("Unsupported search option");
        String match = opts.getOrDefault("--match","all");
        if (!Set.of("all","any").contains(match)) throw new IllegalArgumentException("match must be all or any");
        try (var index = new MusicBrainzLucene(path)) {
            boolean similar=opts.containsKey("--similar");
            if(similar&&(!opts.get("--similar").equals("artist")||opts.keySet().stream().anyMatch(k->Set.of("--field","--syntax","--phrase","--match","--year-from","--year-to","--type").contains(k))))
                throw new IllegalArgumentException("Use --similar artist with --query exact artist name/URL, --top and optional --save");
            Query query = similar?null:index.parse(required(opts,"--query"),opts.getOrDefault("--field","music"),match.equals("any"),
                opts.containsKey("--syntax"),opts.containsKey("--phrase"),
                opts.containsKey("--year-from") ? Integer.valueOf(opts.get("--year-from")) : null,
                opts.containsKey("--year-to") ? Integer.valueOf(opts.get("--year-to")) : null);
            if(opts.containsKey("--type")) {
                if(!Set.of("artist","release","release-group").contains(opts.get("--type")))throw new IllegalArgumentException("Unknown entity type");
                query=new BooleanQuery.Builder().add(query,BooleanClause.Occur.MUST)
                    .add(new TermQuery(new Term("entity_type",opts.get("--type"))),BooleanClause.Occur.FILTER).build();
            }
            int top=Integer.parseInt(opts.getOrDefault("--top","10"));
            Result result = similar?MusicBrainzLuceneDiscovery.similar(index,required(opts,"--query"),top):index.search(query,top);
            List<List<?>> rows = new ArrayList<>();
            for (var h : result.hits()) rows.add(List.of(h.rank(),h.score(),h.url(),h.name(),h.artist(),h.type(),h.wikiIds(),
                similar?MusicBrainzLuceneDiscovery.shared(index,opts.get("--query"),h.url()):""));
            List<String> header = List.of("rank","score","source_url","name","artist_credit","entity_type","wiki_id","similarity_features");
            if (opts.containsKey("--save")) {
                Path save = Path.of(opts.get("--save")).toAbsolutePath().normalize();
                if (save.startsWith(path.toAbsolutePath().normalize())) throw new IOException("Save results outside the index");
                MusicBrainzLuceneData.tsv(save,header,rows);
            }
            System.out.println(String.join("\t",header));
            for (var row : rows) System.out.println(String.join("\t",row.stream().map(MusicBrainzLuceneData::cell).toList()));
            System.err.printf(Locale.ROOT,"query=%s; search_ms=%.3f%n",result.parsed(),result.searchMs());
        }
    }
}
