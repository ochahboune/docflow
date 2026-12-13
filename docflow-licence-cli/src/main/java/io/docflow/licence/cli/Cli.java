package io.docflow.licence.cli;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.Console;
import java.nio.file.*;
import java.security.*;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.LocalDate;
import java.util.*;

/**
 * Aryamind-side Ed25519 licence CLI with SQLite-backed registry + audit log.
 *
 * <p>Commands:</p>
 * <ul>
 *   <li>{@code init}            — new keypair (encrypted PKCS#8 + PEM pub)</li>
 *   <li>{@code issue}           — sign a fresh licence; persist envelope in the registry</li>
 *   <li>{@code renew}           — re-sign an existing licence with a new {@code expiresAt}</li>
 *   <li>{@code add-mapping}     — re-sign with an extra mapping id</li>
 *   <li>{@code remove-mapping}  — re-sign with a mapping id dropped</li>
 *   <li>{@code list}            — tabular dump of the registry</li>
 *   <li>{@code show}            — full envelope for one licence id</li>
 *   <li>{@code export-csv}      — CSV of the registry</li>
 *   <li>{@code audit}           — last N audit entries, newest first</li>
 *   <li>{@code rotate-key}      — generate a successor keypair; record a ROTATE_KEY event</li>
 * </ul>
 *
 * <p><strong>The private key never leaves the operator's machine.</strong>
 * This CLI is explicitly excluded from the customer release zip.</p>
 */
public final class Cli {

    private static final String ENCRYPTED_MARKER = "DOCFLOW-ENCRYPTED-PKCS8-AES-GCM-v1";
    private static final int PBKDF2_ITERATIONS   = 310_000;
    private static final int SALT_BYTES          = 16;
    private static final int GCM_IV_BYTES        = 12;
    private static final int GCM_TAG_BITS        = 128;

    public static void main(String[] argv) throws Exception {
        List<String> args = new ArrayList<>(Arrays.asList(argv));
        if (args.isEmpty()) usage(1);
        String cmd = args.remove(0);
        switch (cmd) {
            case "init"            -> init(args);
            case "issue"           -> issue(args);
            case "renew"           -> renew(args);
            case "add-mapping"     -> addMapping(args);
            case "remove-mapping"  -> removeMapping(args);
            case "list"            -> list(args);
            case "show"            -> show(args);
            case "export-csv"      -> exportCsv(args);
            case "audit"           -> audit(args);
            case "rotate-key"      -> rotateKey(args);
            case "-h", "--help", "help" -> usage(0);
            default -> { System.err.println("Unknown command: " + cmd); usage(2); }
        }
    }

    // ── init ──────────────────────────────────────────────────────

    private static void init(List<String> args) throws Exception {
        Path dir  = Path.of(flag(args, "--key",  defaultKeyDir()));
        String nm = flag(args, "--name", "docflow");
        writeKeypair(dir, nm);
    }

    /** Generate + persist a passphrase-encrypted Ed25519 keypair. Shared by
     *  both {@code init} and {@code rotate-key}, so passphrase-prompt + file
     *  layout can never drift between them. Returns the public key file. */
    private static Path writeKeypair(Path dir, String nm) throws Exception {
        Files.createDirectories(dir);
        Path priv = dir.resolve(nm + ".priv.pem");
        Path pub  = dir.resolve(nm + ".pub");
        if (Files.exists(priv) || Files.exists(pub)) {
            System.err.println("Key files already exist. Refusing to overwrite:");
            System.err.println("  " + priv);
            System.err.println("  " + pub);
            System.exit(3);
        }
        for (String w : io.docflow.licence.cli.util.KeyLocationWarnings.warningsFor(priv)) {
            System.err.println(w);
        }
        char[] pass = readPassphrase("Set passphrase (≥ 12 chars): ");
        char[] pass2 = readPassphrase("Confirm passphrase: ");
        if (!Arrays.equals(pass, pass2)) {
            System.err.println("Passphrases differ."); System.exit(4);
        }
        if (pass.length < 12) {
            System.err.println("Passphrase too short — need at least 12 characters."); System.exit(5);
        }

        KeyPair kp = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        byte[] privPkcs8 = kp.getPrivate().getEncoded();
        byte[] encrypted = encrypt(pass, privPkcs8);

        Files.writeString(priv, pemBlock("DOCFLOW ENCRYPTED PRIVATE KEY", encrypted));
        Files.writeString(pub,
            "-----BEGIN PUBLIC KEY-----\n"
          + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(kp.getPublic().getEncoded())
          + "\n-----END PUBLIC KEY-----\n");
        try { Files.setPosixFilePermissions(priv,
            java.util.Set.of(java.nio.file.attribute.PosixFilePermission.OWNER_READ,
                             java.nio.file.attribute.PosixFilePermission.OWNER_WRITE)); }
        catch (UnsupportedOperationException ignored) {}
        Arrays.fill(pass, '\0'); Arrays.fill(pass2, '\0');
        System.out.println("Wrote " + priv);
        System.out.println("Wrote " + pub);
        return pub;
    }

    // ── issue ─────────────────────────────────────────────────────

    private static void issue(List<String> args) throws Exception {
        Path privFile  = flag(args, "--key", null) != null
            ? Path.of(required(args, "--key")) : null;
        String client  = required(args, "--client");
        LocalDate until = LocalDate.parse(required(args, "--until"));
        LocalDate issuedAt = args.contains("--issued")
            ? LocalDate.parse(required(args, "--issued")) : LocalDate.now();
        String fingerprint = flag(args, "--fingerprint", null);
        String outPath = flag(args, "--out", null);
        Path db = optionalDbPath(args);
        List<String> allowed = multi(args, "--allow");
        if (allowed.isEmpty()) {
            System.err.println("At least one --allow <mapping-id> is required (or --allow '*').");
            System.exit(6);
        }

        Signed signed = signLicence(args, privFile, client, issuedAt, until, allowed, fingerprint);
        writeEnvelope(signed.envelopeJson, outPath);

        if (db != null) {
            try (Registry reg = new Registry(db)) {
                reg.insertIssued(toRecord(signed), actor());
            }
        }
    }

    // ── renew / add-mapping / remove-mapping ──────────────────────

    private static void renew(List<String> args) throws Exception {
        Path db   = requiredDbPath(args);
        String id = required(args, "--id");
        LocalDate until = LocalDate.parse(required(args, "--until"));
        Path privFile = flag(args, "--key", null) != null
            ? Path.of(required(args, "--key")) : null;
        String outPath = flag(args, "--out", null);

        try (Registry reg = new Registry(db)) {
            Registry.Row existing = requireRow(reg, id);
            Signed signed = signLicence(args, privFile, existing.client(),
                LocalDate.parse(existing.issuedAt()), until,
                existing.allowedMappings(), existing.machineFingerprint());
            writeEnvelope(signed.envelopeJson, outPath);
            reg.updateLicence(id, toRecord(signed), "RENEW", actor(),
                "from=" + existing.expiresAt() + ";to=" + until);
        }
    }

    private static void addMapping(List<String> args) throws Exception {
        Path db   = requiredDbPath(args);
        String id = required(args, "--id");
        String mapping = required(args, "--mapping");
        Path privFile = flag(args, "--key", null) != null
            ? Path.of(required(args, "--key")) : null;
        String outPath = flag(args, "--out", null);

        try (Registry reg = new Registry(db)) {
            Registry.Row existing = requireRow(reg, id);
            if (existing.allowedMappings().contains(mapping)) {
                System.err.println("Mapping already allowed: " + mapping);
                System.exit(8);
            }
            List<String> newAllowed = new ArrayList<>(existing.allowedMappings());
            newAllowed.add(mapping);
            Signed signed = signLicence(args, privFile, existing.client(),
                LocalDate.parse(existing.issuedAt()),
                LocalDate.parse(existing.expiresAt()),
                newAllowed, existing.machineFingerprint());
            writeEnvelope(signed.envelopeJson, outPath);
            reg.updateLicence(id, toRecord(signed), "ADD_MAPPING", actor(),
                "added=" + mapping);
        }
    }

    private static void removeMapping(List<String> args) throws Exception {
        Path db   = requiredDbPath(args);
        String id = required(args, "--id");
        String mapping = required(args, "--mapping");
        Path privFile = flag(args, "--key", null) != null
            ? Path.of(required(args, "--key")) : null;
        String outPath = flag(args, "--out", null);

        try (Registry reg = new Registry(db)) {
            Registry.Row existing = requireRow(reg, id);
            if (!existing.allowedMappings().contains(mapping)) {
                System.err.println("Mapping not currently allowed: " + mapping);
                System.exit(9);
            }
            List<String> newAllowed = new ArrayList<>(existing.allowedMappings());
            newAllowed.remove(mapping);
            if (newAllowed.isEmpty()) {
                System.err.println("Refusing to remove the last mapping — would brick the licence.");
                System.exit(10);
            }
            Signed signed = signLicence(args, privFile, existing.client(),
                LocalDate.parse(existing.issuedAt()),
                LocalDate.parse(existing.expiresAt()),
                newAllowed, existing.machineFingerprint());
            writeEnvelope(signed.envelopeJson, outPath);
            reg.updateLicence(id, toRecord(signed), "REMOVE_MAPPING", actor(),
                "removed=" + mapping);
        }
    }

    // ── list / show / export-csv / audit ─────────────────────────

    private static void list(List<String> args) {
        Path db = requiredDbPath(args);
        // --expiring 60d → only rows whose expiresAt is within N days from
        // today. Prints a ready-to-send French reminder sentence per client,
        // so support staff can forward it verbatim.
        Integer windowDays = parseExpiringWindow(flag(args, "--expiring", null));
        LocalDate today = LocalDate.now();
        try (Registry reg = new Registry(db)) {
            List<Registry.Row> rows = reg.list();
            if (rows.isEmpty()) { System.out.println("(empty registry)"); return; }
            boolean any = false;
            for (Registry.Row r : rows) {
                if (windowDays != null) {
                    LocalDate exp = LocalDate.parse(r.expiresAt());
                    long days = exp.toEpochDay() - today.toEpochDay();
                    if (days < 0 || days > windowDays) continue;
                    any = true;
                    System.out.printf("%s  %-30s  %s  (%d jour%s)%n",
                        r.id(), r.client(), r.expiresAt(), days, days > 1 ? "s" : "");
                    String fr = exp.format(java.time.format.DateTimeFormatter
                        .ofPattern("dd/MM/yyyy"));
                    System.out.printf("  Rappel : « Bonjour %s, votre licence Docflow "
                        + "arrive à échéance le %s. Pour éviter toute interruption, "
                        + "merci de nous confirmer le renouvellement avant cette date. »%n%n",
                        r.client(), fr);
                } else {
                    any = true;
                    System.out.printf("%s  %-30s  %s  %s%n",
                        r.id(), r.client(), r.expiresAt(),
                        String.join(",", r.allowedMappings()));
                }
            }
            if (windowDays != null && !any) {
                System.out.printf("Aucune licence n'expire dans les %d prochains jours.%n",
                    windowDays);
            }
        }
    }

    /** Accepts {@code 60d}, {@code 60}, {@code 2w}, {@code 1m}. {@code null}
     *  = feature off. */
    private static Integer parseExpiringWindow(String v) {
        if (v == null || v.isBlank()) return null;
        String s = v.trim().toLowerCase();
        int n;
        char unit = 'd';
        if (!Character.isDigit(s.charAt(s.length() - 1))) {
            unit = s.charAt(s.length() - 1);
            s = s.substring(0, s.length() - 1);
        }
        try { n = Integer.parseInt(s); }
        catch (NumberFormatException e) {
            System.err.println("Invalid --expiring value: " + v);
            System.exit(12);
            return null;
        }
        return switch (unit) {
            case 'd' -> n;
            case 'w' -> n * 7;
            case 'm' -> n * 30;
            default  -> { System.err.println("Invalid --expiring unit: " + unit); System.exit(12); yield n; }
        };
    }

    private static void show(List<String> args) {
        Path db = requiredDbPath(args);
        String id = required(args, "--id");
        try (Registry reg = new Registry(db)) {
            Registry.Row r = requireRow(reg, id);
            System.out.println(r.envelopeJson());
        }
    }

    private static void exportCsv(List<String> args) throws Exception {
        Path db = requiredDbPath(args);
        String outPath = flag(args, "--out", null);
        StringBuilder sb = new StringBuilder();
        sb.append("id;client;issuedAt;expiresAt;allowedMappings;machineFingerprint;createdAt;updatedAt\n");
        try (Registry reg = new Registry(db)) {
            for (Registry.Row r : reg.list()) {
                sb.append(csv(r.id())).append(';')
                  .append(csv(r.client())).append(';')
                  .append(csv(r.issuedAt())).append(';')
                  .append(csv(r.expiresAt())).append(';')
                  .append(csv(String.join("|", r.allowedMappings()))).append(';')
                  .append(csv(r.machineFingerprint())).append(';')
                  .append(csv(r.createdAt())).append(';')
                  .append(csv(r.updatedAt())).append('\n');
            }
        }
        if (outPath != null) { Files.writeString(Path.of(outPath), sb.toString());
            System.err.println("Wrote " + outPath); }
        else                 System.out.print(sb);
    }

    private static void audit(List<String> args) {
        Path db = requiredDbPath(args);
        int limit = Integer.parseInt(flag(args, "--limit", "100"));
        try (Registry reg = new Registry(db)) {
            for (Registry.AuditRow a : reg.audit(limit)) {
                System.out.printf("%s  %-12s  %-14s  %s  %s%n",
                    a.ts(), a.actor(), a.action(),
                    a.licenceId() == null ? "-" : a.licenceId(),
                    a.details() == null ? "" : a.details());
            }
        }
    }

    // ── rotate-key ────────────────────────────────────────────────

    private static void rotateKey(List<String> args) throws Exception {
        Path db = requiredDbPath(args);
        Path dir = Path.of(required(args, "--key"));
        String nm = required(args, "--name");
        Path pub = writeKeypair(dir, nm);
        try (Registry reg = new Registry(db)) {
            reg.appendAudit(actor(), "ROTATE_KEY", null,
                "name=" + nm + ";pub=" + pub.getFileName());
        }
        System.out.println();
        System.out.println("Key rotated. New licences signed with "
            + dir.resolve(nm + ".priv.pem") + " will use " + pub.getFileName() + ".");
        System.out.println("Add the new .pub next to the existing one in the engine's trust dir "
            + "so historical licences still verify.");
    }

    // ── signing (shared by issue / renew / add / remove) ─────────

    private record Signed(String client, String issuedAt, String expiresAt,
                          List<String> allowedMappings, String machineFingerprint,
                          String signatureB64, String envelopeJson) {}

    private static Signed signLicence(Path privFile, String client,
            LocalDate issuedAt, LocalDate until, List<String> allowed,
            String fingerprint) throws Exception {
        return signLicence(List.of(), privFile, client, issuedAt, until, allowed, fingerprint);
    }

    private static Signed signLicence(List<String> argsForP11, Path privFile, String client,
            LocalDate issuedAt, LocalDate until, List<String> allowed,
            String fingerprint) throws Exception {
        PrivateKey priv = resolveSigningKey(argsForP11, privFile);

        LinkedHashMap<String, Object> lic = new LinkedHashMap<>();
        lic.put("client",             client);
        lic.put("issuedAt",           issuedAt.toString());
        lic.put("expiresAt",          until.toString());
        lic.put("allowedMappings",    allowed);
        lic.put("machineFingerprint", fingerprint);

        byte[] canonical = canonicalBytes(lic);
        Signature sig = Signature.getInstance("Ed25519");
        sig.initSign(priv);
        sig.update(canonical);
        String signatureB64 = Base64.getEncoder().encodeToString(sig.sign());

        LinkedHashMap<String, Object> envelope = new LinkedHashMap<>(lic);
        envelope.put("signature", signatureB64);
        String json = CANONICAL.writerWithDefaultPrettyPrinter().writeValueAsString(sort(envelope));
        return new Signed(client, issuedAt.toString(), until.toString(),
            allowed, fingerprint, signatureB64, json);
    }

    private static void writeEnvelope(String json, String outPath) throws Exception {
        if (outPath != null) { Files.writeString(Path.of(outPath), json);
            System.err.println("Wrote " + outPath); }
        else                 System.out.println(json);
    }

    private static Registry.SignedLicence toRecord(Signed s) {
        return new Registry.SignedLicence(
            s.client(), s.issuedAt(), s.expiresAt(),
            s.allowedMappings(), s.machineFingerprint(),
            s.signatureB64(), s.envelopeJson());
    }

    private static Registry.Row requireRow(Registry reg, String id) {
        Registry.Row r = reg.get(id);
        if (r == null) { System.err.println("Unknown licence id: " + id); System.exit(11); }
        return r;
    }

    // ── canonical JSON (must match engine's LicenceJson) ─────────

    private static final ObjectMapper CANONICAL = JsonMapper.builder()
        .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
        .serializationInclusion(JsonInclude.Include.ALWAYS)
        .addModule(new JavaTimeModule())
        .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
        .build();

    private static byte[] canonicalBytes(Map<String, Object> lic) throws Exception {
        return CANONICAL.writeValueAsBytes(sort(lic));
    }

    private static Map<String, Object> sort(Map<String, Object> m) { return new TreeMap<>(m); }

    // ── crypto helpers ────────────────────────────────────────────

    private static byte[] encrypt(char[] pass, byte[] plaintext) throws Exception {
        byte[] salt = new byte[SALT_BYTES]; new SecureRandom().nextBytes(salt);
        byte[] iv   = new byte[GCM_IV_BYTES]; new SecureRandom().nextBytes(iv);
        SecretKeyFactory kf = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
        byte[] keyBytes = kf.generateSecret(new PBEKeySpec(pass, salt, PBKDF2_ITERATIONS, 256))
            .getEncoded();
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(keyBytes, "AES"),
            new javax.crypto.spec.GCMParameterSpec(GCM_TAG_BITS, iv));
        byte[] ciphertext = c.doFinal(plaintext);
        byte[] marker = Arrays.copyOf(ENCRYPTED_MARKER.getBytes(), 32);
        byte[] out = new byte[marker.length + salt.length + iv.length + ciphertext.length];
        int o = 0;
        System.arraycopy(marker,     0, out, o, marker.length);     o += marker.length;
        System.arraycopy(salt,       0, out, o, salt.length);       o += salt.length;
        System.arraycopy(iv,         0, out, o, iv.length);         o += iv.length;
        System.arraycopy(ciphertext, 0, out, o, ciphertext.length);
        return out;
    }

    private static byte[] decrypt(char[] pass, byte[] blob) throws Exception {
        byte[] marker = Arrays.copyOfRange(blob, 0, 32);
        byte[] expect = Arrays.copyOf(ENCRYPTED_MARKER.getBytes(), 32);
        if (!Arrays.equals(marker, expect))
            throw new IllegalArgumentException("Not a docflow-encrypted private key");
        byte[] salt = Arrays.copyOfRange(blob, 32, 32 + SALT_BYTES);
        byte[] iv   = Arrays.copyOfRange(blob, 32 + SALT_BYTES, 32 + SALT_BYTES + GCM_IV_BYTES);
        byte[] ct   = Arrays.copyOfRange(blob, 32 + SALT_BYTES + GCM_IV_BYTES, blob.length);
        SecretKeyFactory kf = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
        byte[] keyBytes = kf.generateSecret(new PBEKeySpec(pass, salt, PBKDF2_ITERATIONS, 256))
            .getEncoded();
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(keyBytes, "AES"),
            new javax.crypto.spec.GCMParameterSpec(GCM_TAG_BITS, iv));
        return c.doFinal(ct);
    }

    /** Resolve the Ed25519 signing key — either a passphrase-protected
     *  PEM file (default) or a PKCS#11 token when {@code --pkcs11} is set.
     *  Warnings about risky file locations fire on the file-key path
     *  (system drive, cloud-synced folder). */
    private static PrivateKey resolveSigningKey(List<String> args, Path privFile) throws Exception {
        String p11Lib = flag(args, "--pkcs11", null);
        if (p11Lib != null && !p11Lib.isBlank()) {
            int slot = Integer.parseInt(requiredFromList(args, "--slot"));
            String label = requiredFromList(args, "--key-label");
            char[] pin = readPassphrase("PIN du jeton PKCS#11 : ");
            try {
                return loadFromPkcs11(p11Lib, slot, label, pin);
            } finally {
                Arrays.fill(pin, '\0');
            }
        }
        if (privFile == null) {
            System.err.println("Missing --key or --pkcs11 for signing."); System.exit(10);
        }
        for (String w : io.docflow.licence.cli.util.KeyLocationWarnings.warningsFor(privFile)) {
            System.err.println(w);
        }
        char[] pass = readPassphrase("Passphrase for " + privFile.getFileName() + ": ");
        try {
            return loadEncryptedPrivateKey(privFile, pass);
        } finally {
            Arrays.fill(pass, '\0');
        }
    }

    /** {@link #required(List, String)} works on the private argv parser;
     *  this variant operates on a raw caller-supplied list so helpers can
     *  reuse it after the argv has been consumed. */
    private static String requiredFromList(List<String> args, String name) {
        int i = args.indexOf(name);
        if (i < 0 || i + 1 >= args.size()) {
            System.err.println("Missing: " + name); System.exit(7);
        }
        return args.get(i + 1);
    }

    private static PrivateKey loadEncryptedPrivateKey(Path file, char[] pass) throws Exception {
        String pem = Files.readString(file);
        String body = pem
            .replaceAll("-----BEGIN [^-]+-----", "")
            .replaceAll("-----END [^-]+-----", "")
            .replaceAll("\\s+", "");
        byte[] blob = Base64.getDecoder().decode(body);
        byte[] pkcs8 = decrypt(pass, blob);
        try {
            return KeyFactory.getInstance("Ed25519").generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
        } finally {
            // Overwrite the decrypted PKCS#8 bytes as soon as the key is
            // instantiated — the KeyFactory has already copied the material
            // into its own structure. Belt-and-braces: covers a debugger
            // snapshot or a heap dump written seconds later.
            java.util.Arrays.fill(pkcs8, (byte) 0);
            java.util.Arrays.fill(blob, (byte) 0);
        }
    }

    /** Opens a PKCS#11 session via SunPKCS11 and returns the Ed25519
     *  private key identified by {@code keyLabel}. Fails fast with a
     *  French message when the JRE lacks SunPKCS11, the module can't be
     *  opened, or the key's algorithm isn't Ed25519/EdDSA. Called from
     *  the signing helpers only when {@code --pkcs11} is set. */
    static PrivateKey loadFromPkcs11(String libraryPath, int slot,
            String keyLabel, char[] pin) throws Exception {
        Provider base = Security.getProvider("SunPKCS11");
        if (base == null) {
            throw new IllegalStateException(
                "Ce JRE ne fournit pas SunPKCS11 — le mode --pkcs11 n'est pas disponible. "
              + "Utilisez une clé chiffrée (--key) à la place.");
        }
        String config = "--name=docflow-sign\n"
                      + "library=" + libraryPath + "\n"
                      + "slot=" + slot + "\n";
        Provider configured;
        try {
            configured = base.configure(config);
        } catch (Exception e) {
            throw new IllegalStateException(
                "Impossible d'ouvrir le module PKCS#11 « " + libraryPath + " » "
              + "(slot " + slot + ") : " + e.getMessage(), e);
        }
        Security.addProvider(configured);
        try {
            KeyStore ks = KeyStore.getInstance("PKCS11", configured);
            ks.load(null, pin);
            java.security.Key key = ks.getKey(keyLabel, null);
            if (key == null) {
                throw new IllegalStateException(
                    "Aucune clé « " + keyLabel + " » dans le slot " + slot + ".");
            }
            if (!(key instanceof PrivateKey priv)) {
                throw new IllegalStateException(
                    "L'objet « " + keyLabel + " » n'est pas une clé privée.");
            }
            String alg = priv.getAlgorithm();
            if (alg == null || (!"Ed25519".equalsIgnoreCase(alg) && !"EdDSA".equalsIgnoreCase(alg))) {
                throw new IllegalStateException(
                    "Clé matérielle non supportée : algorithme « " + alg + " ». "
                  + "Docflow signe en Ed25519. Rebasculez sur --key si votre jeton "
                  + "ne gère pas Ed25519.");
            }
            return priv;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(
                "Échec PKCS#11 : " + e.getMessage(), e);
        }
    }

    private static String pemBlock(String header, byte[] body) {
        return "-----BEGIN " + header + "-----\n"
             + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(body)
             + "\n-----END " + header + "-----\n";
    }

    // ── argv / prompts / paths / csv ────────────────────────────

    private static java.io.BufferedReader stdinReader;

    /** Priority:
     *  <ol>
     *    <li>{@code DOCFLOW_LICENCE_PASSPHRASE} env var — set by CI
     *        smokes so passphrase delivery does not depend on the
     *        host's stdin plumbing. On mintty/Git Bash
     *        {@link System#console()} is non-null even when stdin is
     *        piped, which makes {@link Console#readPassword} wait on
     *        the TTY and ignore the pipe forever. The env var avoids
     *        that entire category of flake.</li>
     *    <li>Interactive console when present (operator workflow).</li>
     *    <li>Piped stdin via BufferedReader (Linux shells where
     *        console is null under redirect).</li>
     *  </ol> */
    private static char[] readPassphrase(String prompt) {
        String fromEnv = System.getenv("DOCFLOW_LICENCE_PASSPHRASE");
        if (fromEnv != null && !fromEnv.isEmpty()) return fromEnv.toCharArray();
        Console console = System.console();
        if (console != null) return console.readPassword("%s", prompt);
        System.err.print(prompt);
        try {
            if (stdinReader == null) stdinReader = new java.io.BufferedReader(
                new java.io.InputStreamReader(System.in));
            String line = stdinReader.readLine();
            if (line == null) throw new RuntimeException("stdin closed before passphrase was read");
            return line.toCharArray();
        } catch (java.io.IOException e) {
            throw new RuntimeException("stdin read failed", e);
        }
    }

    private static String flag(List<String> args, String name, String fallback) {
        int i = args.indexOf(name);
        if (i < 0 || i + 1 >= args.size()) return fallback;
        return args.get(i + 1);
    }

    private static List<String> multi(List<String> args, String name) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < args.size(); i++) {
            if (name.equals(args.get(i)) && i + 1 < args.size()) out.add(args.get(i + 1));
        }
        return out;
    }

    private static String required(List<String> args, String name) {
        String v = flag(args, name, null);
        if (v == null) { System.err.println("Missing: " + name); usage(7); }
        return v;
    }

    /** Resolve the registry file path from {@code --db} or
     *  {@code DOCFLOW_LICENCE_DB}; defaults to
     *  {@code ~/.docflow-licence/registry.sqlite}. Required for every
     *  subcommand that reads or writes the registry. */
    private static Path requiredDbPath(List<String> args) {
        String v = flag(args, "--db", System.getenv("DOCFLOW_LICENCE_DB"));
        if (v == null) v = defaultKeyDir() + "/registry.sqlite";
        return Path.of(v);
    }

    private static Path optionalDbPath(List<String> args) {
        String v = flag(args, "--db", System.getenv("DOCFLOW_LICENCE_DB"));
        return v == null ? null : Path.of(v);
    }

    private static String defaultKeyDir() {
        return System.getProperty("user.home") + "/.docflow-licence";
    }

    private static String actor() {
        return System.getProperty("user.name", "unknown");
    }

    private static String csv(String v) {
        if (v == null) return "";
        if (v.indexOf(';') < 0 && v.indexOf('"') < 0 && v.indexOf('\n') < 0) return v;
        return "\"" + v.replace("\"", "\"\"") + "\"";
    }

    private static void usage(int code) {
        System.err.println("""
            Docflow Licence CLI — Aryamind side.

            Usage:
              docflow-licence init  [--key <dir>] [--name <name>]
              docflow-licence issue --key <priv.pem> --client "<name>" --until YYYY-MM-DD \\
                                    --allow <mapping-id> [--allow <mapping-id>]... \\
                                    [--fingerprint sha256:…] [--issued YYYY-MM-DD] \\
                                    [--db <registry.sqlite>] [--out <file>]
              docflow-licence renew          --db <reg> --id <uuid> --until YYYY-MM-DD --key <priv.pem> [--out <file>]
              docflow-licence add-mapping    --db <reg> --id <uuid> --mapping <id>     --key <priv.pem> [--out <file>]
              docflow-licence remove-mapping --db <reg> --id <uuid> --mapping <id>     --key <priv.pem> [--out <file>]
              docflow-licence list        --db <registry.sqlite>
              docflow-licence show        --db <registry.sqlite> --id <uuid>
              docflow-licence export-csv  --db <registry.sqlite> [--out <file>]
              docflow-licence audit       --db <registry.sqlite> [--limit N]
              docflow-licence rotate-key  --db <registry.sqlite> --key <dir> --name <newname>

            Signing-key source (choose one for issue/renew/add-mapping/remove-mapping):
              --key <priv.pem>                         passphrase-encrypted file (default)
              --pkcs11 <module.dll|.so> --slot N --key-label <lbl>
                                                       hardware token (YubiKey PIV, HSM…)
                                                       Fails with a French message if the
                                                       token lacks Ed25519.

            The private key is passphrase-protected (PBKDF2 310k iter, AES-GCM) or,
            with --pkcs11, never leaves the hardware. Never check keys in. Never ship them.
            Prefer removable media or a hardware token (see docs/keys.md).""");
        System.exit(code);
    }
}
