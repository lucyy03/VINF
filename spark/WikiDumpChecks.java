import java.nio.file.*;
import java.util.*;
import org.apache.spark.sql.SparkSession;

/** Real Spark run of the regex-only dump reader (no XML parser): envelope regex + Column regexes. */
public class WikiDumpChecks {
    static void equal(Object expected,Object actual){if(!Objects.equals(expected,actual))throw new AssertionError(expected+" != "+actual);}
    static void raises(Runnable r){try{r.run();}catch(IllegalArgumentException e){return;}throw new AssertionError("Malformed record accepted");}
    public static void main(String[] args)throws Exception {
        // Envelope regexes, no Spark needed.
        var row=WikiDumpReader.envelope("<page><title>A &amp; B</title><ns>0</ns><id>10</id><revision><text xml:space=\"preserve\">x &lt;b&gt;</text></revision></page>");
        equal("A & B",row.getString(1));equal(10L,row.getLong(0));equal("x &lt;b&gt;",row.getString(5));equal(true,row.getBoolean(4));
        equal(null,WikiDumpReader.envelope("<page><title>Talk:A</title><ns>1</ns><id>11</id><revision><text>Talk</text></revision></page>"));
        var redirect=WikiDumpReader.envelope("<page><title>R</title><ns>0</ns><id>12</id><redirect title=\"Target page\" /><revision><text>#REDIRECT [[Target page]]</text></revision></page>");
        equal("Target page",redirect.getString(3));
        equal(false,WikiDumpReader.envelope("<page><title>NoRev</title><ns>0</ns><id>13</id></page>").getBoolean(4));
        raises(()->WikiDumpReader.envelope("<page><title>NoId</title><ns>0</ns><revision><text>t</text></revision></page>"));
        Path file=Files.createTempFile("wiki-dump-checks-",".xml");
        try(SparkSession spark=SparkSession.builder().config(MusicBrainzSparkSettings.configuration()).getOrCreate()) {
            spark.sparkContext().setLogLevel("WARN");
            Files.writeString(file,"<mediawiki><page><title>Band</title><ns>0</ns><id>20</id><revision><text xml:space=\"preserve\">{{Infobox musical artist\n|genre={{flat list|\n* [[Art rock]]\n* [[Alternative rock]]\n}}\n|current_members=[[Alice]]\n|past_members=[[Bob]]\n|instruments=[[Guitar]]\n|website={{URL|example.org}}\n|released={{Start date|df=yes|1997|5|21}}\n|label=[[Sony &amp; BMG]]\n}}\n'''Band''' is a band.\n[[Category:English rock groups]]</text></revision></page><page><title>Town</title><ns>0</ns><id>21</id><revision><text>A town. [[Category:Towns]]</text></revision></page><page><title>Historical Person</title><ns>0</ns><id>22</id><revision><text>A credited person.</text></revision></page><page><title>Talk:Band</title><ns>1</ns><id>23</id><revision><text>Talk</text></revision></page></mediawiki>");
            var pages=WikiDumpReader.read(spark,file.toUri().toString(),List.of("Historical Person")).collect();
            equal(3,pages.size());
            var band=pages.stream().filter(p->p.title().equals("Band")).findFirst().orElseThrow();
            equal("Art rock; Alternative rock",band.genres());equal("Alice",band.members());equal("Bob",band.pastMembers());
            equal("1997-5-21",band.released());equal("Guitar",band.instruments());equal("https://example.org",band.website());
            equal("Sony & BMG",band.labels());equal(true,band.music());equal("English rock groups",band.categories());
            equal(false,pages.stream().filter(p->p.title().equals("Town")).findFirst().orElseThrow().music());
            equal("A credited person.",pages.stream().filter(p->p.title().equals("Historical Person")).findFirst().orElseThrow().summary());
            System.out.println("WikiDumpChecks: regex page envelope, namespace filter, redirect, XML entity decode, Column regex attributes and malformed record rejection passed");
        } finally {Files.deleteIfExists(file);}
    }
}
