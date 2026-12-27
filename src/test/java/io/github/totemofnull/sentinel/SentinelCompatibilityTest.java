package io.github.totemofnull.sentinel;

import io.github.totemofnull.sentinel.SentinelCompatibility.Status;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SentinelCompatibilityTest {

    @Test
    void missingSentinelIsAbsent() {
        assertEquals(Status.ABSENT, SentinelCompatibility.evaluate(false, false, null));
    }

    @Test
    void disabledSentinelIsIncompatible() {
        assertEquals(Status.INCOMPATIBLE, SentinelCompatibility.evaluate(true, false, "2.9.4"));
    }

    @Test
    void supportedVersionsAreActive() {
        assertEquals(Status.ACTIVE, SentinelCompatibility.evaluate(true, true, "2.9.4"));
        assertEquals(Status.ACTIVE, SentinelCompatibility.evaluate(true, true, "2.9.4-SNAPSHOT"));
    }

    @Test
    void otherVersionsAreIncompatible() {
        assertEquals(Status.INCOMPATIBLE, SentinelCompatibility.evaluate(true, true, "2.9.40"));
        assertEquals(Status.INCOMPATIBLE, SentinelCompatibility.evaluate(true, true, "2.9.3"));
        assertEquals(Status.INCOMPATIBLE, SentinelCompatibility.evaluate(true, true, null));
    }
}
