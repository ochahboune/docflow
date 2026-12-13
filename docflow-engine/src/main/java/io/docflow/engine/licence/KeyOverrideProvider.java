package io.docflow.engine.licence;

import java.security.PublicKey;
import java.util.List;

/**
 * Supplies additional trust-anchor Ed25519 public keys at runtime via
 * client-controlled configuration (CLI args, env vars, system properties).
 *
 * <p>Release builds do NOT ship any implementation of this interface: the
 * only impl lives under {@code docflow-engine/src/dev/java/}, which the
 * Maven {@code -Pobfuscate} profile deliberately omits from the compile
 * source roots. In a release jar the override wiring is therefore
 * physically absent — {@link io.docflow.engine.licence.LicenceService} and
 * {@link io.docflow.engine.modules.ModuleInstallService} inject this bean
 * with {@code required=false}, see null, and fall back to the baked-in
 * key set only.</p>
 *
 * <p>Methods return a possibly-empty, never-null list. A single
 * {@code licenceFileOverride} may contribute zero or one keys (one if the
 * file loads and parses), {@code licenceDirOverride} zero or many (one
 * per {@code *.pub} file in the directory).</p>
 */
public interface KeyOverrideProvider {

    /** Keys from {@code docflow.licence.public-key-file}. */
    List<PublicKey> licenceFileOverride();

    /** Keys from {@code docflow.licence.public-keys-dir}. */
    List<PublicKey> licenceDirOverride();

    /** Keys from {@code docflow.modules.public-key-file}. */
    List<PublicKey> moduleFileOverride();

    /** Loud marker text for the audit log so an operator / attacker
     *  attempting an override at a release build (where no provider is
     *  bound) can still see the ignored attempt. Only useful for the
     *  warn-and-ignore branch inside LicenceService / ModuleInstallService
     *  — kept on the interface to co-locate the message with the config
     *  keys it names. */
    static String ignoredAttemptLogLine(String fileOverride, String dirOverride) {
        return "Release build — ignoring licence/module public-key override attempt"
             + " (file=" + fileOverride + ", dir=" + dirOverride + ").";
    }
}
