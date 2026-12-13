package io.docflow.engine.licence;

import com.sun.jna.platform.win32.Advapi32Util;
import com.sun.jna.platform.win32.WinReg;
import io.docflow.engine.StartupTimings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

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
 *   <li>Windows: {@code HKLM\SOFTWARE\Microsoft\Cryptography\MachineGuid},
 *       read via {@link Advapi32Util#registryGetStringValue} — a direct
 *       {@code RegOpenKeyEx} / {@code RegQueryValueEx} call, no child
 *       process (previous {@code reg.exe} spawn cost 2–3 s on hosted
 *       Windows CI and could stall much longer under AV).</li>
 *   <li>Linux:   {@code /etc/machine-id} (set once by systemd / dbus,
 *       persists across reboots).</li>
 *   <li>macOS:   {@code IOPlatformUUID} via {@code ioreg} (future).</li>
 * </ul>
 *
 * <p>The raw id is hashed with SHA-256 before being embedded in the
 * licence so the licence file never reveals the OS identifier itself.</p>
 *
 * <p><b>Failure handling</b>: if we cannot read any stable id (registry
 * ACL refusal, corrupt key, Linux without systemd, …), {@link #compute}
 * returns the sentinel {@link #UNKNOWN}. {@code LicenceService} treats
 * {@code UNKNOWN} as "never equals any licence fingerprint": a licence
 * with no fingerprint binding still works, a fingerprint-bound licence
 * drops into read-only mode with "Empreinte du poste illisible —
 * contactez Aryamind". The underlying cause is logged exactly once per
 * JVM so operators have a trail.</p>
 */
public final class MachineFingerprint {

    private static final Logger log = LoggerFactory.getLogger(MachineFingerprint.class);

    /** Sentinel returned when no stable machine id is readable. */
    public static final String UNKNOWN = "UNKNOWN";

    private static volatile String CACHED;
    private static volatile boolean FAILURE_LOGGED;

    private MachineFingerprint() {}

    /** Compute this machine's fingerprint. Returns {@link #UNKNOWN} when
     *  we can't read any stable id. The result is cached for the
     *  lifetime of the JVM so repeated callers (startup gate, licence
     *  re-check, /health) share the same answer without a second lookup. */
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
                    logFailureOnce("no stable machine id source responded "
                        + "(os=" + System.getProperty("os.name") + ")");
                    v = UNKNOWN;
                    CACHED = v;
                    return v;
                }
                v = "sha256:" + hash(raw.trim().toLowerCase(Locale.ROOT));
                CACHED = v;
                return v;
            } finally {
                t.done();
            }
        }
    }

    /** True when {@link #compute} could not read any stable id on this
     *  machine (returned {@link #UNKNOWN}). */
    public static boolean isUnreadable() {
        return UNKNOWN.equals(compute());
    }

    /** Windows: read the raw MachineGuid string under
     *  {@code HKLM\SOFTWARE\Microsoft\Cryptography}. Pure Win32 syscalls
     *  via JNA, no child process. Returns {@code null} on non-Windows
     *  hosts or when the registry call fails. */
    private static String readWindowsMachineGuid() {
        if (!System.getProperty("os.name", "").toLowerCase().startsWith("windows")) return null;
        try {
            return Advapi32Util.registryGetStringValue(
                WinReg.HKEY_LOCAL_MACHINE,
                "SOFTWARE\\Microsoft\\Cryptography",
                "MachineGuid");
        } catch (Throwable t) {
            logFailureOnce("HKLM\\SOFTWARE\\Microsoft\\Cryptography\\MachineGuid "
                + "unreadable: " + t.getClass().getSimpleName()
                + ": " + t.getMessage());
            return null;
        }
    }

    private static String readLinuxMachineId() {
        for (String path : new String[] { "/etc/machine-id", "/var/lib/dbus/machine-id" }) {
            try {
                Path p = Path.of(path);
                if (Files.exists(p)) return Files.readString(p).trim();
            } catch (Exception e) {
                logFailureOnce(path + " unreadable: " + e.getMessage());
            }
        }
        return null;
    }

    private static void logFailureOnce(String detail) {
        if (FAILURE_LOGGED) return;
        synchronized (MachineFingerprint.class) {
            if (FAILURE_LOGGED) return;
            FAILURE_LOGGED = true;
        }
        log.warn("Machine fingerprint unreadable — {}. "
            + "Licences without fingerprint-lock work normally; "
            + "fingerprint-bound licences will enter read-only mode "
            + "with \"Empreinte du poste illisible — contactez Aryamind\".",
            detail);
    }

    private static String hash(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return Base64.getUrlEncoder().withoutPadding().encodeToString(md.digest(s.getBytes()));
        } catch (Exception e) { throw new RuntimeException(e); }
    }
}
