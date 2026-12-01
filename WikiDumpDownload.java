import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.security.*;
import java.time.Duration;
import java.util.*;
import java.util.regex.*;

 
public class WikiDumpDownload {
    static final String BASE="https://dumps.wikimedia.org/enwiki/latest/";
    static final HttpClient CLIENT=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(60)).followRedirects(HttpClient.Redirect.NORMAL).build();
    static InputStream open(String url)throws Exception {
        var request=HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(30))
            .header("User-Agent","MusicBrainzWikiCourseProject/1.0 (educational dump download)").GET().build();
        var result=CLIENT.send(request,HttpResponse.BodyHandlers.ofInputStream());
        if(result.statusCode()!=200){result.body().close();
        throw new IOException("HTTP "+result.statusCode()+" for "+url);
        }
        return result.body();
    }
    static String text(String url)throws Exception {try(var in=open(url)){return new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
    }}
    static List<String> hashes(Path file)throws Exception {
        var sha1=MessageDigest.getInstance("SHA-1");
        var sha256=MessageDigest.getInstance("SHA-256");
        try(var in=Files.newInputStream(file)){byte[] block=new byte[1024*1024];
        int n;
        while((n=in.read(block))!=-1){sha1.update(block,0,n);
        sha256.update(block,0,n);
        }}
        return List.of(HexFormat.of().formatHex(sha1.digest()),HexFormat.of().formatHex(sha256.digest()));
    }
    public static void main(String[] args)throws Exception {
        if(args.length==2&&args[0].equals("--verify-existing")) {
            Path root=Path.of(args[1]);
            int count=0;
            for(var row:MusicBrainzIndex.readTsv(root.resolve("download-manifest.tsv"),"file","bytes","sha1","sha256","source_url")) {
                if(!row.get("source_url").startsWith(BASE)||!row.get("file").matches("enwiki-latest-pages-articles-multistream\\d+\\.xml-p\\d+p\\d+\\.bz2"))throw new IOException("Non-official/unsafe manifest entry");
                Path file=root.resolve(row.get("file"));
                var actual=hashes(file);
                if(Files.size(file)!=Long.parseLong(row.get("bytes"))||!actual.equals(List.of(row.get("sha1"),row.get("sha256"))))throw new IOException("Manifest mismatch: "+file);
                count++;
            }
            if(count==0)throw new IOException("Empty dump manifest");
            System.out.println("Verified "+count+" existing official dump shards against recorded SHA-1, SHA-256 and byte lengths");
            return;
        }
        if(args.length<1||args.length>2)throw new IllegalArgumentException("<output-directory> [shard-count] OR --verify-existing <directory>");
        Path root=Path.of(args[0]);
        int count=args.length==2?Integer.parseInt(args[1]):2;
        if(count<1)throw new IllegalArgumentException("Positive shard count required");
        Files.createDirectories(root);
        var names=new TreeMap<Long,String>();
        var matcher=Pattern.compile("href=\"(enwiki-latest-pages-articles-multistream\\d+\\.xml-p(\\d+)p\\d+\\.bz2)\"").matcher(text(BASE));
        while(matcher.find())names.put(Long.parseLong(matcher.group(2)),matcher.group(1));
        if(names.size()<count)throw new IOException("Not enough official non-overlapping shards");
        Map<String,String> sums=new HashMap<>();
        matcher=Pattern.compile("(?m)^([a-fA-F0-9]{40})\\s+\\*?(\\S+)\\s*$").matcher(text(BASE+"enwiki-latest-sha1sums.txt"));
        while(matcher.find())sums.put(matcher.group(2).replaceFirst("^enwiki-\\d{8}-","enwiki-latest-"),matcher.group(1).toLowerCase(Locale.ROOT));
        List<List<?>> manifest=new ArrayList<>();
        for(String name:names.values().stream().limit(count).toList()) {
            if(!sums.containsKey(name))throw new IOException("Missing official checksum for "+name);
            Path target=root.resolve(name),partial=root.resolve(name+".partial");
            Path candidate=target;
            if(!Files.exists(target)){System.out.println("Downloading "+BASE+name);
            try(var in=open(BASE+name);var out=Files.newOutputStream(partial)){in.transferTo(out);
            }candidate=partial;
            }
            var actual=hashes(candidate);
            if(!actual.get(0).equals(sums.get(name)))throw new IOException("Checksum mismatch; not published: "+candidate+". Keep older snapshots separately if latest has rotated.");
            if(candidate.equals(partial))Files.move(partial,target);
            manifest.add(List.of(name,Files.size(target),actual.get(0),actual.get(1),BASE+name));
        }
        MusicBrainzLuceneData.tsv(root.resolve("download-manifest.tsv"),List.of("file","bytes","sha1","sha256","source_url"),manifest);
    }
}
