package io.github.totemofnull.combat;

/**
 * Pure target validation. Decides whether an entity may be engaged by the army.
 * NULL units, the leader, and dead, foreign-world or out-of-range entities are never valid.
 */
public final class TargetValidator {

    public enum Verdict { VALID, DEAD, OTHER_WORLD, LEADER, NULL_UNIT, SELF, OUT_OF_RANGE }

    /**
     * @param alive            the entity is a living, valid entity
     * @param sameWorld        the entity is in the leader's world
     * @param leader           the entity is the army leader
     * @param nullUnit         the entity is any NULL unit (any army), i.e. a protected ally
     * @param self             the entity is the attacking unit itself
     * @param distanceFromLeader distance from the leader in blocks
     */
    public record Candidate(boolean alive, boolean sameWorld, boolean leader, boolean nullUnit,
                            boolean self, double distanceFromLeader) {
    }

    private TargetValidator() {
    }

    public static Verdict validate(Candidate c, double disengageRange) {
        if (!c.alive()) {
            return Verdict.DEAD;
        }
        if (!c.sameWorld()) {
            return Verdict.OTHER_WORLD;
        }
        if (c.self()) {
            return Verdict.SELF;
        }
        if (c.leader()) {
            return Verdict.LEADER;
        }
        if (c.nullUnit()) {
            return Verdict.NULL_UNIT;
        }
        if (c.distanceFromLeader() > disengageRange) {
            return Verdict.OUT_OF_RANGE;
        }
        return Verdict.VALID;
    }
}
