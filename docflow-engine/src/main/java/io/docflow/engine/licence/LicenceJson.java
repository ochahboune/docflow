package io.docflow.engine.licence;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import java.time.LocalDate;
import java.util.*;

/** Canonical JSON serialisation of a {@link Licence} — the exact bytes
 *  that get signed, so the CLI and the engine agree down to the key order. */
public final class LicenceJson {

    private LicenceJson() {}

    private static final ObjectMapper CANONICAL = JsonMapper.builder()
        .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
        .serializationInclusion(JsonInclude.Include.ALWAYS)
        .addModule(new JavaTimeModule())
        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
        .build();

    /** Bytes the Ed25519 signature is computed over. Must be byte-identical
     *  to what the CLI signs. */
    public static byte[] canonicalBytes(Licence lic) {
        try {
            Map<String, Object> m = new TreeMap<>();
            m.put("client",             lic.client());
            m.put("issuedAt",           lic.issuedAt() == null ? null : lic.issuedAt().toString());
            m.put("expiresAt",          lic.expiresAt() == null ? null : lic.expiresAt().toString());
            m.put("allowedMappings",    lic.allowedMappings() == null ? List.of()
                                       : new ArrayList<>(lic.allowedMappings()));
            m.put("machineFingerprint", lic.machineFingerprint());
            return CANONICAL.writeValueAsBytes(m);
        } catch (Exception e) {
            throw new RuntimeException("canonicalise licence", e);
        }
    }

    /** Parse the signed envelope. Returns {@code [licence, signatureBase64]}. */
    @SuppressWarnings("unchecked")
    public static Parsed parseEnvelope(String json) {
        try {
            Map<String, Object> m = CANONICAL.readValue(json, Map.class);
            Licence lic = new Licence(
                str(m, "client"),
                m.get("issuedAt")  == null ? null : LocalDate.parse(str(m, "issuedAt")),
                m.get("expiresAt") == null ? null : LocalDate.parse(str(m, "expiresAt")),
                (List<String>) m.getOrDefault("allowedMappings", List.of()),
                (String) m.get("machineFingerprint")
            );
            String sig = (String) m.get("signature");
            return new Parsed(lic, sig);
        } catch (Exception e) {
            throw new RuntimeException("parse licence envelope: " + e.getMessage(), e);
        }
    }

    public static String writeEnvelope(Licence lic, String signatureBase64) {
        try {
            Map<String, Object> m = new TreeMap<>();
            m.put("client",             lic.client());
            m.put("issuedAt",           lic.issuedAt() == null ? null : lic.issuedAt().toString());
            m.put("expiresAt",          lic.expiresAt() == null ? null : lic.expiresAt().toString());
            m.put("allowedMappings",    lic.allowedMappings());
            m.put("machineFingerprint", lic.machineFingerprint());
            m.put("signature",          signatureBase64);
            return CANONICAL.writerWithDefaultPrettyPrinter().writeValueAsString(m);
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    private static String str(Map<String, Object> m, String k) {
        Object v = m.get(k);
        return v == null ? null : v.toString();
    }

    public record Parsed(Licence licence, String signatureBase64) {}
}
