package io.github.totemofnull.core;

import io.github.totemofnull.npc.NullRank;

import java.util.UUID;

/**
 * A single NULL unit. Three concerns are kept in separate fields:
 *
 * <ul>
 *   <li>{@link #mode()} is the configured mode (FOLLOW, GUARD or PASSIVE). It is the only part
 *       that is persisted and it is changed only through {@link #setMode(BotState)}.</li>
 *   <li>{@link #state()} is the current activity. It equals the mode when the unit is idle, and is
 *       COMBAT, BUILD, BUILD_PAUSED or REGROUP while a temporary activity is running, or DEAD.</li>
 *   <li>{@link #combatTarget()} is the entity currently engaged. It is never persisted.</li>
 * </ul>
 *
 * The internal {@link #id()} is immutable and independent of the visible username and of the
 * Citizens NPC id. Mutable fields are only changed on the Bukkit main thread.
 */
public final class Bot {

    private final UUID id;
    private final UUID armyId;
    private final int npcId;
    private NullRank rank;
    private String username;
    private boolean leaderProfile;
    private BotState mode;
    private BotState state;
    private BotState previousState;
    private UUID combatTarget;
    private boolean defending;
    private long combatStartTick;
    private long lastAttackTick;
    private long lastPlaceTick;

    /**
     * Creates a unit. When {@code state} is a configured mode, it is both the mode and the activity.
     * A transient activity (COMBAT, BUILD, BUILD_PAUSED, REGROUP) or DEAD yields a FOLLOW mode.
     */
    public Bot(UUID id, UUID armyId, int npcId, NullRank rank, String username, BotState state) {
        this(id, armyId, npcId, rank, username, isMode(state) ? state : BotState.FOLLOW, state);
    }

    /** Creates a unit with an explicit configured mode and activity. */
    public Bot(UUID id, UUID armyId, int npcId, NullRank rank, String username, BotState mode, BotState state) {
        if (!isMode(mode)) {
            throw new IllegalArgumentException("Configured mode must be FOLLOW, GUARD or PASSIVE: " + mode);
        }
        this.id = id;
        this.armyId = armyId;
        this.npcId = npcId;
        this.rank = rank;
        this.username = username;
        this.mode = mode;
        this.state = state;
    }

    /** True for the three configured modes. */
    public static boolean isMode(BotState state) {
        return state == BotState.FOLLOW || state == BotState.GUARD || state == BotState.PASSIVE;
    }

    public UUID id() { return id; }
    public UUID armyId() { return armyId; }
    public int npcId() { return npcId; }
    public NullRank rank() { return rank; }
    public String username() { return username; }
    public boolean leaderProfile() { return leaderProfile; }
    public BotState mode() { return mode; }
    public BotState state() { return state; }
    public BotState previousState() { return previousState; }
    public UUID combatTarget() { return combatTarget; }
    /** True while the unit fights its own attacker in PASSIVE mode (self-defense, not army combat). */
    public boolean isDefending() { return defending; }
    public long combatStartTick() { return combatStartTick; }
    public long lastAttackTick() { return lastAttackTick; }
    public long lastPlaceTick() { return lastPlaceTick; }

    public void setRank(NullRank rank) { this.rank = rank; }
    public void setUsername(String username) { this.username = username; }
    public void setLeaderProfile(boolean leaderProfile) { this.leaderProfile = leaderProfile; }
    public void setCombatTarget(UUID target) { this.combatTarget = target; }
    public void setDefending(boolean defending) { this.defending = defending; }
    public void setCombatStartTick(long tick) { this.combatStartTick = tick; }
    public void setLastAttackTick(long tick) { this.lastAttackTick = tick; }
    public void setLastPlaceTick(long tick) { this.lastPlaceTick = tick; }

    /**
     * Changes the configured mode. An idle unit switches to the new mode at once. A unit that is
     * regrouping stops regrouping. A unit in combat resumes the new mode after combat, unless it
     * was building before combat. A unit that is building keeps building and uses the new mode when
     * construction ends. Dead units are not changed.
     *
     * @return false when {@code newMode} is not a configured mode or the unit is dead
     */
    public boolean setMode(BotState newMode) {
        if (!isMode(newMode) || state == BotState.DEAD) {
            return false;
        }
        mode = newMode;
        switch (state) {
            case FOLLOW, GUARD, PASSIVE, REGROUP -> state = newMode;
            case COMBAT -> redirectAfterCombat(newMode);
            default -> {
                // BUILD and BUILD_PAUSED keep their activity; the mode is applied when construction ends.
            }
        }
        return true;
    }

    /**
     * Changes the activity that a unit in COMBAT resumes when combat ends. A stored construction
     * activity is never replaced, so a builder resumes construction first.
     *
     * @return true when the resume activity was changed
     */
    public boolean redirectAfterCombat(BotState resume) {
        if (state != BotState.COMBAT || previousState == BotState.BUILD || previousState == BotState.BUILD_PAUSED) {
            return false;
        }
        previousState = resume;
        return true;
    }

    /**
     * Applies a validated activity transition. Entering COMBAT stores the previous activity so that
     * {@link #returnFromCombat()} can restore it. Targets that are configured modes must equal the
     * current mode; use {@link #setMode(BotState)} to change the mode.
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
        if (isMode(target) && target != mode) {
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

    /** Leaves COMBAT and restores the stored activity, or the configured mode when none was stored. */
    public boolean returnFromCombat() {
        if (state != BotState.COMBAT) {
            return false;
        }
        BotState restore = previousState;
        if (restore == null || restore == BotState.COMBAT || !restore.isActive()) {
            restore = mode;
        }
        combatTarget = null;
        defending = false;
        state = restore;
        previousState = null;
        return true;
    }

    /** Forces the bot to DEAD from any state. */
    public void markDead() {
        state = BotState.DEAD;
        combatTarget = null;
        defending = false;
        previousState = null;
    }
}
