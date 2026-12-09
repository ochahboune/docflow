package io.docflow.app.ai;

import io.docflow.app.legacy.ai.ClaudeMappingWriter;
import io.docflow.app.legacy.ai.ClaudeExtractor;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition;
import org.junit.jupiter.api.Test;

/**
 * R2 architecture guard: the Anthropic SDK may only be used inside
 * {@code io.docflow.app.ai}.  Any class in another package that imports
 * {@code com.anthropic.*} would be able to call the API without going through
 * the {@link io.docflow.core.anonymise.AnonymisedPayload} guard.
 */
class AnthropicApiIsolationTest {

    @Test
    void anthropic_sdk_only_accessed_from_ai_package() {
        JavaClasses classes = new ClassFileImporter()
            .importPackages("io.docflow");

        ArchRule rule = ArchRuleDefinition.noClasses()
            .that().resideOutsideOfPackage("io.docflow.app.legacy.ai")
            .should().accessClassesThat().resideInAPackage("com.anthropic..")
            .because("All Anthropic API calls must go through ClaudeMappingWriter / ClaudeExtractor "
                + "in io.docflow.app.legacy.ai, which enforces the anonymisation guard.");

        rule.check(classes);
    }
}
