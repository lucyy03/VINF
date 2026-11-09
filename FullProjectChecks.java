import java.nio.file.*;
import java.util.*;

/** Offline full-snapshot completeness and external capture parser regression checks. */
public class FullProjectChecks {
    static int checks;
    static void require(boolean value){checks++;if(!value)throw new AssertionError("Full project assertion "+checks);}
    static String entry(int part,int first,int last){return "\"enwiki-20261101-pages-articles-multistream"+part+".xml-p"+first+"p"+last+".bz2\":{\"size\":123,\"url\":\"/unused\"}";}
    static String status(String... entries){return "{\"jobs\":{\"articlesmultistreamdump\":{\"status\":\"done\",\"files\":{"+String.join(",",entries)+"}}}}";}
    interface Action{void run()throws Exception;}
    static void rejected(Action a)throws Exception{boolean failed=false;try{a.run();}catch(IllegalArgumentException|java.io.IOException e){failed=true;}require(failed);}
    public static void main(String[] args)throws Exception {
        String complete=status(entry(1,1,10),entry(2,11,20),entry(3,21,30));
        var planned=WikiFullDownload.plan("20261101",complete,"");
        require(planned.size()==3);require(planned.get(0).get(0).contains("p1p10"));require(planned.get(2).get(5).equals("30"));
        require(planned.get(0).get(2).isEmpty()); // unpublished publisher hash stays explicitly absent
        rejected(()->WikiFullDownload.plan("20261101",status(entry(1,1,10),entry(2,12,20),entry(3,21,30)),""));
        rejected(()->WikiFullDownload.plan("20261101",status(entry(1,1,10),entry(2,10,20),entry(3,21,30)),""));
        rejected(()->WikiFullDownload.plan("20261101",status(entry(1,1,10),entry(2,11,20)),""));
        rejected(()->WikiFullDownload.plan("../../bad",complete,""));
        rejected(()->WikiFullDownload.plan("20261101",complete.replace("done","in-progress"),""));
        Map<String,Long> files=new TreeMap<>();StringBuilder manifest=new StringBuilder("file\tbytes\tsha1\tsha256\tsource_url\n");
        for(var row:planned){files.put(row.get(0),123L);manifest.append(row.get(0)).append("\t123\t").append("0".repeat(40)).append('\t').append("1".repeat(64)).append('\t').append(row.get(3)).append('\n');}
        String certificate="snapshot\t20261101\nshards\t3\nbytes\t369\n";
        require(FullDumpManifest.verify(manifest.toString(),certificate,files).equals("20261101"));
        rejected(()->FullDumpManifest.verify(manifest.toString(),certificate.replace("shards\t3","shards\t71"),files));
        var subset=new TreeMap<>(files);subset.remove(subset.firstKey());
        rejected(()->FullDumpManifest.verify(manifest.toString(),certificate,subset));
        rejected(()->FullDumpManifest.verify(manifest.toString(),certificate.replace("369","370"),files));
        rejected(()->FullDumpManifest.verify(manifest.toString().replace("https://dumps.wikimedia.org","https://untrusted.test"),certificate,files));
        var mb=ExternalSearchCapture.extract("musicbrainz","<a href=\"/release-group/00054665-89fa-33d5-a8f0-1728ea8c32c3\">Homework &amp; more</a><a href=\"/release-group/00054665-89fa-33d5-a8f0-1728ea8c32c3\">duplicate</a>");
        require(mb.size()==1);require(mb.get(0).get(1).equals("Homework & more"));
        var google=ExternalSearchCapture.extract("google","<a href=\"/url?q=https%3A%2F%2Fexample.test%2Falbum&amp;sa=x\"><div><h3>Artist &amp; album</h3></div></a>");
        require(google.size()==1);require(google.get(0).get(0).equals("https://example.test/album"));require(google.get(0).get(1).equals("Artist & album"));
        require(ExternalSearchCapture.extract("google","<html><title>CAPTCHA</title></html>").isEmpty());
        Path root=Files.createTempDirectory("full-project-checks-");
        for(String name:List.of("spark","index","results/paired","results/similarity")){Files.createDirectories(root.resolve(name));Files.writeString(root.resolve(name+"/COMPLETE"),"test");}
        Files.writeString(root.resolve("spark/statistics.tsv"),"metric\tvalue\nwiki_coverage\tpartial-or-fixture\n");
        rejected(()->FinalProjectReport.main(new String[]{"--spark",root.resolve("spark").toString(),"--index",root.resolve("index").toString(),"--results",root.resolve("results").toString(),"--report",root.resolve("report.md").toString()}));
        require(!Files.exists(root.resolve("report.md")));
        // Synthetic, ignored temp fixture: exercise the full report success path without
        // changing any live reports or representing a pilot as completed production data.
        Files.writeString(root.resolve("spark/statistics.tsv"),"metric\tvalue\nwiki_coverage\tfull-snapshot\nmaster\tlocal[4]\nshuffle_partitions\t16\n");
        Files.writeString(root.resolve("index/statistics.tsv"),"metric\tvalue\ndocuments\t2\nwiki_documents\t1\nunique_wiki_ids\t1\n");
        Files.writeString(root.resolve("results/paired/summary.tsv"),"engine\tqueries\tmean_precision_at_10\tmean_recall_at_10\tmrr_at_10\tmean_search_ms\nsynthetic\t1\t0.1\t1.0\t1.0\t0.0\n");
        Files.writeString(root.resolve("results/similarity/comparison.tsv"),"query_id\tquery\thits_at_10\tprecision_at_10\trecall_at_10\treciprocal_rank\nsynthetic\tSynthetic artist\t1\t0.1\t1.0\t1.0\n");
        Files.createDirectories(root.resolve("results/external"));Files.writeString(root.resolve("results/external/comparison.md"),"SYNTHETIC EXTERNAL TEST FIXTURE\n");
        FinalProjectReport.main(new String[]{"--spark",root.resolve("spark").toString(),"--index",root.resolve("index").toString(),"--results",root.resolve("results").toString(),"--report",root.resolve("report.md").toString()});
        require(Files.exists(root.resolve("CONSULTATION-25-11.md")));require(Files.exists(root.resolve("CONSULTATION-09-12.md")));
        require(Files.readString(root.resolve("report.md")).contains("SYNTHETIC EXTERNAL TEST FIXTURE"));
        require(!Files.readString(root.resolve("report.md")).contains("null"));
        System.out.println("FullProjectChecks passed: "+checks+" assertions (snapshot gaps/overlaps/completeness, real-result parsers, no fabricated Google rows, pilot report rejection)");
    }
}
