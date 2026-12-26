package io.github.totemofnull.core;

import io.github.totemofnull.npc.NullRank;

import java.util.UUID;

/**
 * A single NULL unit. The internal {@link #id()} is immutable and independent of
 * the visible username and of the Citizens NPC id. Mutable fields are only changed
 * on the Bukkit main thread.
 */
public final class Bot {

    private final UUID id;
    private final UUID armyId;
    private final int npcId;
    private NullRank rank;
    private String username;
    private boolean leaderProfile;
    private BotState state;
    private BotState previousState;
    private UUID combatTarget;
    private long lastAttackTick;
    private long lastPlaceTick;

    public Bot(UUID id, UUID armyId, int npcId, NullRank rank, String username, BotState state) {
        this.id = id;
        this.armyId = armyId;
        this.npcId = npcId;
        this.rank = rank;
        this.username = username;
        this.state = state;
    }

    public UUID id() { return id; }
    public UUID armyId() { return armyId; }
    public int npcId() { return npcId; }
    public NullRank rank() { return rank; }
    public String username() { return username; }
    public boolean leaderProfile() { return leaderProfile; }
    public BotState state() { return state; }
    public BotState previousState() { return previousState; }
    public UUID combatTarget() { return combatTarget; }
    public long lastAttackTick() { return lastAttackTick; }
    public long lastPlaceTick() { return lastPlaceTick; }

    public void setRank(NullRank rank) { this.rank = rank; }
    public void setUsername(String username) { this.username = username; }
    public void setLeaderProfile(boolean leaderProfile) { this.leaderProfile = leaderProfile; }
    public void setCombatTarget(UUID target) { this.combatTarget = target; }
    public void setLastAttackTick(long tick) { this.lastAttackTick = tick; }
    public void setLastPlaceTick(long tick) { this.lastPlaceTick = tick; }

    /**
     * Applies a validated state transition. Entering COMBAT stores the previous
     * activity so that {@link #returnFromCombat()} can restore it.
     *
     * @return true when the transition was applied or the bot was already in the target state
     */
    public boolean transitionTo(BotState target) {
        if (state == target) {
            return true;
        }
        if (!state.canTransitionTo(target)) {
            return false;
        }
        if (target == BotState.COMBAT) {
            previousState = state;
        } else {
            combatTarget = null;
            previousState = null;
        }
        state = target;
        return true;
    }

    /** Leaves COMBAT and restores the stored activity, defaulting to FOLLOW. */
    public boolean returnFromCombat() {
        if (state != BotState.COMBAT) {
            return false;
        }
        BotState restore = previousState;
        if (restore == null || restore == BotState.COMBAT || !restore.isActive() || restore == BotState.REGROUP) {
            restore = BotState.FOLLOW;
        }
        combatTarget = null;
        state = restore;
        previousState = null;
        return true;
    }

    /** Forces the bot to DEAD from any state. */
    public void markDead() {
        state = BotState.DEAD;
        combatTarget = null;
        previousState = null;
    }
}
