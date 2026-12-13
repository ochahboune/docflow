package io.docflow.module.cli;

import io.docflow.api.pkg.ModuleManifest;
import io.docflow.api.pkg.ModulePackage;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.BufferedReader;
import java.io.Console;
import java.io.InputStreamReader;
import java.nio.file.*;
import java.security.*;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.*;

/**
 * Aryamind-side CLI that packs a mapping jar into a signed {@code .dfmod}.
 *
 * <p>The MODULE private key is <strong>not the licence private key</strong>:
 * if either leaks, the other still protects the complementary trust path
 * (a leaked licence key doesn't sign modules, a leaked module key doesn't
 * sign licences). Same encrypted-PKCS#8 format as docflow-licence-cli so
 * the operator uses the same passphrase hygiene.</p>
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
        switch (args.remove(0)) {
            case "init"   -> init(args);
            case "pack"   -> pack(args);
            case "verify" -> verify(args);
            case "-h", "--help", "help" -> usage(0);
            default -> { System.err.println("Unknown command."); usage(2); }
        }
    }

    // ── init ──────────────────────────────────────────────────────────

    private static void init(List<String> args) throws Exception {
        Path dir  = Path.of(flag(args, "--key",  System.getProperty("user.home") + "/.docflow-licence"));
        String nm = flag(args, "--name", "docflow-module");
        Files.createDirectories(dir);
        Path priv = dir.resolve(nm + ".priv.pem");
        Path pub  = dir.resolve(nm + ".pub");
        if (Files.exists(priv) || Files.exists(pub)) {
            System.err.println("Refuse to overwrite existing key files."); System.exit(3);
        }
        for (String w : io.docflow.module.cli.util.KeyLocationWarnings.warningsFor(priv)) {
            System.err.println(w);
        }
        char[] pass1 = readPassphrase("Set module-signing passphrase (≥ 12 chars): ");
        char[] pass2 = readPassphrase("Confirm passphrase: ");
        if (!Arrays.equals(pass1, pass2)) { System.err.println("Passphrases differ."); System.exit(4); }
        if (pass1.length < 12) { System.err.println("Passphrase too short."); System.exit(5); }
        KeyPair kp = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        Files.writeString(priv, pemBlock("DOCFLOW ENCRYPTED MODULE KEY",
            encrypt(pass1, kp.getPrivate().getEncoded())));
        Files.writeString(pub, "-----BEGIN PUBLIC KEY-----\n"
            + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(kp.getPublic().getEncoded())
            + "\n-----END PUBLIC KEY-----\n");
        try { Files.setPosixFilePermissions(priv,
            Set.of(java.nio.file.attribute.PosixFilePermission.OWNER_READ,
                   java.nio.file.attribute.PosixFilePermission.OWNER_WRITE)); }
        catch (UnsupportedOperationException ignored) {}
        Arrays.fill(pass1, '\0'); Arrays.fill(pass2, '\0');
        System.out.println("Wrote " + priv + " (encrypted, 0600)");
        System.out.println("Wrote " + pub);
        System.out.println();
        System.out.println("Next: copy " + pub.getFileName() +
            " to docflow-engine/src/main/resources/docflow-module.pub");
    }

    // ── pack ──────────────────────────────────────────────────────────

    private static void pack(List<String> args) throws Exception {
        Path priv  = flag(args, "--key", null) != null ? Path.of(required(args, "--key")) : null;
        Path jar   = Path.of(required(args, "--jar"));
        Path outF  = Path.of(required(args, "--out"));
        String id      = required(args, "--id");
        String version = required(args, "--version");
        String minEng  = flag(args, "--min-engine-version", "1.0.0");
        String client  = flag(args, "--client", null);     // null = any-client
        String notes   = flag(args, "--notes-file", null);
        String releaseNotes;
        if (notes != null) releaseNotes = Files.readString(Path.of(notes));
        else               releaseNotes = flag(args, "--notes", "(aucune note publiée)");

        PrivateKey pk = resolveSigningKey(args, priv);

        byte[] jarBytes = Files.readAllBytes(jar);
        ModuleManifest base = new ModuleManifest(id, version, minEng, client, null, releaseNotes);
        byte[] dfmod = ModulePackage.pack(base, jarBytes, message -> {
            Signature sig = Signature.getInstance("Ed25519");
            sig.initSign(pk);
            sig.update(message);
            return sig.sign();
        });
        Files.write(outF, dfmod);
        System.out.println("Wrote " + outF + " (" + dfmod.length + " bytes)");
    }

    // ── verify ────────────────────────────────────────────────────────

    private static void verify(List<String> args) throws Exception {
        Path dfmod = Path.of(required(args, "--in"));
        Path pub   = Path.of(required(args, "--pub"));
        String b64 = Files.readString(pub)
            .replace("-----BEGIN PUBLIC KEY-----", "")
            .replace("-----END PUBLIC KEY-----", "")
            .replaceAll("\\s+", "");
        PublicKey pk = KeyFactory.getInstance("Ed25519").generatePublic(
            new X509EncodedKeySpec(Base64.getDecoder().decode(b64)));
        var parsed = ModulePackage.read(dfmod);
        ModulePackage.verify(parsed, pk);
        System.out.println("OK: " + parsed.manifest().id() + " "
            + parsed.manifest().version() + " (client="
            + Objects.toString(parsed.manifest().client(), "any") + ")");
    }

    // ── shared crypto (same pattern as docflow-licence-cli) ───────────

    private static byte[] encrypt(char[] pass, byte[] plaintext) throws Exception {
        byte[] salt = new byte[SALT_BYTES]; new SecureRandom().nextBytes(salt);
        byte[] iv   = new byte[GCM_IV_BYTES]; new SecureRandom().nextBytes(iv);
        byte[] key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(new PBEKeySpec(pass, salt, PBKDF2_ITERATIONS, 256)).getEncoded();
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
            new GCMParameterSpec(GCM_TAG_BITS, iv));
        byte[] ct = c.doFinal(plaintext);
        byte[] marker = Arrays.copyOf(ENCRYPTED_MARKER.getBytes(), 32);
        byte[] out = new byte[marker.length + salt.length + iv.length + ct.length];
        int o = 0;
        System.arraycopy(marker, 0, out, o, marker.length);     o += marker.length;
        System.arraycopy(salt,   0, out, o, salt.length);       o += salt.length;
        System.arraycopy(iv,     0, out, o, iv.length);         o += iv.length;
        System.arraycopy(ct,     0, out, o, ct.length);
        return out;
    }

    private static byte[] decrypt(char[] pass, byte[] blob) throws Exception {
        if (!Arrays.equals(Arrays.copyOfRange(blob, 0, 32),
                Arrays.copyOf(ENCRYPTED_MARKER.getBytes(), 32)))
            throw new IllegalArgumentException("Not a docflow-encrypted key");
        byte[] salt = Arrays.copyOfRange(blob, 32, 32 + SALT_BYTES);
        byte[] iv   = Arrays.copyOfRange(blob, 32 + SALT_BYTES, 32 + SALT_BYTES + GCM_IV_BYTES);
        byte[] ct   = Arrays.copyOfRange(blob, 32 + SALT_BYTES + GCM_IV_BYTES, blob.length);
        byte[] key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(new PBEKeySpec(pass, salt, PBKDF2_ITERATIONS, 256)).getEncoded();
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
            new GCMParameterSpec(GCM_TAG_BITS, iv));
        return c.doFinal(ct);
    }

    private static PrivateKey loadEncryptedPrivateKey(Path file, char[] pass) throws Exception {
        String body = Files.readString(file)
            .replaceAll("-----BEGIN [^-]+-----", "")
            .replaceAll("-----END [^-]+-----", "")
            .replaceAll("\\s+", "");
        byte[] blob = Base64.getDecoder().decode(body);
        byte[] pkcs8 = decrypt(pass, blob);
        try {
            return KeyFactory.getInstance("Ed25519").generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
        } finally {
            Arrays.fill(pkcs8, (byte) 0);
            Arrays.fill(blob, (byte) 0);
        }
    }

    /** File-key (default) or PKCS#11 (opt-in). Warns about risky file
     *  locations before the passphrase prompt. */
    private static PrivateKey resolveSigningKey(List<String> args, Path privFile) throws Exception {
        String p11Lib = flag(args, "--pkcs11", null);
        if (p11Lib != null && !p11Lib.isBlank()) {
            int slot = Integer.parseInt(required(args, "--slot"));
            String label = required(args, "--key-label");
            char[] pin = readPassphrase("PIN du jeton PKCS#11 : ");
            try {
                return loadFromPkcs11(p11Lib, slot, label, pin);
            } finally {
                Arrays.fill(pin, '\0');
            }
        }
        if (privFile == null) {
            System.err.println("Missing --key or --pkcs11."); System.exit(10);
        }
        for (String w : io.docflow.module.cli.util.KeyLocationWarnings.warningsFor(privFile)) {
            System.err.println(w);
        }
        char[] pass = readPassphrase("Passphrase for " + privFile.getFileName() + ": ");
        try {
            return loadEncryptedPrivateKey(privFile, pass);
        } finally {
            Arrays.fill(pass, '\0');
        }
    }

    static PrivateKey loadFromPkcs11(String libraryPath, int slot,
            String keyLabel, char[] pin) throws Exception {
        Provider base = Security.getProvider("SunPKCS11");
        if (base == null) {
            throw new IllegalStateException(
                "Ce JRE ne fournit pas SunPKCS11 — le mode --pkcs11 n'est pas disponible. "
              + "Utilisez une clé chiffrée (--key) à la place.");
        }
        String config = "--name=docflow-module-sign\n"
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

    // ── argv parsing ──────────────────────────────────────────────

    private static BufferedReader stdin;

    /** DOCFLOW_MODULE_PASSPHRASE env var wins over interactive /
     *  piped stdin — see docflow-licence-cli readPassphrase javadoc for
     *  the mintty/Git Bash Console-is-non-null-on-pipe story. */
    private static char[] readPassphrase(String prompt) {
        String fromEnv = System.getenv("DOCFLOW_MODULE_PASSPHRASE");
        if (fromEnv != null && !fromEnv.isEmpty()) return fromEnv.toCharArray();
        Console console = System.console();
        if (console != null) return console.readPassword("%s", prompt);
        System.err.print(prompt);
        try {
            if (stdin == null) stdin = new BufferedReader(new InputStreamReader(System.in));
            String line = stdin.readLine();
            if (line == null) throw new RuntimeException("stdin closed");
            return line.toCharArray();
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    private static String flag(List<String> args, String name, String fallback) {
        int i = args.indexOf(name);
        if (i < 0 || i + 1 >= args.size()) return fallback;
        return args.get(i + 1);
    }

    private static String required(List<String> args, String name) {
        String v = flag(args, name, null);
        if (v == null) { System.err.println("Missing: " + name); usage(7); }
        return v;
    }

    private static void usage(int code) {
        System.err.println("""
            Docflow Module CLI — Aryamind side.

            Usage:
              docflow-module init   [--key <dir>] [--name <name>]
              docflow-module pack   (--key <priv.pem> | --pkcs11 <lib> --slot N --key-label <lbl>)
                                    --jar <module.jar> --out <id-v.dfmod>
                                    --id <mapping-id> --version <semver>
                                    [--min-engine-version <semver>]
                                    [--client "<name>"]
                                    [--notes-file <file.md> | --notes "<texte>"]
              docflow-module verify --in <file.dfmod> --pub <pub.pem>

            Signing-key source: --key points at a passphrase-encrypted PEM file
            (PBKDF2 310k, AES-GCM). --pkcs11 drives a hardware token (YubiKey PIV,
            HSM) — fails with a French message if the token lacks Ed25519.
            Never check keys in. Never ship them. See docs/keys.md.""");
        System.exit(code);
    }
}
