package io.github.totemofnull.core;

import java.util.Optional;
import java.util.UUID;

/**
 * Parses an identifier that must be exactly a canonical UUID (lowercase 8-4-4-4-12). Administrative selection of an
 * army uses this so that names, partial strings and alternative spellings can never resolve to an army.
 */
public final class CanonicalUuid {

    private CanonicalUuid() {
    }

    public static Optional<UUID> parse(String text) {
        if (text == null) {
            return Optional.empty();
        }
        try {
            UUID uuid = UUID.fromString(text);
            return uuid.toString().equals(text) ? Optional.of(uuid) : Optional.empty();
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }
}
