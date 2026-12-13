package io.docflow.licence.cli.util;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Soft checks on where a signing-key file lives. Prints French warnings;
 * never blocks. The goal is that the operator sees "your key is on the
 * Windows system drive — move it to removable media" at the moment they
 * sign, not six months later when an infostealer pulled it off the laptop.
 *
 * <p>Two categories:
 * <ol>
 *   <li><strong>System drive</strong> — any location on the OS drive is a
 *       target for malware. Anything under {@code %SYSTEMDRIVE%} on
 *       Windows, or under {@code $HOME} on *nix.</li>
 *   <li><strong>Cloud-synced folder</strong> — a path containing a known
 *       sync-service directory name. Keys there can leak via the
 *       provider's server-side storage or another sync'd device.</li>
 * </ol>
 *
 * <p>Removable media ({@code D:\\}…{@code Z:\\} on Windows, or {@code
 * /media/*}/{@code /mnt/*}/{@code /run/media/*} on Linux) is silent.</p>
 */
public final class KeyLocationWarnings {

    private KeyLocationWarnings() {}

    /** Case-insensitive directory-name markers for consumer cloud-sync
     *  services. Each match is an independent reason to warn. */
    static final List<String> CLOUD_MARKERS = List.of(
        "OneDrive", "Dropbox", "Google Drive", "GoogleDrive",
        "iCloudDrive", "iCloud Drive", "Nextcloud", "pCloudDrive", "Mega",
        "Box Sync", "SugarSync", "Tresorit", "Sync.com"
    );

    /** Returns one French warning line per concern. Empty list when the
     *  location looks fine. */
    public static List<String> warningsFor(Path keyFile) {
        List<String> out = new ArrayList<>();
        if (keyFile == null) return out;
        Path abs = keyFile.toAbsolutePath().normalize();
        String s = abs.toString();
        String lower = s.toLowerCase(Locale.ROOT);

        // --- cloud-sync ---
        for (String marker : CLOUD_MARKERS) {
            String ml = marker.toLowerCase(Locale.ROOT);
            if (containsPathSegment(lower, ml)) {
                out.add("Attention : la clé semble dans un dossier synchronisé "
                      + "« " + marker + " » (" + s + ") — à éviter : utilisez "
                      + "un support amovible chiffré (clé USB, HSM).");
            }
        }

        // --- system drive ---
        String osName = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (osName.contains("win")) {
            String sysDrive = System.getenv("SYSTEMDRIVE");
            if (sysDrive == null || sysDrive.isBlank()) sysDrive = "C:";
            String sdLower = sysDrive.toLowerCase(Locale.ROOT);
            if (!sdLower.endsWith(":")) sdLower = sdLower + ":";
            // Removable-media paths on Windows: D:\…Z:\. The system drive
            // is almost always C:; also treat Users\…\AppData and the
            // program-files roots as system-drive locations.
            if (lower.startsWith(sdLower + "\\") || lower.startsWith(sdLower + "/")) {
                if (!isWindowsRemovable(lower)) {
                    out.add("Attention : la clé est sur le disque système "
                          + "(" + sysDrive + ") — à éviter : stockez la clé "
                          + "sur un support amovible chiffré gardé hors ligne.");
                }
            }
        } else {
            // *nix: consider the user home as system-ish; /media /mnt
            // /run/media are the removable-media mount roots.
            String home = System.getProperty("user.home", "");
            if (!home.isBlank() && s.startsWith(home + "/")) {
                if (!isUnixRemovable(s)) {
                    out.add("Attention : la clé est dans votre répertoire personnel "
                          + "(" + home + ") — à éviter : stockez la clé sur un "
                          + "support amovible chiffré (clé USB) ou dans un HSM.");
                }
            }
        }
        return out;
    }

    private static boolean containsPathSegment(String lowerFullPath, String markerLower) {
        int i = 0;
        while ((i = lowerFullPath.indexOf(markerLower, i)) >= 0) {
            boolean leftOk  = i == 0
                || lowerFullPath.charAt(i - 1) == '/' || lowerFullPath.charAt(i - 1) == '\\';
            int after = i + markerLower.length();
            boolean rightOk = after >= lowerFullPath.length()
                || lowerFullPath.charAt(after) == '/' || lowerFullPath.charAt(after) == '\\';
            if (leftOk && rightOk) return true;
            i = after;
        }
        return false;
    }

    private static boolean isWindowsRemovable(String lower) {
        // Any drive letter that is NOT the system drive is treated as removable.
        // We already ruled out the system drive in the caller, so just allow
        // D:…Z: letters.
        if (lower.length() < 3) return false;
        char letter = lower.charAt(0);
        return letter >= 'd' && letter <= 'z' && lower.charAt(1) == ':';
    }

    private static boolean isUnixRemovable(String s) {
        return s.startsWith("/media/") || s.startsWith("/mnt/") || s.startsWith("/run/media/");
    }
}
