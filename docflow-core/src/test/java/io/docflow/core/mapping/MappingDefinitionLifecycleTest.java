package io.docflow.core.mapping;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MappingDefinitionLifecycleTest {

    @Test
    void initial_state_is_draft() {
        var def = new MappingDefinition("ICE001", "ACME", List.of(), null);
        assertThat(def.getState()).isEqualTo(MappingDefinition.State.DRAFT);
        assertThat(def.getSeenCount()).isEqualTo(0);
    }

    @Test
    void incrementSeen_once_stays_draft() {
        var def = new MappingDefinition("ICE001", "ACME", List.of(), null);
        def.incrementSeen();
        assertThat(def.getState()).isEqualTo(MappingDefinition.State.DRAFT);
        assertThat(def.getSeenCount()).isEqualTo(1);
    }

    @Test
    void incrementSeen_twice_promotes_to_ready_for_validation() {
        var def = new MappingDefinition("ICE001", "ACME", List.of(), null);
        def.incrementSeen();
        def.incrementSeen();
        assertThat(def.getState()).isEqualTo(MappingDefinition.State.READY_FOR_VALIDATION);
        assertThat(def.getSeenCount()).isEqualTo(2);
    }

    @Test
    void autoValidateIfReady_promotes_ready_to_validated() {
        var def = new MappingDefinition("ICE001", "ACME", List.of(), null);
        def.incrementSeen();
        def.incrementSeen();
        assertThat(def.getState()).isEqualTo(MappingDefinition.State.READY_FOR_VALIDATION);

        def.autoValidateIfReady();
        assertThat(def.getState()).isEqualTo(MappingDefinition.State.VALIDATED);
        assertThat(def.isValidated()).isTrue();
    }

    @Test
    void autoValidateIfReady_on_draft_is_noop() {
        var def = new MappingDefinition("ICE001", "ACME", List.of(), null);
        def.autoValidateIfReady();
        assertThat(def.getState()).isEqualTo(MappingDefinition.State.DRAFT);
    }

    @Test
    void state_can_be_set_to_needs_update() {
        var def = new MappingDefinition("ICE001", "ACME", List.of(), null);
        def.setState(MappingDefinition.State.NEEDS_UPDATE);
        assertThat(def.getState()).isEqualTo(MappingDefinition.State.NEEDS_UPDATE);
        assertThat(def.isValidated()).isFalse();
    }

    @Test
    void incrementSeen_beyond_two_does_not_change_state_further() {
        var def = new MappingDefinition("ICE001", "ACME", List.of(), null);
        def.incrementSeen();
        def.incrementSeen();
        def.incrementSeen();
        // State should still be READY_FOR_VALIDATION (not regress)
        assertThat(def.getState()).isEqualTo(MappingDefinition.State.READY_FOR_VALIDATION);
        assertThat(def.getSeenCount()).isEqualTo(3);
    }
}
