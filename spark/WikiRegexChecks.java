import java.util.*;

 
public class WikiRegexChecks {
    static int checks;
    static void equal(Object want,Object actual) {
        checks++;
        if(!Objects.equals(want,actual))throw new AssertionError("Expected ["+want+"] got ["+actual+"]");
    }
    static String page(String title,String ns,String content) {
        return "<page><title>"+title+"</title><ns>"+ns+"</ns><id>123</id><revision><id>999</id><text xml:space=\"preserve\">"+content+"</text></revision></page>";
    }
    public static void main(String[] args) {
        equal("AC+DC",WikiRegex.urlKey("https://en.wikipedia.org/wiki/AC+DC#History"));
        equal("OK Computer",WikiRegex.urlKey("https://en.wikipedia.org/wiki/OK_Computer"));
        equal("Björk",WikiRegex.urlKey("https://en.wikipedia.org/wiki/Bj%C3%B6rk"));
        equal("",WikiRegex.urlKey("https://de.wikipedia.org/wiki/Radiohead"));
        equal("",WikiRegex.urlKey("https://en.wikipedia.org.evil.test/wiki/Radiohead"));
        equal("",WikiRegex.urlKey("https://en.wikipedia.org/w/index.php?title=Radiohead"));
        equal("",WikiRegex.urlKey("https://user@en.wikipedia.org/wiki/Radiohead"));
        equal("",WikiRegex.urlKey("https://en.wikipedia.org:1234/wiki/Radiohead"));
        equal("Radiohead",WikiRegex.key("radiohead"));
        equal("AC/DC",WikiRegex.key("AC/DC"));
        equal(null,WikiRegex.extract(page("Talk:Radiohead","1","Text")));
        String text="{{Infobox musical artist\n| name = Example\n| genre = [[Alternative rock|Alt rock]]\n| origin = [[Oxford]], England\n| years_active = 1985–present\n| label = [[XL Recordings]]\n}}\n'''Example''' is a band.&lt;ref&gt;Citation&lt;/ref&gt;\n==History==\nOther\n[[Category:English rock groups|X]]";
        var p=WikiRegex.extract(page("Example","0",text));
        equal("123",p.id());
        equal("Example",p.title());
        equal("Alt rock",p.genres());
        equal("Oxford, England",p.origin());
        equal("1985–present",p.active());
        equal("XL Recordings",p.labels());
        equal("English rock groups",p.categories());
        equal("Example is a band.",p.summary());
        var redirect=WikiRegex.extract(page("Alias","0","#REDIRECT [[Example]]").replace("<revision>","<redirect title=\"Example#Section\"/><revision>"));
        equal("Example",redirect.redirect());
        equal("&lt;",WikiRegex.xml("&amp;lt;"));
        equal("A & B",WikiRegex.extract(page("A &amp; B","0","Text")).title());
        equal("",WikiRegex.extract(page("Blank","0","")).summary());
        var band=WikiRegex.extract(page("Band","0","{{Infobox musical artist\n|genre={{flatlist|class=nowraplinks|\n* [[Art rock]]\n* [[Alternative rock]]\n}}\n|current_members=[[Alice]]\n|past_members=[[Bob]]\n|instruments=[[Guitar]]\n|website={{URL|example.org}}\n}}\n[[Category:English rock groups]]"));
        equal(List.of("Art rock","Alternative rock"),Arrays.stream(band.genres().split(";")).map(String::strip).toList());
        equal("Alice",band.members());
        equal("Bob",band.pastMembers());
        equal("Guitar",band.instruments());
        equal("https://example.org",band.website());
        equal(true,WikiRegex.musical(band));
        equal(false,WikiRegex.musical(WikiRegex.extract(page("Unrelated","0","A town. [[Category:Towns]]"))));
        equal(false,WikiRegex.musical(WikiRegex.extract(page("Film","0","{{Infobox film\n|genre=Drama\n}}\n[[Category:American films]]"))));
        boolean failed=false;
        try {WikiRegex.extract("<page><title>Bad</title></page>");
        }catch(IllegalArgumentException e){failed=true;
        }
        equal(true,failed);
        System.out.println("WikiRegexChecks: "+checks+" fixed expectations passed");
    }
}
