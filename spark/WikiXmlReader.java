import org.apache.spark.api.java.JavaRDD;
import org.apache.spark.sql.*;
import org.apache.spark.sql.types.*;

/** spark-xml reads the XML envelope; musical/wikitext attributes remain REGEX. */
public final class WikiXmlReader {
    static StructType schema() {
        StructType text = new StructType().add("_VALUE",DataTypes.StringType,true)
            .add("_space",DataTypes.StringType,true).add("_bytes",DataTypes.LongType,true);
        StructType revision = new StructType().add("text",text,true);
        return new StructType().add("title",DataTypes.StringType,true)
            .add("ns",DataTypes.LongType,true).add("id",DataTypes.LongType,true)
            .add("redirect",new StructType().add("_title",DataTypes.StringType,true),true)
            .add("revision",revision,true).add("_corrupt_record",DataTypes.StringType,true);
    }
    static WikiRegex.Page extract(Row row) {
        if(row.getAs("_corrupt_record")!=null)throw new IllegalArgumentException("Corrupt Wikipedia XML record");
        Long ns=row.getAs("ns"),id=row.getAs("id");String title=row.getAs("title");
        if(ns==null||id==null||title==null)throw new IllegalArgumentException("Missing Wikipedia identity");
        if(ns!=0)return null;
        Row redirect=row.getAs("redirect"),revision=row.getAs("revision");
        if(revision==null)throw new IllegalArgumentException("Missing revision: "+id);
        Row text=revision.getAs("text");
        String content=text==null?"":text.getAs("_VALUE");
        return WikiRegex.extractContent(Long.toString(id),title,
            redirect==null?"":redirect.getAs("_title"),content==null?"":content);
    }
    static JavaRDD<WikiRegex.Page> read(SparkSession spark,String path) {
        return read(spark,path,java.util.List.of());
    }
    static JavaRDD<WikiRegex.Page> read(SparkSession spark,String path,java.util.Collection<String> requestedTitles) {
        Dataset<Row> raw=spark.read().format("xml").option("rowTag","page")
            .option("mode","PERMISSIVE").option("columnNameOfCorruptRecord","_corrupt_record")
            .option("ignoreSurroundingSpaces","false").schema(schema()).load(path);
        return WikiColumns.project(raw,requestedTitles).javaRDD().map(WikiColumns::page).filter(java.util.Objects::nonNull);
    }
}
