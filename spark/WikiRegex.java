import java.io.Serializable;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.*;

/** Site-specific XML/wikitext REGEX extraction; no XML/HTML/wiki parser. */
public final class WikiRegex {
    public record Page(String id, String title, String redirect, String genres, String origin,
                       String active, String labels, String artists, String released,
                       String categories, String summary, String members, String pastMembers,
                       String instruments, String website, boolean music) implements Serializable {
        public Page(String id,String title,String redirect,String genres,String origin,String active,String labels,String artists,String released,String categories,String summary,String members,String pastMembers,String instruments,String website) {
            this(id,title,redirect,genres,origin,active,labels,artists,released,categories,summary,members,pastMembers,instruments,website,
                (!genres.isBlank()&&(!active.isBlank()||!artists.isBlank()||!members.isBlank()||!labels.isBlank()||!instruments.isBlank()))
                ||Pattern.compile("(?i)\\b(?:musical groups|rock groups|music groups|musicians|singers|bands|albums|composers|rappers|record producers)\\b").matcher(categories).find());
        }
        public String tsv() { return row(id,title,redirect,genres,origin,active,labels,artists,released,categories,summary,members,pastMembers,instruments,website); }
    }
    static String group(String regex, String text) {
        var m = Pattern.compile(regex).matcher(text); return m.find() ? m.group(1) : "";
    }
    // Decode XML exactly once: &amp;lt; is literal &lt;, not a new XML tag.
    static String xml(String s) { return MusicBrainzRegexExtractor.decode(s); }
    public static String key(String title) {
        String s = Normalizer.normalize(title.replace('_',' '), Normalizer.Form.NFC).strip();
        s = s.replaceAll("[\\s\\p{Z}]+", " ");
        if (s.isEmpty()) return s;
        int first = s.codePointAt(0);
        return new String(Character.toChars(Character.toUpperCase(first))) + s.substring(Character.charCount(first));
    }
    public static String urlKey(String value) {
        try {
            URI u = URI.create(value);
            if (!("https".equalsIgnoreCase(u.getScheme()) || "http".equalsIgnoreCase(u.getScheme()))
                || !"en.wikipedia.org".equalsIgnoreCase(u.getHost()) || u.getRawUserInfo()!=null
                || (u.getPort()!=-1 && u.getPort()!=443 && u.getPort()!=80)
                || u.getRawQuery()!=null || !u.getRawPath().startsWith("/wiki/")) return "";
            // '+' is a literal plus in a path, not form-encoded whitespace.
            return key(URLDecoder.decode(u.getRawPath().substring(6).replace("+","%2B"), StandardCharsets.UTF_8));
        } catch (RuntimeException e) { return ""; }
    }
    static String clean(String value) {
        String s = value.replaceAll("(?is)<!--.*?-->|<ref\\b[^>]*>.*?</ref\\s*>|<ref\\b[^>]*/>", "");
        s = s.replaceAll("(?i)\\[\\[(?:File|Image):[^\\n]*?\\]\\]", "");
        s = s.replaceAll("\\[\\[([^]\\n|]+)\\|([^]\\n]+)\\]\\]", "$2").replaceAll("\\[\\[([^]\\n]+)\\]\\]", "$1");
        s = s.replaceAll("(?i)\\{\\{(?:flatlist|ubl|plainlist|hlist)\\s*\\|", "");
        s = s.replaceAll("(?i)\\bclass\\s*=\\s*(?:\"[^\"]*\"|[\\w-]+)\\s*\\|", " ")
            .replaceAll("(?m)^\\s*\\*+\\s*", "; ").replace('|',';');
        // A bounded regex cleanup, not a complete recursive template interpreter.
        for (int i=0;i<5;i++) s=s.replaceAll("\\{\\{[^{}]*}}", " ");
        return s.replaceAll("(?is)<[^>]*>", " ").replaceAll("'{2,5}", "")
            .replaceAll("[{}]", " ").replaceAll("[\\s\\p{Z}]+", " ").strip()
            .replaceAll("^(?:;\\s*)+|(?:;\\s*)+$", "");
    }
    static String field(String text, String name) {
        return clean(group("(?ims)^\\s*\\|\\s*(?:"+name+")\\s*=\\s*(.*?)(?=^\\s*\\|\\s*[\\w ]+\\s*=|^}}|\\z)",text));
    }
    public static Page extract(String page) {
        String head = page.split("<revision\\b",2)[0];
        String id = group("<id>\\s*(\\d+)\\s*</id>",head);
        String title = xml(group("(?s)<title>(.*?)</title>",head));
        String ns = group("<ns>\\s*(\\d+)\\s*</ns>",head);
        if (id.isEmpty() || title.isEmpty() || ns.isEmpty()) throw new IllegalArgumentException("Missing wiki page identity");
        if (!ns.equals("0")) return null;
        String redirect = key(xml(group("(?is)<redirect\\b[^>]*\\btitle=\"([^\"]*)\"",head)));
        redirect = redirect.split("#",2)[0];
        var textMatch=Pattern.compile("(?s)<text\\b[^>]*>(.*?)</text\\s*>|<text\\b[^>]*/>").matcher(page);
        if (!textMatch.find()) throw new IllegalArgumentException("Missing wiki text: "+id);
        String text=xml(textMatch.group(1)==null?"":textMatch.group(1));
        return extractContent(id,title,redirect,text);
    }
    /** Already decoded XML values (decoded from the dump envelope), with REGEX wikitext extraction. */
    public static Page extractContent(String id,String title,String redirect,String text) {
        redirect=redirect==null?"":key(redirect.split("#",2)[0]);
        Set<String> cats=new TreeSet<>();
        var cm=Pattern.compile("(?i)\\[\\[Category:([^]\\n|]+)(?:\\|[^]\\n]*)?\\]\\]").matcher(text);
        while(cm.find()) cats.add(cm.group(1).strip());
        String lead=text.split("(?m)^==",2)[0];
        // Remove balanced templates iteratively before cleaning the introductory text.
        for(int i=0;i<20;i++) lead=lead.replaceAll("(?s)\\{\\{[^{}]*}}", " ");
        lead=clean(lead.replaceAll("(?i)\\[\\[Category:[^]]*\\]\\]", ""));
        if(lead.length()>2000) lead=lead.substring(0,2000);
        return new Page(id,key(title),redirect,field(text,"genre"),field(text,"origin|birth_place"),
            field(text,"years_active"),field(text,"label"),field(text,"artist|associated_acts"),
            field(text,"released"),String.join(";",cats),lead,field(text,"current_members"),
            field(text,"past_members"),field(text,"instruments|instrument"),website(text));
    }
    static String website(String text) {
        String value=group("(?im)^\\s*\\|\\s*website\\s*=\\s*([^\\n]*)",text);
        String url=group("(?i)(https?://[^\\s<>\\[\\]{}|]+)",value);
        if(!url.isEmpty())return url;
        String domain=group("(?i)\\{\\{(?:url|official website)\\s*\\|\\s*(?:1=)?([^}|\\s]+)",value);
        return domain.matches("[A-Za-z0-9.-]+\\.[A-Za-z]{2,}(?:/[^\\s]*)?")?"https://"+domain:"";
    }
    /** Domain selection, not a claim to interpret every Wikipedia template. */
    public static boolean musical(Page page) {
        return page.music();
    }
    public static String row(String... cells) {
        return String.join("\t",Arrays.stream(cells).map(s->s.replaceAll("[\\t\\r\\n]"," ")).toList());
    }
}
