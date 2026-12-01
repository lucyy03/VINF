import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.regex.*;

 
public class WikiFullDownload {
    static List<List<String>> plan(String snapshot,String listing,String checksums) throws IOException {
        if(!snapshot.matches("20[0-9]{6}"))throw new IOException("Invalid snapshot");
        if(!Pattern.compile("\"articlesmultistreamdump\"\\s*:\\s*\\{\\s*\"status\"\\s*:\\s*\"done\"").matcher(listing).find())throw new IOException("Official multistream dump job is not done");
        Map<String,String> sums=new HashMap<>();
        var sum=Pattern.compile("(?m)^([a-fA-F0-9]{40})\\s+\\*?(\\S+)\\s*$").matcher(checksums);
        while(sum.find())sums.put(sum.group(2),sum.group(1).toLowerCase(Locale.ROOT));
        var found=new TreeMap<Long,List<String>>();
        var links=Pattern.compile("\"(enwiki-"+snapshot+"-pages-articles-multistream\\d+\\.xml-p(\\d+)p(\\d+)\\.bz2)\"\\s*:\\s*\\{([^{}]*)\\}").matcher(listing);
        while(links.find()) {
            String name=links.group(1);
            var size=Pattern.compile("\"size\"\\s*:\\s*(\\d+)").matcher(links.group(4));
            if(!size.find())throw new IOException("Missing official byte size: "+name);
            long start=Long.parseLong(links.group(2));
            if(found.put(start,List.of(name,size.group(1),sums.getOrDefault(name,""),"https://dumps.wikimedia.org/enwiki/"+snapshot+"/"+name,links.group(2),links.group(3)))!=null)throw new IOException("Duplicate range");
        }
        if(found.size()<3)throw new IOException("Full snapshot plan has too few shards");
        long previous=0;
        for(var row:found.values()) {
            long start=Long.parseLong(row.get(4)),end=Long.parseLong(row.get(5));
            if(start!=previous+1||end<start)throw new IOException("Gap/overlap in official page ranges at "+row.get(0));
            previous=end;
        }
        return new ArrayList<>(found.values());
    }
    static void atomic(Path path,String text)throws IOException {
        Path part=path.resolveSibling(path.getFileName()+".writing");
        Files.writeString(part,text);
        Files.move(part,path,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
    }
    public static void main(String[] args)throws Exception {
        if(args.length==0)throw new IllegalArgumentException("<snapshot-directory> [--plan-only]");
        Path root=Path.of(args[0]);
        Files.createDirectories(root);
        try(var channel=java.nio.channels.FileChannel.open(root.resolve("download.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE);
            var lock=channel.tryLock()) {
            if(lock==null)throw new IOException("Another downloader is already running for this snapshot");
            run(args);
        }
    }
    static void run(String[] args)throws Exception {
        if(args.length<1||args.length>2)throw new IllegalArgumentException("<new-snapshot-directory> [--plan-only]");
        boolean planOnly=args.length==2&&args[1].equals("--plan-only");
        if(args.length==2&&!planOnly)throw new IllegalArgumentException("Unknown option");
        Path root=Path.of(args[0]);
        Files.createDirectories(root);
        Path snapshotFile=root.resolve("snapshot.txt");
        String snapshot;
        if(Files.exists(snapshotFile))snapshot=Files.readString(snapshotFile).strip();
        else {
            String rss=WikiDumpDownload.text(WikiDumpDownload.BASE+"enwiki-latest-pages-articles-multistream.xml.bz2-rss.xml");
            var match=Pattern.compile("/enwiki/(20[0-9]{6})").matcher(rss);
            if(!match.find())throw new IOException("Cannot pin latest snapshot");
            snapshot=match.group(1);
            Files.writeString(snapshotFile,snapshot+"\n",StandardOpenOption.CREATE_NEW);
        }
        String base="https://dumps.wikimedia.org/enwiki/"+snapshot+"/";
        Path planFile=root.resolve("download-plan.tsv");
        if(!Files.exists(planFile)) {
            String listing=WikiDumpDownload.text(base+"dumpstatus.json"),sums=WikiDumpDownload.text(base+"enwiki-"+snapshot+"-sha1sums.txt");
            var plan=plan(snapshot,listing,sums);
            Files.writeString(root.resolve("official-dumpstatus.json"),listing);
            Files.writeString(root.resolve("official-sha1sums.txt"),sums);
            MusicBrainzLuceneData.tsv(planFile,List.of("file","bytes","sha1","source_url","first_page_id","last_page_id"),plan);
        }
        var rows=MusicBrainzIndex.readTsv(planFile,"file","bytes","sha1","source_url","first_page_id","last_page_id");
         
        var original=plan(snapshot,Files.readString(root.resolve("official-dumpstatus.json")),Files.readString(root.resolve("official-sha1sums.txt")));
        if(!original.equals(rows.stream().map(r->List.of(r.get("file"),r.get("bytes"),r.get("sha1"),r.get("source_url"),r.get("first_page_id"),r.get("last_page_id"))).toList()))throw new IOException("Saved plan is incomplete/modified");
        long bytes=rows.stream().mapToLong(r->Long.parseLong(r.get("bytes"))).sum();
        System.out.println("Snapshot "+snapshot+": ALL "+rows.size()+" non-overlapping shards, "+bytes+" compressed bytes");
        long missing=rows.stream().filter(r->r.get("sha1").isEmpty()).count();
        if(missing>0)System.out.println("Official SHA-1 not published for "+missing+" XML shards in saved official manifest; verify official byte lengths and record local SHA-1/SHA-256. This is NOT an official checksum verification.");
        if(planOnly)return;
        List<List<?>> manifest=new ArrayList<>();
        int number=0;
        Map<String,String> recorded=new HashMap<>();
        if(Files.exists(root.resolve("download-manifest.tsv")))for(var record:MusicBrainzIndex.readTsv(root.resolve("download-manifest.tsv"),"file","sha256"))recorded.put(record.get("file"),record.get("sha256"));
        for(var row:rows) {
            String name=row.get("file");
            Path file=root.resolve(name),partial=root.resolve(name+".partial");
            long size=Long.parseLong(row.get("bytes"));
            if(!Files.isRegularFile(file)) {
                if(Files.getFileStore(root).getUsableSpace()<size+10L*1024*1024*1024)throw new IOException("Less than 10 GiB reserve; free disk space before resuming");
                Exception failure=null;
                for(int attempt=1;attempt<=4;attempt++)try {
                    System.out.println(Instant.now()+" download "+(number+1)+"/"+rows.size()+" "+name+" attempt "+attempt);
                    try(var input=WikiDumpDownload.open(row.get("source_url"));var output=Files.newOutputStream(partial)){input.transferTo(output);
                    }
                    if(Files.size(partial)!=size||(!row.get("sha1").isEmpty()&&!WikiDumpDownload.hashes(partial).get(0).equals(row.get("sha1"))))throw new IOException("Downloaded size/SHA-1 mismatch: "+name);
                    Files.move(partial,file,StandardCopyOption.ATOMIC_MOVE);
                    failure=null;
                    break;
                } catch(Exception e){failure=e;
                System.err.println(e);
                }
                if(failure!=null)throw failure;
            }
            var hashes=WikiDumpDownload.hashes(file);
            if(recorded.containsKey(name)&&!recorded.get(name).equals(hashes.get(1)))throw new IOException("Local SHA-256 changed since previous download: "+name);
            if(Files.size(file)!=size||(!row.get("sha1").isEmpty()&&!hashes.get(0).equals(row.get("sha1"))))throw new IOException("Existing shard mismatch: "+file);
            manifest.add(List.of(name,size,hashes.get(0),hashes.get(1),row.get("source_url"),row.get("sha1").isEmpty()?"not-published-in-official-manifest":"verified"));
            StringBuilder current=new StringBuilder("file\tbytes\tsha1\tsha256\tsource_url\tofficial_sha1_status\n");
            for(var item:manifest)current.append(String.join("\t",item.stream().map(Object::toString).toList())).append('\n');
            atomic(root.resolve("download-manifest.tsv"),current.toString());
            number++;
            System.out.println("Verified "+number+"/"+rows.size()+" "+name);
        }
        atomic(root.resolve("FULL-DUMP-COMPLETE"),"snapshot\t"+snapshot+"\nshards\t"+rows.size()+"\nbytes\t"+bytes+"\n");
        System.out.println("ALL SHARDS DOWNLOADED AND VERIFIED");
    }
}
