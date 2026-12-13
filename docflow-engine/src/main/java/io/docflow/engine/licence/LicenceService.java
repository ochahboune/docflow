package io.docflow.engine.licence;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.PublicKey;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Startup + daily re-check of the shipped Ed25519 licence file.
 *
 * <ul>
 *   <li>Loads {@code <data-dir>/licence.json} (overridable via
 *       {@code DOCFLOW_LICENCE_FILE} env / {@code docflow.licence-file} property).</li>
 *   <li>Verifies the Ed25519 signature against the public key baked into
 *       {@code /docflow.pub} on the engine's classpath.</li>
 *   <li>Checks the machine fingerprint when the licence declares one.</li>
 *   <li>Persists today's date in {@code <data-dir>/licence-seen} so a
 *       clock set backwards by &gt; 1 day flips the engine to read-only.</li>
 *   <li>Re-checks every 24 h (Spring {@code @Scheduled}).</li>
 * </ul>
 */
@Component
public class LicenceService {

    private static final Logger log = LoggerFactory.getLogger(LicenceService.class);

    public static final int WARN_DAYS = 30;
    public static final int GRACE_DAYS = 7;

    private final Path     licencePath;
    private final Path     seenPath;
    private final String   thisFingerprint;
    /** {@code null} in release builds — the dev-only {@link DevKeyOverrides}
     *  bean lives under {@code src/dev/java/} which is excluded from the
     *  {@code -Pobfuscate} compile source roots. No release code path
     *  references it; no runtime flag can re-enable the overrides. */
    private final KeyOverrideProvider keyOverrides;

    /** Kept as nullable {@code @Value}s for a single purpose: when a release
     *  build starts with one of them set, {@link #trustedKeys()} emits a
     *  loud audit line so the attempt is discoverable in the log. The
     *  values are NOT used to load keys in release — that path is gone. */
    private final String   licenceFileOverrideForAuditLog;
    private final String   licenceDirOverrideForAuditLog;

    private final AtomicReference<State> state = new AtomicReference<>(
        new State(LicenceStatus.NONE, null, 0, "Aucune licence installée.", "0.0.0"));

    /** Cached result of {@link #trustedKeys()}. The classpath scan is
     *  expensive on Windows (Spring's resolver walks every nested jar in
     *  the fat BOOT-INF/lib/ tree) and the key set never changes during a
     *  process's lifetime, so we compute it once lazily. */
    private volatile List<PublicKey> cachedTrustedKeys;

    public LicenceService(
            @Value("${docflow.data-dir:./data}") String dataDir,
            @Value("${docflow.licence-file:}") String licenceOverride,
            @Value("${docflow.licence.public-key-file:}") String licenceFileOverrideForAuditLog,
            @Value("${docflow.licence.public-keys-dir:}") String licenceDirOverrideForAuditLog,
            @Autowired(required = false) KeyOverrideProvider keyOverrides) throws Exception {
        Path data = Path.of(dataDir).toAbsolutePath();
        Files.createDirectories(data);
        this.licencePath = !licenceOverride.isBlank()
            ? Path.of(licenceOverride)
            : data.resolve("licence.json");
        this.seenPath   = data.resolve("licence-seen");
        this.licenceFileOverrideForAuditLog = licenceFileOverrideForAuditLog;
        this.licenceDirOverrideForAuditLog  = licenceDirOverrideForAuditLog;
        this.keyOverrides = keyOverrides;
        this.thisFingerprint = MachineFingerprint.compute();
        var t = io.docflow.engine.StartupTimings.start("licence-reload");
        try { reload(); } finally { t.done(); }
    }

    /** Record of the last computed state. Public so controllers + Thymeleaf
     *  can render the banner without re-reading disk on every request. */
    public record State(
        LicenceStatus status,
        Licence       licence,
        int           daysUntilExpiry,     // negative past expiry
        String        bannerMessage,       // French user-facing message
        String        engineVersion
    ) {
        public boolean isReadOnly() { return status.isReadOnly(); }
    }

    public State state() { return state.get(); }

    /** Stable, short identifier for the currently loaded licence envelope:
     *  the first 12 hex chars of SHA-256(envelope bytes). Returned as
     *  {@code null} when no licence is loaded. Operators can quote it in a
     *  support ticket and the Aryamind-side registry can cross-reference
     *  without exposing the signature or the full envelope. */
    public String licenceId() {
        try {
            if (!Files.exists(licencePath)) return null;
            byte[] bytes = Files.readAllBytes(licencePath);
            byte[] hash = java.security.MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 6; i++) sb.append(String.format("%02x", hash[i]));
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }

    /** Day-granularity recheck. Called on boot and once per day. */
    @Scheduled(cron = "0 0 3 * * *")
    public synchronized void reload() {
        LocalDate today = LocalDate.now();

        // Anti-rollback: if the clock went back by > 1 day vs the last seen date,
        // flip to ROLLBACK regardless of the licence state.
        LocalDate seen = readSeen();
        if (seen != null && today.isBefore(seen.minusDays(1))) {
            state.set(new State(LicenceStatus.ROLLBACK, null, 0,
                "Horloge système suspecte (retour en arrière détecté). Mode lecture seule.",
                engineVersion()));
            return;
        }
        writeSeen(today);

        if (!Files.exists(licencePath)) {
            state.set(new State(LicenceStatus.NONE, null, 0,
                "Aucune licence installée.", engineVersion()));
            return;
        }

        LicenceJson.Parsed parsed;
        try {
            parsed = LicenceJson.parseEnvelope(Files.readString(licencePath));
        } catch (Exception e) {
            log.warn("Licence file unreadable: {}", e.getMessage());
            state.set(new State(LicenceStatus.INVALID_SIGNATURE, null, 0,
                "Fichier de licence illisible. Mode lecture seule.", engineVersion()));
            return;
        }

        if (!verifySignature(parsed)) {
            state.set(new State(LicenceStatus.INVALID_SIGNATURE, null, 0,
                "Signature de licence invalide. Mode lecture seule.", engineVersion()));
            return;
        }

        Licence lic = parsed.licence();

        if (lic.machineFingerprint() != null && !lic.machineFingerprint().isBlank()) {
            if (MachineFingerprint.UNKNOWN.equals(thisFingerprint)) {
                // Fingerprint-bound licence AND we couldn't read any
                // stable machine id. Refuse to equate "unreadable" with
                // "match" — fail into a specific read-only state the
                // operator can show Aryamind. The underlying cause has
                // already been logged once by MachineFingerprint.
                state.set(new State(LicenceStatus.FINGERPRINT_UNREADABLE, lic, 0,
                    "Empreinte du poste illisible — contactez Aryamind. Mode lecture seule.",
                    engineVersion()));
                return;
            }
            if (!lic.machineFingerprint().equals(thisFingerprint)) {
                state.set(new State(LicenceStatus.WRONG_MACHINE, lic, 0,
                    "Licence liée à un autre poste. Mode lecture seule.", engineVersion()));
                return;
            }
        }

        int daysLeft = (int) (lic.expiresAt().toEpochDay() - today.toEpochDay());
        LicenceStatus status;
        String msg;
        if (daysLeft < -GRACE_DAYS) {
            status = LicenceStatus.EXPIRED;
            msg = "Licence expirée le " + fr(lic.expiresAt()) + " — contactez Aryamind pour renouveler.";
        } else if (daysLeft < 0) {
            status = LicenceStatus.GRACE;
            msg = "Licence expirée le " + fr(lic.expiresAt())
                + " — période de grâce de " + GRACE_DAYS + " jours en cours. Renouvelez auprès d'Aryamind.";
        } else if (daysLeft <= WARN_DAYS) {
            status = LicenceStatus.WARN_EXPIRING;
            msg = "Licence expirant dans " + daysLeft + " jour" + (daysLeft > 1 ? "s" : "")
                + " (" + fr(lic.expiresAt()) + "). Pensez à renouveler.";
        } else {
            status = LicenceStatus.OK;
            msg = "";
        }
        state.set(new State(status, lic, daysLeft, msg, engineVersion()));
        log.info("Licence check: {} ({} days left) client={} machine={}",
            status, daysLeft, lic.client(),
            lic.machineFingerprint() == null ? "any" : "locked");
    }

    /** Is this mapping allowed by the current licence? {@code "*"} in
     *  {@code allowedMappings} acts as a wildcard. When no licence is
     *  loaded, nothing is allowed. */
    public boolean mappingAllowed(String mappingId) {
        State s = state.get();
        if (s.licence() == null) return false;
        List<String> allowed = s.licence().allowedMappings();
        if (allowed == null || allowed.isEmpty()) return false;
        return allowed.contains("*") || allowed.contains(mappingId);
    }

    // ── internals ──────────────────────────────────────────────────

    private boolean verifySignature(LicenceJson.Parsed parsed) {
        byte[] message = LicenceJson.canonicalBytes(parsed.licence());
        byte[] sig = Base64.getDecoder().decode(parsed.signatureBase64());
        List<PublicKey> keys = cachedTrustedKeys;
        if (keys == null) {
            synchronized (this) {
                keys = cachedTrustedKeys;
                if (keys == null) {
                    keys = trustedKeys();
                    cachedTrustedKeys = keys;
                }
            }
        }
        for (PublicKey pub : keys) {
            try {
                if (Ed25519.verify(pub, message, sig)) return true;
            } catch (Exception e) {
                // Try the next key — one bad file shouldn't disqualify a rotated set.
                log.debug("Verify attempt failed, trying next key: {}", e.getMessage());
            }
        }
        return false;
    }

    /** Ordered list of public keys to try. Priority:
     *  <ol>
     *    <li>Override keys from the injected {@link KeyOverrideProvider} —
     *        present in dev/test builds only. In release builds the provider
     *        bean is absent (its only impl, {@link DevKeyOverrides}, lives
     *        under {@code src/dev/java/} which the {@code -Pobfuscate}
     *        profile does NOT compile), so {@link #keyOverrides} is
     *        {@code null} here and this branch is dead at runtime.</li>
     *    <li>The baked-in {@code /docflow.pub} current production key.</li>
     *    <li>Every {@code *.pub} baked into the jar under
     *        {@code /trusted-keys/licence/} (rotated-out keys that still
     *        need to verify old licences).</li>
     *  </ol>
     *  Any entry that fails to load is skipped with a warning so one
     *  corrupt file never kills verification. */
    private List<PublicKey> trustedKeys() {
        List<PublicKey> out = new ArrayList<>();
        if (keyOverrides != null) {
            out.addAll(keyOverrides.licenceFileOverride());
            out.addAll(keyOverrides.licenceDirOverride());
        } else if ((licenceFileOverrideForAuditLog != null && !licenceFileOverrideForAuditLog.isBlank())
                || (licenceDirOverrideForAuditLog != null && !licenceDirOverrideForAuditLog.isBlank())) {
            // Release build: no override provider is wired. If the operator
            // (or an attacker) still passed one of the historical override
            // properties, record the attempt loudly so it is discoverable
            // in the audit log. The value is NOT used to load a key.
            log.warn("Release build — ignoring licence public-key override attempt "
                   + "(file={}, dir={}).", licenceFileOverrideForAuditLog,
                     licenceDirOverrideForAuditLog);
        }
        try { out.add(Ed25519.loadPublicKeyFromClasspath("/docflow.pub")); }
        catch (Exception e) { log.debug("No baked-in /docflow.pub: {}", e.getMessage()); }
        // Rotated-out licence keys live under /trusted-keys/licence/ ONLY.
        // Keys at /trusted-keys/ root or under /trusted-keys/module/ are
        // intentionally not loaded here — the module key path is a separate
        // trust anchor set (see ModuleInstallService).
        try {
            Resource[] rs = new PathMatchingResourcePatternResolver()
                .getResources("classpath:/trusted-keys/licence/*.pub");
            for (Resource r : rs) {
                try { out.add(Ed25519.loadPublicKeyFromStream(r.getInputStream())); }
                catch (Exception e) { log.warn("Bad bundled trusted licence key {}: {}",
                    r.getFilename(), e.getMessage()); }
            }
        } catch (Exception e) {
            log.debug("No /trusted-keys/licence/ scan: {}", e.getMessage());
        }
        return out;
    }

    private LocalDate readSeen() {
        try {
            if (!Files.exists(seenPath)) return null;
            return LocalDate.parse(Files.readString(seenPath).trim());
        } catch (Exception e) { return null; }
    }

    private void writeSeen(LocalDate today) {
        try { Files.writeString(seenPath, today.toString()); }
        catch (Exception e) { log.warn("Could not write {}: {}", seenPath, e.getMessage()); }
    }

    private static String fr(LocalDate d) {
        return d == null ? "" : String.format("%02d/%02d/%04d",
            d.getDayOfMonth(), d.getMonthValue(), d.getYear());
    }

    private String engineVersion() {
        Package pkg = getClass().getPackage();
        String v = pkg == null ? null : pkg.getImplementationVersion();
        return v == null ? "1.0.0" : v;
    }
}
