package io.docflow.api.pkg;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.util.*;
import java.util.zip.*;

/**
 * Read / write / verify {@code .dfmod} archives.
 *
 * <p>Layout of a {@code <id>-<version>.dfmod} file (plain ZIP):</p>
 * <pre>
 *   manifest.json      — canonical JSON, keys sorted (byte-for-byte signed)
 *   module.jar         — the actual mapping jar
 *   signature.bin      — Ed25519 signature over SHA-256(manifest.json) || jarSha256
 * </pre>
 *
 * <p>Verification is two steps: (1) recompute the jar's SHA-256 and compare
 * to {@code manifest.json / jarSha256} — this catches a swap of the jar
 * alone; (2) check the Ed25519 signature against the engine's embedded
 * module public key. Tampering with either the jar OR the manifest breaks
 * the signature.</p>
 *
 * <p>Deliberately NOT a JAR with a Manifest signature block: that machinery
 * is tied to RSA / SHA-1, too lenient, and not operator-friendly (jarsigner
 * won't accept Ed25519).</p>
 */
public final class ModulePackage {

    private ModulePackage() {}

    public record Parsed(ModuleManifest manifest, byte[] jarBytes, byte[] signature,
                         byte[] canonicalManifest) {}

    /** Bytes the Ed25519 signature is computed over. */
    public static byte[] signedBytes(byte[] canonicalManifest, String jarSha256) {
        byte[] jarShaBytes = jarSha256.getBytes();
        byte[] out = new byte[canonicalManifest.length + jarShaBytes.length];
        System.arraycopy(canonicalManifest, 0, out, 0, canonicalManifest.length);
        System.arraycopy(jarShaBytes, 0, out, canonicalManifest.length, jarShaBytes.length);
        return out;
    }

    /** Canonical form: keys sorted, strings double-quote-escaped to standard
     *  JSON. Six fields, all nullable strings — a hand-written emitter is
     *  shorter than pulling in Jackson and controls byte-exactness. */
    public static byte[] canonicaliseManifest(ModuleManifest m) {
        StringBuilder sb = new StringBuilder(256);
        sb.append('{');
        appendField(sb, "client",            m.client(),            true);
        appendField(sb, "id",                m.id(),                false);
        appendField(sb, "jarSha256",         m.jarSha256(),         false);
        appendField(sb, "minEngineVersion",  m.minEngineVersion(),  false);
        appendField(sb, "releaseNotesFr",    m.releaseNotesFr(),    false);
        appendField(sb, "version",           m.version(),           false);
        sb.append('}');
        return sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    private static void appendField(StringBuilder sb, String key, String value, boolean first) {
        if (!first) sb.append(',');
        sb.append('"').append(key).append("\":");
        if (value == null) sb.append("null");
        else { sb.append('"'); appendEscaped(sb, value); sb.append('"'); }
    }

    private static void appendEscaped(StringBuilder sb, String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"':  sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else          sb.append(c);
            }
        }
    }

    /** Human-readable manifest included in the .dfmod zip (not signed —
     *  signed bytes come from {@link #canonicaliseManifest}). */
    public static String writeManifestPretty(ModuleManifest m) {
        return new String(canonicaliseManifest(m), java.nio.charset.StandardCharsets.UTF_8);
    }

    /** Hand-rolled parser — the format is small and fixed, so we avoid
     *  pulling Jackson into docflow-api just for this. */
    public static ModuleManifest parseManifest(byte[] json) {
        String s = new String(json, java.nio.charset.StandardCharsets.UTF_8).trim();
        if (!s.startsWith("{") || !s.endsWith("}"))
            throw new RuntimeException("manifest JSON invalid: not an object");
        s = s.substring(1, s.length() - 1);
        Map<String, String> fields = new LinkedHashMap<>();
        int i = 0, n = s.length();
        while (i < n) {
            while (i < n && Character.isWhitespace(s.charAt(i))) i++;
            if (i >= n) break;
            if (s.charAt(i) != '"') throw new RuntimeException("expected \" at " + i);
            int keyEnd = s.indexOf('"', i + 1);
            if (keyEnd < 0) throw new RuntimeException("unterminated key");
            String key = s.substring(i + 1, keyEnd);
            i = keyEnd + 1;
            while (i < n && Character.isWhitespace(s.charAt(i))) i++;
            if (s.charAt(i) != ':') throw new RuntimeException("expected : at " + i);
            i++;
            while (i < n && Character.isWhitespace(s.charAt(i))) i++;
            String value;
            if (s.startsWith("null", i)) { value = null; i += 4; }
            else if (s.charAt(i) == '"') {
                StringBuilder v = new StringBuilder();
                i++;
                while (i < n && s.charAt(i) != '"') {
                    if (s.charAt(i) == '\\' && i + 1 < n) {
                        char esc = s.charAt(i + 1);
                        switch (esc) {
                            case '"':  v.append('"');  i += 2; break;
                            case '\\': v.append('\\'); i += 2; break;
                            case 'n':  v.append('\n'); i += 2; break;
                            case 'r':  v.append('\r'); i += 2; break;
                            case 't':  v.append('\t'); i += 2; break;
                            case 'b':  v.append('\b'); i += 2; break;
                            case 'f':  v.append('\f'); i += 2; break;
                            case 'u':
                                if (i + 5 >= n) throw new RuntimeException("short \\u");
                                v.append((char) Integer.parseInt(s.substring(i + 2, i + 6), 16));
                                i += 6; break;
                            default:   v.append(esc); i += 2; break;
                        }
                    } else {
                        v.append(s.charAt(i));
                        i++;
                    }
                }
                if (i >= n) throw new RuntimeException("unterminated string value");
                i++; // closing quote
                value = v.toString();
            } else {
                throw new RuntimeException("expected \" or null at " + i);
            }
            fields.put(key, value);
            while (i < n && Character.isWhitespace(s.charAt(i))) i++;
            if (i < n && s.charAt(i) == ',') i++;
        }
        return new ModuleManifest(
            fields.get("id"),
            fields.get("version"),
            fields.get("minEngineVersion"),
            fields.get("client"),
            fields.get("jarSha256"),
            fields.get("releaseNotesFr")
        );
    }

    public static String sha256(byte[] bytes) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder sb = new StringBuilder(h.length * 2);
            for (byte b : h) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    /** Read every entry, pull out manifest / jar / signature. */
    public static Parsed read(Path dfmod) throws IOException {
        byte[] manifestBytes = null, jarBytes = null, signature = null;
        try (InputStream in = Files.newInputStream(dfmod);
             ZipInputStream zip = new ZipInputStream(in)) {
            ZipEntry e;
            while ((e = zip.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                zip.transferTo(bos);
                switch (e.getName()) {
                    case "manifest.json"  -> manifestBytes = bos.toByteArray();
                    case "module.jar"     -> jarBytes      = bos.toByteArray();
                    case "signature.bin"  -> signature     = bos.toByteArray();
                    default               -> {} // ignore unknown entries
                }
            }
        }
        if (manifestBytes == null) throw new IOException(".dfmod sans manifest.json");
        if (jarBytes == null)       throw new IOException(".dfmod sans module.jar");
        if (signature == null)      throw new IOException(".dfmod sans signature.bin");
        ModuleManifest manifest = parseManifest(manifestBytes);
        return new Parsed(manifest, jarBytes, signature,
            canonicaliseManifest(manifest));
    }

    /** Verifies the SHA-256 of the jar matches the manifest, then checks
     *  the Ed25519 signature against the given public key. Throws with a
     *  French message on any failure. */
    public static void verify(Parsed p, PublicKey modulePublicKey) {
        verify(p, java.util.List.of(modulePublicKey));
    }

    /** Multi-key verify: tries every public key in order. Succeeds on the
     *  first match; throws with a French message if none verifies. Used by
     *  the engine's module-key rotation set — the current
     *  {@code /docflow-module.pub} plus any rotated-out keys under
     *  {@code /trusted-keys/module/*.pub}. */
    public static void verify(Parsed p, Iterable<PublicKey> modulePublicKeys) {
        String actualSha = sha256(p.jarBytes());
        if (!actualSha.equals(p.manifest().jarSha256())) {
            throw new IllegalArgumentException(
                "Signature .dfmod invalide : le jar a été modifié après signature.");
        }
        byte[] message = signedBytes(p.canonicalManifest(), p.manifest().jarSha256());
        Exception lastException = null;
        for (PublicKey k : modulePublicKeys) {
            try {
                Signature sig = Signature.getInstance("Ed25519");
                sig.initVerify(k);
                sig.update(message);
                if (sig.verify(p.signature())) return;
            } catch (Exception e) {
                // Try the next key — one bad entry shouldn't disqualify a rotation set.
                lastException = e;
            }
        }
        if (lastException != null && !(lastException instanceof IllegalArgumentException)) {
            throw new IllegalArgumentException(
                "Signature .dfmod invalide : " + lastException.getMessage(), lastException);
        }
        throw new IllegalArgumentException(
            "Signature .dfmod invalide : clé publique inconnue ou manifest modifié.");
    }

    /** Package a jar into a .dfmod, computing the jar hash and signing with
     *  the given signer. The CLI side uses this; the engine never calls it. */
    public static byte[] pack(ModuleManifest base, byte[] jarBytes, Signer signer) throws Exception {
        String jarSha = sha256(jarBytes);
        ModuleManifest full = new ModuleManifest(
            base.id(), base.version(), base.minEngineVersion(),
            base.client(), jarSha, base.releaseNotesFr());
        byte[] canonical = canonicaliseManifest(full);
        byte[] sig = signer.sign(signedBytes(canonical, jarSha));
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(baos)) {
            out.putNextEntry(new ZipEntry("manifest.json"));
            out.write(writeManifestPretty(full).getBytes());
            out.closeEntry();
            out.putNextEntry(new ZipEntry("module.jar"));
            out.write(jarBytes);
            out.closeEntry();
            out.putNextEntry(new ZipEntry("signature.bin"));
            out.write(sig);
            out.closeEntry();
        }
        return baos.toByteArray();
    }

    @FunctionalInterface public interface Signer { byte[] sign(byte[] message) throws Exception; }
}
