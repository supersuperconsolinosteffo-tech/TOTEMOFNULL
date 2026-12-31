package io.github.totemofnull.totem;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class VoidLinkModeTest {

    @Test
    void defaultIsActivationOnly() {
        assertEquals(VoidLinkMode.ACTIVATION_ONLY, VoidLinkMode.DEFAULT);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ACTIVATION_ONLY", "activation_only", "  Activation_Only  ", "\tACTIVATION_ONLY\n"})
    void validValuesAreCaseAndSpaceSafe(String raw) {
        VoidLinkMode.Resolution r = VoidLinkMode.resolve(raw);
        assertTrue(r.valid());
        assertEquals(VoidLinkMode.ACTIVATION_ONLY, r.mode());
        assertNull(r.error());
    }

    @Test
    void eachModeResolvesFromItsOwnName() {
        assertEquals(VoidLinkMode.TOTEM_DESTROYED, VoidLinkMode.resolve("totem_destroyed").mode());
        assertEquals(VoidLinkMode.ADMIN_RECALL, VoidLinkMode.resolve("Admin_Recall").mode());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void missingOrBlankFallsBackToDefaultWithoutError(String raw) {
        VoidLinkMode.Resolution r = VoidLinkMode.resolve(raw);
        assertTrue(r.valid(), "a missing key is not an error");
        assertEquals(VoidLinkMode.DEFAULT, r.mode());
    }

    @ParameterizedTest
    @ValueSource(strings = {"ACTIVATION", "TOTEM-DESTROYED", "RECALL", "yes", "ACTIVATION_ONLY;"})
    void invalidValueFallsBackToDefaultAndReportsError(String raw) {
        VoidLinkMode.Resolution r = VoidLinkMode.resolve(raw);
        assertFalse(r.valid());
        assertEquals(VoidLinkMode.DEFAULT, r.mode());
        assertTrue(r.error().contains(VoidLinkMode.CONFIG_PATH));
        assertTrue(r.error().contains("using ACTIVATION_ONLY"));
    }

    @Test
    void eachModeAcceptsOnlyItsOwnTrigger() {
        assertTrue(VoidLinkMode.ACTIVATION_ONLY.accepts(VoidLinkMode.Trigger.POP));
        assertFalse(VoidLinkMode.ACTIVATION_ONLY.accepts(VoidLinkMode.Trigger.DESTRUCTION));
        assertFalse(VoidLinkMode.ACTIVATION_ONLY.accepts(VoidLinkMode.Trigger.RECALL));

        assertTrue(VoidLinkMode.TOTEM_DESTROYED.accepts(VoidLinkMode.Trigger.DESTRUCTION));
        assertFalse(VoidLinkMode.TOTEM_DESTROYED.accepts(VoidLinkMode.Trigger.POP));
        assertFalse(VoidLinkMode.TOTEM_DESTROYED.accepts(VoidLinkMode.Trigger.RECALL));

        assertTrue(VoidLinkMode.ADMIN_RECALL.accepts(VoidLinkMode.Trigger.RECALL));
        assertFalse(VoidLinkMode.ADMIN_RECALL.accepts(VoidLinkMode.Trigger.POP));
        assertFalse(VoidLinkMode.ADMIN_RECALL.accepts(VoidLinkMode.Trigger.DESTRUCTION));
    }

    @Test
    void everyTriggerIsAcceptedByExactlyOneMode() {
        for (VoidLinkMode.Trigger t : VoidLinkMode.Trigger.values()) {
            long accepting = java.util.Arrays.stream(VoidLinkMode.values()).filter(m -> m.accepts(t)).count();
            assertEquals(1, accepting, "trigger " + t + " must belong to exactly one mode");
        }
    }
}
