package io.docflow.engine.modules;

import io.docflow.engine.licence.Ed25519;
import io.docflow.engine.licence.KeyOverrideProvider;
import io.docflow.engine.util.Zones;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.PublicKey;
import java.security.Signature;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Daily opt-in GET of a signed {@code latest.json} published by Aryamind.
 *
 * <p>Semantics:</p>
 * <ul>
 *   <li>OFF by default. Enabled by {@code POST /api/v1/updates/opt-in}
 *       which writes {@code data/update-consent}.</li>
 *   <li>Once enabled, re-checks daily via Spring {@code @Scheduled}.</li>
 *   <li>No client data leaves the box — the only HTTP call is a GET.</li>
 *   <li>Response is a JSON envelope signed by the MODULE Ed25519 key, so
 *       an MITM can't inject a fake "update available" to lure the operator
 *       into installing something.</li>
 *   <li><strong>Freeze window</strong>: the UI banner is hidden during the
 *       last 5 working days of the month unless the entry is marked
 *       {@code security: true}. Operators must not install non-security
 *       updates right before closing the books.</li>
 * </ul>
 *
 * <p>The signed latest.json payload — one per client channel on
 * {@code https://aryamind.ma/docflow/&lt;channel&gt;/latest.json} — is:</p>
 * <pre>
 *   { "engine":   { "version": "1.2.0", "url": "https://…", "security": false },
 *     "modules": [ { "id": "example-cra-facture", "version": "1.1.0",
 *                    "url": "https://…", "security": true } ],
 *     "releaseNotesFr": "## 1.2.0\n- …",
 *     "signature": "base64-ed25519" }
 * </pre>
 */
@Component
public class UpdateCheckService {

    private static final Logger log = LoggerFactory.getLogger(UpdateCheckService.class);

    private final Path            dataDir;
    private final String          channelUrl;
    /** {@code null} in release builds — the dev-only provider class is
     *  not compiled into {@code -Pobfuscate}. See
     *  {@link io.docflow.engine.licence.LicenceService}. */
    private final KeyOverrideProvider keyOverrides;
    private final AtomicReference<Result> last = new AtomicReference<>(Result.none());

    public UpdateCheckService(
            @Value("${docflow.data-dir:./data}") String dataDir,
            @Value("${docflow.updates.channel-url:}") String channelUrl,
            @Autowired(required = false) KeyOverrideProvider keyOverrides) throws Exception {
        this.dataDir = Path.of(dataDir).toAbsolutePath();
        Files.createDirectories(this.dataDir);
        this.channelUrl = channelUrl;
        this.keyOverrides = keyOverrides;
    }

    public record Available(String id, String version, String url, boolean security) {}

    public record Result(
        boolean enabled,
        Instant checkedAt,
        boolean hasUpdate,
        Available engine,
        List<Available> modules,
        boolean frozen,            // in the last-5-working-days freeze window
        boolean signatureValid,
        String  releaseNotesFr,
        String  error              // French; null when OK
    ) {
        public static Result none() {
            return new Result(false, null, false, null, List.of(), false, false, null, null);
        }
    }

    /** Operator explicitly opts in from the UI; written to disk so it
     *  survives restart. */
    public void optIn()  throws java.io.IOException {
        Files.writeString(dataDir.resolve("update-consent"), "yes");
    }
    public void optOut() throws java.io.IOException {
        Files.deleteIfExists(dataDir.resolve("update-consent"));
        last.set(Result.none());
    }
    public boolean enabled() {
        return Files.exists(dataDir.resolve("update-consent"));
    }

    public Result lastResult() { return last.get(); }

    /** Daily at 09:15 Casablanca time. Skipped when the operator hasn't
     *  opted in or hasn't configured a channel URL. */
    @Scheduled(cron = "0 15 9 * * *")
    public void dailyCheck() {
        if (!enabled() || channelUrl == null || channelUrl.isBlank()) return;
        try { last.set(fetch()); }
        catch (Exception e) {
            log.warn("Update check failed: {}", e.getMessage());
            last.set(new Result(true, Instant.now(), false, null, List.of(),
                false, false, null, "Vérification de mise à jour indisponible : " + e.getMessage()));
        }
    }

    public Result fetchNow() throws Exception {
        if (!enabled()) throw new IllegalStateException("La vérification de mise à jour n'est pas activée.");
        Result r = fetch();
        last.set(r);
        return r;
    }

    private Result fetch() throws Exception {
        HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5)).build();
        HttpRequest req = HttpRequest.newBuilder(URI.create(channelUrl))
            .timeout(Duration.ofSeconds(8)).GET().build();
        HttpResponse<byte[]> resp = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
        if (resp.statusCode() != 200) throw new java.io.IOException("HTTP " + resp.statusCode());
        return parseAndVerify(resp.body());
    }

    // ── signed-payload verifier ──────────────────────────────────

    /** Parses the signed latest.json. Package-private so tests can call it
     *  directly with a locally-generated payload — no HTTP in CI. */
    Result parseAndVerify(byte[] body) throws Exception {
        String json = new String(body, StandardCharsets.UTF_8);
        String sig = jsonString(json, "signature");
        if (sig == null) throw new IllegalArgumentException("latest.json: signature manquante");
        // Canonical bytes = JSON minus the "signature" field.
        String canonical = json.replaceAll(",?\\s*\"signature\"\\s*:\\s*\"[^\"]*\"", "");
        PublicKey pub = modulePublicKey();
        Signature v = Signature.getInstance("Ed25519");
        v.initVerify(pub);
        v.update(canonical.getBytes(StandardCharsets.UTF_8));
        boolean sigOk = v.verify(Base64.getDecoder().decode(sig));
        if (!sigOk) return new Result(true, Instant.now(), false, null, List.of(),
            inFreeze(), false, null, "Signature du latest.json invalide.");

        Available engine = parseAvailable(json, "engine");
        List<Available> modules = parseAvailableList(json);
        boolean hasUpdate = engine != null || !modules.isEmpty();
        boolean security = (engine != null && engine.security())
            || modules.stream().anyMatch(Available::security);
        boolean freeze = inFreeze() && !security;
        return new Result(true, Instant.now(), hasUpdate && !freeze,
            engine, modules, freeze, true, jsonString(json, "releaseNotesFr"), null);
    }

    private PublicKey modulePublicKey() throws Exception {
        if (keyOverrides != null) {
            List<PublicKey> overrides = keyOverrides.moduleFileOverride();
            if (!overrides.isEmpty()) return overrides.get(0);
        }
        return Ed25519.loadPublicKeyFromClasspath("/docflow-module.pub");
    }

    /** True during the last 5 working days (Mon-Fri) of the current month. */
    boolean inFreeze() { return inFreezeWindow(LocalDate.now(Zones.app())); }

    static boolean inFreezeWindow(LocalDate today) {
        LocalDate lastOfMonth = today.withDayOfMonth(today.lengthOfMonth());
        int counted = 0;
        LocalDate cursor = lastOfMonth;
        while (counted < 5) {
            DayOfWeek dow = cursor.getDayOfWeek();
            if (dow != DayOfWeek.SATURDAY && dow != DayOfWeek.SUNDAY) counted++;
            if (counted == 5) break;
            cursor = cursor.minusDays(1);
        }
        return !today.isBefore(cursor);  // today >= cursor
    }

    // ── tiny JSON helpers (no Jackson dep in this package) ─────

    private static String jsonString(String json, String key) {
        int i = json.indexOf("\"" + key + "\"");
        if (i < 0) return null;
        int c = json.indexOf(':', i);
        if (c < 0) return null;
        int start = json.indexOf('"', c);
        if (start < 0) return null;
        StringBuilder out = new StringBuilder();
        for (int j = start + 1; j < json.length(); j++) {
            char ch = json.charAt(j);
            if (ch == '"' && json.charAt(j - 1) != '\\') return out.toString();
            out.append(ch);
        }
        return null;
    }

    private static Available parseAvailable(String json, String key) {
        int i = json.indexOf("\"" + key + "\"");
        if (i < 0) return null;
        int brace = json.indexOf('{', i);
        if (brace < 0) return null;
        int close = matchingBrace(json, brace);
        if (close < 0) return null;
        String obj = json.substring(brace, close + 1);
        String id = jsonString(obj, "id");
        String version = jsonString(obj, "version");
        String url = jsonString(obj, "url");
        boolean security = obj.replaceAll("\\s+", "").contains("\"security\":true");
        if (version == null) return null;
        return new Available(id == null ? "engine" : id, version, url, security);
    }

    private static List<Available> parseAvailableList(String json) {
        List<Available> out = new ArrayList<>();
        int i = json.indexOf("\"modules\"");
        if (i < 0) return out;
        int bracket = json.indexOf('[', i);
        if (bracket < 0) return out;
        int close = matchingBracket(json, bracket);
        if (close < 0) return out;
        String arr = json.substring(bracket + 1, close);
        int j = 0;
        while (j < arr.length()) {
            int b = arr.indexOf('{', j);
            if (b < 0) break;
            int e = matchingBrace(arr, b);
            if (e < 0) break;
            Available a = parseInner(arr.substring(b, e + 1));
            if (a != null) out.add(a);
            j = e + 1;
        }
        return out;
    }

    private static Available parseInner(String obj) {
        String id = jsonString(obj, "id");
        String version = jsonString(obj, "version");
        String url = jsonString(obj, "url");
        boolean security = obj.replaceAll("\\s+", "").contains("\"security\":true");
        if (id == null || version == null) return null;
        return new Available(id, version, url, security);
    }

    private static int matchingBrace(String s, int open) {
        int depth = 0;
        for (int i = open; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '{') depth++;
            else if (c == '}') { depth--; if (depth == 0) return i; }
        }
        return -1;
    }
    private static int matchingBracket(String s, int open) {
        int depth = 0;
        for (int i = open; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '[') depth++;
            else if (c == ']') { depth--; if (depth == 0) return i; }
        }
        return -1;
    }
}
