import java.nio.file.*;
import java.net.*;
import java.time.*;
import java.util.*;
import java.util.regex.*;
import com.microsoft.playwright.*;
import com.microsoft.playwright.options.*;

public class ExternalSearchCapture {
    static String plain(String text){return MusicBrainzRegexExtractor.decode(text.replaceAll("(?s)<[^>]*>"," ")).replaceAll("\\s+"," ").strip();
    }
    static List<List<String>> extract(String engine,String html) {
        List<List<String>> rows=new ArrayList<>();
        Set<String> seen=new HashSet<>();
        String regex=engine.equals("musicbrainz")?"(?is)<a\\b[^>]*href=\"(/release-group/[0-9a-f-]{36})\"[^>]*>(.*?)</a>"
            :"(?is)<a\\b[^>]*href=\"([^\"]+)\"[^>]*>(?:(?!</a>).)*?<h3\\b[^>]*>(.*?)</h3>(?:(?!</a>).)*?</a>";
        var match=Pattern.compile(regex).matcher(html);
        while(match.find()&&rows.size()<5) {
            String url=MusicBrainzRegexExtractor.decode(match.group(1)),title=plain(match.group(2));
            if(engine.equals("musicbrainz"))url="https://musicbrainz.org"+url;
            else if(url.startsWith("/url?")) {
                var link=Pattern.compile("[?&](?:q|url)=([^&]+)").matcher(url);
                if(link.find())url=URLDecoder.decode(link.group(1),java.nio.charset.StandardCharsets.UTF_8);
            }
            if(!url.startsWith("https://")||title.isBlank()||!seen.add(url))continue;
            rows.add(List.of(url,title));
        }
        return rows;
    }
    public static void main(String[] args)throws Exception {
        if(args.length!=1)throw new IllegalArgumentException("<new-output-directory>");
        Path out=Path.of(args[0]);
        Files.createDirectories(out.toAbsolutePath().getParent());
        Files.createDirectory(out);
        Files.createDirectory(out.resolve("raw"));
        var questions=MusicBrainzIndex.readTsv(Path.of("test-fixtures/external-queries.tsv"),"query_id","query","expected_url");
        List<List<?>> results=new ArrayList<>(),status=new ArrayList<>();
        Map<String,String> environment=new HashMap<>(System.getenv());
        environment.put("PLAYWRIGHT_BROWSERS_PATH",Path.of(".playwright-browsers").toAbsolutePath().toString());
        try(Playwright playwright=Playwright.create(new Playwright.CreateOptions().setEnv(environment));Browser browser=playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true))) {
            try(BrowserContext context=browser.newContext(new Browser.NewContextOptions().setLocale("en-GB"))) {
                Page page=context.newPage();
                page.setDefaultTimeout(15000);
                for(var q:questions)for(String engine:List.of("google","musicbrainz")) {
                    String encoded=URLEncoder.encode(q.get("query"),java.nio.charset.StandardCharsets.UTF_8);
                    String search=engine.equals("google")?"https://www.google.com/search?hl=en&gl=sk&pws=0&q="+encoded
                        :"https://musicbrainz.org/search?type=release_group&method=indexed&query="+encoded;
                    String state="OK",detail="";
                    List<List<String>> hits=List.of();
                    String captured=Instant.now().toString();
                    try {
                        page.navigate(search,new Page.NavigateOptions().setWaitUntil(WaitUntilState.DOMCONTENTLOADED).setTimeout(45000));
                        if(engine.equals("google")&&page.title().contains("Before you continue")) {
                            Locator reject=page.getByRole(AriaRole.BUTTON,new Page.GetByRoleOptions().setName("Reject all").setExact(true));
                            if(reject.count()>0)reject.first().click();
                            page.waitForLoadState(LoadState.DOMCONTENTLOADED);
                        }
                        page.waitForTimeout(1500);
                        String html=page.content();
                        Files.writeString(out.resolve("raw/"+q.get("query_id")+"-"+engine+".html"),html);
                        if(html.toLowerCase(Locale.ROOT).contains("unusual traffic")||page.url().contains("/sorry/"))state="CAPTCHA_MANUAL_REQUIRED";
                        else {
                            hits=extract(engine,html);
                            if(hits.isEmpty()){state="MANUAL_REQUIRED";
                            detail="No verifiable result rows extracted; page title: "+page.title();
                            }
                        }
                        detail=detail+" final_url="+page.url();
                    } catch(Exception e){state="MANUAL_REQUIRED";
                    detail=e.getClass().getSimpleName()+": "+e.getMessage();
                    }
                    int rank=0;
                    for(var hit:hits)results.add(List.of(q.get("query_id"),q.get("query"),engine,++rank,hit.get(0),hit.get(1),captured,search,"automated-browser"));
                    status.add(List.of(q.get("query_id"),engine,state,captured,search,detail));
                    MusicBrainzLuceneData.tsv(out.resolve("results.tsv"),List.of("query_id","query","engine","rank","url","title","captured_at_utc","search_url","capture_method"),results);
                    MusicBrainzLuceneData.tsv(out.resolve("status.tsv"),List.of("query_id","engine","status","captured_at_utc","search_url","detail"),status);
                    System.out.println(q.get("query_id")+" "+engine+" "+state+" rows="+hits.size());
                }
            }
        }
        Files.writeString(out.resolve("CAPTURE-FINISHED"),"Review status.tsv; this does not claim every engine was accessible\n");
    }
}
