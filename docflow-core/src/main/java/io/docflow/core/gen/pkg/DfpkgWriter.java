package io.docflow.core.gen.pkg;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.util.LinkedHashMap;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.Signature;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class DfpkgWriter {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HexFormat HEX = HexFormat.of();

    private DfpkgWriter() {}

    /**
     * Creates a .dfpkg ZIP archive. Pass null for privateKey/publicKeyBase64 to skip signing.
     */
    public static byte[] write(DfpkgContents contents, String name, String engineVersion,
                               PrivateKey privateKey, String publicKeyBase64) throws Exception {
        // Build deterministic payload entries (TreeMap = sorted by name)
        TreeMap<String, byte[]> payload = new TreeMap<>();
        payload.put("logic.yaml", contents.logicYaml().getBytes(StandardCharsets.UTF_8));
        if (contents.customerYaml() != null) {
            payload.put("customer.yaml", contents.customerYaml().getBytes(StandardCharsets.UTF_8));
        }
        if (contents.templateDocx() != null) {
            payload.put("template.docx", contents.templateDocx());
        }
        for (ExamplePair ex : contents.examples()) {
            String prefix = "examples/" + ex.name() + "/";
            payload.put(prefix + "doc-a." + ex.docAExtension(), ex.docABytes());
            Map<String, Object> expectedJson = new LinkedHashMap<>(ex.expectedValues());
            if (ex.expectedFailure() != null) expectedJson.put("_expectedFailure", ex.expectedFailure());
            payload.put(prefix + "expected.json", JSON.writeValueAsBytes(expectedJson));
        }

        // Sign the canonical digest of all payload entries
        String sigBase64 = null;
        if (privateKey != null) {
            byte[] msg = canonicalMessage(payload);
            Signature sig = Signature.getInstance("Ed25519");
            sig.initSign(privateKey);
            sig.update(msg);
            sigBase64 = Base64.getEncoder().encodeToString(sig.sign());
        }

        // Build example summaries (all pass = they were added only after passing)
        List<PackageManifest.ExampleSummary> summaries = contents.examples().stream()
            .map(e -> new PackageManifest.ExampleSummary(e.name(), true))
            .toList();

        PackageManifest manifest = new PackageManifest(
            name, "1.0", engineVersion, "1.0",
            publicKeyBase64, sigBase64, summaries);

        // Write ZIP
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            addEntry(zos, "manifest.json", JSON.writeValueAsBytes(manifest));
            for (Map.Entry<String, byte[]> e : payload.entrySet()) {
                addEntry(zos, e.getKey(), e.getValue());
            }
        }
        return baos.toByteArray();
    }

    static byte[] canonicalMessage(TreeMap<String, byte[]> entries) throws Exception {
        MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, byte[]> e : entries.entrySet()) {
            sha256.reset();
            sb.append(e.getKey()).append(':').append(HEX.formatHex(sha256.digest(e.getValue()))).append('\n');
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void addEntry(ZipOutputStream zos, String name, byte[] bytes) throws Exception {
        ZipEntry ze = new ZipEntry(name);
        ze.setSize(bytes.length);
        zos.putNextEntry(ze);
        zos.write(bytes);
        zos.closeEntry();
    }
}
