import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.hadoop.io.LongWritable;
import org.apache.hadoop.io.Text;
import org.apache.spark.api.java.JavaRDD;
import org.apache.spark.api.java.JavaSparkContext;
import org.apache.spark.sql.*;
import org.apache.spark.sql.types.*;

/**
 * Wikipedia dump reader built only from REGEX: no XML parser and no spark-xml.
 * WikiPageInputFormat cuts the bz2 stream into raw {@code <page>...</page>} records,
 * the envelope (id, title, ns, redirect, text) is read with java.util.regex and the
 * wikitext attributes are then extracted by Spark Column regexes in WikiColumns.
 */
public final class WikiDumpReader {
    private static final Pattern REVISION = Pattern.compile("<revision\\b");
    private static final Pattern ID = Pattern.compile("<id>\\s*(\\d+)\\s*</id>");
    private static final Pattern NS = Pattern.compile("<ns>\\s*(-?\\d+)\\s*</ns>");
    private static final Pattern TITLE = Pattern.compile("(?s)<title>(.*?)</title>");
    private static final Pattern REDIRECT = Pattern.compile("(?is)<redirect\\b[^>]*\\btitle=\"([^\"]*)\"");
    private static final Pattern TEXT = Pattern.compile("(?s)<text\\b[^>]*>(.*?)</text\\s*>|<text\\b[^>]*/>");

    /** Spark schema of the envelope; raw_text is still XML-escaped (decoded later, only for candidates). */
    static StructType schema() {
        return new StructType().add("id", DataTypes.LongType, false).add("title", DataTypes.StringType, false)
            .add("ns", DataTypes.LongType, false).add("redirect_title", DataTypes.StringType, true)
            .add("has_revision", DataTypes.BooleanType, false).add("raw_text", DataTypes.StringType, false);
    }

    /** One raw page record to an envelope row; null for non-article namespaces. Malformed records throw. */
    static Row envelope(String page) {
        Matcher revision = REVISION.matcher(page);
        int split = revision.find() ? revision.start() : page.length();
        String head = page.substring(0, split);
        Matcher id = ID.matcher(head), ns = NS.matcher(head), title = TITLE.matcher(head);
        if (!id.find() || !ns.find() || !title.find())
            throw new IllegalArgumentException("Missing Wikipedia page identity");
        if (!ns.group(1).equals("0")) return null;
        Matcher redirect = REDIRECT.matcher(head);
        Matcher text = TEXT.matcher(page);
        boolean hasText = split < page.length() && text.find(split);
        String raw = !hasText || text.group(1) == null ? "" : text.group(1);
        return RowFactory.create(Long.parseLong(id.group(1)), WikiRegex.xml(title.group(1)), 0L,
            redirect.find() ? WikiRegex.xml(redirect.group(1)) : null, split < page.length(), raw);
    }

    static JavaRDD<WikiRegex.Page> read(SparkSession spark, String path) {
        return read(spark, path, List.of());
    }

    static JavaRDD<WikiRegex.Page> read(SparkSession spark, String path, Collection<String> requestedTitles) {
        JavaSparkContext sc = new JavaSparkContext(spark.sparkContext());
        JavaRDD<Row> rows = sc.newAPIHadoopFile(path, WikiPageInputFormat.class, LongWritable.class, Text.class,
                sc.hadoopConfiguration()).map(t -> envelope(t._2.toString())).filter(r -> r != null);
        Dataset<Row> raw = spark.createDataFrame(rows, schema());
        return WikiColumns.project(raw, requestedTitles).javaRDD().map(WikiColumns::page).filter(p -> p != null);
    }
}
