package io.github.totemofnull.totem;

import java.util.Locale;

/**
 * The configured trigger of the army-wide Void Link (config key {@code totem.void-link-mode}). Exactly one mode is
 * active, and each mode accepts exactly one kind of trigger, so a Totem event can never start a Void Link that the
 * configuration does not allow.
 *
 * <ul>
 *   <li>{@link #ACTIVATION_ONLY} (default): a bound Totem of Null is popped (the resurrection event).</li>
 *   <li>{@link #TOTEM_DESTROYED}: a bound Totem of Null is destroyed (see {@link Trigger#DESTRUCTION}). A pop is not
 *       a destruction in this mode and does nothing.</li>
 *   <li>{@link #ADMIN_RECALL}: only {@code /null voidlink <leader-uuid>} run by an administrator.</li>
 * </ul>
 */
public enum VoidLinkMode {
    ACTIVATION_ONLY,
    TOTEM_DESTROYED,
    ADMIN_RECALL;

    /** Configuration key of the mode. */
    public static final String CONFIG_PATH = "totem.void-link-mode";
    /** Used when the key is missing or blank. */
    public static final VoidLinkMode DEFAULT = ACTIVATION_ONLY;

    /** The kinds of event that may start a Void Link. */
    public enum Trigger {
        /** The bound Totem of Null was popped by a lethal hit (EntityResurrectEvent). */
        POP,
        /** The bound Totem of Null was permanently destroyed (see the listener for the exact events). */
        DESTRUCTION,
        /** An administrator ran the recall command. */
        RECALL
    }

    /** True when this mode allows the given kind of trigger. */
    public boolean accepts(Trigger trigger) {
        return switch (this) {
            case ACTIVATION_ONLY -> trigger == Trigger.POP;
            case TOTEM_DESTROYED -> trigger == Trigger.DESTRUCTION;
            case ADMIN_RECALL -> trigger == Trigger.RECALL;
        };
    }

    /**
     * A parsed configuration value. {@code error} is null for a valid or missing value; for an invalid value it holds
     * the message to log, and {@code mode} is the default.
     */
    public record Resolution(VoidLinkMode mode, String error) {
        public boolean valid() {
            return error == null;
        }
    }

    /**
     * Parses the configured value. Surrounding spaces and letter case are ignored. A null or blank value means the key
     * is missing, and yields the default without an error. Any other unknown value yields the default with an error.
     */
    public static Resolution resolve(String raw) {
        if (raw == null || raw.isBlank()) {
            return new Resolution(DEFAULT, null);
        }
        String key = raw.trim().toUpperCase(Locale.ROOT);
        for (VoidLinkMode mode : values()) {
            if (mode.name().equals(key)) {
                return new Resolution(mode, null);
            }
        }
        return new Resolution(DEFAULT, CONFIG_PATH + " must be ACTIVATION_ONLY, TOTEM_DESTROYED or ADMIN_RECALL; "
                + "got '" + raw.trim() + "'; using ACTIVATION_ONLY.");
    }
}
