package io.docflow.api.pkg;

/**
 * Metadata written as {@code manifest.json} inside a {@code .dfmod}
 * package. Signed as a unit alongside the module jar — tampering with
 * either breaks the signature.
 *
 * @param id               the Mapping id this package installs (e.g. {@code "example-cra-facture"})
 * @param version          semver, {@code MAJOR.MINOR.PATCH}
 * @param minEngineVersion smallest engine version that can load this module
 * @param client           optional lock-in — when set, only a licence for
 *                         exactly that client name may install this .dfmod
 * @param jarSha256        hex SHA-256 of the module jar inside the package;
 *                         protects against repackaging with a different jar
 * @param releaseNotesFr   Markdown or plain-text French release notes shown
 *                         to the operator before confirming the install
 */
public record ModuleManifest(
    String id,
    String version,
    String minEngineVersion,
    String client,
    String jarSha256,
    String releaseNotesFr
) {

    /** Compare two semver strings like "1.2.3" and "1.3.0". Returns the
     *  usual {@code <0 / 0 / >0}. Non-numeric parts are compared as strings. */
    public static int compareVersions(String a, String b) {
        String[] ap = a.split("\\.");
        String[] bp = b.split("\\.");
        int n = Math.max(ap.length, bp.length);
        for (int i = 0; i < n; i++) {
            String x = i < ap.length ? ap[i] : "0";
            String y = i < bp.length ? bp[i] : "0";
            try {
                int c = Integer.compare(Integer.parseInt(x), Integer.parseInt(y));
                if (c != 0) return c;
            } catch (NumberFormatException e) {
                int c = x.compareTo(y);
                if (c != 0) return c;
            }
        }
        return 0;
    }
}
