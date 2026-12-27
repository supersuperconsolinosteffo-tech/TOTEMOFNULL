package io.github.totemofnull.sentinel;

/**
 * Decides whether the installed Sentinel can be verified. Pure logic so it can be unit tested without a server.
 *
 * <p>Only Sentinel 2.9.4 (build 534, the pinned build in scripts/fetch-deps.sh) is accepted. Any other version is
 * reported as INCOMPATIBLE and TotemOfNull's own combat controller runs alone.
 */
public final class SentinelCompatibility {

    public static final String SUPPORTED_VERSION = "2.9.4";

    public enum Status { ABSENT, INCOMPATIBLE, ACTIVE }

    private SentinelCompatibility() {
    }

    /**
     * @param installed whether a plugin named Sentinel exists on the server
     * @param enabled   whether that plugin is enabled
     * @param version   the plugin.yml version, may be null
     */
    public static Status evaluate(boolean installed, boolean enabled, String version) {
        if (!installed) {
            return Status.ABSENT;
        }
        if (!enabled || version == null) {
            return Status.INCOMPATIBLE;
        }
        boolean supported = version.equals(SUPPORTED_VERSION) || version.startsWith(SUPPORTED_VERSION + "-");
        return supported ? Status.ACTIVE : Status.INCOMPATIBLE;
    }

    /** Human-readable explanation for logs and the functional harness. */
    public static String describe(Status status, String version) {
        return switch (status) {
            case ACTIVE -> "Sentinel " + version + " is supported; autonomous Sentinel targeting is disabled for NULL units.";
            case ABSENT -> "Sentinel is not installed; NULL units use TotemOfNull's own combat only.";
            case INCOMPATIBLE -> "Sentinel " + (version == null ? "(disabled or unknown version)" : version)
                    + " is not compatible; expected " + SUPPORTED_VERSION
                    + ". NULL units use TotemOfNull's own combat only.";
        };
    }
}
