package io.github.totemofnull.core;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CanonicalUuidTest {

    @Test
    void acceptsCanonicalUuid() {
        UUID id = UUID.randomUUID();
        assertEquals(id, CanonicalUuid.parse(id.toString()).orElseThrow());
    }

    @Test
    void rejectsNonCanonicalAndInvalidText() {
        UUID id = UUID.randomUUID();
        assertTrue(CanonicalUuid.parse(id.toString().toUpperCase()).isEmpty());
        assertTrue(CanonicalUuid.parse(id.toString().replace("-", "")).isEmpty());
        assertTrue(CanonicalUuid.parse("FtLeaderA").isEmpty());
        assertTrue(CanonicalUuid.parse("").isEmpty());
        assertTrue(CanonicalUuid.parse(null).isEmpty());
        assertTrue(CanonicalUuid.parse("1-1-1-1-1").isEmpty());
    }
}
