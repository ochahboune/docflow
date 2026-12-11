package io.docflow.engine.licence;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Locale;

/**
 * Stable per-machine identifier that survives network interface changes.
 * <strong>Explicitly does NOT use the MAC address</strong> — those change
 * when the user swaps Wi-Fi/Ethernet/VPN/docking station and would lock the
 * legitimate client out.
 *
 * <ul>
 *   <li>Windows: {@code HKLM\SOFTWARE\Microsoft\Cryptography\MachineGuid}
 *       (set once by the Windows installer, never changes).</li>
 *   <li>Linux:   {@code /etc/machine-id} (set once by systemd / dbus,
 *       persists across reboots).</li>
 *   <li>macOS:   {@code IOPlatformUUID} via {@code ioreg} (future).</li>
 * </ul>
 *
 * <p>The raw id is hashed with SHA-256 before being embedded in the licence
 * so the licence file never reveals the OS identifier itself.</p>
 */
public final class MachineFingerprint {

    private static final Logger log = LoggerFactory.getLogger(MachineFingerprint.class);

    private MachineFingerprint() {}

    /** Compute this machine's fingerprint. Returns {@code null} when we
     *  can't read any stable id (fingerprint check is then silently
     *  skipped — equivalent to "any machine"). */
    public static String compute() {
        String raw = readWindowsMachineGuid();
        if (raw == null) raw = readLinuxMachineId();
        if (raw == null) {
            log.warn("No stable machine id found; fingerprint-locked licences won't work.");
            return null;
        }
        return "sha256:" + hash(raw.trim().toLowerCase(Locale.ROOT));
    }

    private static String readWindowsMachineGuid() {
        if (!System.getProperty("os.name", "").toLowerCase().startsWith("windows")) return null;
        try {
            Process p = new ProcessBuilder(
                "reg", "query",
                "HKLM\\SOFTWARE\\Microsoft\\Cryptography",
                "/v", "MachineGuid").redirectErrorStream(true).start();
            String out = new String(readAll(p.getInputStream()));
            p.waitFor();
            for (String line : out.split("\\R")) {
                line = line.trim();
                int idx = line.indexOf("REG_SZ");
                if (idx >= 0) return line.substring(idx + "REG_SZ".length()).trim();
            }
        } catch (Exception e) {
            log.debug("MachineGuid lookup failed: {}", e.getMessage());
        }
        return null;
    }

    private static String readLinuxMachineId() {
        for (String path : new String[] { "/etc/machine-id", "/var/lib/dbus/machine-id" }) {
            try {
                Path p = Path.of(path);
                if (Files.exists(p)) return Files.readString(p).trim();
            } catch (Exception ignored) {}
        }
        return null;
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        in.transferTo(out);
        return out.toByteArray();
    }

    private static String hash(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return Base64.getUrlEncoder().withoutPadding().encodeToString(md.digest(s.getBytes()));
        } catch (Exception e) { throw new RuntimeException(e); }
    }
}
