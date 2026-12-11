package io.docflow.engine.licence;

import java.time.LocalDate;
import java.util.List;

/**
 * Licence record as signed by the Aryamind-side CLI. Only the engine's
 * public key can verify the signature; no backdoor key, no network call.
 *
 * <p>Fields are intentionally minimal and stable — once a licence is
 * issued, its signature is over this exact JSON shape (sorted keys,
 * canonical form via {@link LicenceJson}).</p>
 */
public record Licence(
    String        client,              // "WELINK IT TALENTS SARL AU"
    LocalDate     issuedAt,
    LocalDate     expiresAt,
    List<String>  allowedMappings,     // mapping ids; "*" = any
    String        machineFingerprint   // nullable → any machine
) {}
