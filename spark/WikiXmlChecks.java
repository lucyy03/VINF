import java.nio.file.*;
import org.apache.spark.sql.SparkSession;

/** Real spark-xml schema tests, including its corrupt-record field. */
public class WikiXmlChecks {
    static void equal(Object expected,Object actual){if(!java.util.Objects.equals(expected,actual))throw new AssertionError(expected+" != "+actual);}
    public static void main(String[] args)throws Exception {
        Path file=Files.createTempFile("wiki-xml-checks-",".xml");
        try(SparkSession spark=SparkSession.builder().config(MusicBrainzSparkSettings.configuration()).getOrCreate()) {
            spark.sparkContext().setLogLevel("WARN");
            Files.writeString(file,"<mediawiki><page><title>A &amp; B</title><ns>0</ns><id>10</id><revision><text xml:space=\"preserve\">{{Infobox musical artist\n|genre=[[Rock]]\n|current_members=[[Alice]]\n}}\nA band.</text></revision></page><page><title>Talk:A</title><ns>1</ns><id>11</id><revision><text>Talk</text></revision></page></mediawiki>");
            var pages=WikiXmlReader.read(spark,file.toUri().toString()).collect();
            equal(1,pages.size());equal("A & B",pages.get(0).title());equal("Rock",pages.get(0).genres());equal("Alice",pages.get(0).members());
            equal(true,java.util.Arrays.asList(WikiXmlReader.schema().fieldNames()).contains("_corrupt_record"));
            Files.writeString(file,"<mediawiki><page><title>Band</title><ns>0</ns><id>20</id><revision><text xml:space=\"preserve\">{{Infobox musical artist\n|genre={{flat list|\n* [[Art rock]]\n* [[Alternative rock]]\n}}\n|current_members=[[Alice]]\n|past_members=[[Bob]]\n|instruments=[[Guitar]]\n|website={{URL|example.org}}\n|released={{Start date|df=yes|1997|5|21}}\n}}\n'''Band''' is a band.\n[[Category:English rock groups]]</text></revision></page><page><title>Town</title><ns>0</ns><id>21</id><revision><text>A town. [[Category:Towns]]</text></revision></page><page><title>Historical Person</title><ns>0</ns><id>22</id><revision><text>A credited person.</text></revision></page></mediawiki>");
            var projected=WikiXmlReader.read(spark,file.toUri().toString(),java.util.List.of("Historical Person")).collect();
            var band=projected.stream().filter(p->p.title().equals("Band")).findFirst().orElseThrow();
            equal("Art rock; Alternative rock",band.genres());equal("Alice",band.members());equal("Bob",band.pastMembers());
            equal("1997-5-21",band.released());equal("Guitar",band.instruments());equal("https://example.org",band.website());equal(true,band.music());equal("English rock groups",band.categories());
            equal(false,projected.stream().filter(p->p.title().equals("Town")).findFirst().orElseThrow().music());
            equal("A credited person.",projected.stream().filter(p->p.title().equals("Historical Person")).findFirst().orElseThrow().summary());
            Files.writeString(file,"<mediawiki><page><title>Bad</title><ns>0</ns><id>not-a-number</id><revision><text>Text</text></revision></page></mediawiki>");
            var raw=spark.read().format("xml").option("rowTag","page").schema(WikiXmlReader.schema()).load(file.toUri().toString()).collectAsList();
            boolean rejected=false;try{WikiXmlReader.extract(raw.get(0));}catch(IllegalArgumentException e){rejected=true;}
            equal(true,rejected);
            System.out.println("WikiXmlChecks: XML envelope, Unicode/entity decode, namespace, REGEX attributes and malformed record rejection passed");
        } finally {Files.deleteIfExists(file);}
    }
}
