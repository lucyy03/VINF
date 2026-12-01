import java.nio.file.*;
import java.util.*;
import org.apache.lucene.index.Term;
import org.apache.lucene.search.*;

 
public class ExternalComparison {
    static String md(String s){return s.replace("|","\\|").replace("\n"," ").replace("\r"," ");
    }
    public static void main(String[] args)throws Exception {
        var opts=MusicBrainzLucene.options(args,0);
        Path indexPath=Path.of(MusicBrainzLucene.required(opts,"--index")),capture=Path.of(MusicBrainzLucene.required(opts,"--results"));
        Path out=Path.of(MusicBrainzLucene.required(opts,"--output"));
        Files.createDirectories(out.toAbsolutePath().getParent());
        Files.createDirectory(out);
        var questions=MusicBrainzIndex.readTsv(Path.of("test-fixtures/external-queries.tsv"),"query_id","query","expected_url");
        List<Map<String,String>> external=new ArrayList<>(MusicBrainzIndex.readTsv(capture.resolve("results.tsv"),"query_id","engine","rank","url","title","captured_at_utc","search_url","capture_method"));
        Path manual=Path.of("evaluation-results/google-manual.tsv");
        if(Files.exists(manual)) {
            var hand=MusicBrainzIndex.readTsv(manual,"query_id","rank","url","title","captured_at_utc","search_url","capture_method");
            Set<String> ids=new HashSet<>();
            for(var q:questions)ids.add(q.get("query_id"));
            Set<String> ranks=new HashSet<>();
            for(var row:hand) {
                if(!ids.contains(row.get("query_id"))||!row.get("url").startsWith("https://")||row.get("title").isBlank()
                    ||row.get("captured_at_utc").isBlank()||!row.get("search_url").startsWith("https://www.google.")
                    ||!row.get("capture_method").equals("manual-browser")||Integer.parseInt(row.get("rank"))<1
                    ||!ranks.add(row.get("query_id")+":"+row.get("rank")))throw new IllegalArgumentException("Invalid or duplicate manual Google result");
                var copy=new HashMap<>(row);
                copy.put("engine","google");
                external.add(copy);
            }
            Set<String> replaced=new HashSet<>();
            for(var row:hand)replaced.add(row.get("query_id"));
            external.removeIf(r->r.get("engine").equals("google")&&replaced.contains(r.get("query_id"))&&!r.get("capture_method").equals("manual-browser"));
        }
        List<List<?>> all=new ArrayList<>();
        Map<String,List<List<String>>> groups=new LinkedHashMap<>();
        try(var index=new MusicBrainzLucene(indexPath)) {
            for(var q:questions) {
                Query query=index.parse(q.get("query"),"music",false,false,false,null,null);
                query=new BooleanQuery.Builder().add(query,BooleanClause.Occur.MUST).add(new TermQuery(new Term("entity_type","release-group")),BooleanClause.Occur.FILTER).build();
                var found=index.search(query,3);
                List<List<String>> rows=new ArrayList<>();
                for(var hit:found.hits()) {
                    rows.add(List.of(Integer.toString(hit.rank()),hit.url(),hit.name()+" — "+hit.artist()));
                    all.add(List.of(q.get("query_id"),"local",hit.rank(),hit.url(),hit.name(),java.time.Instant.now(),indexPath,"release-group filter; music; AND"));
                }
                groups.put(q.get("query_id")+":local",rows);
            }
        }
        for(var row:external) {
            if(Integer.parseInt(row.get("rank"))>3)continue;
            groups.computeIfAbsent(row.get("query_id")+":"+row.get("engine"),k->new ArrayList<>())
                .add(List.of(row.get("rank"),row.get("url"),row.get("title")));
            all.add(List.of(row.get("query_id"),row.get("engine"),row.get("rank"),row.get("url"),row.get("title"),row.get("captured_at_utc"),row.get("search_url"),row.get("capture_method")));
        }
        boolean complete=true;
        StringBuilder report=new StringBuilder("# Vyhľadávanie: náš systém, Google a MusicBrainz\n\n");
        report.append("Lokálny index: `").append(indexPath).append("`. Jeho konkrétny pôvod je v `index-statistics.tsv` a SHA-256 v `index-inputs.tsv`.\n\n")
            .append("Päť rovnakých textových dopytov. Lokálne a MusicBrainz vyhľadávanie je obmedzené na release-group, Google je všeobecné webové vyhľadávanie. Google môže vrátiť aj Wikipédiu alebo iné domény; preto sa jeho kvalita neposudzuje iba zhodou jedného MusicBrainz URL.\n\n")
            .append("| Dopyt | Náš Lucene (top 3) | Google (top 3) | MusicBrainz (top 3) |\n|---|---|---|---|\n");
        for(var q:questions) {
            report.append("| ").append(md(q.get("query")));
            for(String engine:List.of("local","google","musicbrainz")) {
                var rows=groups.getOrDefault(q.get("query_id")+":"+engine,List.of());
                report.append(" | ");
                if(rows.isEmpty()){report.append(engine.equals("google")?"CAPTCHA – vyžaduje ručný textový záznam":"Bez zaznamenaných výsledkov");
                complete=false;
                }
                else {
                    rows=new ArrayList<>(rows);
                    rows.sort(Comparator.comparingInt(r->Integer.parseInt(r.get(0))));
                    for(int i=0;i<rows.size();i++){if(i>0)report.append("<br>");
                    var row=rows.get(i);
                    report.append(row.get(0)).append(". ").append(md(row.get(2))).append(" — ").append(md(row.get(1)));
                    }
                }
            }
            report.append(" |\n");
        }
        report.append("\nStav: **").append(complete?"všetky tri zdroje majú skutočný textový záznam pre päť otázok":"porovnanie NIE JE úplné; chýbajúce Google výsledky treba doplniť manuálne").append("**.\n\n")
            .append("Pôvodné externé výsledky, dátumy, search URL a spôsob záznamu sú v `results.tsv`. CAPTCHA nie je nula relevantných výsledkov a nenahrádza sa výsledkami iného vyhľadávača. Poradie Google môže závisieť od času, lokality a personalizácie. Nezrovnávame čas lokálneho searcher.search s časom celej webovej požiadavky.\n\n")
            .append("Interpretácia: náš systém vracia štruktúrované hudobné entity a má presné filtre, wiki kontext a podobných interpretov. Google má širšie pokrytie webu; MusicBrainz používa vlastné indexovanie, skórovanie a korpus. Konkrétne poradia v tabuľke sú pozorovania, nie všeobecné tvrdenie o lepšom vyhľadávači.\n");
        MusicBrainzLuceneData.tsv(out.resolve("results.tsv"),List.of("query_id","engine","rank","url","title","captured_at_utc","source","method"),all);
        Files.copy(indexPath.resolve("statistics.tsv"),out.resolve("index-statistics.tsv"));
        Files.copy(indexPath.resolve("inputs.tsv"),out.resolve("index-inputs.tsv"));
        Files.writeString(out.resolve("comparison.md"),report);
        Files.writeString(out.resolve("status.txt"),complete?"COMPLETE_EXTERNAL_COMPARISON\n":"MANUAL_GOOGLE_REQUIRED\n");
        System.out.println("Created "+out+"; complete="+complete);
    }
}
