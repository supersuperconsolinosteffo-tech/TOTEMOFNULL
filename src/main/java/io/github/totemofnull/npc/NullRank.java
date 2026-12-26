package io.github.totemofnull.npc;

/**
 * The four NULL ranks. SOLDIER, GENERAL and COMMANDER form the standard
 * hierarchy. APEX is a plugin-specific, administrator-controlled rank
 * representing complete identity erasure; it is not a confirmed canonical
 * lore rank.
 */
public enum NullRank {
    SOLDIER,
    GENERAL,
    COMMANDER,
    APEX;

    /** Returns the next rank in the promotion chain, or null for APEX. */
    public NullRank next() {
        return switch (this) {
            case SOLDIER -> GENERAL;
            case GENERAL -> COMMANDER;
            case COMMANDER -> APEX;
            case APEX -> null;
        };
    }
}
