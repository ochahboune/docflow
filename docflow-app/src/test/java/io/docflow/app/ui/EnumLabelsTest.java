package io.docflow.app.ui;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.MessageSource;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * UI-6: every enum value shown in the UI must have a French label in messages_fr.properties.
 * Guards against silent fallback to raw enum names like "PENDING", "APPROVED_OVERRIDE".
 */
@SpringBootTest
@ActiveProfiles("test")
class EnumLabelsTest {

    @Autowired
    private MessageSource messageSource;

    private static final Locale FR = Locale.FRENCH;

    private static final List<String> DOCUMENT_STATUSES = List.of(
        "PENDING", "PROCESSING", "ACCEPTED", "REVIEW", "REJECTED", "APPROVED_OVERRIDE"
    );

    private static final List<String> MAPPING_STATES = List.of(
        "DRAFT", "READY_FOR_VALIDATION", "VALIDATED", "NEEDS_AI", "STALE", "NONE"
    );

    @Test
    void allDocumentStatusesHaveFrenchLabel() {
        for (String status : DOCUMENT_STATUSES) {
            String key = "status." + status;
            assertThatCode(() -> {
                String label = messageSource.getMessage(key, null, null, FR);
                assertThat(label)
                    .as("French label for status '%s' must not be blank", status)
                    .isNotBlank()
                    .isNotEqualTo(status); // must not fall back to the raw enum name
            }).doesNotThrowAnyException();
        }
    }

    @Test
    void allMappingStatesHaveFrenchLabel() {
        for (String state : MAPPING_STATES) {
            String key = "mapping.state." + state;
            String label = messageSource.getMessage(key, null, null, FR);
            assertThat(label)
                .as("French label for mapping state '%s' (key '%s') must not be null", state, key)
                .isNotNull()
                .isNotBlank();
        }
    }

    @Test
    void noRawEnumNameLeaksForDocumentStatuses() {
        // Verify none of the French labels equal the raw enum value (a leak would mean
        // the properties file is missing that key and MessageSource returned default=null→we'd crash)
        for (String status : DOCUMENT_STATUSES) {
            String label = messageSource.getMessage("status." + status, null, null, FR);
            assertThat(label).isNotEqualTo(status);
        }
    }
}
