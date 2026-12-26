package io.github.totemofnull.totem;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class TotemIdentityTest {

    private static final String ARMY = UUID.randomUUID().toString();
    private static final String OWNER = UUID.randomUUID().toString();

    @Test
    void validTagsAreAccepted() {
        assertTrue(TotemIdentity.isValidTags(TotemIdentity.IDENTITY_VALUE, TotemIdentity.VERSION_VALUE, ARMY, OWNER));
    }

    @Test
    void vanillaTotemHasNoIdentityTags() {
        // A vanilla Totem of Undying carries none of the tags, so every field is null.
        assertFalse(TotemIdentity.isValidTags(null, null, null, null));
    }

    @Test
    void wrongIdentityOrVersionIsRejected() {
        assertFalse(TotemIdentity.isValidTags("other_plugin", TotemIdentity.VERSION_VALUE, ARMY, OWNER));
        assertFalse(TotemIdentity.isValidTags(TotemIdentity.IDENTITY_VALUE, "99", ARMY, OWNER));
    }

    @Test
    void malformedUuidsAreRejected() {
        assertFalse(TotemIdentity.isValidTags(TotemIdentity.IDENTITY_VALUE, TotemIdentity.VERSION_VALUE, "not-a-uuid", OWNER));
        assertFalse(TotemIdentity.isValidTags(TotemIdentity.IDENTITY_VALUE, TotemIdentity.VERSION_VALUE, ARMY, ""));
    }

    @Test
    void displayNameIsTheSpecifiedName() {
        assertEquals("§0§lTotem of Null", TotemIdentity.DISPLAY_NAME);
    }
}
