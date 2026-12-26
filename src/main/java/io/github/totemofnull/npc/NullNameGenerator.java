package io.github.totemofnull.npc;

import java.util.Random;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Generates and validates NULL visible usernames.
 *
 * Hard lore rules are enforced here regardless of configuration:
 * - SOLDIER: 12-16 chars, [a-z0-9].
 * - GENERAL: 8-12 chars, [a-z0-9_], at least one underscore and at least one [a-z0-9].
 * - COMMANDER: exactly "____X____" with X an uppercase A-Z.
 * - APEX: only underscores, length 8, 9 or 10.
 */
public final class NullNameGenerator {

    private static final String LOWER_ALNUM = "abcdefghijklmnopqrstuvwxyz0123456789";
    private static final String UPPER = "ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    private static final int MAX_ATTEMPTS = 100;

    private static final Pattern SOLDIER_PATTERN = Pattern.compile("[a-z0-9]{12,16}");
    private static final Pattern GENERAL_PATTERN = Pattern.compile("(?=.*_)(?=.*[a-z0-9])[a-z0-9_]{8,12}");
    private static final Pattern COMMANDER_PATTERN = Pattern.compile("____[A-Z]____");
    private static final Pattern APEX_PATTERN = Pattern.compile("_{8,10}");

    private final Random random;
    private final int apexLength;

    public NullNameGenerator(Random random, int apexLength) {
        if (apexLength != 8 && apexLength != 9 && apexLength != 10) {
            throw new IllegalArgumentException("APEX length must be 8, 9 or 10, got " + apexLength);
        }
        this.random = random;
        this.apexLength = apexLength;
    }

    public NullNameGenerator(Random random) {
        this(random, 9);
    }

    public String generateSoldierName() {
        return generateUnique(NullRank.SOLDIER, Set.of());
    }

    public String generateGeneralName() {
        return generateUnique(NullRank.GENERAL, Set.of());
    }

    public String generateCommanderName() {
        return generateUnique(NullRank.COMMANDER, Set.of());
    }

    public String generateApexName() {
        return generateUnique(NullRank.APEX, Set.of());
    }

    /**
     * Generates a name for the rank that is not contained in {@code taken}.
     * Uses bounded regeneration attempts.
     *
     * @throws IllegalStateException if no unique name was found within the attempt budget
     */
    public String generateUnique(NullRank rank, Set<String> taken) {
        for (int i = 0; i < MAX_ATTEMPTS; i++) {
            String candidate = generateCandidate(rank);
            if (!taken.contains(candidate) && isValidUsername(candidate, rank)) {
                return candidate;
            }
        }
        throw new IllegalStateException("Could not generate a unique " + rank + " name in " + MAX_ATTEMPTS + " attempts");
    }

    private String generateCandidate(NullRank rank) {
        return switch (rank) {
            case SOLDIER -> randomString(LOWER_ALNUM, 12 + random.nextInt(5));
            case GENERAL -> generalCandidate();
            case COMMANDER -> "____" + UPPER.charAt(random.nextInt(UPPER.length())) + "____";
            case APEX -> "_".repeat(apexLength);
        };
    }

    /**
     * Underscores erode from the edges inward, alternating left and right,
     * so at least one character always survives.
     */
    private String generalCandidate() {
        int length = 8 + random.nextInt(5);
        int underscores = 1 + random.nextInt(length - 1);
        char[] chars = new char[length];
        for (int i = 0; i < length; i++) {
            chars[i] = LOWER_ALNUM.charAt(random.nextInt(LOWER_ALNUM.length()));
        }
        int left = 0;
        int right = length - 1;
        for (int placed = 0; placed < underscores; placed++) {
            if (placed % 2 == 0) {
                chars[left++] = '_';
            } else {
                chars[right--] = '_';
            }
        }
        return new String(chars);
    }

    private String randomString(String alphabet, int length) {
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(alphabet.charAt(random.nextInt(alphabet.length())));
        }
        return sb.toString();
    }

    /** Validates a username against every rule of the given rank. */
    public static boolean isValidUsername(String username, NullRank rank) {
        if (username == null) {
            return false;
        }
        return switch (rank) {
            case SOLDIER -> SOLDIER_PATTERN.matcher(username).matches();
            case GENERAL -> GENERAL_PATTERN.matcher(username).matches();
            case COMMANDER -> COMMANDER_PATTERN.matcher(username).matches();
            case APEX -> APEX_PATTERN.matcher(username).matches();
        };
    }
}
