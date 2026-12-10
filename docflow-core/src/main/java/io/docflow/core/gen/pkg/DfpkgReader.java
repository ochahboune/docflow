package io.docflow.core.gen.pkg;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.docflow.core.gen.engine.TransformEngine;
import io.docflow.core.gen.model.FieldDef;
import io.docflow.core.gen.model.TransformLogic;
import io.docflow.core.gen.reader.*;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.PublicKey;
import java.security.Signature;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public final class DfpkgReader {

    private static final ObjectMapper JSON = new ObjectMapper();

    private DfpkgReader() {}

    /**
     * Reads a .dfpkg archive. If trustedKey is non-null the signature is verified;
     * throws PackageVerificationException on failure.
     */
    public static DfpkgContents read(byte[] dfpkgBytes, PublicKey trustedKey) throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(dfpkgBytes))) {
            ZipEntry ze;
            while ((ze = zis.getNextEntry()) != null) {
                if (!ze.isDirectory()) entries.put(ze.getName(), zis.readAllBytes());
                zis.closeEntry();
            }
        }

        byte[] manifestBytes = entries.get("manifest.json");
        if (manifestBytes == null) throw new PackageVerificationException("manifest.json absent du paquet");
        PackageManifest manifest = JSON.readValue(manifestBytes, PackageManifest.class);

        if (trustedKey != null) {
            if (manifest.signatureBase64() == null) {
                throw new PackageVerificationException("Le paquet n'est pas signé");
            }
            TreeMap<String, byte[]> payload = new TreeMap<>(entries);
            payload.remove("manifest.json");
            byte[] msg = DfpkgWriter.canonicalMessage(payload);
            byte[] sigBytes = Base64.getDecoder().decode(manifest.signatureBase64());
            Signature sig = Signature.getInstance("Ed25519");
            sig.initVerify(trustedKey);
            sig.update(msg);
            if (!sig.verify(sigBytes)) {
                throw new PackageVerificationException("Signature invalide — paquet corrompu ou non autorisé");
            }
        }

        String logicYaml = new String(entries.get("logic.yaml"), StandardCharsets.UTF_8);
        String customerYaml = entries.containsKey("customer.yaml")
            ? new String(entries.get("customer.yaml"), StandardCharsets.UTF_8) : null;
        byte[] templateDocx = entries.get("template.docx");

        // Collect example names (sorted)
        Set<String> exNames = new TreeSet<>();
        for (String key : entries.keySet()) {
            if (key.startsWith("examples/") && key.endsWith("/expected.json")) {
                String[] parts = key.split("/");
                if (parts.length == 3) exNames.add(parts[1]);
            }
        }
        List<ExamplePair> examples = new ArrayList<>();
        for (String exName : exNames) {
            String prefix = "examples/" + exName + "/";
            String docAKey = null; String ext = "docx";
            for (String k : entries.keySet()) {
                if (k.startsWith(prefix + "doc-a.")) {
                    docAKey = k;
                    ext = k.substring(k.lastIndexOf('.') + 1);
                    break;
                }
            }
            byte[] docABytes = docAKey != null ? entries.get(docAKey) : null;
            byte[] expBytes = entries.get(prefix + "expected.json");
            @SuppressWarnings("unchecked")
            Map<String, Object> raw = JSON.readValue(expBytes, Map.class);
            String expFail = raw.containsKey("_expectedFailure") ? raw.get("_expectedFailure").toString() : null;
            Map<String, Object> expected = new LinkedHashMap<>(raw);
            expected.remove("_expectedFailure");
            examples.add(new ExamplePair(exName, docABytes, ext, expected, expFail));
        }

        return new DfpkgContents(logicYaml, customerYaml, templateDocx, examples);
    }

    /**
     * Replays all embedded examples against the transformation engine.
     * Returns a list of failure descriptions; empty list means all examples pass.
     */
    public static List<String> verifyExamples(DfpkgContents contents) throws Exception {
        TransformLogic logic = TransformLogic.parse(contents.logicYaml());
        TransformEngine engine = TransformEngine.load(logic);
        CustomerConfig config = contents.customerYaml() != null
            ? CustomerConfig.parse(contents.customerYaml())
            : new CustomerConfig();

        List<String> failures = new ArrayList<>();
        for (ExamplePair ex : contents.examples()) {
            if (ex.docABytes() == null) continue;
            ReadResult read = extractDocA(ex.docABytes(), ex.docAExtension(), config);
            Map<String, Object> provided = new LinkedHashMap<>(read.scalars());
            config.getDefaults().forEach(provided::putIfAbsent);
            var evalResult = engine.evaluate(provided, read.collections());

            if (ex.expectedFailure() != null) {
                // This example is expected to fail a specific check
                boolean checkFailed = evalResult.errors().stream()
                    .anyMatch(e -> e.fieldName().contains(ex.expectedFailure())
                                   || e.message().contains(ex.expectedFailure()));
                if (!checkFailed) {
                    failures.add(ex.name() + " : attendait l'échec du contrôle «"
                        + ex.expectedFailure() + "» mais le contrôle a passé");
                }
                continue; // don't compare expected values for failure examples
            }

            for (Map.Entry<String, Object> entry : ex.expectedValues().entrySet()) {
                Object actual = evalResult.value(entry.getKey());
                if (!valuesMatch(actual, entry.getValue())) {
                    failures.add(ex.name() + "." + entry.getKey()
                        + " : attendu=" + entry.getValue() + ", obtenu=" + actual);
                }
            }
        }
        return failures;
    }

    private static ReadResult extractDocA(byte[] bytes, String ext, CustomerConfig config) throws Exception {
        return switch (ext.toLowerCase()) {
            case "docx" -> DocxExtractor.extract(bytes, config);
            case "xlsx" -> XlsxExtractor.extract(bytes, config);
            case "pdf"  -> PdfExtractor.extract(bytes, config);
            default     -> DocxExtractor.extract(bytes, config);
        };
    }

    private static boolean valuesMatch(Object actual, Object expected) {
        if (actual == null && expected == null) return true;
        if (actual == null || expected == null) return false;
        // Normalize fr-MA formatting so "57 000,00" parses as 57000.00 (matches atelier's rule).
        String a = normalizeFrMA(actual.toString());
        String e = normalizeFrMA(expected.toString());
        try {
            BigDecimal bdA = new BigDecimal(a);
            BigDecimal bdE = new BigDecimal(e);
            return bdA.compareTo(bdE) == 0;
        } catch (NumberFormatException ignored) {}
        return actual.toString().equals(expected.toString());
    }

    /** Strips thin spaces / NBSP / regular whitespace / percent, swaps fr-MA "," → ".". */
    private static String normalizeFrMA(String s) {
        if (s == null) return "";
        return s.replaceAll("[\\u202F\\u00A0\\s%]", "").replace(",", ".");
    }
}
