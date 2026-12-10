package io.docflow.app.config;

import io.docflow.app.storage.entity.*;
import io.docflow.app.storage.repository.*;
import io.docflow.app.storage.service.DocumentProcessingService;
import io.docflow.app.storage.service.RecordApprovalService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Demo profile: creates a fully-seeded project. All document statuses are produced by
 * DocumentProcessingService — never inserted directly. The override is applied through
 * RecordApprovalService with a human-readable reason.
 */
@Component
@Profile("demo")
@Order(3)
public class DemoFullSeeder implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoFullSeeder.class);
    static final String PROJECT_NAME = "Démo — Factures fournisseurs";

    // 8 fields: numero_facture, date_facture, fournisseur, ice_fournisseur, ice_client,
    // montant_ht, tva, montant_ttc
    // 3 checks: sum (tva_coherence), pattern (format_numero), distinct (ice_distinction)
    private static final String DEFINITION_YAML = """
            fields:
              - name: numero_facture
                type: string
                description: "Numéro de la facture"
              - name: date_facture
                type: string
                description: "Date d'émission de la facture"
              - name: fournisseur
                type: string
                description: "Nom du fournisseur"
              - name: ice_fournisseur
                type: string
                description: "ICE du fournisseur (identifiant entreprise)"
              - name: ice_client
                type: string
                description: "ICE du client (acheteur)"
              - name: montant_ht
                type: decimal
                description: "Montant hors taxes"
              - name: tva
                type: decimal
                description: "Montant de la TVA"
              - name: montant_ttc
                type: decimal
                description: "Montant toutes taxes comprises"
            checks:
              - type: sum
                id: tva_coherence
                addends: [montant_ht, tva]
                result: montant_ttc
              - type: pattern
                id: format_numero
                field: numero_facture
                pattern: 'FAC-\\d{4}-\\d{4}'
                required: true
              - type: distinct
                id: ice_distinction
                fields: [ice_fournisseur, ice_client]
            """;

    private static final String MAPPING_YAML = """
            fields:
              - name: numero_facture
                anchor: "Numéro facture :"
                position: SAME_LINE
                valuePattern: 'FAC-\\d{4}-\\d{4}'
                required: true
              - name: date_facture
                anchor: "Date :"
                position: SAME_LINE
              - name: fournisseur
                anchor: "Fournisseur :"
                position: SAME_LINE
              - name: ice_fournisseur
                anchor: "ICE fournisseur :"
                position: SAME_LINE
              - name: ice_client
                anchor: "ICE client :"
                position: SAME_LINE
              - name: montant_ht
                anchor: "Montant HT :"
                position: SAME_LINE
                valueType: decimal
              - name: tva
                anchor: "TVA :"
                position: SAME_LINE
                valueType: decimal
              - name: montant_ttc
                anchor: "Montant TTC :"
                position: SAME_LINE
                valueType: decimal
            """;

    // ── 3 ACCEPTED — arithmetic correct, ICE distinct ─────────────────────────

    // Supplier A: Société Textile Oméga — TVA 20%
    private static final String INV_0011 = """
            FACTURE

            Numéro facture : FAC-2024-0011
            Date : 15/01/2024
            Fournisseur : Société Textile Oméga
            ICE fournisseur : 001200000000111
            ICE client : 002400000000222
            Montant HT : 10 000,00 DH
            TVA : 2 000,00 DH
            Montant TTC : 12 000,00 DH
            """;

    // Supplier B: Imprimerie Étoile du Sud — TVA 10%
    private static final String INV_0012 = """
            FACTURE

            Numéro facture : FAC-2024-0012
            Date : 03/02/2024
            Fournisseur : Imprimerie Étoile du Sud
            ICE fournisseur : 003600000000333
            ICE client : 002400000000222
            Montant HT : 5 000,00 DH
            TVA : 500,00 DH
            Montant TTC : 5 500,00 DH
            """;

    // Supplier C: Transport Rapide Atlas — TVA 20%
    private static final String INV_0013 = """
            FACTURE

            Numéro facture : FAC-2024-0013
            Date : 22/02/2024
            Fournisseur : Transport Rapide Atlas
            ICE fournisseur : 004800000000444
            ICE client : 002400000000222
            Montant HT : 7 500,00 DH
            TVA : 1 500,00 DH
            Montant TTC : 9 000,00 DH
            """;

    // ── 2 REVIEW ──────────────────────────────────────────────────────────────

    // 0021: ICE fournisseur == ICE client (seller/buyer ICE swapped) → ice_distinction FAIL
    // Sum is correct: 8000 + 1600 = 9600 ✓
    private static final String INV_0021 = """
            FACTURE

            Numéro facture : FAC-2024-0021
            Date : 10/03/2024
            Fournisseur : Société Textile Oméga
            ICE fournisseur : 002400000000222
            ICE client : 002400000000222
            Montant HT : 8 000,00 DH
            TVA : 1 600,00 DH
            Montant TTC : 9 600,00 DH
            """;
    // ice_fournisseur == ice_client → DistinctFieldsCheck FAIL

    // 0022: HT + TVA ≠ TTC by exactly 1,00 DH → tva_coherence FAIL
    private static final String INV_0022 = """
            FACTURE

            Numéro facture : FAC-2024-0022
            Date : 15/03/2024
            Fournisseur : Imprimerie Étoile du Sud
            ICE fournisseur : 003600000000333
            ICE client : 002400000000222
            Montant HT : 6 000,00 DH
            TVA : 1 200,00 DH
            Montant TTC : 7 201,00 DH
            """;
    // 6000 + 1200 = 7200 ≠ 7201 → tva_coherence FAIL by 1,00 DH

    // ── 1 REVIEW → APPROVED_OVERRIDE ─────────────────────────────────────────

    // 0030: HT + TVA ≠ TTC by 100 DH → tva_coherence FAIL → overridden
    private static final String INV_0030 = """
            FACTURE

            Numéro facture : FAC-2024-0030
            Date : 20/03/2024
            Fournisseur : Transport Rapide Atlas
            ICE fournisseur : 004800000000444
            ICE client : 002400000000222
            Montant HT : 15 000,00 DH
            TVA : 1 500,00 DH
            Montant TTC : 16 600,00 DH
            """;
    // 15000 + 1500 = 16500 ≠ 16600 → tva_coherence FAIL by 100 DH → REVIEW → override

    private final WorkspaceRepository workspaceRepo;
    private final ProjectRepository projectRepo;
    private final TransformationRepository transformationRepo;
    private final ExampleRepository exampleRepo;
    private final LayoutRepository layoutRepo;
    private final MappingRepository mappingRepo;
    private final DocumentRepository documentRepo;
    private final RecordRepository recordRepo;
    private final AppUserRepository userRepo;
    private final DocumentProcessingService processingService;
    private final RecordApprovalService approvalService;

    public DemoFullSeeder(WorkspaceRepository workspaceRepo,
                          ProjectRepository projectRepo,
                          TransformationRepository transformationRepo,
                          ExampleRepository exampleRepo,
                          LayoutRepository layoutRepo,
                          MappingRepository mappingRepo,
                          DocumentRepository documentRepo,
                          RecordRepository recordRepo,
                          AppUserRepository userRepo,
                          DocumentProcessingService processingService,
                          RecordApprovalService approvalService) {
        this.workspaceRepo = workspaceRepo;
        this.projectRepo = projectRepo;
        this.transformationRepo = transformationRepo;
        this.exampleRepo = exampleRepo;
        this.layoutRepo = layoutRepo;
        this.mappingRepo = mappingRepo;
        this.documentRepo = documentRepo;
        this.recordRepo = recordRepo;
        this.userRepo = userRepo;
        this.processingService = processingService;
        this.approvalService = approvalService;
    }

    @Override
    @Transactional
    public void run(String... args) {
        WorkspaceEntity workspace = workspaceRepo.findAll().stream().findFirst().orElse(null);
        if (workspace == null) {
            log.warn("DemoFullSeeder: no workspace, skipping");
            return;
        }

        if (projectRepo.findAll().stream().anyMatch(p -> PROJECT_NAME.equals(p.getName()))) {
            log.info("DemoFullSeeder: already seeded, skipping");
            return;
        }

        ProjectEntity project = new ProjectEntity();
        project.setWorkspace(workspace);
        project.setName(PROJECT_NAME);
        project.setCloudPolicy("local");
        project.setAllowOverride(true);
        project.setCreatedAt(LocalDateTime.now().minusDays(10));
        project.setUpdatedAt(LocalDateTime.now().minusDays(10));
        project = projectRepo.save(project);

        TransformationEntity transformation = new TransformationEntity();
        transformation.setProject(project);
        transformation.setName("Vérification factures fournisseurs");
        transformation.setDescription("Extraction et vérification des factures fournisseurs (HT, TVA, TTC, ICE)");
        transformation.setDefinition(DEFINITION_YAML);
        transformation.setReviewPolicy("review");
        transformation.setCreatedAt(LocalDateTime.now().minusDays(9));
        transformation.setUpdatedAt(LocalDateTime.now().minusDays(9));
        transformation = transformationRepo.save(transformation);

        seedExamples(transformation);
        LayoutEntity layout = seedLayout(transformation);
        seedTwoCandidates(layout);

        // Flush so DocumentProcessingService can find the layout + mapping in the same tx
        layoutRepo.flush();
        mappingRepo.flush();

        Authentication adminAuth = adminAuthentication();
        int docCount = seedDocuments(project, transformation, adminAuth);

        log.info("Demo data seeded: {} docs (project '{}', id={})", docCount, PROJECT_NAME, project.getId());
    }

    private void seedExamples(TransformationEntity t) {
        record ExPair(String name, String expectedJson) {}
        // 3 pairs from 3 different suppliers, covering TVA 20% and 10%
        List<ExPair> pairs = List.of(
            new ExPair("FAC-2024-0001.txt",
                "{\"numero_facture\":\"FAC-2024-0001\",\"date_facture\":\"15/01/2024\","
                + "\"fournisseur\":\"Société Textile Oméga\","
                + "\"ice_fournisseur\":\"001200000000111\",\"ice_client\":\"002400000000222\","
                + "\"montant_ht\":\"10000.00\",\"tva\":\"2000.00\",\"montant_ttc\":\"12000.00\"}"),
            new ExPair("FAC-2024-0002.txt",
                "{\"numero_facture\":\"FAC-2024-0002\",\"date_facture\":\"03/02/2024\","
                + "\"fournisseur\":\"Imprimerie Étoile du Sud\","
                + "\"ice_fournisseur\":\"003600000000333\",\"ice_client\":\"002400000000222\","
                + "\"montant_ht\":\"5000.00\",\"tva\":\"500.00\",\"montant_ttc\":\"5500.00\"}"),
            new ExPair("FAC-2024-0003.txt",
                "{\"numero_facture\":\"FAC-2024-0003\",\"date_facture\":\"22/02/2024\","
                + "\"fournisseur\":\"Transport Rapide Atlas\","
                + "\"ice_fournisseur\":\"004800000000444\",\"ice_client\":\"002400000000222\","
                + "\"montant_ht\":\"7500.00\",\"tva\":\"1500.00\",\"montant_ttc\":\"9000.00\"}")
        );
        for (var pair : pairs) {
            ExampleEntity ex = new ExampleEntity();
            ex.setTransformation(t);
            ex.setDocumentPath(pair.name());
            ex.setExpectedJson(pair.expectedJson());
            exampleRepo.save(ex);
        }
    }

    private LayoutEntity seedLayout(TransformationEntity t) {
        LayoutEntity l = new LayoutEntity();
        l.setTransformation(t);
        l.setIdentityKey(null);
        l.setState("VALIDATED");
        l.setSeenCount(6);
        l.setCreatedAt(LocalDateTime.now().minusDays(8));
        l.setUpdatedAt(LocalDateTime.now().minusDays(1));
        return layoutRepo.save(l);
    }

    private void seedTwoCandidates(LayoutEntity layout) {
        // Candidate 1 — VALIDATED, used for processing
        MappingEntity validated = new MappingEntity();
        validated.setLayout(layout);
        validated.setState("VALIDATED");
        validated.setDefinition(MAPPING_YAML);
        validated.setFailingFields("");
        validated.setCorrectionRounds(0);
        validated.setGenerator("manual");
        validated.setCreatedAt(LocalDateTime.now().minusDays(7));
        mappingRepo.save(validated);

        // Candidate 2 — STALE (TVA not extracted reliably after example pairs changed)
        MappingEntity stale = new MappingEntity();
        stale.setLayout(layout);
        stale.setState("STALE");
        stale.setDefinition(MAPPING_YAML);
        stale.setFailingFields("tva");
        stale.setCorrectionRounds(1);
        stale.setGenerator("manual");
        stale.setCreatedAt(LocalDateTime.now().minusDays(6));
        mappingRepo.save(stale);
    }

    private int seedDocuments(ProjectEntity project, TransformationEntity transformation,
                              Authentication adminAuth) {
        // 3 ACCEPTED (all checks pass: sum correct, number pattern OK, ICE distinct)
        process(project, transformation, "FAC-2024-0011.txt", INV_0011);
        process(project, transformation, "FAC-2024-0012.txt", INV_0012);
        process(project, transformation, "FAC-2024-0013.txt", INV_0013);

        // 2 REVIEW — 0021: ICE swapped; 0022: sum off by 1 DH
        process(project, transformation, "FAC-2024-0021.txt", INV_0021);
        process(project, transformation, "FAC-2024-0022.txt", INV_0022);

        // 1 REVIEW → APPROVED_OVERRIDE (sum off by 100 DH, overridden by finance)
        DocumentEntity docOv = process(project, transformation, "FAC-2024-0030.txt", INV_0030);
        recordRepo.findByDocumentId(docOv.getId()).ifPresent(rec ->
            approvalService.approve(rec.getId(), true,
                "Écart TVA de 100 DH accepté par la direction financière — arrondi fournisseur confirmé",
                adminAuth));

        return 6;
    }

    private DocumentEntity process(ProjectEntity project, TransformationEntity transformation,
                                   String fileName, String text) {
        DocumentEntity doc = new DocumentEntity();
        doc.setProject(project);
        doc.setTransformation(transformation);
        doc.setFileName(fileName);
        doc.setFileHash("demo-" + fileName.hashCode());
        doc.setTextContent(text);
        doc.setTextSource("TEXT_LAYER");
        doc.setStatus("PENDING");
        doc.setCreatedAt(LocalDateTime.now().minusDays(2));
        doc = documentRepo.save(doc);

        processingService.process(doc.getId(), transformation.getId());

        return documentRepo.findById(doc.getId()).orElse(doc);
    }

    private Authentication adminAuthentication() {
        return new UsernamePasswordAuthenticationToken(
            "admin", null,
            List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))
        );
    }
}
