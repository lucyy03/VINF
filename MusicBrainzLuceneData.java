import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.function.Consumer;

 
public final class MusicBrainzLuceneData {
    static final List<String> ENTITY = words("page_id source_url entity_type mbid name artist_credit artist_mbids musicbrainz_type barcode format length status language script area artist_begin_date genres");
    static final List<String> WIKI = words("evidence_url requested_title wiki_id wiki_title redirect wiki_genres wiki_origin wiki_years_active wiki_labels wiki_artists wiki_released wiki_categories wiki_summary wiki_current_members wiki_past_members wiki_instruments wiki_website");
    static final List<String> TEXT = words("name artist_credit musicbrainz_type format status language script area genres wiki_title wiki_genres wiki_origin wiki_years_active wiki_labels wiki_artists wiki_released wiki_categories wiki_summary wiki_current_members wiki_past_members wiki_instruments");
    static final List<String> EXACT = words("page_id source_url entity_type mbid barcode wiki_id country date wiki_website evidence_url");
    static List<String> words(String text) { return List.of(text.split(" "));
    }
    static final class Entity {
        final Map<String, LinkedHashSet<String>> fields = new LinkedHashMap<>();
        void add(String key, String value) { if (!value.isEmpty()) fields.computeIfAbsent(key, k -> new LinkedHashSet<>()).add(value);
        }
        Collection<String> values(String key) { return fields.getOrDefault(key, new LinkedHashSet<>());
        }
        String first(String key) { return values(key).stream().findFirst().orElse("");
        }
        String aggregate(boolean wiki) {
            List<String> result = new ArrayList<>();
            for (String key : TEXT) if (key.startsWith("wiki_") == wiki) result.addAll(values(key));
            if (!wiki) for (String key : words("barcode country date artist_begin_date")) result.addAll(values(key));
            return String.join(" ", result);
        }
    }
    static List<Path> parts(Path root, String name) throws IOException {
        Path table = root.resolve(name);
        if (!Files.isDirectory(table)) throw new IOException("Missing Spark table: " + name);
        try (var files = Files.list(table)) {
            var result = files.filter(p -> p.getFileName().toString().startsWith("part-") && Files.isRegularFile(p)).sorted().toList();
            if (result.isEmpty()) throw new IOException("Missing Spark parts: " + name);
            return result;
        }
    }
    static void table(Path root, String name, List<String> columns, Consumer<Map<String,String>> consumer) throws IOException {
        for (Path part : parts(root, name)) try (var reader = Files.newBufferedReader(part)) {
            String line;
            int n = 0;
            while ((line = reader.readLine()) != null) {
                n++;
                String[] cells = line.split("\t", -1);
                if (cells.length != columns.size()) throw new IOException(part + ":" + n + ": unexpected column count");
                Map<String,String> row = new LinkedHashMap<>();
                for (int i = 0; i < cells.length; i++) row.put(columns.get(i), cells[i]);
                consumer.accept(row);
            }
        }
    }
    static List<Entity> documents(Path root) throws IOException { return documents(root, null);
    }
    static List<Entity> documents(Path root, Path inferred) throws IOException {
        if (!Files.isRegularFile(root.resolve("COMPLETE"))) throw new IOException("Spark output is not COMPLETE");
        Map<String,Entity> docs = new TreeMap<>();
        table(root, "entities", ENTITY, row -> {
            String url = row.get("source_url");
            if (url.isBlank() || docs.containsKey(url)) throw new IllegalArgumentException("Empty/duplicate entity URL");
            Entity entity = new Entity(); row.forEach(entity::add); docs.put(url, entity);
        });
        Set<String> seen = new HashSet<>();
        List<String> enriched = new ArrayList<>(ENTITY);
        enriched.addAll(WIKI);
         
        if(Files.exists(root.resolve("schemas.tsv"))) {
            for(var schema:MusicBrainzIndex.readTsv(root.resolve("schemas.tsv"),"table","columns"))
                if(schema.get("table").equals("enriched_entities")) {
                    List<String> declared=List.of(schema.get("columns").split("\\|",-1));
                    if(!declared.equals(enriched)&&!declared.equals(enriched.subList(0,ENTITY.size()+13)))
                        throw new IOException("Unsupported Spark enriched_entities schema");
                    enriched=new ArrayList<>(declared);
                }
        }
        table(root, "enriched_entities", enriched, row -> {
            String url = row.get("source_url"); Entity entity = docs.get(url);
            if (entity == null || ENTITY.stream().anyMatch(k -> !row.get(k).equals(entity.first(k))))
                throw new IllegalArgumentException("Enrichment differs from source entity");
            seen.add(url); for (String key : WIKI) entity.add(key, row.getOrDefault(key,""));
        });
        if (!seen.equals(docs.keySet())) throw new IOException("Incomplete left join");
        table(root, "release_events", words("page_id source_url country date"), row -> {
            Entity entity = docs.get(row.get("source_url"));
            if (entity == null || !entity.first("page_id").equals(row.get("page_id")))
                throw new IllegalArgumentException("Orphan/mismatched release event");
            entity.add("country", row.get("country")); entity.add("date", row.get("date"));
            if (row.get("date").matches("[0-9]{4}(?:-[0-9]{2}){0,2}")) entity.add("year", row.get("date").substring(0,4));
        });
        if (inferred != null) {
            if (!Files.isRegularFile(inferred.resolve("COMPLETE"))) throw new IOException("Inferred join is not COMPLETE");
            validateJoinSource(root,inferred);
            List<String> inferredColumns = new ArrayList<>(List.of("source_url"));
            inferredColumns.addAll(WIKI);
            Set<String> inferredUrls = new HashSet<>();
            table(inferred, "joined_evidence", inferredColumns, row -> {
                Entity entity = docs.get(row.get("source_url"));
                if (entity == null || !entity.values("wiki_id").isEmpty() || !inferredUrls.add(row.get("source_url"))
                    || !row.get("evidence_url").startsWith("inferred:") || row.get("wiki_id").isBlank())
                    throw new IllegalArgumentException("Invalid, conflicting or duplicate inferred join");
                for (String key : WIKI) entity.add(key, row.getOrDefault(key, ""));
            });
        }
        return new ArrayList<>(docs.values());
    }
    static List<List<String>> fingerprint(Path root) throws IOException {
        List<Path> files = new ArrayList<>(List.of(root.resolve("COMPLETE")));
        for (String name : words("entities enriched_entities release_events")) files.addAll(parts(root, name));
        List<List<String>> result = new ArrayList<>();
        for (Path file : files) {
            MessageDigest digest;
            try { digest = MessageDigest.getInstance("SHA-256");
            } catch (NoSuchAlgorithmException e) { throw new AssertionError(e);
            }
            try (var stream = Files.newInputStream(file)) {
                byte[] buffer = new byte[1024 * 1024];
                int n;
                while ((n = stream.read(buffer)) != -1) digest.update(buffer, 0, n);
            }
            result.add(List.of(root.relativize(file).toString().replace('\\','/'), HexFormat.of().formatHex(digest.digest())));
        }
        return result;
    }
    static void validateJoinSource(Path root, Path inferred) throws IOException {
        Path manifest=inferred.resolve("source_fingerprint.tsv");
        if (!Files.isRegularFile(manifest)) throw new IOException("Inferred join lacks source fingerprint; rerun WikiNameJoin");
        var recorded=MusicBrainzIndex.readTsv(manifest,"path","sha256").stream().map(r->List.of(r.get("path"),r.get("sha256"))).toList();
        if(!recorded.equals(fingerprintJoinSource(root))) throw new IOException("Inferred join was built from different Spark source data");
    }
    static List<List<String>> fingerprintJoinSource(Path root) throws IOException {
        List<Path> files=new ArrayList<>();
        files.add(root.resolve("COMPLETE"));
        for(String table:words("entities wiki_pages joined_pairs"))files.addAll(parts(root,table));
        files.sort(Comparator.comparing(file->root.relativize(file).toString().replace('\\','/')));
        List<List<String>> result=new ArrayList<>();
        for(Path file:files)result.add(List.of(root.relativize(file).toString().replace('\\','/'),MusicBrainzIndexer.sha256(file)));
        return result;
    }
    static List<List<String>> fingerprintWiki(Path root) throws IOException {
        List<List<String>> result = new ArrayList<>();
        for (Path file : parts(root, "wiki_pages")) {
            try {
                MessageDigest digest=MessageDigest.getInstance("SHA-256");
                try(var stream=Files.newInputStream(file)) {byte[] buffer=new byte[65536];
                int n;
                while((n=stream.read(buffer))!=-1)digest.update(buffer,0,n);
                }
                result.add(List.of(root.relativize(file).toString().replace('\\','/'),HexFormat.of().formatHex(digest.digest())));
            } catch(NoSuchAlgorithmException e){throw new AssertionError(e);
            }
        }
        return result;
    }
    static List<List<String>> fingerprintJoin(Path root) throws IOException {
        List<List<String>> result = new ArrayList<>();
        List<Path> files = new ArrayList<>(parts(root, "joined_evidence"));
        files.add(root.resolve("COMPLETE"));
        files.add(root.resolve("source_fingerprint.tsv"));
        for (Path file : files) {
            try {
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                try (var stream = Files.newInputStream(file)) { byte[] buffer = new byte[65536];
                int n;
                while ((n=stream.read(buffer))!=-1) digest.update(buffer,0,n);
                }
                result.add(List.of("inferred/"+root.relativize(file).toString().replace('\\','/'),HexFormat.of().formatHex(digest.digest())));
            } catch (NoSuchAlgorithmException e) { throw new AssertionError(e);
            }
        }
        return result;
    }
    static String cell(Object value) { return String.valueOf(value).replaceAll("[\t\r\n]", " ");
    }
    static void tsv(Path file, List<String> header, List<? extends List<?>> rows) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        try (var out = Files.newBufferedWriter(file)) {
            out.write(String.join("\t", header));
            out.write('\n');
            for (var row : rows) { out.write(String.join("\t", row.stream().map(MusicBrainzLuceneData::cell).toList()));
            out.write('\n');
            }
        }
    }
}
