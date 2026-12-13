package io.docflow.engine.licence;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Dev / test-only implementation of {@link KeyOverrideProvider}. Reads
 * the historical override properties
 * ({@code docflow.licence.public-key-file},
 * {@code docflow.licence.public-keys-dir},
 * {@code docflow.modules.public-key-file}) and loads the referenced
 * Ed25519 public keys so integration tests can sign licences + modules
 * with ephemeral keypairs.
 *
 * <p><strong>Not compiled into release builds.</strong> This source
 * folder ({@code docflow-engine/src/dev/java/}) is added to the Maven
 * compile source roots only by the default profile via
 * build-helper-maven-plugin. The {@code -Pobfuscate} profile does NOT
 * enable that source root, so the class is physically absent from the
 * release fat jar — proven at release time by the lockdown smoke
 * ({@code scripts/release-key-lockdown-smoke.sh}) grepping the jar
 * listing for {@code DevKeyOverrides} and failing if it appears.</p>
 *
 * <p>Because no release-build bean implements {@link KeyOverrideProvider},
 * service injection uses {@code @Autowired(required=false)} and sees a
 * {@code null} provider at runtime — the override code path is then
 * literally not reachable, there is no {@code if (RELEASE) skip} branch
 * that an attacker could flip. See
 * {@link io.docflow.engine.licence.LicenceService#trustedKeys()} and
 * {@link io.docflow.engine.modules.ModuleInstallService#modulePublicKeys()}.</p>
 */
@Component
public class DevKeyOverrides implements KeyOverrideProvider {

    private static final Logger log = LoggerFactory.getLogger(DevKeyOverrides.class);

    private final String licenceFileOverride;
    private final String licenceDirOverride;
    private final String moduleFileOverride;

    public DevKeyOverrides(
            @Value("${docflow.licence.public-key-file:}") String licenceFileOverride,
            @Value("${docflow.licence.public-keys-dir:}") String licenceDirOverride,
            @Value("${docflow.modules.public-key-file:}") String moduleFileOverride) {
        this.licenceFileOverride = licenceFileOverride;
        this.licenceDirOverride  = licenceDirOverride;
        this.moduleFileOverride  = moduleFileOverride;
    }

    @Override
    public List<PublicKey> licenceFileOverride() {
        List<PublicKey> out = new ArrayList<>();
        if (licenceFileOverride != null && !licenceFileOverride.isBlank()) {
            try { out.add(Ed25519.loadPublicKeyFromFile(Path.of(licenceFileOverride))); }
            catch (Exception e) {
                log.warn("Bad licence public-key-file {}: {}", licenceFileOverride, e.getMessage());
            }
        }
        return out;
    }

    @Override
    public List<PublicKey> licenceDirOverride() {
        List<PublicKey> out = new ArrayList<>();
        if (licenceDirOverride == null || licenceDirOverride.isBlank()) return out;
        Path dir = Path.of(licenceDirOverride);
        if (!Files.isDirectory(dir)) return out;
        try (Stream<Path> files = Files.list(dir)) {
            files.filter(p -> p.getFileName().toString().endsWith(".pub"))
                 .sorted()
                 .forEach(p -> {
                     try { out.add(Ed25519.loadPublicKeyFromFile(p)); }
                     catch (Exception e) { log.warn("Bad key {}: {}", p, e.getMessage()); }
                 });
        } catch (IOException e) {
            log.warn("Cannot list keys-dir {}: {}", dir, e.getMessage());
        }
        return out;
    }

    @Override
    public List<PublicKey> moduleFileOverride() {
        List<PublicKey> out = new ArrayList<>();
        if (moduleFileOverride != null && !moduleFileOverride.isBlank()) {
            try { out.add(Ed25519.loadPublicKeyFromFile(Path.of(moduleFileOverride))); }
            catch (Exception e) {
                log.warn("Bad module public-key-file {}: {}", moduleFileOverride, e.getMessage());
            }
        }
        return out;
    }
}
