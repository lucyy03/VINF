import java.io.*;
import java.util.*;

/** Validates the complete download certificate against concrete Spark input files. */
public final class FullDumpManifest {
    public static String verify(String manifest,String certificate,Map<String,Long> actual)throws IOException {
        Map<String,String> marker=new HashMap<>();
        for(String line:certificate.lines().toList()) {
            String[] cells=line.split("\t",-1);if(cells.length!=2||marker.put(cells[0],cells[1])!=null)throw new IOException("Malformed full snapshot certificate");
        }
        String snapshot=marker.getOrDefault("snapshot","");
        if(!snapshot.matches("20[0-9]{6}"))throw new IOException("Missing pinned snapshot");
        Map<String,Long> expected=new TreeMap<>();
        for(String line:manifest.lines().skip(1).toList()) {
            String[] cells=line.split("\t",-1);
            if(cells.length<5||!cells[0].matches("enwiki-"+snapshot+"-pages-articles-multistream\\d+\\.xml-p\\d+p\\d+\\.bz2")
                ||!cells[2].matches("[a-f0-9]{40}")||!cells[3].matches("[a-f0-9]{64}")
                ||!cells[4].equals("https://dumps.wikimedia.org/enwiki/"+snapshot+"/"+cells[0]))throw new IOException("Malformed/non-official manifest row");
            try {if(expected.put(cells[0],Long.parseLong(cells[1]))!=null)throw new IOException("Duplicate manifest file");}
            catch(NumberFormatException e){throw new IOException("Invalid byte size",e);}
        }
        long bytes=expected.values().stream().mapToLong(Long::longValue).sum();
        if(expected.size()<3||!Integer.toString(expected.size()).equals(marker.get("shards"))||!Long.toString(bytes).equals(marker.get("bytes"))||!expected.equals(actual))
            throw new IOException("Incomplete/mixed snapshot: certificate, manifest and actual input must match exactly");
        return snapshot;
    }
}
