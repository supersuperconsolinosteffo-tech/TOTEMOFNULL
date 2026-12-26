package io.github.totemofnull.combat;

import io.github.totemofnull.combat.FriendlyFireProtection.Role;
import io.github.totemofnull.combat.TargetValidator.Candidate;
import io.github.totemofnull.combat.TargetValidator.Verdict;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CombatRulesTest {

    private static Candidate hostile(double distance) {
        return new Candidate(true, true, false, false, false, distance);
    }

    @Test
    void validHostileWithinRangeIsAccepted() {
        assertEquals(Verdict.VALID, TargetValidator.validate(hostile(10), 35));
    }

    @Test
    void deadForeignLeaderNullAndRangeAreRejected() {
        assertEquals(Verdict.DEAD, TargetValidator.validate(new Candidate(false, true, false, false, false, 1), 35));
        assertEquals(Verdict.OTHER_WORLD, TargetValidator.validate(new Candidate(true, false, false, false, false, 1), 35));
        assertEquals(Verdict.LEADER, TargetValidator.validate(new Candidate(true, true, true, false, false, 1), 35));
        assertEquals(Verdict.NULL_UNIT, TargetValidator.validate(new Candidate(true, true, false, true, false, 1), 35));
        assertEquals(Verdict.SELF, TargetValidator.validate(new Candidate(true, true, false, false, true, 1), 35));
        assertEquals(Verdict.OUT_OF_RANGE, TargetValidator.validate(hostile(36), 35));
    }

    @Test
    void nullSideDamageIsAlwaysBlocked() {
        assertTrue(FriendlyFireProtection.blocksDamage(Role.UNIT, Role.LEADER), "unit must not hit its leader");
        assertTrue(FriendlyFireProtection.blocksDamage(Role.UNIT, Role.UNIT), "units must not hit each other");
        assertTrue(FriendlyFireProtection.blocksDamage(Role.LEADER, Role.UNIT), "leader must not hit units");
        assertFalse(FriendlyFireProtection.blocksDamage(Role.UNIT, Role.NONE), "units may attack outsiders");
        assertFalse(FriendlyFireProtection.blocksDamage(Role.NONE, Role.UNIT), "outsiders may attack units");
    }

    @Test
    void explosionsFromNullSourcesCannotHarmNullSide() {
        assertTrue(FriendlyFireProtection.blocksExplosion(Role.UNIT, Role.UNIT));
        assertTrue(FriendlyFireProtection.blocksExplosion(Role.LEADER, Role.UNIT));
        assertFalse(FriendlyFireProtection.blocksExplosion(Role.NONE, Role.UNIT));
    }

    @Test
    void projectileOwnershipIsTrackedAndPruned() {
        ProjectileTracker tracker = new ProjectileTracker();
        UUID shooter = UUID.randomUUID();
        UUID arrow = UUID.randomUUID();
        tracker.track(arrow, shooter, 100);
        assertEquals(shooter, tracker.shooterOf(arrow).orElseThrow());
        assertEquals(0, tracker.prune(150, 100));
        assertEquals(1, tracker.prune(300, 100));
        assertTrue(tracker.shooterOf(arrow).isEmpty());
        assertEquals(0, tracker.size(), "no projectile records may leak");
    }

    @Test
    void untrackOnHitRemovesRecord() {
        ProjectileTracker tracker = new ProjectileTracker();
        UUID arrow = UUID.randomUUID();
        tracker.track(arrow, UUID.randomUUID(), 0);
        tracker.untrack(arrow);
        assertEquals(0, tracker.size());
    }
}
