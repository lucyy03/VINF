import java.nio.file.*;
import java.util.*;

/** Existing TF-IDF implementation, fed the same Spark entities as Java Lucene. */
public class LegacySparkComparison {
    public static void main(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException("baseline.tsv queries.tsv output.tsv");
        MusicBrainzIndex index = new MusicBrainzIndex();
        for (var r : MusicBrainzIndex.readTsv(Path.of(args[0]), "page_id", "source_url", "text"))
            index.add(r.get("page_id"), r.get("source_url"), r.get("entity_type"), r.get("name"),
                r.get("artist_credit"), r.get("format"), r.get("text"));
        StringBuilder out = new StringBuilder("query_id\tmethod\trank\tscore\tsource_url\tsearch_ms\n");
        for (var r : MusicBrainzIndex.readTsv(Path.of(args[1]), "query_id", "query")) {
            for (var method : MusicBrainzIndex.Method.values()) {
                // Warm up separately; no JVM/index loading in the measured interval.
                index.search(r.get("query"), method, true, 10, MusicBrainzIndex.Ranking.COSINE);
                double[] times = new double[5];
                java.util.List<MusicBrainzIndex.Hit> hits = java.util.List.of();
                for (int trial = 0; trial < times.length; trial++) {
                    long start = System.nanoTime();
                    hits = index.search(r.get("query"), method, true, 10, MusicBrainzIndex.Ranking.COSINE);
                    times[trial] = (System.nanoTime() - start) / 1e6;
                }
                Arrays.sort(times);
                double ms = times[2];
                int rank = 0;
                for (var hit : hits) out.append(r.get("query_id")).append('\t').append(method.name().toLowerCase(Locale.ROOT))
                    .append('\t').append(++rank).append('\t').append(hit.score()).append('\t')
                    .append(hit.document().url()).append('\t').append(ms).append('\n');
                if (hits.isEmpty()) out.append(r.get("query_id")).append('\t').append(method.name().toLowerCase(Locale.ROOT))
                    .append("\t0\t0\t\t").append(ms).append('\n');
            }
        }
        Files.writeString(Path.of(args[2]), out);
    }
}
