package io.docflow.engine.load;

import io.docflow.api.Mapping;
import io.docflow.engine.seq.H2SequenceStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Stream;

/**
 * Scans {@code mappings\} for {@code *.jar}, loads each under its OWN
 * URLClassLoader (parent = the engine's loader so docflow-api classes are
 * shared), and locates the Mapping implementation via {@link ServiceLoader}.
 *
 * <p>A broken jar is skipped with a WARN line and never crashes the app.
 * Reloading is explicit: call {@link #reload()} from the UI/tray.</p>
 */
@Component
public class MappingLoader {

    private static final Logger log = LoggerFactory.getLogger(MappingLoader.class);

    private final Path mappingsDir;
    private final H2SequenceStore sequences;
    private volatile Map<String, LoadedMapping> byId = Map.of();

    @org.springframework.beans.factory.annotation.Autowired
    public MappingLoader(@Value("${docflow.mappings-dir:./mappings}") String dir,
                         H2SequenceStore sequences) {
        this.mappingsDir = Path.of(dir);
        this.sequences = sequences;
    }

    /** Convenience for the CLI entry point and tests that don't need the
     *  sequence store (seeding is simply skipped). */
    public MappingLoader(String dir) { this(dir, null); }

    @jakarta.annotation.PostConstruct
    public synchronized Map<String, LoadedMapping> reload() {
        var timing = io.docflow.engine.StartupTimings.start("mapping-load");
        try {
        closeExistingLoaders();          // release jar locks (critical on Windows)
        Map<String, LoadedMapping> next = new LinkedHashMap<>();
        if (!Files.exists(mappingsDir)) {
            log.info("Mappings directory {} does not exist — no modules loaded.", mappingsDir.toAbsolutePath());
            byId = next;
            return next;
        }
        try (Stream<Path> jars = Files.list(mappingsDir)) {
            for (Path jar : (Iterable<Path>) jars.filter(p -> p.getFileName().toString().endsWith(".jar"))::iterator) {
                try {
                    URL url = jar.toUri().toURL();
                    URLClassLoader cl = new URLClassLoader(new URL[]{ url }, Mapping.class.getClassLoader());
                    ServiceLoader<Mapping> sl = ServiceLoader.load(Mapping.class, cl);
                    int found = 0;
                    for (Mapping<?, ?> m : sl) {
                        @SuppressWarnings({"unchecked", "rawtypes"})
                        Mapping<Object, Object> cast = (Mapping) m;
                        String id = cast.id();
                        if (id == null || id.isBlank()) {
                            log.warn("Mapping in {} has empty id — skipping.", jar.getFileName());
                            continue;
                        }
                        if (next.containsKey(id)) {
                            log.warn("Duplicate mapping id {} in {} — keeping the first.", id, jar.getFileName());
                            continue;
                        }
                        String version = moduleVersion(cl);
                        next.put(id, new LoadedMapping(id, cast, cl,
                            jar.getFileName().toString(), version));
                        log.info("Loaded mapping {} v{} ({}) from {}",
                            id, version, cast.name(), jar.getFileName());
                        seedSequencesFor(id, cl);
                        found++;
                    }
                    if (found == 0) {
                        log.warn("No Mapping service found in {} — skipping.", jar.getFileName());
                    }
                } catch (Throwable t) {
                    log.warn("Failed to load {} — skipping. Cause: {}", jar.getFileName(), t.getMessage());
                }
            }
        } catch (IOException e) {
            log.warn("Could not list {} — {}", mappingsDir, e.getMessage());
        }
        byId = Map.copyOf(next);
        return byId;
        } finally { timing.done(); }
    }

    public Collection<LoadedMapping> all() { return byId.values(); }
    public Optional<LoadedMapping> byId(String id) { return Optional.ofNullable(byId.get(id)); }

    /** Read {@code module.version} from the module's bundled
     *  {@code module.properties}. Falls back to "unknown" so old jars still
     *  load; the document row's {@code mapping_version} just records
     *  "unknown" for anything predating this feature. */
    private String moduleVersion(URLClassLoader cl) {
        Properties props = new Properties();
        try (InputStream in = cl.getResourceAsStream("module.properties")) {
            if (in != null) props.load(in);
        } catch (IOException ignored) {}
        return props.getProperty("module.version", "unknown");
    }

    /** Apply {@code sequence.<prefix>.start=<N>} overrides from the module's
     *  {@code module.properties}, so operators can declare "my real last-issued
     *  number for FAC in 2026 is 6" and the counter will never hand out a
     *  value ≤ 6 again. Seed is for the current year only; a new year rolls
     *  the counter back to 1 naturally. Idempotent and never decreases MAX. */
    private void seedSequencesFor(String mappingId, URLClassLoader cl) {
        if (sequences == null) return;
        Properties props = new Properties();
        try (InputStream in = cl.getResourceAsStream("module.properties")) {
            if (in == null) return;
            props.load(in);
        } catch (IOException e) {
            log.warn("Could not read module.properties for mapping {}: {}", mappingId, e.getMessage());
            return;
        }
        int year = LocalDate.now().getYear();
        for (String key : props.stringPropertyNames()) {
            if (!key.startsWith("sequence.") || !key.endsWith(".start")) continue;
            String prefix = key.substring("sequence.".length(),
                                          key.length() - ".start".length());
            if (prefix.isBlank()) continue;
            int n;
            try { n = Integer.parseInt(props.getProperty(key).trim()); }
            catch (NumberFormatException e) {
                log.warn("Invalid {}=\"{}\" in module.properties for {} — expected integer",
                    key, props.getProperty(key), mappingId);
                continue;
            }
            sequences.seedUpTo(mappingId, prefix, year, n);
        }
    }

    /** Closes every URLClassLoader so the OS releases the jar files.
     *  On Windows, open jars remain locked and prevent @TempDir cleanup. */
    @jakarta.annotation.PreDestroy
    public synchronized void closeExistingLoaders() {
        for (LoadedMapping lm : byId.values()) {
            if (lm.loader() instanceof java.io.Closeable c) {
                try { c.close(); } catch (Exception ignored) {}
            }
        }
        byId = Map.of();
    }
}
