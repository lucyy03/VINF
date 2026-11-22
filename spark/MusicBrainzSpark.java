import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.apache.hadoop.conf.Configuration;
import org.apache.hadoop.fs.*;
import org.apache.hadoop.io.*;
import org.apache.spark.SparkConf;
import org.apache.spark.api.java.*;
import org.apache.spark.storage.StorageLevel;
import org.apache.spark.util.SerializableConfiguration;
import org.apache.spark.sql.SparkSession;
import scala.Tuple2;

/** Regex-only dump envelope + Spark Column regex extraction and distributed RDD joins. */
public class MusicBrainzSpark {
    static final String ENTITY_HEADER="page_id\tsource_url\tentity_type\tmbid\tname\tartist_credit\tartist_mbids\tmusicbrainz_type\tbarcode\tformat\tlength\tstatus\tlanguage\tscript\tarea\tartist_begin_date\tgenres";
    static final String WIKI_HEADER="wiki_id\twiki_title\tredirect\twiki_genres\twiki_origin\twiki_years_active\twiki_labels\twiki_artists\twiki_released\twiki_categories\twiki_summary\twiki_current_members\twiki_past_members\twiki_instruments\twiki_website";
    record Bundle(String id,String url,String entity,List<String> links,List<String> events,String error) implements Serializable {}
    static Bundle extract(String line,String root,Configuration conf) throws IOException {
        String[] r=line.split("\t",-1);
        if(r.length!=6) throw new IOException("Malformed pages.tsv row");
        String id=r[0],url=r[1];
        if(!r[3].matches("2[0-9]{2}") || !r[4].toLowerCase(Locale.ROOT).matches(".*(?:text/html|application/xhtml\\+xml).*"))
            return new Bundle(id,url,"",List.of(),List.of(),"Invalid HTTP metadata");
        if(!r[5].matches("html/[A-Za-z0-9_.-]+\\.html")) throw new IOException("Unsafe HTML path");
        Path file=new Path(new Path(root),r[5]);
        if(file.getFileSystem(conf).getFileStatus(file).getLen()>32L*1024*1024) throw new IOException("HTML exceeds 32 MiB");
        String html;
        try(var in=file.getFileSystem(conf).open(file)) {html=new String(in.readAllBytes(),StandardCharsets.UTF_8);}
        try {
            // Additional catalogue pages are not new entities.
            if(MusicBrainzUrls.page(url)>1) return new Bundle(id,url,"",List.of(),List.of(),"PAGINATION");
            var e=MusicBrainzRegexExtractor.extract(url,html);
            List<String> links=e.links().stream().filter(l->l.relation().equals("wikipedia_reference"))
                .map(MusicBrainzRegexExtractor.Link::url).toList();
            List<String> events=e.events().stream().map(v->WikiRegex.row(id,url,v.country(),v.date())).toList();
            return new Bundle(id,url,WikiRegex.row(id)+"\t"+WikiRegex.row(e.fields().values().toArray(String[]::new)),links,events,"");
        } catch(IOException|IllegalArgumentException e) {return new Bundle(id,url,"",List.of(),List.of(),e.getMessage());}
    }
    static void save(JavaRDD<String> rows,String output,String table) {rows.saveAsTextFile(new Path(output,table).toString());}
    static void write(Configuration c,String output,String name,String value) throws IOException {
        Path p=new Path(output,name);try(var stream=p.getFileSystem(c).create(p,false)) {stream.write(value.getBytes(StandardCharsets.UTF_8));}
    }
    public static void main(String[] args) throws Exception {
        if(args.length<3||args.length>6) throw new IllegalArgumentException("Usage: MusicBrainzSpark <crawl-uri> <wiki-shards-glob> <new-output-uri> [partitions] [columns|java] [full-download-manifest-uri]");
        String root=args[0],wikiInput=args[1],out=args[2];
        int parts=args.length>=4&&!args[3].equals("default")?Integer.parseInt(args[3]):MusicBrainzSparkSettings.PARTITIONS;
        String reader=args.length>=5?args[4]:MusicBrainzSparkSettings.WIKI_READER;
        if(!List.of("columns","java").contains(reader))throw new IllegalArgumentException("wiki reader must be columns or java");
        if(parts<1)throw new IllegalArgumentException("partitions must be positive");
        SparkConf conf=MusicBrainzSparkSettings.configuration();
        try(JavaSparkContext sc=new JavaSparkContext(conf)) {
            sc.setLogLevel("WARN");
            Configuration hc=sc.hadoopConfiguration(); Path output=new Path(out);
            if(output.getFileSystem(hc).exists(output))throw new IOException("Output must be a new directory: "+out);
            if(!output.getFileSystem(hc).mkdirs(output))throw new IOException("Cannot create output");
            // Exclusive marker reserves the directory, so reruns cannot mix results.
            write(hc,out,"BUILDING","Inputs must remain immutable during the run.\n");
            long started=System.currentTimeMillis();
            var wikiStatuses=new Path(wikiInput).getFileSystem(hc).globStatus(new Path(wikiInput));
            if(wikiStatuses==null || wikiStatuses.length==0)throw new IOException("No dump shards found");
            long wikiBytes=0;StringBuilder inputs=new StringBuilder("path\tbytes\tmodified_epoch_ms\n");
            for(var status:wikiStatuses) {
                if(!status.isFile())throw new IOException("Wiki input must be a file or shard file glob");
                wikiBytes+=status.getLen();
                inputs.append(WikiRegex.row(status.getPath().toString(),Long.toString(status.getLen()),Long.toString(status.getModificationTime()))).append('\n');
            }
            write(hc,out,"wiki_inputs.tsv",inputs.toString());
            boolean full=args.length==6;
            String fullSnapshot="partial-or-fixture";
            if(full) {
                Path manifestPath=new Path(args[5]);String manifest;
                try(var input=manifestPath.getFileSystem(hc).open(manifestPath)){manifest=new String(input.readAllBytes(),StandardCharsets.UTF_8);}
                Path marker=new Path(manifestPath.getParent(),"FULL-DUMP-COMPLETE");
                if(!marker.getFileSystem(hc).exists(marker))throw new IOException("Full download is not COMPLETE");
                String certificate;
                try(var input=marker.getFileSystem(hc).open(marker)){certificate=new String(input.readAllBytes(),StandardCharsets.UTF_8);}
                Map<String,Long> actual=new TreeMap<>();
                for(var status:wikiStatuses)actual.put(status.getPath().getName(),status.getLen());
                fullSnapshot=FullDumpManifest.verify(manifest,certificate,actual);
                write(hc,out,"full-download-manifest.tsv",manifest);
                write(hc,out,"full-snapshot.tsv",certificate);
            }
            var serialConf=new SerializableConfiguration(hc);
            JavaRDD<String> metadata=sc.textFile(new Path(root,"pages.tsv").toString(),parts);
            if(!metadata.first().equals("id\turl\tdepth\tstatus\tcontent_type\thtml_file"))throw new IOException("Unexpected pages.tsv header");
            JavaRDD<Bundle> bundles=metadata.filter(l->!l.startsWith("id\turl\t")).repartition(parts)
                .map(l->extract(l,root,serialConf.value())).persist(StorageLevel.MEMORY_AND_DISK());
            save(bundles.map(b->WikiRegex.row(b.id(),b.url(),b.error().isEmpty()?"OK":b.error().equals("PAGINATION")?"PAGINATION":"ERROR",b.error())),out,"extraction_audit");
            long errors=bundles.filter(b->!b.error().isEmpty()&&!b.error().equals("PAGINATION")).count();
            if(errors>0)throw new IOException("HTML extraction errors: "+errors+"; inspect extraction_audit");
            JavaRDD<Bundle> entities=bundles.filter(b->!b.entity().isEmpty());
            long entityCount=entities.count();
            if(entities.map(Bundle::url).distinct(parts).count()!=entityCount)throw new IOException("Duplicate MusicBrainz source URLs");
            save(entities.map(Bundle::entity),out,"entities");
            save(entities.flatMap(b->b.events().iterator()),out,"release_events");
            // The dump reader streams page records inside executors; nothing loads the dump on the driver.
            JavaRDD<WikiRegex.Page> pages;
            if(reader.equals("columns")) {
                SparkSession session=SparkSession.builder().sparkContext(sc.sc()).getOrCreate();
                var requested=entities.flatMap(b->b.links().stream().map(WikiRegex::urlKey).filter(k->!k.isEmpty()).iterator()).distinct(parts).collect();
                pages=WikiDumpReader.read(session,wikiInput,requested);
            } else {
                pages=sc.newAPIHadoopFile(wikiInput,WikiPageInputFormat.class,LongWritable.class,Text.class,hc)
                    .map(t->WikiRegex.extract(t._2.toString())).filter(Objects::nonNull);
            }
            pages=pages.persist(StorageLevel.DISK_ONLY());
            int wikiPartitions=pages.getNumPartitions();
            long wikiCount=pages.count();
            // Page IDs are unique in a consistent dump; a repeated ID means overlapping shards and is fatal.
            if(pages.map(WikiRegex.Page::id).distinct(parts).count()!=wikiCount)
                throw new IOException("Overlapping wiki shards / duplicate wiki page IDs");
            // Dumps are written over many hours, so pages renamed meanwhile can appear twice under one title.
            // Real full dump: ~47k such titles. Not fatal: audited, then the newest page ID wins (deterministic).
            JavaPairRDD<String,Long> titleCounts=pages.mapToPair(p->new Tuple2<>(p.title(),1L)).reduceByKey(Long::sum,parts)
                .filter(t->t._2>1).persist(StorageLevel.MEMORY_AND_DISK());
            long duplicateTitles=titleCounts.count();
            if(duplicateTitles>500_000)throw new IOException("Too many duplicate wiki titles: "+duplicateTitles);
            var duplicateSet=sc.broadcast(new HashSet<>(titleCounts.keys().collect()));
            save(pages.filter(p->duplicateSet.value().contains(p.title())).map(p->WikiRegex.row(p.title(),p.id(),p.redirect().isEmpty()?"article":"redirect",p.redirect())),out,"duplicate_wiki_titles");
            // Hash-partition once and keep on disk: every redirect hop then shuffles only the tiny pending set.
            var partitioner=new org.apache.spark.HashPartitioner(parts);
            JavaPairRDD<String,WikiRegex.Page> articles=pages.filter(p->p.redirect().isEmpty())
                .mapToPair(p->new Tuple2<>(p.title(),p)).reduceByKey(partitioner,(a,b)->Long.parseLong(a.id())>=Long.parseLong(b.id())?a:b).persist(StorageLevel.DISK_ONLY());
            JavaPairRDD<String,String> redirects=pages.filter(p->!p.redirect().isEmpty())
                .mapToPair(p->new Tuple2<>(p.title(),p)).reduceByKey(partitioner,(a,b)->Long.parseLong(a.id())>=Long.parseLong(b.id())?a:b)
                .mapValues(WikiRegex.Page::redirect).persist(StorageLevel.DISK_ONLY());
            // Resolve direct links and at most eight redirect edges; unresolved/cyclic targets stay auditable.
            JavaPairRDD<String,String> pending=entities.flatMapToPair(b->b.links().stream()
                .filter(u->!WikiRegex.urlKey(u).isEmpty())
                .map(u->new Tuple2<>(WikiRegex.urlKey(u),WikiRegex.row(b.url(),u,WikiRegex.urlKey(u))))
                .iterator()).distinct(parts).persist(StorageLevel.MEMORY_AND_DISK());
            long candidateCount=pending.count();
            save(entities.flatMap(b->b.links().stream().filter(u->WikiRegex.urlKey(u).isEmpty())
                .map(u->WikiRegex.row(b.url(),u,"UNSUPPORTED_LANGUAGE_OR_URL")).iterator()),out,"excluded_links");
            JavaRDD<String> matches=sc.emptyRDD();
            JavaRDD<String> unresolved=sc.emptyRDD();
            List<JavaPairRDD<String,String>> generations=new ArrayList<>(); generations.add(pending);
            for(int hop=0;hop<=8;hop++) {
                var attempt=pending.leftOuterJoin(articles,partitioner).persist(StorageLevel.MEMORY_AND_DISK());
                JavaRDD<String> hit=attempt.filter(t->t._2._2.isPresent()).map(t->{
                    String[] source=t._2._1.split("\t",-1); WikiRegex.Page p=t._2._2.get();
                    return WikiRegex.row(source[0],source[1],source[2])+"\t"+p.tsv();
                });
                matches=matches.union(hit);
                var missing=attempt.filter(t->!t._2._2.isPresent()).mapToPair(t->new Tuple2<>(t._1,t._2._1));
                if(hop==8) {
                    unresolved=unresolved.union(missing.map(t->t._2+"\t"+WikiRegex.row(t._1,"REDIRECT_LIMIT_OR_CYCLE")));
                    break;
                }
                var routed=missing.leftOuterJoin(redirects,partitioner).persist(StorageLevel.MEMORY_AND_DISK());
                unresolved=unresolved.union(routed.filter(t->!t._2._2.isPresent())
                    .map(t->t._2._1+"\t"+WikiRegex.row(t._1,"TITLE_NOT_IN_DUMP")));
                pending=routed.filter(t->t._2._2.isPresent())
                    .mapToPair(t->new Tuple2<>(t._2._2.get(),t._2._1)).persist(StorageLevel.MEMORY_AND_DISK());
                generations.add(pending);
                if(pending.isEmpty()) break;
            }
            JavaRDD<String> joined=matches.distinct(parts).persist(StorageLevel.DISK_ONLY());
            save(joined,out,"joined_evidence");
            // Count canonical page IDs, not aliases, links, releases or rows.
            long uniqueWiki=joined.map(l->l.split("\t",-1)[3]).distinct(parts).count();
            long matchedEntities=joined.map(l->l.split("\t",-1)[0]).distinct(parts).count();
            var pairRows=joined.map(l->{String[] r=l.split("\t",-1);return r[0]+"\t"+r[3];}).distinct(parts);
            long pairs=pairRows.count();save(pairRows,out,"joined_pairs");
            // Read the dump to select music pages; persist neither arbitrary articles nor unrelated redirects.
            // Matched ids are a small set: broadcast instead of shuffling every Wikipedia page by id.
            var matchedWikiIds=sc.broadcast(new HashSet<>(joined.map(l->l.split("\t",-1)[3]).distinct(parts).collect()));
            JavaRDD<WikiRegex.Page> relevant=pages.filter(WikiRegex::musical)
                .union(pages.filter(p->matchedWikiIds.value().contains(p.id())))
                .distinct(parts).persist(StorageLevel.DISK_ONLY());
            long relevantCount=relevant.count();
            save(relevant.map(WikiRegex.Page::tsv),out,"wiki_pages");
            // Map(term -> 1), shuffle and reduceByKey(sum): concrete MapReduce aggregate.
            save(relevant.flatMapToPair(p->Arrays.stream(p.genres().split("[;,]"))
                .map(String::strip).filter(s->!s.isBlank()).distinct().map(g->new Tuple2<>(g.toLowerCase(Locale.ROOT),1L)).iterator())
                .reduceByKey(Long::sum,parts).map(t->WikiRegex.row(t._1,Long.toString(t._2))),out,"wiki_genre_counts");
            save(unresolved,out,"unresolved_links");
            JavaPairRDD<String,String> enrichment=joined.mapToPair(l->{int tab=l.indexOf('\t');return new Tuple2<>(l.substring(0,tab),l.substring(tab+1));});
            // Left join keeps entities with no wiki link/match, including releases and catalogue coverage.
            save(entities.mapToPair(b->new Tuple2<>(b.url(),b.entity())).leftOuterJoin(enrichment,parts)
                .map(t->t._2._1+"\t"+t._2._2.orElse("\t".repeat(16))),out,"enriched_entities");
            String stats="metric\tvalue\n"+"musicbrainz_entities\t"+entityCount+"\nwiki_main_namespace_pages\t"+wikiCount+"\nwiki_duplicate_title_keys\t"+duplicateTitles
                +"\nwiki_input_bytes_compressed_or_plain\t"+wikiBytes
                +"\nwiki_input_partitions\t"+wikiPartitions+"\nshuffle_partitions\t"+parts
                +"\nwiki_reader\t"+reader+"\nrelevant_wiki_pages\t"+relevantCount
                +"\nwiki_coverage\t"+(full?"full-snapshot":"partial-or-fixture")+"\nwiki_extractor\t"+(reader.equals("columns")?"Spark Column regexp_extract/regexp_replace/regexp_extract_all/rlike over regex-split page records (no XML parser)":"legacy Java regex")
                +"\nwiki_snapshot\t"+fullSnapshot+"\nwiki_input_files\t"+wikiStatuses.length
                +"\nexcluded_wiki_pages\t"+(wikiCount-relevantCount)
                +"\nenglish_link_candidates\t"+candidateCount+"\nmatched_musicbrainz_entities\t"+matchedEntities
                +"\nunique_joined_wiki_pages\t"+uniqueWiki+"\nunique_entity_wiki_pairs\t"+pairs
                +"\njoined_evidence_rows\t"+joined.count()+"\nunresolved_english_links\t"+unresolved.count()
                +"\nmaster\t"+sc.master()+"\nspark_version\t"+sc.version()
                +"\nelapsed_ms\t"+(System.currentTimeMillis()-started)+"\n";
            write(hc,out,"statistics.tsv",stats);
            StringBuilder settings=new StringBuilder("key\tvalue\n");
            for(var setting:sc.getConf().getAll())settings.append(WikiRegex.row(setting._1,setting._2)).append('\n');
            write(hc,out,"spark-config.tsv",settings.toString());
            write(hc,out,"schemas.tsv","table\tcolumns\nentities\t"+ENTITY_HEADER.replace('\t','|')
                +"\nwiki_pages\t"+WIKI_HEADER.replace('\t','|')
                +"\njoined_evidence\tsource_url|evidence_url|requested_title|"+WIKI_HEADER.replace('\t','|')
                +"\nenriched_entities\t"+ENTITY_HEADER.replace('\t','|')+"|evidence_url|requested_title|"+WIKI_HEADER.replace('\t','|')
                +"\njoined_pairs\tsource_url|wiki_id\nrelease_events\tpage_id|source_url|country|date"
                +"\nextraction_audit\tpage_id|source_url|result|detail\nexcluded_links\tsource_url|evidence_url|reason"
                +"\nunresolved_links\tsource_url|evidence_url|requested_title|last_title|reason\nwiki_genre_counts\tgenre|relevant_article_count\n");
            write(hc,out,"provenance.tsv","key\tvalue\ncrawl_uri\t"+root+"\nwiki_input\t"+wikiInput
                +"\nstarted_from\tMusicBrainzSpark\njoin_policy\texact EN URL title, <=8 redirect edges; candidate identity requires review\n");
            write(hc,out,"COMPLETE","Successful pipeline. See statistics.tsv; BUILDING is the original reservation marker.\n");
            System.out.println(stats);
        }
    }
}
