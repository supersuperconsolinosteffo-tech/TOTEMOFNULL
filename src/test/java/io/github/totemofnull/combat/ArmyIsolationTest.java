package io.github.totemofnull.combat;

import io.github.totemofnull.combat.FriendlyFireProtection.Side;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Ownership-aware friendly fire: outcomes depend on the army of attacker and victim, not only on their role. */
class ArmyIsolationTest {

    private final UUID armyA = UUID.randomUUID();
    private final UUID armyB = UUID.randomUUID();
    private final Side aLeader = new Side(armyA, true);
    private final Side aUnit = new Side(armyA, false);
    private final Side aUnit2 = new Side(armyA, false);
    private final Side bLeader = new Side(armyB, true);
    private final Side bUnit = new Side(armyB, false);

    @Test
    void sameArmyMemberCannotDamageSameArmyMember() {
        assertTrue(FriendlyFireProtection.blocksDamage(aUnit, aUnit2, true));
        assertTrue(FriendlyFireProtection.blocksDamage(aUnit, aUnit2, false));
    }

    @Test
    void memberAndLeaderOfSameArmyAreProtectedInBothDirections() {
        assertTrue(FriendlyFireProtection.blocksDamage(aUnit, aLeader, true));
        assertTrue(FriendlyFireProtection.blocksDamage(aLeader, aUnit, true));
    }

    @Test
    void differentArmiesFollowHostilityRule() {
        assertFalse(FriendlyFireProtection.blocksDamage(aUnit, bUnit, true), "hostile armies may fight");
        assertTrue(FriendlyFireProtection.blocksDamage(aUnit, bUnit, false), "hostility disabled protects armies");
        assertFalse(FriendlyFireProtection.blocksDamage(bLeader, aUnit, true));
        assertTrue(FriendlyFireProtection.blocksDamage(bLeader, aUnit, false));
    }

    @Test
    void ordinaryEntitiesAreNeverFriendlyToNullUnits() {
        assertFalse(FriendlyFireProtection.blocksDamage(null, aUnit, true), "zombie attacks army A");
        assertFalse(FriendlyFireProtection.blocksDamage(null, aUnit, false), "zombie attacks army A regardless of hostility");
        assertFalse(FriendlyFireProtection.blocksDamage(aUnit, null, true), "army A attacks an ordinary mob");
    }

    @Test
    void projectilesAndExplosionsUseTheShooterSide() {
        assertTrue(FriendlyFireProtection.blocksExplosion(aUnit, aLeader, true), "army A explosion hits army A");
        assertFalse(FriendlyFireProtection.blocksExplosion(aUnit, bUnit, true), "army A explosion hits army B");
        assertFalse(FriendlyFireProtection.blocksExplosion(null, aUnit, true), "mob explosion hits army A");
    }
}
