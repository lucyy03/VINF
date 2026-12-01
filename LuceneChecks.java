import java.nio.file.*;
import java.util.*;
import org.apache.lucene.search.Query;

 
public class LuceneChecks {
    static int checks;
    static void equal(Object actual,Object expected) {
        checks++;
        if(!Objects.equals(actual,expected))throw new AssertionError("Expected "+expected+", got "+actual);
    }
    interface Checked { void run() throws Exception;
    }
    static void fails(Checked action) throws Exception {
        checks++;
        try{action.run();
        }catch(java.io.IOException|IllegalArgumentException e){return;
        }
        throw new AssertionError("Expected invalid input to be rejected");
    }
    static String row(Map<String,String> values,List<String> columns) {
        return String.join("\t",columns.stream().map(k->values.getOrDefault(k,"")).toList());
    }
    static void table(Path root,String name,List<String> rows) throws Exception {
        Files.createDirectories(root.resolve(name));
        Files.write(root.resolve(name).resolve("part-00000"),rows);
    }
    static Set<String> ids(MusicBrainzLucene index,String text,String field,boolean any,boolean syntax,boolean phrase,Integer lower,Integer upper) throws Exception {
        Query query=index.parse(text,field,any,syntax,phrase,lower,upper);
        Set<String> ids=new HashSet<>();
        for(var hit:index.search(query,10).hits())ids.add(hit.url().substring(hit.url().lastIndexOf('/')+1));
        return ids;
    }
    static void discoveryChecks(Path root)throws Exception {
        Files.createDirectory(root);
        Files.writeString(root.resolve("COMPLETE"),"synthetic\n");
        List<Map<String,String>> source=List.of(
            Map.of("page_id","c","source_url","https://musicbrainz.org/artist/c","entity_type","artist","musicbrainz_type","Group","name","Signal Band","genres","art rock"),
            Map.of("page_id","d","source_url","https://musicbrainz.org/artist/d","entity_type","artist","musicbrainz_type","Group","name","Different Name","genres","art rock"),
            Map.of("page_id","e","source_url","https://musicbrainz.org/artist/e","entity_type","artist","name","Twin","genres","jazz"),
            Map.of("page_id","f","source_url","https://musicbrainz.org/artist/f","entity_type","artist","name","Twin","genres","hip hop"),
            Map.of("page_id","g","source_url","https://musicbrainz.org/artist/g","entity_type","artist","name","No Profile"),
            Map.of("page_id","h","source_url","https://musicbrainz.org/artist/h","entity_type","artist","musicbrainz_type","Person","name","Same Genres Person","genres","art rock"),
            Map.of("page_id","r","source_url","https://musicbrainz.org/release/r","entity_type","release","name","Signal Band","genres","art rock"));
        var columns=new ArrayList<>(MusicBrainzLuceneData.ENTITY);
        columns.addAll(MusicBrainzLuceneData.WIKI);
        table(root,"entities",source.stream().map(r->row(r,MusicBrainzLuceneData.ENTITY)).toList());
        table(root,"enriched_entities",source.stream().map(r->row(r,columns)).toList());
        table(root,"release_events",List.of());
        MusicBrainzLucene.build(root,root.resolve("index"));
        try(var index=new MusicBrainzLucene(root.resolve("index"))) {
            var hits=MusicBrainzLuceneDiscovery.similar(index,"signal band",10).hits();
            equal(hits.size(),1);
            equal(hits.get(0).url(),"https://musicbrainz.org/artist/d");
            equal(hits.get(0).type(),"artist");
            equal(true,MusicBrainzLuceneDiscovery.shared(index,"Signal Band",hits.get(0).url()).contains("genre:art rock"));
            equal(true,index.reader.termVectors().get(MusicBrainzLuceneDiscovery.seed(index,"Signal Band"),MusicBrainzLuceneDiscovery.PROFILE)!=null);
            equal(MusicBrainzLuceneDiscovery.similar(index,"https://musicbrainz.org/artist/c",10).hits().get(0).url(),hits.get(0).url());
            fails(()->MusicBrainzLuceneDiscovery.similar(index,"Twin",10));
            fails(()->MusicBrainzLuceneDiscovery.similar(index,"No Profile",10));
            fails(()->MusicBrainzLuceneDiscovery.similar(index,"Missing",10));
            equal(0,MusicBrainzLuceneDiscovery.similar(index,"Same Genres Person",10).hits().size());
            equal("https://musicbrainz.org/artist/c",index.search(index.parse("Signal Band","music",false,false,true,null,null),10).hits().get(0).url());
        }
    }
    static void titleRankingChecks(Path root) throws Exception {
        Files.createDirectory(root);
        Files.writeString(root.resolve("COMPLETE"),"synthetic\n");
        var target=Map.of("page_id","1","source_url","https://musicbrainz.org/release-group/target","entity_type","release-group","name","Homework","artist_credit","Daft Punk");
        var distracting=Map.of("page_id","2","source_url","https://musicbrainz.org/release-group/other","entity_type","release-group","name","Daft Club","artist_credit","Daft Punk");
        var extra=new HashMap<>(distracting);
        extra.put("wiki_id","44");
        extra.put("wiki_summary","Daft Punk Homework Homework Homework");
        var columns=new ArrayList<>(MusicBrainzLuceneData.ENTITY);
        columns.addAll(MusicBrainzLuceneData.WIKI);
        table(root,"entities",List.of(row(target,MusicBrainzLuceneData.ENTITY),row(distracting,MusicBrainzLuceneData.ENTITY)));
        table(root,"enriched_entities",List.of(row(target,columns),row(extra,columns)));
        table(root,"release_events",List.of());
        MusicBrainzLucene.build(root,root.resolve("index"));
        try(var index=new MusicBrainzLucene(root.resolve("index"))) {
            var result=index.search(index.parse("Daft Punk Homework","music",false,false,false,null,null),10);
            equal(result.hits().get(0).url(),target.get("source_url"));
        }
    }
    public static void main(String[] args) throws Exception {
        Path root=Files.createTempDirectory(Path.of("target"),"java-lucene-checks-");
        try {
            Files.writeString(root.resolve("COMPLETE"),"test\n");
            var a=Map.of("page_id","1","source_url","https://musicbrainz.org/release/a","entity_type","release","mbid","a","name","OK Computer","artist_credit","Radiohead","genres","alternative rock");
            var b=Map.of("page_id","2","source_url","https://musicbrainz.org/artist/b","entity_type","artist","mbid","b","name","Computer OK","artist_credit","Other");
            var w1=new HashMap<>(a);
            w1.putAll(Map.of("wiki_id","10","wiki_title","OK Computer","wiki_summary","experimental sound"));
            var w2=new HashMap<>(a);
            w2.putAll(Map.of("wiki_id","11","wiki_title","Second source"));
            var columns=new ArrayList<>(MusicBrainzLuceneData.ENTITY);
            columns.addAll(MusicBrainzLuceneData.WIKI);
            table(root,"entities",List.of(row(a,MusicBrainzLuceneData.ENTITY),row(b,MusicBrainzLuceneData.ENTITY)));
            var enriched=List.of(row(w1,columns),row(w2,columns),row(b,columns));
            table(root,"enriched_entities",enriched);
            table(root,"release_events",List.of("1\thttps://musicbrainz.org/release/a\tUnited Kingdom\t1997-06-16"));
            var docs=MusicBrainzLuceneData.documents(root);
            equal(docs.size(),2);
            var entity=docs.stream().filter(e->e.first("page_id").equals("1")).findFirst().orElseThrow();
            equal(entity.values("wiki_id"),new LinkedHashSet<>(List.of("10","11")));
            equal(entity.values("year"),new LinkedHashSet<>(List.of("1997")));
            Path indexPath=root.resolve("index");
            MusicBrainzLucene.build(root,indexPath);
            try(var index=new MusicBrainzLucene(indexPath)) {
                equal(ids(index,"OK Computer","all_text",false,false,false,null,null),Set.of("a","b"));
                equal(ids(index,"Radiohead nonexistent","all_text",false,false,false,null,null),Set.of());
                equal(ids(index,"Radiohead nonexistent","all_text",true,false,false,null,null),Set.of("a"));
                equal(ids(index,"name:\"OK Computer\"","all_text",false,true,false,null,null),Set.of("a"));
                equal(ids(index,"OK Computer","name",false,false,true,null,null),Set.of("a"));
                equal(ids(index,"name:Computre~2","all_text",false,true,false,null,null),Set.of("a","b"));
                equal(ids(index,"entity_type:release","all_text",false,true,false,null,null),Set.of("a"));
                equal(ids(index,"country:\"United Kingdom\"","all_text",false,true,false,null,null),Set.of("a"));
                equal(ids(index,"OK","all_text",false,false,false,1997,1997),Set.of("a"));
                equal(ids(index,"OK","all_text",false,false,false,1998,2000),Set.of());
                equal(ids(index,"experimental","base_text",false,false,false,null,null),Set.of());
                equal(ids(index,"experimental","all_text",false,false,false,null,null),Set.of("a"));
                equal(ids(index,"Radiohead AND NOT name:Other","all_text",false,true,false,null,null),Set.of("a"));
                fails(()->index.parse("year:[1990 TO 2000]","all_text",false,true,false,null,null));
                fails(()->index.parse("OK","all_text",false,false,false,2000,1990));
                fails(()->index.search(index.parse("OK","name",false,false,false,null,null),0));
            }
            var wikiColumns=MusicBrainzLuceneData.words("wiki_id wiki_title redirect wiki_genres wiki_origin wiki_years_active wiki_labels wiki_artists wiki_released wiki_categories wiki_summary wiki_current_members wiki_past_members wiki_instruments wiki_website");
            table(root,"wiki_pages",List.of(row(Map.of("wiki_id","42","wiki_title","Unique wiki musician","wiki_summary","distinctive theremin"),wikiColumns),row(Map.of("wiki_id","43","wiki_title","Alias","redirect","Unique wiki musician"),wikiColumns)));
            Path wikiIndex=root.resolve("wiki-index");
            MusicBrainzLucene.build(root,wikiIndex,true);
            try(var index=new MusicBrainzLucene(wikiIndex)) {
                var hits=index.search(index.parse("theremin","music",false,false,false,null,null),10).hits();
                equal(hits.size(),1);
                equal(hits.get(0).type(),"wiki");
                equal(hits.get(0).url(),"https://en.wikipedia.org/?curid=42");
                equal(index.reader.numDocs(),3);
                equal(index.search(MusicBrainzLucene.scope(index.parse("theremin","music",false,false,false,null,null),"musicbrainz"),10).hits().size(),0);
                equal(index.search(MusicBrainzLucene.scope(index.parse("theremin","music",false,false,false,null,null),"wiki"),10).hits().size(),1);
                fails(()->MusicBrainzLucene.scope(index.parse("theremin","music",false,false,false,null,null),"bad"));
            }
            Path inferred=root.resolve("inferred");
            Files.createDirectory(inferred);
            Files.writeString(inferred.resolve("COMPLETE"),"test\n");
            table(root,"joined_pairs",List.of("https://musicbrainz.org/release/a\t10"));
            MusicBrainzLuceneData.tsv(inferred.resolve("source_fingerprint.tsv"),List.of("path","sha256"),MusicBrainzLuceneData.fingerprintJoinSource(root));
            var inferredColumns=new ArrayList<>(List.of("source_url"));
            inferredColumns.addAll(MusicBrainzLuceneData.WIKI);
            var inferredRow=Map.of("source_url",b.get("source_url"),"evidence_url","inferred:exact_artist_title_music_category","wiki_id","99","wiki_title","Computer OK","wiki_summary","unusual theremin");
            table(inferred,"joined_evidence",List.of(row(inferredRow,inferredColumns)));
            var augmented=MusicBrainzLuceneData.documents(root,inferred);
            equal(augmented.stream().filter(e->e.first("source_url").equals(b.get("source_url"))).findFirst().orElseThrow().first("wiki_id"),"99");
            Path inferredIndex=root.resolve("inferred-index");
            MusicBrainzLucene.build(root,inferredIndex,false,inferred);
            try(var index=new MusicBrainzLucene(inferredIndex)) {
                equal(index.search(index.parse("theremin","wiki_summary",false,false,false,null,null),10).hits().get(0).url(),b.get("source_url"));
            }
            table(inferred,"joined_evidence",List.of(row(inferredRow,inferredColumns),row(inferredRow,inferredColumns)));
            fails(()->MusicBrainzLuceneData.documents(root,inferred));
            table(inferred,"joined_evidence",List.of(row(inferredRow,inferredColumns)));
            Files.writeString(inferred.resolve("source_fingerprint.tsv"),"path\tsha256\nCOMPLETE\tincorrect\n");
            fails(()->MusicBrainzLuceneData.documents(root,inferred));
            fails(()->MusicBrainzLucene.build(root,indexPath));
            Files.delete(root.resolve("COMPLETE"));
            fails(()->MusicBrainzLuceneData.documents(root));
            Files.writeString(root.resolve("COMPLETE"),"test\n");
            Files.writeString(root.resolve("entities/part-00000"),"bad\n");
            fails(()->MusicBrainzLuceneData.documents(root));
            table(root,"entities",List.of(row(a,MusicBrainzLuceneData.ENTITY),row(b,MusicBrainzLuceneData.ENTITY)));
            table(root,"enriched_entities",List.of(row(w1,columns)));
            fails(()->MusicBrainzLuceneData.documents(root));
            table(root,"enriched_entities",enriched);
            table(root,"release_events",List.of("999\thttps://musicbrainz.org/release/a\tUK\t1997"));
            fails(()->MusicBrainzLuceneData.documents(root));
            Path tsv=root.resolve("quoted.tsv");
            MusicBrainzLuceneData.tsv(tsv,List.of("name"),List.of(List.of("12\" Vinyl\tvalue")));
            equal(Files.readString(tsv),"name\n12\" Vinyl value\n");
            equal(LuceneEvaluation.median(new double[]{7,1,3,2,4}),3.0);
            var m=LuceneEvaluation.measure("q","q","e",List.of("irrelevant","target"),Set.of("target"),1);
            equal(m.precision(),.1);
            equal(m.recall(),1.0);
            equal(m.rr(),.5);
            discoveryChecks(root.resolve("discovery"));
            titleRankingChecks(root.resolve("ranking"));
            System.out.println("Java Lucene checks passed: "+checks+" assertions (adapter, real index, Boolean/Phrase/Fuzzy/Range, input validation and evaluation metrics).");
        } finally {
             
            try(var files=Files.walk(root)){for(Path file:files.sorted(Comparator.reverseOrder()).toList())Files.delete(file);
            }
        }
    }
}
