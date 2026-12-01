import java.nio.file.*;
import java.util.*;

 
public class SparkReport {
    public static void main(String[] args)throws Exception {
        if(args.length<2||args.length>3)throw new IllegalArgumentException("<completed-spark-directory> <new-report.md> [--synthetic]");
        if(args.length==3&&!args[2].equals("--synthetic"))throw new IllegalArgumentException("Unknown report option: "+args[2]);
        Path source=Path.of(args[0]),target=Path.of(args[1]);
        if(!Files.isRegularFile(source.resolve("COMPLETE")))throw new IllegalArgumentException("Spark output is incomplete");
        if(target.toAbsolutePath().normalize().startsWith(source.toAbsolutePath().normalize()))throw new IllegalArgumentException("Write report outside Spark output");
        boolean synthetic=args.length==3&&args[2].equals("--synthetic");
        StringBuilder out=new StringBuilder("# Spark: wiki, extrakcia a join\n\n");
        out.append(synthetic?"**Syntetický integračný test; nie je to meranie reálnej Wikipédie.**\n\n":"Dokončený beh nad zvolenými vstupnými súbormi; nie automaticky celá Wikipédia.\n\n");
        out.append("Zdroj výsledkov: `").append(source).append("`.\n\n| Metrika | Hodnota |\n|---|---|\n");
        for(var row:MusicBrainzIndex.readTsv(source.resolve("statistics.tsv"),"metric","value"))out.append("| ").append(row.get("metric")).append(" | ").append(row.get("value")).append(" |\n");
        out.append("\nPríklady pripojených kanonických wiki stránok:\n\n| MusicBrainz URL | Wiki ID | Titul | Žánre | Pôvod |\n|---|---|---|---|---|\n");
        Set<String> seen=new HashSet<>();
        for(Path file:MusicBrainzLuceneData.parts(source,"joined_evidence"))try(var reader=Files.newBufferedReader(file)) {
            String line;
            while((line=reader.readLine())!=null&&seen.size()<10) {
                String[] cells=line.split("\t",-1);
                if(cells.length<14)throw new IllegalArgumentException("Malformed joined evidence");
                if(seen.add(cells[3])){out.append("| ");
                for(int i:new int[]{0,3,4,6,7})out.append(cells[i].replace("|","/")).append(" | ");
                out.append('\n');
                }
            }
            if(seen.size()>=10)break;
        }
        out.append("\nPresné nastavenia: `spark-config.tsv`. Vstupné súbory: `wiki_inputs.tsv`. Schémy: `schemas.tsv`. Nepripojené odkazy: `unresolved_links`. Žánrová MapReduce štatistika: `wiki_genre_counts`.\n");
        Files.createDirectories(target.toAbsolutePath().getParent());
        Files.writeString(target,out,StandardOpenOption.CREATE_NEW);
        System.out.println("Created "+target);
    }
}
