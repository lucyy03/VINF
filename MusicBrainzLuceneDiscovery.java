import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.apache.lucene.document.*;
import org.apache.lucene.index.Term;
import org.apache.lucene.queries.mlt.MoreLikeThis;
import org.apache.lucene.queryparser.classic.*;
import org.apache.lucene.search.*;

/** Student-sized content-based artist recommendations, with inspectable features. */
public final class MusicBrainzLuceneDiscovery {
    static final String PROFILE="similarity_profile";
    static String normalized(String value) {return String.join(" ",MusicBrainzIndex.tokenize(value));}
    static Set<String> features(MusicBrainzLuceneData.Entity entity) {
        Set<String> result=new TreeSet<>();
        for(String field:List.of("genres","wiki_genres"))for(String value:entity.values(field)) {
            for(String tag:value.split("[;,]")) {
                String name=normalized(tag);
                if(!name.isEmpty()&&name.length()<=100)result.add("genre:"+name);
            }
            for(String word:MusicBrainzIndex.tokenize(value))if(word.length()>2&&!Set.of("and","the","music","genre","genres","class","nowraplinks").contains(word))result.add("term:"+word);
        }
        return result;
    }
    static String encode(String feature) {return "f"+HexFormat.of().formatHex(feature.getBytes(StandardCharsets.UTF_8));}
    static void add(Document doc,MusicBrainzLuceneData.Entity entity) {
        doc.add(new StringField("name_key",normalized(entity.first("name")),Field.Store.NO));
        if(!entity.first("entity_type").equals("artist"))return;
        List<String> profile=new ArrayList<>();
        for(String feature:features(entity)) {
            doc.add(new StringField("similarity_feature",feature,Field.Store.YES));
            int weight=feature.startsWith("genre:")?3:1;
            for(int i=0;i<weight;i++)profile.add(encode(feature));
        }
        if(profile.isEmpty())return;
        FieldType type=new FieldType(TextField.TYPE_STORED);type.setStoreTermVectors(true);type.freeze();
        doc.add(new Field(PROFILE,String.join(" ",profile),type));
    }
    static QueryParser musicParser(org.apache.lucene.analysis.Analyzer analyzer) {
        Map<String,Float> weights=new LinkedHashMap<>();
        weights.put("name",10f);weights.put("artist_credit",5f);weights.put("genres",2f);
        weights.put("wiki_title",2f);weights.put("wiki_genres",2f);
        weights.put("wiki_artists",2f);weights.put("wiki_origin",1f);weights.put("wiki_labels",1f);
        weights.put("wiki_instruments",1f);weights.put("wiki_years_active",1f);weights.put("wiki_released",1f);
        weights.put("wiki_current_members",1f);weights.put("wiki_past_members",1f);
        weights.put("wiki_summary",.35f);weights.put("wiki_categories",.2f);
        return new MultiFieldQueryParser(weights.keySet().toArray(String[]::new),analyzer,weights);
    }
    /** Boost a complete indexed title together with an artist-credit match in the query. */
    static Query boostExactTitleAndArtist(Query original,String text,org.apache.lucene.analysis.Analyzer analyzer) throws Exception {
        String normalized=normalized(text);
        if(normalized.isBlank())return original;
        String[] tokens=normalized.split(" ");
        if(tokens.length<2 || tokens.length>12)return original;
        var titles=new BooleanQuery.Builder();
        for(int i=0;i<tokens.length;i++)for(int j=i+1;j<=tokens.length;j++)
            titles.add(new TermQuery(new Term("name_key",String.join(" ",Arrays.copyOfRange(tokens,i,j)))),BooleanClause.Occur.SHOULD);
        var artistParser=new QueryParser("artist_credit",analyzer);artistParser.setDefaultOperator(QueryParser.Operator.OR);
        Query artist=artistParser.parse(QueryParser.escape(text));
        Query both=new BooleanQuery.Builder().add(new ConstantScoreQuery(titles.build()),BooleanClause.Occur.MUST)
            .add(new ConstantScoreQuery(artist),BooleanClause.Occur.MUST).build();
        return new BooleanQuery.Builder().add(original,BooleanClause.Occur.MUST)
            .add(new BoostQuery(both,40f),BooleanClause.Occur.SHOULD).build();
    }
    static int seed(MusicBrainzLucene index,String text) throws IOException {
        String field=text.startsWith("https://musicbrainz.org/")?"source_url":"name_key";
        Query lookup=new BooleanQuery.Builder().add(new TermQuery(new Term("entity_type","artist")),BooleanClause.Occur.FILTER)
            .add(new TermQuery(new Term(field,field.equals("name_key")?normalized(text):text)),BooleanClause.Occur.MUST).build();
        var hits=index.searcher.search(lookup,2).scoreDocs;
        if(hits.length==0)throw new IllegalArgumentException("Artist not found (use exact name or MusicBrainz artist URL): "+text);
        if(hits.length>1)throw new IllegalArgumentException("Ambiguous artist name; use its MusicBrainz URL");
        return hits[0].doc;
    }
    static MusicBrainzLucene.Result similar(MusicBrainzLucene index,String text,int top) throws Exception {
        int id=seed(index,text);var stored=index.searcher.storedFields().document(id);
        if(stored.get(PROFILE)==null||stored.get(PROFILE).isBlank())
            throw new IllegalArgumentException("Artist has no genre profile, or index needs rebuilding with similarity support");
        MoreLikeThis mlt=new MoreLikeThis(index.reader);mlt.setAnalyzer(index.analyzer);
        mlt.setFieldNames(new String[]{PROFILE});mlt.setMinTermFreq(1);mlt.setMinDocFreq(2);
        mlt.setMaxQueryTerms(30);mlt.setBoost(true);
        var builder=new BooleanQuery.Builder().add(mlt.like(id),BooleanClause.Occur.MUST)
            .add(new TermQuery(new Term("entity_type","artist")),BooleanClause.Occur.FILTER)
            .add(new TermQuery(new Term("source_url",stored.get("source_url"))),BooleanClause.Occur.MUST_NOT);
        String kind=normalized(java.util.Objects.toString(stored.get("musicbrainz_type"),""));
        if(Set.of("group","person").contains(kind))builder.add(new TermQuery(new Term("musicbrainz_type",kind)),BooleanClause.Occur.FILTER);
        return index.search(builder.build(),top);
    }
    static String shared(MusicBrainzLucene index,String seed,String candidate) throws Exception {
        Set<String> source=new TreeSet<>(Arrays.asList(index.searcher.storedFields().document(seed(index,seed)).getValues("similarity_feature")));
        int target=seed(index,candidate);
        source.retainAll(Arrays.asList(index.searcher.storedFields().document(target).getValues("similarity_feature")));
        return String.join(";",source);
    }
}
