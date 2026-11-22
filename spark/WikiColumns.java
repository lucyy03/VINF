import java.util.*;
import org.apache.spark.sql.*;
import static org.apache.spark.sql.functions.*;

/** Built-in Catalyst Column regex expressions; no UDF and no Python. */
public final class WikiColumns {
    static final String MUSIC_CATEGORIES="(?i)\\b(?:musical groups|rock groups|music groups|musicians|singers|bands|albums|composers|rappers|record producers)\\b";
    static final String MUSIC_INFOBOX="(?i)\\{\\{\\s*infobox[ _]+(?:musical[ _]+artist|musician|band|album|song|single|record[ _]+label)\\b";
    static Column clean(Column value) {
        Column s=regexp_replace(value,"(?is)<!--.*?-->|<ref\\b[^>]*>.*?</ref\\s*>|<ref\\b[^>]*/>","");
        s=regexp_replace(s,"(?i)\\[\\[(?:File|Image):[^\\n]*?\\]\\]","");
        s=regexp_replace(s,"\\[\\[([^]\\n|]+)\\|([^]\\n]+)\\]\\]","$2");
        s=regexp_replace(s,"\\[\\[([^]\\n]+)\\]\\]","$1");
        s=regexp_replace(s,"(?i)\\{\\{(?:flat\\s*list|ubl|plainlist|hlist|unbulleted list)\\s*\\|","");
        s=regexp_replace(s,"(?i)\\{\\{(?:nowrap|nobold|small|smallcaps)\\s*\\|","");
        String date="(?i)\\{\\{(?:start|birth|end) date(?: and age)?\\s*\\|\\s*(?:(?:df|mf)\\s*=\\s*(?:yes|no|y|n)\\s*\\|\\s*)?";
        s=regexp_replace(s,date+"(\\d{4})\\s*\\|\\s*(\\d{1,2})\\s*\\|\\s*(\\d{1,2})(?:\\|[^{}]*)?}}","$1-$2-$3");
        s=regexp_replace(s,date+"(\\d{4})\\s*\\|\\s*(\\d{1,2})(?:\\|[^{}]*)?}}","$1-$2");
        s=regexp_replace(s,date+"(\\d{4})(?:\\|[^{}]*)?}}","$1");
        s=regexp_replace(s,"(?i)\\bclass\\s*=\\s*(?:\"[^\"]*\"|[\\w-]+)\\s*\\|"," ");
        s=regexp_replace(s,"(?m)^\\s*\\*+\\s*","; ");
        for(int i=0;i<5;i++)s=regexp_replace(s,"\\{\\{[^{}]*}}"," ");
        s=regexp_replace(s,"[|]",";");
        s=regexp_replace(s,"(?is)<[^>]*>"," ");
        s=regexp_replace(s,"'{2,5}|[{}]", " ");
        s=trim(regexp_replace(s,"[\\s\\p{Z}]+"," "));
        return trim(regexp_replace(regexp_replace(s,"\\s*;\\s*(?:;\\s*)*","; "),"^(?:;\\s*)+|(?:;\\s*)+$",""));
    }
    static Column field(String names) {
        return clean(regexp_extract(col("_text"),"(?ims)^\\s*\\|\\s*(?:"+names+")\\s*=\\s*(.*?)(?=^\\s*\\|\\s*[\\w ]+\\s*=|^}}|\\z)",1));
    }
    /** XML character references decoded exactly once; &amp; last so &amp;lt; stays the literal text &lt;. */
    static Column decode(Column value) {
        Column s=regexp_replace(value,"&quot;","\"");
        s=regexp_replace(s,"&apos;","'");
        s=regexp_replace(s,"&lt;","<");
        s=regexp_replace(s,"&gt;",">");
        return regexp_replace(s,"&amp;","&");
    }
    static Dataset<Row> project(Dataset<Row> raw,Collection<String> requestedTitles) {
        // Every page is read. The cheap domain test runs on the still-escaped text (the tested
        // characters are never XML-escaped); only candidates are decoded and cleaned, while every
        // redirect and explicitly requested MB title (including non-music credits) keeps its identity.
        Column candidate=col("raw_text").rlike(MUSIC_INFOBOX).or(col("raw_text").rlike("(?im)^\\s*\\|\\s*(?:genre|years_active|current_members|instrument[s]?)\\s*="))
            .or(col("raw_text").rlike("(?i)\\[\\[Category:[^\\]\\n]*(?:musical groups|rock groups|music groups|musicians|singers|bands|albums|composers|rappers|record producers)"));
        if(!requestedTitles.isEmpty())candidate=candidate.or(regexp_replace(col("title"),"_"," ").isin(requestedTitles.toArray()));
        Dataset<Row> text=raw.withColumn("_candidate",candidate)
            .withColumn("_text",when(col("_candidate"),decode(col("raw_text"))).otherwise(lit("")));
        Map<String,String> fields=new LinkedHashMap<>();
        fields.put("genres","genre");fields.put("origin","origin|birth_place");fields.put("active","years_active");
        fields.put("labels","label");fields.put("artists","artist|associated_acts");fields.put("released","released");
        fields.put("members","current_members");fields.put("pastMembers","past_members");fields.put("instruments","instruments|instrument");
        for(var f:fields.entrySet())text=text.withColumn(f.getKey(),when(col("_candidate"),field(f.getValue())).otherwise(lit("")));
        Column categories=concat_ws(";",array_sort(array_distinct(regexp_extract_all(col("_text"),lit("(?i)\\[\\[Category:([^]\\n|]+)(?:\\|[^]\\n]*)?\\]\\]"),lit(1)))));
        text=text.withColumn("categories",when(col("_candidate"),categories).otherwise(lit("")));
        Column lead=regexp_extract(col("_text"),"(?s)\\A(.*?)(?m:^==|\\z)",1);
        for(int i=0;i<20;i++)lead=regexp_replace(lead,"(?s)\\{\\{[^{}]*}}"," ");
        lead=clean(regexp_replace(lead,"(?i)\\[\\[Category:[^]]*\\]\\]",""));
        text=text.withColumn("summary",when(col("_candidate"),substring(lead,1,2000)).otherwise(lit("")));
        Column websiteValue=regexp_extract(col("_text"),"(?im)^\\s*\\|\\s*website\\s*=\\s*([^\\n]*)",1);
        Column url=regexp_extract(websiteValue,"(?i)(https?://[^\\s<>\\[\\]{}|]+)",1);
        Column domain=regexp_extract(websiteValue,"(?i)\\{\\{(?:url|official website)\\s*\\|\\s*(?:1=)?([^}|\\s]+)",1);
        text=text.withColumn("website",when(col("_candidate"),when(length(url).gt(0),url)
            .when(domain.rlike("^[A-Za-z0-9.-]+\\.[A-Za-z]{2,}(?:/[^\\s]*)?$"),concat(lit("https://"),domain)).otherwise(lit(""))).otherwise(lit("")));
        Column attributes=length(col("genres")).gt(0).and(length(concat(col("active"),col("artists"),col("members"),col("labels"),col("instruments"))).gt(0));
        text=text.withColumn("musical",col("_text").rlike(MUSIC_INFOBOX).or(attributes).or(col("categories").rlike(MUSIC_CATEGORIES)));
        return text.select(col("id"),col("title"),col("ns"),col("redirect_title"),col("has_revision"),col("genres"),col("origin"),col("active"),col("labels"),col("artists"),
            col("released"),col("categories"),col("summary"),col("members"),col("pastMembers"),col("instruments"),col("website"),col("musical"));
    }
    static WikiRegex.Page page(Row row) {
        Long ns=row.getAs("ns"),id=row.getAs("id");String title=row.getAs("title");
        if(ns==null||id==null||title==null)throw new IllegalArgumentException("Missing Wikipedia identity");
        if(ns!=0)return null;
        if(!Boolean.TRUE.equals(row.getAs("has_revision")))throw new IllegalArgumentException("Missing revision: "+id);
        String redirect=row.getAs("redirect_title");
        return new WikiRegex.Page(Long.toString(id),WikiRegex.key(title),redirect==null?"":WikiRegex.key(redirect.split("#",2)[0]),
            row.getAs("genres"),row.getAs("origin"),row.getAs("active"),row.getAs("labels"),row.getAs("artists"),row.getAs("released"),
            row.getAs("categories"),row.getAs("summary"),row.getAs("members"),row.getAs("pastMembers"),row.getAs("instruments"),row.getAs("website"),Boolean.TRUE.equals(row.getAs("musical")));
    }
}
