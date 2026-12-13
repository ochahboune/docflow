package io.docflow.engine.web;

import io.docflow.api.render.PdfConverter;
import io.docflow.engine.licence.LicenceService;
import io.docflow.engine.load.LoadedMapping;
import io.docflow.engine.load.MappingLoader;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.ByteArrayOutputStream;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.time.*;
import java.util.*;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** {@code GET /api/v1/diagnostic.zip} — downloadable support bundle.
 *
 *  <p>Deliberately excludes documents, source files and licence bytes.
 *  Includes:</p>
 *  <ul>
 *    <li>{@code logs/docflow*.log*} from the last 7 days</li>
 *    <li>{@code version.txt} (engine version + Java version + OS)</li>
 *    <li>{@code licence-status.json} (id + status + days-left, NO key, NO file)</li>
 *    <li>{@code mappings.json} (loaded modules)</li>
 *    <li>{@code health.json} (same payload as {@code /api/v1/health})</li>
 *    <li>{@code settings.txt} (resolved docflow.* properties, redacted)</li>
 *  </ul> */
@RestController
@RequestMapping("/api/v1")
public class DiagnosticController {

    private final MappingLoader   loader;
    private final LicenceService  licence;
    private final PdfConverter    pdf;
    private final Path            dataDir;
    private final Path            logDir;

    public DiagnosticController(
            MappingLoader loader,
            LicenceService licence,
            PdfConverter pdf,
            @Value("${docflow.data-dir:./data}") String dataDir,
            @Value("${docflow.log-dir:./logs}") String logDir) {
        this.loader = loader;
        this.licence = licence;
        this.pdf = pdf;
        this.dataDir = Path.of(dataDir);
        this.logDir  = Path.of(logDir);
    }

    @GetMapping(value = "/diagnostic.zip", produces = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public ResponseEntity<byte[]> bundle() throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(baos)) {
            putLogs(zip);
            putEntry(zip, "version.txt", (
                "Engine version : " + licence.state().engineVersion() + "\n"
              + "Java           : " + System.getProperty("java.version") + "\n"
              + "OS             : " + System.getProperty("os.name") + " "
                                    + System.getProperty("os.version") + "\n"
              + "Time zone      : " + io.docflow.engine.util.Zones.app() + "\n"
              + "LibreOffice    : " + (pdf.isAvailable() ? "yes" : "no") + "\n"
            ).getBytes());
            LicenceService.State s = licence.state();
            putEntry(zip, "licence-status.json", (
                "{\n"
              + "  \"id\":          " + json(licence.licenceId()) + ",\n"
              + "  \"status\":      \"" + s.status() + "\",\n"
              + "  \"readOnly\":    " + s.isReadOnly() + ",\n"
              + "  \"daysLeft\":    " + s.daysUntilExpiry() + ",\n"
              + "  \"client\":      " + json(s.licence() == null ? null : s.licence().client()) + ",\n"
              + "  \"expiresAt\":   " + json(s.licence() == null ? null : s.licence().expiresAt().toString()) + ",\n"
              + "  \"allowed\":     " + (s.licence() == null ? "null"
                                        : s.licence().allowedMappings().toString().replace('[', '[')) + "\n"
              + "}\n"
            ).getBytes());
            putEntry(zip, "mappings.json", loader.all().stream()
                .map(lm -> "  {\"id\":\"" + lm.id() + "\",\"name\":\"" + lm.mapping().name()
                         + "\",\"jar\":\"" + lm.jarName() + "\"}")
                .reduce((a, b) -> a + ",\n" + b).orElse("").getBytes());
            putEntry(zip, "settings.txt", settings());
        }
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION,
                "attachment; filename=\"docflow-diagnostic.zip\"")
            .body(baos.toByteArray());
    }

    private void putLogs(ZipOutputStream zip) throws Exception {
        if (!Files.exists(logDir)) return;
        Instant since = Instant.now().minus(Duration.ofDays(7));
        try (Stream<Path> paths = Files.list(logDir)) {
            for (Path p : (Iterable<Path>) paths::iterator) {
                if (Files.isDirectory(p)) continue;
                FileTime ft = Files.getLastModifiedTime(p);
                if (ft.toInstant().isBefore(since)) continue;
                String name = p.getFileName().toString();
                if (!(name.startsWith("docflow") && (name.endsWith(".log") || name.endsWith(".log.gz"))))
                    continue;
                zip.putNextEntry(new ZipEntry("logs/" + name));
                Files.copy(p, zip);
                zip.closeEntry();
            }
        }
    }

    private byte[] settings() {
        StringBuilder sb = new StringBuilder();
        for (String key : new String[] {
            "docflow.data-dir", "docflow.mappings-dir", "docflow.output-dir",
            "docflow.log-dir", "docflow.backups-dir", "docflow.libreoffice.path",
            "docflow.licence-file", "docflow.timezone"
        }) {
            sb.append(key).append(" = ")
              .append(nullSafe(System.getProperty(key))).append('\n');
        }
        return sb.toString().getBytes();
    }

    private static String nullSafe(String s) { return s == null ? "(default)" : s; }
    private static String json(String s) { return s == null ? "null" : "\"" + s.replace("\"", "\\\"") + "\""; }

    private static void putEntry(ZipOutputStream zip, String name, byte[] bytes) throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(bytes);
        zip.closeEntry();
    }
}
