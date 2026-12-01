import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.*;
import org.apache.hadoop.fs.Path;
import org.apache.spark.api.java.*;
import scala.Tuple2;

 
public class WikiNameJoin {
    static String norm(String s) {
        s=Normalizer.normalize(s,Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        return s.replaceAll("[\\s\\p{Z}]+"," ").strip();
    }
    static String base(String title) { return norm(title.replaceFirst("\\s+\\([^()]+\\)$", ""));
    }
    static boolean artistArticle(String[] w) {
        String c=norm(w[9]);
        return c.matches(".*\\b(musicians|singers|rappers|bands|musical groups|rock groups|composers|record producers)\\b.*");
    }
    static boolean releaseArticle(String[] w) {
        String c=norm(w[9]);
        return c.matches(".*\\b(albums|songs|singles|eps)\\b.*");
    }
    static String birthYear(String summary) {
        String months="January|February|March|April|May|June|July|August|September|October|November|December";
        var pattern=java.util.regex.Pattern.compile("(?i)(?:\\(\\s*(?:born\\s+)?|\\bborn\\s+)(?:\\d{1,2}\\s+(?:"+months+")\\s+|(?:"+months+")\\s+\\d{1,2},?\\s+)(\\d{4})");
        var m=pattern.matcher(summary.substring(0,Math.min(summary.length(),250)));
        return m.find()?m.group(1):"";
    }
    static boolean artistMatches(String credit,String wikiArtists) {
        String target=norm(credit);
        if(target.length()<3 || target.contains(";") || target.contains(" & ") || target.contains(" / ")) return false;
        for(String item:wikiArtists.split("[;,]")) if(norm(item).equals(target)) return true;
        return false;
    }
    static String candidate(String entity,String wiki) {
        String[] e=entity.split("\\t",-1), w=wiki.split("\\t",-1);
        if(e.length!=17 || w.length!=15 || !w[2].isEmpty()) return "";
        String name=norm(e[4]);
        if(name.length()<4 || !name.equals(base(w[1])))return "";
        if(e[2].equals("artist")) {
            if(!artistArticle(w))return "";
            String categories=norm(w[9]), kind=norm(e[7]);
            boolean group=categories.matches(".*\\b(bands|musical groups|rock groups|music groups)\\b.*");
            boolean person=categories.matches(".*\\b(musicians|singers|rappers|composers|record producers)\\b.*");
            if(kind.equals("group") && !group)return "";
            if(kind.equals("person") && (!person || group))return "";
            if(!kind.equals("group") && !kind.equals("person"))return "";
            return "exact_artist_title_music_category";
        }
        if(!Set.of("release","release-group").contains(e[2]) || !releaseArticle(w) || !artistMatches(e[5],w[7]))return "";
        return "exact_release_title_and_artist";
    }
    static boolean birthConflict(String entity,String wiki) {
        String[] e=entity.split("\\t",-1),w=wiki.split("\\t",-1);
        if(!e[2].equals("artist") || !norm(e[7]).equals("person"))return false;
        String year=birthYear(w[10]);
        return !year.isEmpty() && e[15].matches("[0-9]{4}(?:-[0-9]{2}){0,2}") && !e[15].startsWith(year);
    }
    static String sourceFingerprint(org.apache.hadoop.conf.Configuration conf,Path source) throws IOException {
        var fs=source.getFileSystem(conf);
        List<Path> files=new ArrayList<>();
        files.add(new Path(source,"COMPLETE"));
        for(String table:List.of("entities","wiki_pages","joined_pairs")) {
            var statuses=fs.globStatus(new Path(source,table+"/part-*"));
            if(statuses==null || statuses.length==0)throw new IOException("Missing source table "+table);
            for(var status:statuses) if(status.isFile() && status.getPath().getName().startsWith("part-")) files.add(status.getPath());
        }
        files.sort(Comparator.comparing(p->p.toUri().getPath()));
        String root=source.toUri().getPath();
        if(!root.endsWith("/"))root+="/";
        StringBuilder text=new StringBuilder("path\tsha256\n");
        for(Path file:files) {
            java.security.MessageDigest digest;
            try {digest=java.security.MessageDigest.getInstance("SHA-256");
            }catch(java.security.NoSuchAlgorithmException e){throw new AssertionError(e);
            }
            try(var in=fs.open(file)){byte[] buf=new byte[65536];
            int n;
            while((n=in.read(buf))!=-1)digest.update(buf,0,n);
            }
            String relative=file.toUri().getPath().substring(root.length());
            text.append(relative).append('\t').append(HexFormat.of().formatHex(digest.digest())).append('\n');
        }
        return text.toString();
    }
    public static void main(String[] args) throws Exception {
        if(args.length!=2)throw new IllegalArgumentException("WikiNameJoin <completed-spark-export> <new-output>");
        try(JavaSparkContext sc=new JavaSparkContext(MusicBrainzSparkSettings.configuration())) {
            sc.setLogLevel("WARN");
            var hc=sc.hadoopConfiguration();
            Path source=new Path(args[0]), out=new Path(args[1]);
            if(!source.getFileSystem(hc).exists(new Path(source,"COMPLETE")))throw new IOException("Incomplete source");
            if(out.getFileSystem(hc).exists(out))throw new IOException("Output already exists");
            String fingerprint=sourceFingerprint(hc,source);
            int partitions=MusicBrainzSparkSettings.PARTITIONS;
            var entities=sc.textFile(new Path(source,"entities/part-*").toString()).mapToPair(line->{String[] e=line.split("\\t",-1);return new Tuple2<>(e[1],line);});
            var linked=sc.textFile(new Path(source,"joined_pairs/part-*").toString()).mapToPair(line->new Tuple2<>(line.split("\\t",-1)[0],true)).reduceByKey((a,b)->true);
            var unlinked=entities.leftOuterJoin(linked).filter(t->!t._2._2.isPresent()).values().map(t->t._1);
            var artistCounts=entities.values().filter(line->line.split("\\t",-1)[2].equals("artist"))
                .mapToPair(line->new Tuple2<>(norm(line.split("\\t",-1)[4]),1L)).reduceByKey(Long::sum,partitions);
            var rawKeys=unlinked.mapToPair(line->{String[] e=line.split("\\t",-1);return new Tuple2<>(norm(e[4]),line);}).filter(t->t._1.length()>=4);
            var ekeys=rawKeys.leftOuterJoin(artistCounts,partitions).filter(t->!t._2._1.split("\\t",-1)[2].equals("artist") || t._2._2.orElse(0L)==1L)
                .mapToPair(t->new Tuple2<>(t._1,t._2._1));
            var pages=sc.textFile(new Path(source,"wiki_pages/part-*").toString()).mapToPair(line->{String[] w=line.split("\\t",-1);return new Tuple2<>(base(w[1]),line);});
            var candidates=ekeys.join(pages,partitions).values().flatMap(pair->{String method=candidate(pair._1,pair._2);if(method.isEmpty())return Collections.<Tuple2<String,String>>emptyList().iterator();String url=pair._1.split("\\t",-1)[1];return List.of(new Tuple2<>(url,method+"\t"+pair._2)).iterator();}).mapToPair(t->t).distinct(partitions);
            var grouped=candidates.groupByKey(partitions).persist(org.apache.spark.storage.StorageLevel.DISK_ONLY());
            var unique=grouped.filter(t->{int n=0;for(String ignored:t._2)if(++n>1)return false;return n==1;}).join(entities,partitions)
                .persist(org.apache.spark.storage.StorageLevel.DISK_ONLY());
            var accepted=unique.filter(t->{String value=t._2._1.iterator().next();return !birthConflict(t._2._2,value.substring(value.indexOf('\t')+1));})
                .map(t->{String value=t._2._1.iterator().next();int tab=value.indexOf('\t');String method=value.substring(0,tab), wiki=value.substring(tab+1);String title=wiki.split("\\t",-1)[1];return WikiRegex.row(t._1,"inferred:"+method,title)+"\t"+wiki;});
            unique.filter(t->{String value=t._2._1.iterator().next();return birthConflict(t._2._2,value.substring(value.indexOf('\t')+1));})
                .map(t->{String value=t._2._1.iterator().next();String[] w=value.substring(value.indexOf('\t')+1).split("\\t",-1);String[] e=t._2._2.split("\\t",-1);return WikiRegex.row(t._1,e[4],e[15],w[0],w[1],birthYear(w[10]));})
                .saveAsTextFile(new Path(out,"birth_year_conflicts").toString());
            accepted.saveAsTextFile(new Path(out,"joined_evidence").toString());
            grouped.filter(t->{int n=0;for(String ignored:t._2)if(++n>1)return true;return false;}).flatMap(t->{List<String> rows=new ArrayList<>();for(String v:t._2)rows.add(t._1+"\t"+v);return rows.iterator();}).saveAsTextFile(new Path(out,"ambiguous_candidates").toString());
            long count=accepted.count();
            try(var stream=out.getFileSystem(hc).create(new Path(out,"statistics.tsv"),false)){stream.write(("metric\tvalue\naccepted_entity_wiki_pairs\t"+count+"\n").getBytes(StandardCharsets.UTF_8));
            }
            if(!fingerprint.equals(sourceFingerprint(hc,source)))throw new IOException("Source changed during join");
            try(var stream=out.getFileSystem(hc).create(new Path(out,"source_fingerprint.tsv"),false)){stream.write(fingerprint.getBytes(StandardCharsets.UTF_8));
            }
            try(var stream=out.getFileSystem(hc).create(new Path(out,"COMPLETE"),false)){stream.write(("source\t"+source+"\n").getBytes(StandardCharsets.UTF_8));
            }
        }
    }
}
