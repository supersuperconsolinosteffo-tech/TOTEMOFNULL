package io.github.totemofnull.totem;

/** Configurable triggers for the army-wide Void Link. */
public enum VoidLinkMode {
    /** Trigger only when the bound Totem of Null is popped (resurrection). */
    ACTIVATION_ONLY,
    /** Also trigger when the bound Totem is permanently destroyed by a tracked event (death with Curse of Vanishing, fire/lava on the dropped item). */
    TOTEM_DESTROYED,
    /** Activation by popping is ignored; only an explicit administrator recall triggers the Void Link. */
    ADMIN_RECALL
}
