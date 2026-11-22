import org.apache.spark.SparkConf;

/** Project defaults live in Java, not in a PowerShell invocation. */
public final class MusicBrainzSparkSettings {
    public static final int PARTITIONS = 32;
    public static final String MASTER = "local[6]";
    public static final String WIKI_READER = "columns";
    public static SparkConf configuration() {
        return new SparkConf().setAppName("MusicBrainz + relevant EN Wikipedia + Lucene")
            .setMaster(MASTER)
            .set("spark.ui.enabled","false")
            .set("spark.default.parallelism",Integer.toString(PARTITIONS))
            .set("spark.sql.shuffle.partitions",Integer.toString(PARTITIONS))
            .set("spark.sql.session.timeZone","UTC")
            .set("spark.serializer","org.apache.spark.serializer.JavaSerializer")
            .set("spark.driver.maxResultSize","128m")
            .set("spark.executor.memory","1g")
            .set("spark.sql.adaptive.enabled","true");
    }
}
