package io.github.totemofnull.core;

import io.github.totemofnull.core.MovementPolicy.Owner;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Navigation ownership: exactly one controller may command a unit in each activity. */
class MovementPolicyTest {

    @Test
    void everyActivityHasOneOwner() {
        assertEquals(Owner.MOVEMENT, MovementPolicy.ownerOf(BotState.FOLLOW));
        assertEquals(Owner.MOVEMENT, MovementPolicy.ownerOf(BotState.GUARD));
        assertEquals(Owner.MOVEMENT, MovementPolicy.ownerOf(BotState.REGROUP));
        assertEquals(Owner.COMBAT, MovementPolicy.ownerOf(BotState.COMBAT));
        assertEquals(Owner.BUILD, MovementPolicy.ownerOf(BotState.BUILD));
        assertEquals(Owner.BUILD, MovementPolicy.ownerOf(BotState.BUILD_PAUSED));
        assertEquals(Owner.NONE, MovementPolicy.ownerOf(BotState.PASSIVE), "PASSIVE holds position");
        assertEquals(Owner.NONE, MovementPolicy.ownerOf(BotState.DEAD));
    }

    @Test
    void onlyTheOwnerOfTheCurrentActivityIsAccepted() {
        assertTrue(MovementPolicy.accepts(Owner.MOVEMENT, BotState.FOLLOW));
        assertFalse(MovementPolicy.accepts(Owner.MOVEMENT, BotState.COMBAT),
                "movement must not steer a unit that is fighting");
        assertFalse(MovementPolicy.accepts(Owner.COMBAT, BotState.BUILD),
                "combat must not steer a unit that is building");
        assertFalse(MovementPolicy.accepts(Owner.BUILD, BotState.REGROUP));
    }

    @Test
    void passiveAndDeadUnitsAcceptNoController() {
        for (Owner owner : Owner.values()) {
            assertFalse(MovementPolicy.accepts(owner, BotState.PASSIVE) && owner != Owner.NONE,
                    "PASSIVE is held by no controller: " + owner);
            assertFalse(MovementPolicy.accepts(owner, BotState.DEAD) && owner != Owner.NONE);
        }
        assertFalse(MovementPolicy.accepts(Owner.NONE, BotState.PASSIVE));
    }
}
