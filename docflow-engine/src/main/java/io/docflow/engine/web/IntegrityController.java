package io.docflow.engine.web;

import io.docflow.engine.docs.DocumentService;
import io.docflow.engine.docs.DocumentStore;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;

/** {@code GET /api/v1/integrity} — verifies every issued document's DOCX
 *  and PDF file against the SHA-256 stored at the moment of issuance.
 *  Reports {@code missing} / {@code altered} / {@code unreadable} lists
 *  so the operator can tell whether a file was accidentally deleted or
 *  tampered with. */
@RestController
@RequestMapping("/api/v1")
public class IntegrityController {

    private final DocumentService service;

    public IntegrityController(DocumentService service) { this.service = service; }

    public record Issue(String numero, String kind, String reason, String path) {}

    @GetMapping("/integrity")
    public Map<String, Object> verify() {
        var all = service.store().search(
            new DocumentStore.Filter(null, null, null, null, null));
        List<Issue> issues = new ArrayList<>();
        int checked = 0;
        for (DocumentStore.Document d : all) {
            if (d.status() == DocumentStore.Status.BROUILLON) continue;
            checked += verifyOne(d, "DOCX", d.docxPath(), d.docxSha256(), issues);
            checked += verifyOne(d, "PDF",  d.pdfPath(),  d.pdfSha256(),  issues);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("checked", checked);
        out.put("ok",      issues.isEmpty());
        out.put("issues",  issues);
        return out;
    }

    private int verifyOne(DocumentStore.Document d, String kind,
                          String path, String expectedSha, List<Issue> issues) {
        if (path == null) return 0;              // no PDF recorded — skip
        if (expectedSha == null) return 0;        // row pre-dates the sha columns — nothing to compare
        Path p = Path.of(path);
        if (!Files.exists(p)) {
            issues.add(new Issue(d.numero(), kind, "missing", path));
            return 1;
        }
        try {
            byte[] bytes = Files.readAllBytes(p);
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] h = md.digest(bytes);
            StringBuilder sb = new StringBuilder(h.length * 2);
            for (byte b : h) sb.append(String.format("%02x", b));
            if (!sb.toString().equals(expectedSha)) {
                issues.add(new Issue(d.numero(), kind, "altered", path));
            }
        } catch (IOException | java.security.NoSuchAlgorithmException e) {
            issues.add(new Issue(d.numero(), kind, "unreadable", path));
        }
        return 1;
    }
}
