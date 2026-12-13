package io.docflow.engine.modules;

import io.docflow.api.pkg.ModuleManifest;
import io.docflow.api.pkg.ModulePackage;
import io.docflow.engine.BuildInfo;
import io.docflow.engine.licence.Ed25519;
import io.docflow.engine.licence.KeyOverrideProvider;
import io.docflow.engine.licence.LicenceService;
import io.docflow.engine.load.LoadedMapping;
import io.docflow.engine.load.MappingLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.file.*;
import java.security.PublicKey;
import java.time.Instant;
import java.util.*;

/**
 * Takes a {@code .dfmod} byte blob and installs it:
 * <ol>
 *   <li>Verify Ed25519 signature against the engine-embedded MODULE pubkey
 *       (separate from the licence key; see {@code /docflow-module.pub}).</li>
 *   <li>Enforce {@code minEngineVersion}.</li>
 *   <li>Enforce the licence's {@code allowedMappings}: a module can only be
 *       installed when the current licence lists its id (or {@code "*"}).</li>
 *   <li>If a {@code client} lock is set on the manifest, enforce an exact
 *       match against the licence's client name.</li>
 *   <li>If a jar for the same id is already live, copy it to
 *       {@code mappings/previous/&lt;id&gt;-&lt;old-version&gt;.jar} before
 *       writing the new one — so {@code /rollback} is a file swap away.</li>
 *   <li>Write the new jar to {@code mappings/&lt;id&gt;-&lt;version&gt;.jar}
 *       and call {@link MappingLoader#reload()} to pick it up.</li>
 * </ol>
 *
 * <p>The verifier, versions and licence checks run BEFORE anything touches
 * the filesystem — if any step fails, nothing on disk changes.</p>
 */
@Component
public class ModuleInstallService {

    private static final Logger log = LoggerFactory.getLogger(ModuleInstallService.class);

    public static final String ENGINE_VERSION = BuildInfo.BUILD_VERSION;

    private final MappingLoader   loader;
    private final LicenceService  licence;
    private final Path            mappingsDir;
    private final Path            previousDir;
    /** {@code null} in release builds — see
     *  {@link io.docflow.engine.licence.LicenceService} for the full
     *  rationale. The module-key override follows the same lock-out rule
     *  as the licence-key override. */
    private final KeyOverrideProvider keyOverrides;
    /** Kept only to emit a loud audit line if a release build still sees
     *  the historical override property set. Never used to load a key. */
    private final String          moduleFileOverrideForAuditLog;
    /** One mapping id per line: modules awaiting the client's "Valider ce
     *  modèle" click after a major-version bump. Issued docs stay as drafts
     *  until the id is removed from this file. */
    private final Path            pendingValidationFile;

    public ModuleInstallService(
            MappingLoader loader, LicenceService licence,
            @Value("${docflow.mappings-dir:./mappings}") String mappingsDir,
            @Value("${docflow.data-dir:./data}") String dataDir,
            @Value("${docflow.modules.public-key-file:}") String moduleFileOverrideForAuditLog,
            @Autowired(required = false) KeyOverrideProvider keyOverrides) throws Exception {
        this.loader = loader;
        this.licence = licence;
        this.mappingsDir = Path.of(mappingsDir);
        this.previousDir = this.mappingsDir.resolve("previous");
        this.pendingValidationFile = Path.of(dataDir).resolve("pending-validation.txt");
        this.moduleFileOverrideForAuditLog = moduleFileOverrideForAuditLog;
        this.keyOverrides = keyOverrides;
        Files.createDirectories(this.mappingsDir);
        Files.createDirectories(this.previousDir);
        Files.createDirectories(Path.of(dataDir));
    }

    public record Preview(
        String id, String fromVersion, String toVersion,
        String minEngineVersion, String engineVersion,
        String client, String licenceClient,
        List<String> allowedMappings,
        String releaseNotesFr,
        boolean canInstall,
        String blockingReason
    ) {}

    public record Installed(String id, String version, String previousVersion, Instant at) {}

    // ── preview (dry-run) ─────────────────────────────────────────

    public Preview preview(byte[] dfmodBytes) throws Exception {
        Path tmp = Files.createTempFile("dfmod-", ".dfmod");
        Files.write(tmp, dfmodBytes);
        try {
            ModulePackage.Parsed parsed = ModulePackage.read(tmp);
            ModulePackage.verify(parsed, modulePublicKeys());

            ModuleManifest m = parsed.manifest();
            String blocker = blocksFor(m);
            String fromVersion = loader.byId(m.id())
                .map(LoadedMapping::version).orElse(null);
            LicenceService.State st = licence.state();
            return new Preview(
                m.id(), fromVersion, m.version(),
                m.minEngineVersion(), ENGINE_VERSION,
                m.client(), st.licence() == null ? null : st.licence().client(),
                st.licence() == null ? List.of() : st.licence().allowedMappings(),
                m.releaseNotesFr(),
                blocker == null, blocker
            );
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    // ── install (confirm) ─────────────────────────────────────────

    public Installed install(byte[] dfmodBytes) throws Exception {
        Path tmp = Files.createTempFile("dfmod-", ".dfmod");
        Files.write(tmp, dfmodBytes);
        try {
            ModulePackage.Parsed parsed = ModulePackage.read(tmp);
            ModulePackage.verify(parsed, modulePublicKeys());
            ModuleManifest m = parsed.manifest();
            String blocker = blocksFor(m);
            if (blocker != null) throw new IllegalStateException(blocker);

            String prevVersion = loader.byId(m.id())
                .map(LoadedMapping::version).orElse(null);
            if (prevVersion != null) archiveCurrent(m.id(), prevVersion);

            Path target = mappingsDir.resolve(m.id() + "-" + m.version() + ".jar");
            Files.write(target, parsed.jarBytes(),
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            // Drop any OTHER existing jars for the same id (same-prefix name
            // but different version) — otherwise ServiceLoader picks two.
            cleanupDuplicates(m.id(), m.version());

            // Major-version bump against an existing install → the mapping
            // is marked "pending validation". Documents created with it stay
            // as drafts until the operator clicks "Valider ce modèle" in the
            // À propos page.
            if (prevVersion != null && isMajorBump(prevVersion, m.version())) {
                markPendingValidation(m.id());
                log.info("Major-version bump {} → {} : module {} is PENDING VALIDATION.",
                    prevVersion, m.version(), m.id());
            }

            loader.reload();
            log.info("Installed module {} v{} (previous = {})", m.id(), m.version(), prevVersion);
            return new Installed(m.id(), m.version(), prevVersion, Instant.now());
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    // ── rollback ──────────────────────────────────────────────────

    public Installed rollback(String id) throws Exception {
        List<Path> candidates = new ArrayList<>();
        try (var s = Files.list(previousDir)) {
            s.filter(p -> p.getFileName().toString().startsWith(id + "-"))
             .filter(p -> p.getFileName().toString().endsWith(".jar"))
             .forEach(candidates::add);
        }
        if (candidates.isEmpty())
            throw new IllegalStateException(
                "Pas de version précédente à restaurer pour « " + id + " ».");
        // Newest-first (last-modified descending).
        candidates.sort(Comparator.<Path, Long>comparing(p -> {
            try { return Files.getLastModifiedTime(p).toMillis(); }
            catch (java.io.IOException e) { return 0L; }
        }).reversed());
        Path previous = candidates.get(0);
        String name = previous.getFileName().toString();
        // "<id>-<version>.jar"
        String version = name.substring(id.length() + 1, name.length() - ".jar".length());

        // Archive the current jar as the new "previous" so rollback is reversible.
        String currentVersion = loader.byId(id).map(LoadedMapping::version).orElse(null);
        if (currentVersion != null) archiveCurrent(id, currentVersion);

        Path target = mappingsDir.resolve(name);
        Files.move(previous, target, StandardCopyOption.REPLACE_EXISTING);
        cleanupDuplicates(id, version);

        loader.reload();
        log.info("Rolled back module {} to v{} (current was {})", id, version, currentVersion);
        return new Installed(id, version, currentVersion, Instant.now());
    }

    // ── internals ─────────────────────────────────────────────────

    /** Returns a French blocker message, or null when the install is allowed. */
    private String blocksFor(ModuleManifest m) {
        if (ModuleManifest.compareVersions(ENGINE_VERSION, m.minEngineVersion()) < 0) {
            return "Ce module requiert Docflow ≥ " + m.minEngineVersion()
                 + " ; version installée : " + ENGINE_VERSION + ".";
        }
        LicenceService.State st = licence.state();
        if (!licence.mappingAllowed(m.id())) {
            return "La licence actuelle n'autorise pas le module « " + m.id() + " ».";
        }
        if (m.client() != null && !m.client().isBlank()) {
            String lic = st.licence() == null ? "" : st.licence().client();
            if (!m.client().equals(lic)) {
                return "Ce module est réservé au client « " + m.client()
                     + " » ; votre licence est émise pour « " + lic + " ».";
            }
        }
        return null;
    }

    /** Client-side "Valider ce modèle" — clears the pending flag so docs can
     *  be issued (no longer stuck as drafts). No-op when the id wasn't pending. */
    public boolean validate(String id) throws java.io.IOException {
        return clearPendingValidation(id);
    }

    /** True iff {@code id} is awaiting the client's post-major-bump sign-off. */
    public boolean isPendingValidation(String id) {
        return pendingValidation().contains(id);
    }

    public java.util.Set<String> pendingValidation() {
        try {
            if (!Files.exists(pendingValidationFile)) return java.util.Set.of();
            return new java.util.HashSet<>(Files.readAllLines(pendingValidationFile));
        } catch (Exception e) { return java.util.Set.of(); }
    }

    private void markPendingValidation(String id) throws java.io.IOException {
        java.util.Set<String> all = new java.util.TreeSet<>(pendingValidation());
        all.add(id);
        Files.write(pendingValidationFile, all);
    }

    private boolean clearPendingValidation(String id) throws java.io.IOException {
        java.util.Set<String> all = new java.util.TreeSet<>(pendingValidation());
        boolean removed = all.remove(id);
        if (removed) Files.write(pendingValidationFile, all);
        return removed;
    }

    /** Major-version bump = MAJOR component strictly increases. {@code
     *  ModuleManifest.compareVersions} already orders semver, but we need to
     *  know if the delta was MAJOR specifically. */
    static boolean isMajorBump(String from, String to) {
        try {
            int fromMajor = Integer.parseInt(from.split("\\.")[0]);
            int toMajor   = Integer.parseInt(to.split("\\.")[0]);
            return toMajor > fromMajor;
        } catch (Exception e) {
            return false;
        }
    }

    /** Ordered list of trusted module-signing keys. Priority:
     *  <ol>
     *    <li>Override keys from the injected {@link KeyOverrideProvider} —
     *        present in dev/test builds only. In release builds the only
     *        impl ({@code DevKeyOverrides}) is not compiled, the bean is
     *        absent, and this branch is dead at runtime.</li>
     *    <li>The baked-in {@code /docflow-module.pub} current production key.</li>
     *    <li>Every {@code *.pub} baked into the jar under
     *        {@code /trusted-keys/module/} (rotated-out keys that still need
     *        to verify .dfmod packages signed before the rotation).</li>
     *  </ol>
     *  Any entry that fails to load is skipped with a warning so one
     *  corrupt file never breaks module installation. */
    private List<PublicKey> modulePublicKeys() {
        List<PublicKey> out = new ArrayList<>();
        if (keyOverrides != null) {
            out.addAll(keyOverrides.moduleFileOverride());
        } else if (moduleFileOverrideForAuditLog != null
                && !moduleFileOverrideForAuditLog.isBlank()) {
            log.warn("Release build — ignoring docflow.modules.public-key-file={} attempt.",
                moduleFileOverrideForAuditLog);
        }
        try { out.add(Ed25519.loadPublicKeyFromClasspath("/docflow-module.pub")); }
        catch (Exception e) { log.debug("No baked-in /docflow-module.pub: {}", e.getMessage()); }
        try {
            org.springframework.core.io.Resource[] rs =
                new org.springframework.core.io.support.PathMatchingResourcePatternResolver()
                    .getResources("classpath*:/trusted-keys/module/*.pub");
            for (org.springframework.core.io.Resource r : rs) {
                try { out.add(Ed25519.loadPublicKeyFromStream(r.getInputStream())); }
                catch (Exception e) { log.warn("Bad bundled trusted module key {}: {}",
                    r.getFilename(), e.getMessage()); }
            }
        } catch (Exception e) {
            log.debug("No /trusted-keys/module/ scan: {}", e.getMessage());
        }
        return out;
    }

    private void archiveCurrent(String id, String version) throws java.io.IOException {
        try (var s = Files.list(mappingsDir)) {
            for (Path p : (Iterable<Path>) s::iterator) {
                if (Files.isDirectory(p)) continue;
                String name = p.getFileName().toString();
                if (!name.endsWith(".jar")) continue;
                if (!name.startsWith(id + "-")) continue;
                Path dest = previousDir.resolve(name);
                Files.move(p, dest, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    private void cleanupDuplicates(String id, String keepVersion) throws java.io.IOException {
        String keep = id + "-" + keepVersion + ".jar";
        try (var s = Files.list(mappingsDir)) {
            for (Path p : (Iterable<Path>) s::iterator) {
                if (Files.isDirectory(p)) continue;
                String name = p.getFileName().toString();
                if (!name.endsWith(".jar")) continue;
                if (!name.startsWith(id + "-")) continue;
                if (!name.equals(keep)) {
                    Path dest = previousDir.resolve(name);
                    Files.move(p, dest, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }
}
