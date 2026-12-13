package io.docflow.engine.licence;

import io.docflow.engine.StartupTimings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Locale;
import java.util.prefs.Preferences;

/**
 * Stable per-machine identifier that survives network interface changes.
 * <strong>Explicitly does NOT use the MAC address</strong> — those change
 * when the user swaps Wi-Fi/Ethernet/VPN/docking station and would lock the
 * legitimate client out.
 *
 * <ul>
 *   <li>Windows: {@code HKLM\SOFTWARE\Microsoft\Cryptography\MachineGuid},
 *       read via the Preferences API's internal
 *       {@code WindowsRegOpenKey} native binding — no {@code reg.exe}
 *       ProcessBuilder (that spawn alone took 2–3 s on hosted Windows CI
 *       and could stall much longer when AV scanned the child process).
 *       Falls back silently to any method that works.</li>
 *   <li>Linux:   {@code /etc/machine-id} (set once by systemd / dbus,
 *       persists across reboots).</li>
 *   <li>macOS:   {@code IOPlatformUUID} via {@code ioreg} (future).</li>
 * </ul>
 *
 * <p>The raw id is hashed with SHA-256 before being embedded in the
 * licence so the licence file never reveals the OS identifier itself.
 * The hashed result is cached in a {@code volatile} so repeated callers
 * (startup gate, licence re-check, /health) share the same answer
 * without a second native lookup.</p>
 */
public final class MachineFingerprint {

    private static final Logger log = LoggerFactory.getLogger(MachineFingerprint.class);

    private static volatile String CACHED;

    private MachineFingerprint() {}

    /** Compute this machine's fingerprint. Returns {@code null} when we
     *  can't read any stable id (fingerprint check is then silently
     *  skipped — equivalent to "any machine"). */
    public static String compute() {
        String v = CACHED;
        if (v != null) return v;
        synchronized (MachineFingerprint.class) {
            v = CACHED;
            if (v != null) return v;
            var t = StartupTimings.start("machine-fingerprint");
            try {
                String raw = readWindowsMachineGuid();
                if (raw == null) raw = readLinuxMachineId();
                if (raw == null) {
                    log.warn("No stable machine id found; fingerprint-locked licences won't work.");
                    CACHED = "";       // empty sentinel so we don't retry
                    return null;
                }
                v = "sha256:" + hash(raw.trim().toLowerCase(Locale.ROOT));
                CACHED = v;
                return v;
            } finally {
                t.done();
            }
        }
    }

    /** Pure-Java read of HKLM\SOFTWARE\Microsoft\Cryptography\MachineGuid
     *  via the JDK's own {@code WindowsPreferences} native binding. No
     *  child process, no ACL prompt, no AV window — just a REG_SZ read.
     *
     *  <p>The API we need is package-private
     *  ({@code WindowsRegOpenKey} / {@code WindowsRegQueryValueEx} on
     *  {@link java.util.prefs.Preferences#systemRoot()}), so we reach it
     *  via reflection and return null on any JDK version that hides
     *  those methods — the caller treats a null fingerprint as
     *  "any-machine" licence (no fingerprint lock).</p> */
    private static String readWindowsMachineGuid() {
        if (!System.getProperty("os.name", "").toLowerCase().startsWith("windows")) return null;

        String viaPrefs = readWindowsMachineGuidViaPreferences();
        if (viaPrefs != null) return viaPrefs;
        return null;
    }

    @SuppressWarnings("deprecation")
    private static String readWindowsMachineGuidViaPreferences() {
        try {
            // Preferences systemRoot() returns a WindowsPreferences instance
            // on Windows. Its WindowsRegOpenKey / WindowsRegQueryValueEx
            // helpers map one-to-one to the Win32 registry syscalls and
            // let us read any HKLM key under SOFTWARE/ without spawning
            // anything. HKEY_LOCAL_MACHINE constant = 0x80000002.
            Preferences root = Preferences.systemRoot();
            Class<?> cls = root.getClass();
            Method openKey = cls.getDeclaredMethod("WindowsRegOpenKey",
                int.class, byte[].class, int.class);
            Method closeKey = cls.getDeclaredMethod("WindowsRegCloseKey", int.class);
            Method queryVal = cls.getDeclaredMethod("WindowsRegQueryValueEx",
                int.class, byte[].class);
            openKey.setAccessible(true);
            closeKey.setAccessible(true);
            queryVal.setAccessible(true);

            final int HKEY_LOCAL_MACHINE = 0x80000002;
            final int KEY_READ = 0x20019;
            byte[] subkey = toCString("SOFTWARE\\Microsoft\\Cryptography");
            int[] handles = (int[]) openKey.invoke(root, HKEY_LOCAL_MACHINE, subkey, KEY_READ);
            if (handles == null || handles.length < 1 || handles[0] == 0) return null;
            try {
                byte[] value = (byte[]) queryVal.invoke(root, handles[0], toCString("MachineGuid"));
                return value == null ? null : fromCString(value);
            } finally {
                try { closeKey.invoke(root, handles[0]); } catch (Exception ignored) {}
            }
        } catch (ReflectiveOperationException e) {
            log.debug("MachineGuid via Preferences reflection failed: {}", e.getMessage());
            return null;
        } catch (Exception e) {
            log.debug("MachineGuid lookup unexpected error: {}", e.getMessage());
            return null;
        }
    }

    private static byte[] toCString(String s) {
        byte[] bytes = s.getBytes();
        byte[] out = new byte[bytes.length + 1];
        System.arraycopy(bytes, 0, out, 0, bytes.length);
        return out;
    }

    private static String fromCString(byte[] bytes) {
        int len = bytes.length;
        if (len > 0 && bytes[len - 1] == 0) len--;
        return new String(bytes, 0, len);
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

    private static String hash(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return Base64.getUrlEncoder().withoutPadding().encodeToString(md.digest(s.getBytes()));
        } catch (Exception e) { throw new RuntimeException(e); }
    }
}
